"""Export exact registered rows READ ONLY; never emits restore/delete SQL."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
from uuid import UUID

ROOT = Path(__file__).resolve().parents[2]
EXTERNAL_V1 = Path(r"E:/Huong-Van-Tra-Backup/Recommendation-Service-Cleanup/20261214-224600/services/Recommendation-Service/demo_readiness_v1")
V1_DIR = EXTERNAL_V1 if EXTERNAL_V1.is_dir() else (ROOT / "services/Recommendation-Service/demo_readiness_v1")
sys.path.insert(0, str(V1_DIR))
from audit_databases import connect, connection_config
from collect_inputs import encode

DATABASES = {"catalog_db": "Catalog", "customer_db": "Customer", "order_db": "Order",
             "inventory_db": "Inventory", "payment_db": "Payment", "recommend_app": "Recommendation"}
UUID_PIN = "a5116344-6161-11f1-b832-aac623966e32"


def export(scope_path, output):
    scope = json.loads(Path(scope_path).read_text(encoding="utf-8"))
    if scope.get("namespace") != "HVTRA-DEMO-SHARED-20261209":
        raise ValueError("Unexpected scope namespace")
    entries = scope.get("registered_rows", [])
    if not entries:
        raise ValueError("No owner IDs registered; audit snapshots are not a scoped before-image backup")
    schema = json.loads(Path("E:/HVTRA-Documentation/Shared-Database-Demo-V1/evidence/database_audit.json").read_text(encoding="utf-8"))
    actual = {r["identity"]["db"]: r for r in schema}
    result = {"namespace": scope["namespace"], "captured_at_utc": datetime.now(timezone.utc).isoformat(),
              "mode": "READ_ONLY_OWNER_ID_ROW_BACKUP", "global_restore_permitted": False, "tables": []}
    for entry in entries:
        database, table, key = entry["database"], entry["table"], entry["key_column"]
        if database not in DATABASES or any(not re.fullmatch("[a-z_]+", text) for text in (table, key)):
            raise ValueError("Invalid schema/table/key")
        columns = [r for r in actual[database]["columns"] if r["TABLE_NAME"] == table and r["COLUMN_KEY"] == "PRI"]
        if len(columns) != 1 or columns[0]["COLUMN_NAME"] != key:
            raise ValueError("Only verified primary-key row scopes are supported")
        ids = entry["ids"]
        if not ids or len(ids) > 250 or len(ids) != len(set(ids)):
            raise ValueError("Explicit bounded unique owner IDs required")
        values = [UUID(value).bytes for value in ids] if columns[0]["COLUMN_TYPE"] == "binary(16)" else ids
        service = DATABASES[database]
        cfg = connection_config(service)
        if cfg["host"] != "100.99.2.30" or cfg["port"] != 3306 or cfg["database"] != database:
            raise ValueError("Target changed")
        with connect(service) as db, db.cursor() as cursor:
            cursor.execute("SELECT @@server_uuid uuid,@@session.transaction_read_only ro")
            identity = cursor.fetchone()
            if identity != {"uuid": UUID_PIN, "ro": 1}:
                raise ValueError("Identity/read-only mismatch")
            cursor.execute("SELECT * FROM `" + table + "` WHERE `" + key + "` IN (" + ",".join(["%s"] * len(values)) + ")", values)
            rows = cursor.fetchall()
            db.rollback()
        result["tables"].append({"database": database, "table": table, "key_column": key,
                                 "requested_ids": ids, "rows": rows,
                                 "expected_rows": entry["expected_rows"], "actual_rows": len(rows)})
        if len(rows) != entry["expected_rows"]:
            raise ValueError("Scoped row count drift; stop before mutations")
    target = Path(output).resolve()
    private = Path("E:/HVTRA-Documentation/Shared-Database-Demo-V1/private-backups").resolve()
    if not target.is_relative_to(private):
        raise ValueError("Restricted private-backups output required")
    target.parent.mkdir(parents=True, exist_ok=True)
    account = subprocess.check_output(["whoami"], text=True).strip()
    subprocess.run(["icacls", str(private), "/inheritance:r", "/grant:r", account + ":(OI)(CI)F"],
                   capture_output=True, check=True)
    payload = (json.dumps(result, default=encode, indent=2) + "\n").encode("utf-8")
    with target.open("xb") as file:
        file.write(payload)
    print(json.dumps({"rows": sum(t["actual_rows"] for t in result["tables"]), "sha256": hashlib.sha256(payload).hexdigest(),
                      "shared_writes": 0, "restore_sql_generated": False}))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--scope", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    export(args.scope, args.output)
