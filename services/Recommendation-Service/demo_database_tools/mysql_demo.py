"""Prepare/rehearse V2 logical records on a dedicated MySQL 8 server.

This is an isolated staging schema, NOT the six operational schemas. No owner
receipts, signed messages or approved profiles are fabricated. Operational
ingestion must use real owning-service workflows after Catalog recovery.
"""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import sys

SERVICE = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SERVICE / "demo_readiness_v2"))
from db_staging import materialize

DATABASE = "hvtra_unified_demo_v1"
DOMAINS = {"catalog_db", "customer_db", "order_db", "inventory_db", "payment_db", "recommend_app"}
TABLES = {"demo_runs", "demo_entities", "demo_links"}
DDL = [
    """CREATE TABLE IF NOT EXISTS demo_runs (
      dataset_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
      manifest_sha256 CHAR(64) CHARACTER SET ascii NOT NULL,
      source_kind VARCHAR(32) NOT NULL CHECK (source_kind='SIMULATED_DEMO')) ENGINE=InnoDB""",
    """CREATE TABLE IF NOT EXISTS demo_entities (
      dataset_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
      service VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
      entity_type VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
      entity_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
      body JSON NOT NULL,
      PRIMARY KEY(dataset_id,service,entity_type,entity_id),
      FOREIGN KEY(dataset_id) REFERENCES demo_runs(dataset_id)) ENGINE=InnoDB""",
    """CREATE TABLE IF NOT EXISTS demo_links (
      dataset_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
      from_service VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
      from_type VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
      from_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
      relation VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
      to_service VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
      to_type VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
      to_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
      PRIMARY KEY(dataset_id,from_service,from_type,from_id,relation,to_service,to_type,to_id),
      FOREIGN KEY(dataset_id,from_service,from_type,from_id)
        REFERENCES demo_entities(dataset_id,service,entity_type,entity_id),
      FOREIGN KEY(dataset_id,to_service,to_type,to_id)
        REFERENCES demo_entities(dataset_id,service,entity_type,entity_id)) ENGINE=InnoDB""",
]


def sha(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def canonical(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":"), allow_nan=False)


def load_dataset(v2):
    v2 = Path(v2)
    # Validate the frozen source evidence before consuming only prefix features.
    manifest = json.loads((v2 / "ARTIFACT_MANIFEST.json").read_text(encoding="utf-8"))
    expected = manifest["artifacts"]["dataset/features.json"]
    if sha(v2 / "dataset/features.json") != expected:
        raise ValueError("Frozen feature hash mismatch")
    for relative in ("demo_readiness_v2/db_staging.py", "demo_readiness_v2/common.py"):
        if sha(SERVICE / relative) != manifest["repository_source_files"][relative]:
            raise ValueError("Frozen materializer source hash mismatch")
    features = json.loads((v2 / "dataset/features.json").read_text(encoding="utf-8"))
    entities, links = materialize(features)
    if {key[0] for key in entities} != DOMAINS:
        raise ValueError("Unexpected owner domain")
    return features, entities, links


def prepare(v2, output):
    features, entities, links = load_dataset(v2)
    output = Path(output)
    # Never write into either frozen benchmark directory.
    protected = [Path(v2).resolve(), (SERVICE / "demo_readiness_v1").resolve(),
                 (SERVICE / "demo_readiness_v2").resolve()]
    if any(output.resolve() == path or path in output.resolve().parents for path in protected):
        raise ValueError("Frozen benchmark directory is immutable")
    output.mkdir(parents=True, exist_ok=True)
    mapping = [{"domain": s, "logical_type": t, "demo_id": i,
                "staging_id": i, "owner_runtime_id": None,
                "owner_runtime_status": "NOT_CREATED"} for s, t, i in sorted(entities)]
    summary = {"source_kind": "SIMULATED_DEMO", "dataset_id": features["dataset_id"],
               "features_sha256": sha(Path(v2) / "dataset/features.json"),
               "frozen_manifest_sha256": sha(Path(v2) / "DEMO_DATASET_MANIFEST.json"),
               "entities": len(entities), "references": len(links),
               "counts_by_domain_and_logical_type": dict(sorted(Counter(s + "." + t for s, t, _ in entities).items())),
               "mysql_database": DATABASE, "format": "MYSQL8_LOGICAL_STAGING_NOT_OPERATIONAL_SEED",
               "future_labels_used": False, "signed_receipts_created": 0,
               "owner_runtime_ingestion_status": "BLOCKED_ISOLATED_SERVICES_REQUIRED"}
    for name, value in [("ID_MAPPING.json", mapping), ("DATASET_MANIFEST.json", summary)]:
        (output / name).write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    (output / "schema.mysql.sql").write_text("-- Dedicated MySQL staging ONLY. Use mysql_demo.py guarded runner.\n" + ";\n\n".join(DDL) + ";\n", encoding="utf-8")
    # Values stay parameterized; a compact JSON payload is not an executable SQL dump.
    payload = {"dataset_id": features["dataset_id"], "entities": [[*k, v] for k, v in sorted(entities.items())], "links": links}
    (output / "seed_payload.json").write_text(canonical(payload) + "\n", encoding="utf-8")
    return summary


def check_target(host, database, actual_uuid, expected_uuid, shared_uuids, version):
    if host not in {"127.0.0.1", "::1", "localhost"} or database != DATABASE:
        raise ValueError("Only loopback dedicated staging schema is permitted")
    if not shared_uuids or not expected_uuid or actual_uuid != expected_uuid or actual_uuid in shared_uuids:
        raise ValueError("Dedicated server identity required; shared servers rejected")
    if not str(version).startswith("8."):
        raise ValueError("MySQL 8 required; SQLite/MariaDB are not runtime evidence")


def verify_rows(cursor, dataset_id, entities, links):
    cursor.execute("SELECT service,entity_type,entity_id,body FROM demo_entities WHERE dataset_id=%s", (dataset_id,))
    actual = {(s, t, i): json.loads(body) if isinstance(body, str) else body for s, t, i, body in cursor.fetchall()}
    cursor.execute("SELECT from_service,from_type,from_id,relation,to_service,to_type,to_id FROM demo_links WHERE dataset_id=%s", (dataset_id,))
    actual_links = [tuple(row) for row in cursor.fetchall()]
    if actual != entities or sorted(actual_links) != sorted(map(tuple, links)):
        raise ValueError("Staging content differs from frozen prefix manifest")


def run(args):
    features, entities, links = load_dataset(args.v2)
    manifest_hash = sha(args.v2 / "DEMO_DATASET_MANIFEST.json")
    audit = json.loads(args.shared_audit.read_text(encoding="utf-8"))
    shared = {r["identity"]["server_uuid"] for r in audit if "identity" in r}
    # Check static target parameters BEFORE even opening a socket.
    check_target(args.host, args.database, args.expected_server_uuid, args.expected_server_uuid, shared, "8.")
    import getpass
    import pymysql
    password = getpass.getpass("Dedicated isolated MySQL password (not logged): ")
    with pymysql.connect(host=args.host, port=args.port, user=args.user, password=password,
                         database=args.database, charset="utf8mb4", autocommit=False,
                         connect_timeout=5, read_timeout=30, write_timeout=30) as db:
        with db.cursor() as cursor:
            cursor.execute("SELECT @@server_uuid,VERSION(),DATABASE()")
            actual_uuid, version, database = cursor.fetchone()
            check_target(args.host, database, actual_uuid, args.expected_server_uuid, shared, version)
            cursor.execute("SELECT TABLE_NAME FROM information_schema.tables WHERE TABLE_SCHEMA=DATABASE()")
            present = {row[0] for row in cursor.fetchall()}
            if present - TABLES:
                raise ValueError("Non-staging tables present; refuse this database")
            # Serialize seed/validation/rollback. DDL has implicit commits in MySQL.
            cursor.execute("SELECT GET_LOCK('hvtra_unified_demo_v1',5)")
            if cursor.fetchone()[0] != 1:
                raise ValueError("Staging operation is already running")
            try:
                if args.action == "seed":
                    for statement in DDL:
                        cursor.execute(statement)
                cursor.execute("SELECT manifest_sha256 FROM demo_runs WHERE dataset_id=%s FOR UPDATE", (features["dataset_id"],))
                marker = cursor.fetchone()
                if marker and marker[0] != manifest_hash:
                    raise ValueError("Manifest changed; refusing overwrite/rollback")
                if args.action == "seed" and not marker:
                    cursor.execute("INSERT INTO demo_runs VALUES (%s,%s,%s)", (features["dataset_id"], manifest_hash, "SIMULATED_DEMO"))
                    cursor.executemany("INSERT INTO demo_entities VALUES (%s,%s,%s,%s,%s)",
                                       [(features["dataset_id"], *k, canonical(v)) for k, v in sorted(entities.items())])
                    cursor.executemany("INSERT INTO demo_links VALUES (%s,%s,%s,%s,%s,%s,%s,%s)",
                                       [(features["dataset_id"], *row) for row in links])
                elif not marker:
                    raise ValueError("Dataset marker is missing")
                verify_rows(cursor, features["dataset_id"], entities, links)
                if args.action == "rollback":
                    cursor.execute("SELECT COUNT(*) FROM demo_entities WHERE dataset_id<>%s", (features["dataset_id"],))
                    unrelated = cursor.fetchone()[0]
                    for table in ["demo_links", "demo_entities", "demo_runs"]:
                        cursor.execute("DELETE FROM " + table + " WHERE dataset_id=%s", (features["dataset_id"],))
                    cursor.execute("SELECT COUNT(*) FROM demo_entities WHERE dataset_id<>%s", (features["dataset_id"],))
                    if cursor.fetchone()[0] != unrelated:
                        raise ValueError("Unrelated records changed")
                db.commit()
            except Exception:
                db.rollback()
                raise
            finally:
                cursor.execute("SELECT RELEASE_LOCK('hvtra_unified_demo_v1')")
    return {"status": "MYSQL_STAGING_" + args.action.upper() + "_PASS", "server_uuid": actual_uuid,
            "entities": len(entities), "links": len(links), "operational_seeded": False, "signed_receipts_created": 0}


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("action", choices=["prepare", "seed", "validate", "rollback"])
    p.add_argument("--v2", type=Path, default=Path("E:/HVTRA-Documentation/Recommendation-Demo-V2"))
    p.add_argument("--output", type=Path, default=Path("E:/HVTRA-Documentation/Unified-Ingredient-Demo-V1/mysql"))
    p.add_argument("--host", default="127.0.0.1")
    p.add_argument("--port", type=int, default=13317)
    p.add_argument("--database", default=DATABASE)
    p.add_argument("--user", default="hvtra_demo_only")
    p.add_argument("--expected-server-uuid", default="")
    p.add_argument("--shared-audit", type=Path, default=SERVICE / "demo_readiness_v1/evidence/database_audit.json")
    args = p.parse_args()
    print(json.dumps(prepare(args.v2, args.output) if args.action == "prepare" else run(args), indent=2))
