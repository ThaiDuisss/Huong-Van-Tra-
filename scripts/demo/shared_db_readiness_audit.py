"""Explicitly read-only shared audit. No application, migrations or Kafka startup."""
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import sys
import time

ROOT = Path(__file__).resolve().parents[2]
EXTERNAL_V1 = Path(r"E:/Huong-Van-Tra-Backup/Recommendation-Service-Cleanup/20261214-224600/services/Recommendation-Service/demo_readiness_v1")
V1 = EXTERNAL_V1 if EXTERNAL_V1.is_dir() else (ROOT / "services/Recommendation-Service/demo_readiness_v1")
sys.path.insert(0, str(V1))
import audit_databases as old
import collect_inputs as inputs

OUTPUT = Path("E:/HVTRA-Documentation/Shared-Database-Demo-V1/evidence")
EXPECTED = {"Catalog": "catalog_db", "Customer": "customer_db", "Order": "order_db",
            "Inventory": "inventory_db", "Payment": "payment_db", "Recommendation": "recommend_app"}


def normalized(value):
    return json.loads(json.dumps(value, default=inputs.encode))


def fingerprint(value):
    return hashlib.sha256(json.dumps(value, ensure_ascii=False, sort_keys=True,
                                     separators=(",", ":"), default=inputs.encode).encode()).hexdigest()


def write(name, value):
    (OUTPUT / name).write_text(json.dumps(value, ensure_ascii=False, indent=2, default=inputs.encode) + "\n", encoding="utf-8")


def collect_one(service):
    meta = old.audit(service)
    if meta["status"] != "VERIFIED_READ_ONLY":
        return meta, {"status": "UNAVAILABLE"}
    result = {"status": "VERIFIED_READ_ONLY", "tables": {}, "histories": {}, "unavailable_fields": {}}
    with old.connect(service) as db, db.cursor() as cursor:
        cursor.execute("SELECT @@server_uuid server_uuid,@@session.transaction_read_only read_only")
        identity = cursor.fetchone()
        if identity["server_uuid"] != meta["identity"]["server_uuid"] or identity["read_only"] != 1:
            raise ValueError("Shared identity/read-only state changed")
        for table, fields in inputs.FIELDS[service].items():
            actual = {c["COLUMN_NAME"] for c in meta["columns"] if c["TABLE_NAME"] == table}
            columns = fields.split()
            if not set(columns).issubset(actual):
                result["unavailable_fields"][table] = sorted(set(columns) - actual)
                continue
            cursor.execute("SELECT " + ",".join("`" + c + "`" for c in columns) + " FROM `" + table + "`")
            rows = cursor.fetchall()
            json_fields = {c["COLUMN_NAME"] for c in meta["columns"]
                           if c["TABLE_NAME"] == table and c["COLUMN_TYPE"] == "json"}
            for row in rows:
                for key in json_fields.intersection(row):
                    if isinstance(row[key], str):
                        row[key] = json.loads(row[key])
            result["tables"][table] = normalized(rows)
        if "flyway_schema_history" in {r["TABLE_NAME"] for r in meta["tables"]}:
            cursor.execute("SELECT * FROM flyway_schema_history ORDER BY installed_rank")
            history = cursor.fetchall()
            for row in history:
                if "installed_on" in row:
                    row["installed_on_str"] = str(row.pop("installed_on"))
            result["histories"] = normalized(history)
            result["history_fingerprint"] = fingerprint(result["histories"])
        db.rollback()
    result["table_fingerprints"] = {table: fingerprint(sorted(rows, key=fingerprint)) for table, rows in result["tables"].items()}
    return meta, result


def catalog_maintenance():
    snapshots = []
    with old.connect("Catalog") as db, db.cursor() as cursor:
        for index in range(2):
            if index:
                time.sleep(3)
            cursor.execute("SHOW FULL PROCESSLIST")
            # Never export other sessions' SQL texts or parameter values.
            snapshots.append({"captured_at_utc": datetime.now(timezone.utc).isoformat(),
                              "visible_sessions": [{k: v for k, v in row.items() if k != "Info"} for row in cursor.fetchall()]})
        permissions = {}
        for key, query in [("transactions", "SELECT COUNT(*) n FROM information_schema.INNODB_TRX"),
                           ("metadata_locks", "SELECT COUNT(*) n FROM performance_schema.metadata_locks")]:
            try:
                cursor.execute(query)
                permissions[key] = cursor.fetchone()
            except Exception as exc:
                permissions[key] = {"status": "UNAVAILABLE", "error_code": exc.args[0] if exc.args and isinstance(exc.args[0], int) else None}
        db.rollback()
    return {"processlist_samples": snapshots, "visibility": "CURRENT_ACCOUNT_ONLY_UNLESS_PROCESS_GRANTED",
            "permissions": permissions, "maintenance_authorization": False,
            "deployed_artifact_identity": "UNVERIFIED_NO_REMOTE_ACCESS_PERFORMED"}


def main():
    OUTPUT.mkdir(parents=True, exist_ok=True)
    for service, database in EXPECTED.items():
        config = old.connection_config(service)
        if config["host"] != "100.99.2.30" or config["port"] != 3306 or config["database"] != database:
            raise ValueError("Connection target drift; refuse automatic audit target change")
    with ThreadPoolExecutor(max_workers=6) as pool:
        pairs = list(pool.map(collect_one, old.SERVICES))
    schemas = [pair[0] for pair in pairs]
    snapshots = {service: pair[1] for service, pair in zip(old.SERVICES, pairs)}
    write("database_audit.json", schemas)
    write("live_inputs.local.json", snapshots)
    write("catalog_maintenance.json", catalog_maintenance())
    previous = json.loads((V1 / "evidence/live_inputs.local.json").read_text(encoding="utf-8"))
    comparison = {}
    for service, data in snapshots.items():
        previous_tables = previous.get(service, {}).get("tables", {})
        comparison[service] = {table: {"current_sha256": digest,
                              "same_as_v1": digest == fingerprint(sorted(previous_tables.get(table, []), key=fingerprint))}
                               for table, digest in data.get("table_fingerprints", {}).items()}
    write("v1_input_comparison.json", comparison)
    write("audit_execution.json", {"captured_at_utc": datetime.now(timezone.utc).isoformat(),
         "mode": "READ_ONLY", "shared_writes": 0, "application_started": False,
         "flyway_enabled": False, "sql_initialization_enabled": False,
         "storage_initialization_enabled": False, "cross_service_atomic_snapshot": False})
    print(json.dumps({r["service"]: {"status": r["status"], "tables": len(r.get("tables", []))} for r in schemas}))


def supplements():
    schemas = {r["service"]: r for r in json.loads((OUTPUT / "database_audit.json").read_text(encoding="utf-8"))}
    fields = {
        "Catalog": {"customer_bundle_links": "id order_id order_item_id customer_id recipe_sha256 product_id product_variant_id is_deleted",
                    "product_variants": "id recipe_sha256 pack_quantity sellable_quantity"},
        "Recommendation": {"order_return_lines": "return_item_id event_id"},
        "Order": {"outbox_events": "id event_id event_type aggregate_id topic source_service occurred_at created_at",
                  "order_outbox_publication": "outbox_id state attempts sent_at"},
        "Inventory": {"inventory_reservations": "id order_id order_item_id ingredient_id inventory_item_ingredient_id inventory_item_product_id reservation_type status quantity is_deleted",
                      "inventory_outbox_publication": "outbox_id state attempts sent_at",
                      "custom_bundle_packings": "id order_id order_item_id status created_at is_deleted"},
        "Payment": {"outbox_events": "id event_id event_type aggregate_id topic created_at",
                    "payment_transactions": "id payment_id type status amount created_at"},
    }
    result = {}
    for service, tables in fields.items():
        with old.connect(service) as db, db.cursor() as cursor:
            cursor.execute("SELECT @@server_uuid uuid,@@session.transaction_read_only ro,DATABASE() db")
            identity = cursor.fetchone()
            if identity != {"uuid": schemas[service]["identity"]["server_uuid"], "ro": 1, "db": EXPECTED[service]}:
                raise ValueError("Supplement identity/read-only mismatch")
            own = {}
            for table, requested in tables.items():
                actual = {c["COLUMN_NAME"] for c in schemas[service]["columns"] if c["TABLE_NAME"] == table}
                selected = [key for key in requested.split() if key in actual]
                if not selected:
                    own[table] = {"status": "NO_VERIFIED_COLUMNS"}
                    continue
                cursor.execute("SELECT " + ",".join("`" + key + "`" for key in selected) + " FROM `" + table + "`")
                own[table] = {"selected_columns": selected, "omitted_columns": sorted(set(requested.split()) - actual),
                              "rows": normalized(cursor.fetchall())}
            db.rollback()
            result[service] = own
    write("supplemental_inputs.local.json", result)
    print("Supplemental source-verified columns captured READ ONLY; no payload signatures exported")


if __name__ == "__main__":
    if "--extras-only" in sys.argv:
        supplements()
    else:
        main()
