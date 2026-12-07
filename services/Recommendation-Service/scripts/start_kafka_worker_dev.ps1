<#
.SYNOPSIS
    Simplified Windows development startup procedure for the standalone Recommendation Kafka Worker.

.DESCRIPTION
    Loads configuration explicitly from Recommendation-Service/recommend.env and loads the trusted
    HMAC verification keyring from .local/step-01c-c/kafka/order-worker-keyring.json into child
    process memory only (never copying secrets to tracked files, logs, or parent shell environment).
    Preserves manual commit, auto.offset.reset=error, HMAC verification, and inbox idempotency.
    Refuses duplicate worker instances and refuses unapproved shared-database targeting.
#>
[CmdletBinding()]
param(
    [string]$EnvFile = "",
    [string]$KeyringFile = "",
    [switch]$ConfirmSharedTarget,
    [string]$OffsetReviewRef = "",
    [switch]$CheckOnly
)

$ErrorActionPreference = "Stop"

$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$serviceDir = (Resolve-Path (Join-Path $scriptDir "..")).Path
$repoRoot = (Resolve-Path (Join-Path $serviceDir "..\..")).Path

if (-not $EnvFile) {
    $EnvFile = Join-Path $serviceDir "recommend.env"
}
if (-not $KeyringFile) {
    $KeyringFile = Join-Path $repoRoot ".local\step-01c-c\kafka\order-worker-keyring.json"
}

$pythonExe = Join-Path $serviceDir ".venv\Scripts\python.exe"
if (-not (Test-Path -LiteralPath $pythonExe -PathType Leaf)) {
    throw "Recommendation-Service virtualenv Python not found at '$pythonExe'."
}
if (-not (Test-Path -LiteralPath $EnvFile -PathType Leaf)) {
    throw "Required environment file not found: '$EnvFile'."
}
if ((Split-Path -Leaf $EnvFile) -eq ".env") {
    throw "Refusing to launch from '.env'. Pass 'recommend.env' or a dedicated shared-env file."
}
if (-not (Test-Path -LiteralPath $KeyringFile -PathType Leaf)) {
    throw "Trusted Kafka keyring file not found: '$KeyringFile'."
}

function Read-EnvMap([string]$Path) {
    $map = @{}
    foreach ($rawLine in Get-Content -LiteralPath $Path -Encoding UTF8) {
        $line = $rawLine.Trim()
        if (-not $line -or $line.StartsWith("#") -or ($line.IndexOf("=") -lt 1)) {
            continue
        }
        $idx = $line.IndexOf("=")
        $k = $line.Substring(0, $idx).Trim()
        $v = $line.Substring($idx + 1).Trim()
        if (($v.StartsWith('"') -and $v.EndsWith('"')) -or ($v.StartsWith("'") -and $v.EndsWith("'"))) {
            if ($v.Length -ge 2) {
                $v = $v.Substring(1, $v.Length - 2)
            }
        }
        $map[$k] = $v
    }
    return $map
}

$cfg = Read-EnvMap $EnvFile

$requiredKeys = @(
    "MYSQL_HOST",
    "MYSQL_PORT",
    "MYSQL_DATABASE",
    "MYSQL_USER",
    "MYSQL_PASSWORD",
    "KAFKA_BOOTSTRAP_SERVERS",
    "KAFKA_GROUP_ID",
    "KAFKA_ORDER_COMPLETED_TOPIC",
    "KAFKA_RETURN_COMPLETED_TOPIC",
    "KAFKA_AUTO_OFFSET_RESET",
    "KAFKA_ENABLE_AUTO_COMMIT"
)
foreach ($key in $requiredKeys) {
    if (-not $cfg.ContainsKey($key) -or [string]::IsNullOrWhiteSpace($cfg[$key])) {
        throw "Missing or blank required setting '$key' in '$EnvFile'."
    }
}

if ($cfg["KAFKA_AUTO_OFFSET_RESET"] -cne "error") {
    throw "Safety check failed: KAFKA_AUTO_OFFSET_RESET must be 'error' (found '$($cfg['KAFKA_AUTO_OFFSET_RESET'])')."
}
if ($cfg["KAFKA_ENABLE_AUTO_COMMIT"] -cne "false") {
    throw "Safety check failed: KAFKA_ENABLE_AUTO_COMMIT must be 'false' (found '$($cfg['KAFKA_ENABLE_AUTO_COMMIT'])')."
}
if ($cfg["KAFKA_ORDER_COMPLETED_TOPIC"] -ceq $cfg["KAFKA_RETURN_COMPLETED_TOPIC"]) {
    throw "Configuration invalid: purchase and return topics must differ."
}
if ($cfg["MYSQL_HOST"] -match "[/@?#]" -or $cfg["KAFKA_BOOTSTRAP_SERVERS"] -match "[/@?#]") {
    throw "Configuration invalid: MYSQL_HOST and KAFKA_BOOTSTRAP_SERVERS must not contain credentials."
}
$parsedPort = 0
if (-not [int]::TryParse($cfg["MYSQL_PORT"], [ref]$parsedPort) -or $parsedPort -lt 1 -or $parsedPort -gt 65535) {
    throw "Configuration invalid: MYSQL_PORT must be between 1 and 65535."
}

$keyringRaw = (Get-Content -LiteralPath $KeyringFile -Raw -Encoding UTF8).Trim()
if ([string]::IsNullOrWhiteSpace($keyringRaw)) {
    throw "Trusted Kafka keyring file '$KeyringFile' is empty."
}
# Validate JSON keyring structure without emitting secret values
$keyringValidScript = @"
import json, pathlib, sys
sys.path.insert(0, '.')
from app.kafka.signed_order_event import load_keyring
raw = pathlib.Path(sys.argv[1]).read_text(encoding='utf-8')
keys = load_keyring(raw)
print(','.join(f'{kid}:{kver}' for kid, kver in sorted(keys)))
"@
$prevPwd = Get-Location
$checkOut = ""
try {
    Set-Location $serviceDir
    $psiCheck = [System.Diagnostics.ProcessStartInfo]::new($pythonExe, "-B -c `"$($keyringValidScript -replace '"','\"')`" `"$KeyringFile`"")
    $psiCheck.WorkingDirectory = $serviceDir
    $psiCheck.UseShellExecute = $false
    $psiCheck.RedirectStandardOutput = $true
    $psiCheck.RedirectStandardError = $true
    $psiCheck.EnvironmentVariables["MYSQL_USER"] = "keyring_check"
    $psiCheck.EnvironmentVariables["MYSQL_PASSWORD"] = "keyring_check"
    $procCheck = [System.Diagnostics.Process]::Start($psiCheck)
    $checkOut = $procCheck.StandardOutput.ReadToEnd().Trim()
    $checkErr = $procCheck.StandardError.ReadToEnd().Trim()
    $procCheck.WaitForExit()
    if ($procCheck.ExitCode -ne 0) {
        throw "Keyring validation failed: $checkErr"
    }
} finally {
    Set-Location $prevPwd
}

# Prevent duplicate Worker processes
$existing = @(Get-CimInstance Win32_Process -Filter "Name LIKE 'python%'" -ErrorAction SilentlyContinue | Where-Object {
    $_.ProcessId -ne $PID -and ($_.CommandLine -match "app\.kafka\.worker" -or $_.CommandLine -match "run_kafka_worker\.py")
})
if ($existing.Count -gt 0) {
    $pids = ($existing | ForEach-Object { $_.ProcessId }) -join ", "
    throw "Duplicate Worker blocked: existing Recommendation Kafka Worker process already running (PID: $pids)."
}

# Shared infrastructure protection: never bypass target authorization & offset review silently
$isSharedTarget = (
    ($cfg["MYSQL_HOST"] -notin @("localhost", "127.0.0.1", "host.docker.internal")) -or
    ($cfg["MYSQL_DATABASE"] -eq "recommend_app") -or
    ($cfg["KAFKA_BOOTSTRAP_SERVERS"] -notmatch "^(localhost|127\.0\.0\.1):")
)
if ($isSharedTarget -and (-not $ConfirmSharedTarget -or [string]::IsNullOrWhiteSpace($OffsetReviewRef))) {
    if (-not $CheckOnly) {
        throw ("Shared target protection: EnvFile targets shared DB '$($cfg['MYSQL_HOST'])/$($cfg['MYSQL_DATABASE'])' " +
               "and broker '$($cfg['KAFKA_BOOTSTRAP_SERVERS'])'. Re-run with -ConfirmSharedTarget and -OffsetReviewRef '<approval-ref>' " +
               "only after operator offset readiness review (or run production worker via scripts/run_kafka_worker.py).")
    }
}

Write-Output ("VALIDATED env={0} target_db={1}:{2}/{3} broker={4} group={5} topics=[{6},{7}] offset_reset={8} auto_commit={9} keyring=[{10}] shared_target={11}" -f `
    (Split-Path -Leaf $EnvFile),
    $cfg["MYSQL_HOST"], $cfg["MYSQL_PORT"], $cfg["MYSQL_DATABASE"],
    $cfg["KAFKA_BOOTSTRAP_SERVERS"],
    $cfg["KAFKA_GROUP_ID"],
    $cfg["KAFKA_ORDER_COMPLETED_TOPIC"],
    $cfg["KAFKA_RETURN_COMPLETED_TOPIC"],
    $cfg["KAFKA_AUTO_OFFSET_RESET"],
    $cfg["KAFKA_ENABLE_AUTO_COMMIT"],
    $checkOut,
    $isSharedTarget)

if ($CheckOnly) {
    Write-Output "CHECK_ONLY_PASSED (Worker not started)"
    exit 0
}

# Launch dedicated Python Worker process cleanly without mutating parent shell or falling back to .env
$psi = [System.Diagnostics.ProcessStartInfo]::new($pythonExe, "-B -m app.kafka.worker")
$psi.WorkingDirectory = $serviceDir
$psi.UseShellExecute = $false

$psi.EnvironmentVariables["APP_ENVIRONMENT"] = $(if ($cfg.ContainsKey("APP_ENVIRONMENT") -and $cfg["APP_ENVIRONMENT"]) { $cfg["APP_ENVIRONMENT"] } else { "development" })
$psi.EnvironmentVariables["MYSQL_HOST"] = $cfg["MYSQL_HOST"]
$psi.EnvironmentVariables["MYSQL_PORT"] = $cfg["MYSQL_PORT"]
$psi.EnvironmentVariables["MYSQL_DATABASE"] = $cfg["MYSQL_DATABASE"]
$psi.EnvironmentVariables["MYSQL_USER"] = $cfg["MYSQL_USER"]
$psi.EnvironmentVariables["MYSQL_PASSWORD"] = $cfg["MYSQL_PASSWORD"]
$psi.EnvironmentVariables["MYSQL_ECHO_SQL"] = "false"
$psi.EnvironmentVariables["KAFKA_BOOTSTRAP_SERVERS"] = $cfg["KAFKA_BOOTSTRAP_SERVERS"]
$psi.EnvironmentVariables["KAFKA_GROUP_ID"] = $cfg["KAFKA_GROUP_ID"]
$psi.EnvironmentVariables["KAFKA_ORDER_COMPLETED_TOPIC"] = $cfg["KAFKA_ORDER_COMPLETED_TOPIC"]
$psi.EnvironmentVariables["KAFKA_RETURN_COMPLETED_TOPIC"] = $cfg["KAFKA_RETURN_COMPLETED_TOPIC"]
$psi.EnvironmentVariables["KAFKA_AUTO_OFFSET_RESET"] = "error"
$psi.EnvironmentVariables["KAFKA_ENABLE_AUTO_COMMIT"] = "false"
$psi.EnvironmentVariables["ORDER_KAFKA_VERIFICATION_KEYS"] = $keyringRaw

$proc = [System.Diagnostics.Process]::Start($psi)
$proc.WaitForExit()
exit $proc.ExitCode
