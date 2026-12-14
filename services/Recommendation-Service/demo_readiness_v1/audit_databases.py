"""Read-only schema/count audit. Never imports application startup or logs credentials."""
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
from urllib.parse import urlsplit

import pymysql

ROOT = Path(__file__).resolve().parents[3]
OUT = Path(__file__).resolve().parent / "evidence"
SERVICES = ("Catalog", "Customer", "Order", "Inventory", "Payment", "Recommendation")


def env_file(path):
    values = {}
    for line in path.read_text(encoding="utf-8-sig").splitlines():
        line = line.strip()
        if line and not line.startswith("#") and "=" in line:
            key, value = line.split("=", 1)
            values[key.strip()] = value.strip().strip("\"'")
    return values


def connection_config(service):
    folder = ROOT / "services" / (service + "-Service")
    file = folder / ("recommend.env" if service == "Recommendation" else service.lower() + ".env")
    values = env_file(file)
    if service == "Recommendation":
        return dict(host=values["MYSQL_HOST"], port=int(values.get("MYSQL_PORT", "3306")),
                    database=values["MYSQL_DATABASE"], user=values["MYSQL_USER"],
                    password=values["MYSQL_PASSWORD"])
    url = urlsplit(values["SPRING_DATASOURCE_URL"].removeprefix("jdbc:"))
    return dict(host=url.hostname, port=url.port or 3306, database=url.path.lstrip("/"),
                user=values["SPRING_DATASOURCE_USERNAME"], password=values["SPRING_DATASOURCE_PASSWORD"])


def connect(service):
    db = pymysql.connect(**connection_config(service), charset="utf8mb4", autocommit=False,
                         connect_timeout=6, read_timeout=25, write_timeout=6,
                         cursorclass=pymysql.cursors.DictCursor)
    with db.cursor() as c:
        c.execute("SET SESSION TRANSACTION READ ONLY")
        c.execute("SET SESSION MAX_EXECUTION_TIME=15000")
        c.execute("START TRANSACTION WITH CONSISTENT SNAPSHOT, READ ONLY")
    return db


def audit(service):
    result = {"service": service, "started_at_utc": datetime.now(timezone.utc).isoformat(),
              "mode": "READ_ONLY", "application_started": False,
              "flyway_enabled": False, "sql_initialization_enabled": False,
              "storage_initialization_enabled": False}
    try:
        with connect(service) as db, db.cursor() as c:
            c.execute("SELECT DATABASE() db, @@hostname hostname, @@server_uuid server_uuid, "
                      "@@version version, @@session.transaction_read_only read_only, "
                      "@@session.transaction_isolation isolation_level")
            result["identity"] = c.fetchone()
            c.execute("SELECT TABLE_NAME, TABLE_TYPE FROM information_schema.TABLES "
                      "WHERE TABLE_SCHEMA=DATABASE() ORDER BY TABLE_NAME")
            result["tables"] = c.fetchall()
            c.execute("SELECT TABLE_NAME, COLUMN_NAME, ORDINAL_POSITION, COLUMN_TYPE, IS_NULLABLE, COLUMN_KEY "
                      "FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() "
                      "ORDER BY TABLE_NAME, ORDINAL_POSITION")
            result["columns"] = c.fetchall()
            c.execute("SELECT TABLE_NAME, COLUMN_NAME, CONSTRAINT_NAME, REFERENCED_TABLE_SCHEMA, "
                      "REFERENCED_TABLE_NAME, REFERENCED_COLUMN_NAME "
                      "FROM information_schema.KEY_COLUMN_USAGE "
                      "WHERE TABLE_SCHEMA=DATABASE() AND REFERENCED_TABLE_NAME IS NOT NULL "
                      "ORDER BY TABLE_NAME, CONSTRAINT_NAME, ORDINAL_POSITION")
            result["foreign_keys"] = c.fetchall()
            result["counts"] = {}
            for table in result["tables"]:
                name = table["TABLE_NAME"]
                try:
                    c.execute("SELECT COUNT(*) n FROM `" + name.replace("`", "``") + "`")
                    result["counts"][name] = c.fetchone()["n"]
                except pymysql.MySQLError as exc:
                    result["counts"][name] = {"status": "UNAVAILABLE", "error_code": exc.args[0]}
            db.rollback()
            result["status"] = "VERIFIED_READ_ONLY"
    except (pymysql.MySQLError, OSError, KeyError, ValueError) as exc:
        result["status"] = "UNAVAILABLE"
        result["error_type"] = type(exc).__name__
        # Error messages can contain connection details; retain only numeric error codes.
        result["error_code"] = exc.args[0] if exc.args and isinstance(exc.args[0], int) else None
    result["finished_at_utc"] = datetime.now(timezone.utc).isoformat()
    return result


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    with ThreadPoolExecutor(max_workers=6) as pool:
        results = list(pool.map(audit, SERVICES))
    raw = json.dumps(results, indent=2, ensure_ascii=False, default=str) + "\n"
    (OUT / "database_audit.json").write_bytes(raw.encode("utf-8"))
    print("database_audit.json sha256=" + hashlib.sha256(raw.encode()).hexdigest())
    for result in results:
        print(json.dumps({k: result[k] for k in ("service", "status", "counts", "error_code") if k in result}))


if __name__ == "__main__":
    main()
