#!/usr/bin/env bash
# Cai Jenkins tren Mac cua dev (khong can sudo, khong can Homebrew). Chay lai duoc nhieu lan.
#
#   bash deploy/jenkins/install-jenkins-mac.sh
#
# - Jenkins LTS (war) + Java 21 co san, JENKINS_HOME=~/.jenkins-hvtra
# - Chi nghe 127.0.0.1:8099 (8080 de cho api-gateway khi chay local)
# - Tu khoi dong khi dang nhap Mac: LaunchAgent vn.hvtra.jenkins
# - Plugin theo plugins.txt, cau hinh + job theo casc/jenkins.yaml.tpl, khong co wizard
# - Credential box1-ssh doc tu SSH_KEY luc Jenkins khoi dong (ma hoa trong JENKINS_HOME)
set -euo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO_DIR=$(cd "$HERE/../.." && pwd)
JENKINS_HOME=${JENKINS_HOME:-$HOME/.jenkins-hvtra}
JENKINS_PORT=${JENKINS_PORT:-8099}
BRANCH=${BRANCH:-feat/init-front}
REPO_URL=${REPO_URL:-$(git -C "$REPO_DIR" remote get-url origin)}
BOX1_HOST=${BOX1_HOST:-3.105.183.44}
BOX1_USER=${BOX1_USER:-ubuntu}
SSH_KEY=${SSH_KEY:-$HOME/Downloads/aws_HVtra.pem}
JAVA_HOME=${JAVA_HOME:-$(/usr/libexec/java_home -v 21)}
LABEL=vn.hvtra.jenkins
PLIST=$HOME/Library/LaunchAgents/$LABEL.plist

[[ -r $SSH_KEY ]] || { echo "Khong doc duoc SSH_KEY=$SSH_KEY" >&2; exit 1; }
echo ">> repo=$REPO_URL branch=$BRANCH box1=$BOX1_USER@$BOX1_HOST home=$JENKINS_HOME port=$JENKINS_PORT"

mkdir -p "$JENKINS_HOME"/{plugins,casc/secrets,.cache}
chmod 700 "$JENKINS_HOME" "$JENKINS_HOME/casc/secrets"

# ---- war + plugin ----
WAR=$JENKINS_HOME/jenkins.war
if [[ ! -s $WAR || ${UPGRADE:-} == 1 ]]; then
  curl -fsSL -o "$WAR.tmp" https://get.jenkins.io/war-stable/latest/jenkins.war && mv "$WAR.tmp" "$WAR"
fi
PM=$JENKINS_HOME/.cache/jenkins-plugin-manager.jar
if [[ ! -s $PM ]]; then
  ver=$(curl -fsSL https://api.github.com/repos/jenkinsci/plugin-installation-manager-tool/releases/latest \
        | python3 -c 'import json,sys; print(json.load(sys.stdin)["tag_name"])')
  curl -fsSL -o "$PM" \
    "https://github.com/jenkinsci/plugin-installation-manager-tool/releases/download/$ver/jenkins-plugin-manager-${ver}.jar"
fi
"$JAVA_HOME/bin/java" -jar "$PM" --war "$WAR" \
  --plugin-download-directory "$JENKINS_HOME/plugins" \
  --plugin-file "$HERE/plugins.txt" >/dev/null

# ---- JCasC + mat khau admin ----
if [[ ! -s $JENKINS_HOME/casc/secrets/admin_password ]]; then
  (umask 077; openssl rand -base64 18 | tr -d '\n' > "$JENKINS_HOME/casc/secrets/admin_password")
fi
sed -e "s|@REPO_URL@|$REPO_URL|g" -e "s|@BRANCH@|$BRANCH|g" -e "s|@PORT@|$JENKINS_PORT|g" \
    -e "s|@BOX1_HOST@|$BOX1_HOST|g" -e "s|@BOX1_USER@|$BOX1_USER|g" -e "s|@SSH_KEY@|$SSH_KEY|g" \
  "$HERE/casc/jenkins.yaml.tpl" > "$JENKINS_HOME/casc/jenkins.yaml"

# ---- LaunchAgent ----
mkdir -p "$(dirname "$PLIST")"
cat > "$PLIST" <<PL
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>Label</key><string>$LABEL</string>
  <key>ProgramArguments</key>
  <array>
    <string>$JAVA_HOME/bin/java</string>
    <string>-Xmx1g</string>
    <string>-Djava.awt.headless=true</string>
    <string>-Djenkins.install.runSetupWizard=false</string>
    <string>-jar</string><string>$WAR</string>
    <string>--httpPort=$JENKINS_PORT</string>
    <string>--httpListenAddress=127.0.0.1</string>
  </array>
  <key>EnvironmentVariables</key>
  <dict>
    <key>JENKINS_HOME</key><string>$JENKINS_HOME</string>
    <key>CASC_JENKINS_CONFIG</key><string>$JENKINS_HOME/casc/jenkins.yaml</string>
    <key>SECRETS</key><string>$JENKINS_HOME/casc/secrets</string>
    <key>PATH</key><string>/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin</string>
  </dict>
  <key>RunAtLoad</key><true/>
  <key>KeepAlive</key><true/>
  <key>StandardOutPath</key><string>$JENKINS_HOME/jenkins.log</string>
  <key>StandardErrorPath</key><string>$JENKINS_HOME/jenkins.log</string>
</dict>
</plist>
PL

launchctl bootout "gui/$(id -u)/$LABEL" 2>/dev/null || true
sleep 2
launchctl bootstrap "gui/$(id -u)" "$PLIST"

code=""
for _ in $(seq 1 90); do
  code=$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:$JENKINS_PORT/login" || true)
  [[ $code == 200 ]] && break
  sleep 2
done
[[ $code == 200 ]] || { echo "Jenkins chua len, xem $JENKINS_HOME/jenkins.log" >&2; exit 1; }

echo ">> Jenkins: http://localhost:$JENKINS_PORT  user admin"
echo ">> Mat khau: cat $JENKINS_HOME/casc/secrets/admin_password"
