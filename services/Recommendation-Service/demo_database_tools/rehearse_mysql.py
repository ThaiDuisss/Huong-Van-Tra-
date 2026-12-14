"""Rehearse existing staging tooling on a pinned private MySQL, never owner data."""
import argparse
from hashlib import sha256
import json
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

import pymysql
import mysql_demo as demo


def rehearse(credentials_path, identity_path, report_path):
    secret = json.loads(Path(credentials_path).read_text(encoding="utf-8"))
    identity = json.loads(Path(identity_path).read_text(encoding="utf-8"))
    shared_audit = demo.SERVICE / "demo_readiness_v1/evidence/database_audit.json"
    shared = {r["identity"]["server_uuid"] for r in json.loads(shared_audit.read_text())}
    demo.check_target("127.0.0.1", demo.DATABASE, identity["server_uuid"], identity["server_uuid"], shared, identity["version"])
    args = SimpleNamespace(v2=Path("E:/HVTRA-Documentation/Recommendation-Demo-V2"),
                           shared_audit=shared_audit, host="127.0.0.1", port=identity["port"],
                           database=demo.DATABASE, user="hvtra_demo_only",
                           expected_server_uuid=identity["server_uuid"], action="seed")
    features, expected, expected_links = demo.load_dataset(args.v2)
    steps = []

    def connection():
        db = pymysql.connect(host=args.host, port=args.port, user=args.user,
                             password=secret["demo_password"], database=args.database,
                             charset="utf8mb4", autocommit=False)
        with db.cursor() as cursor:
            cursor.execute("SELECT @@server_uuid,VERSION(),DATABASE(),@@datadir")
            server, version, database, datadir = cursor.fetchone()
            demo.check_target(args.host, database, server, args.expected_server_uuid, shared, version)
            if Path(datadir).resolve() != Path(identity["datadir"]).resolve():
                db.close()
                raise ValueError("Dedicated datadir mismatch")
        return db

    def digest():
        with connection() as db, db.cursor() as cursor:
            cursor.execute("SELECT service,entity_type,entity_id,body FROM demo_entities WHERE dataset_id=%s ORDER BY service,entity_type,entity_id", (features["dataset_id"],))
            entities = [[s, t, i, json.loads(body)] for s, t, i, body in cursor.fetchall()]
            cursor.execute("SELECT from_service,from_type,from_id,relation,to_service,to_type,to_id FROM demo_links WHERE dataset_id=%s ORDER BY from_service,from_type,from_id,relation,to_service,to_type,to_id", (features["dataset_id"],))
            links = list(cursor.fetchall())
            return {"entities": len(entities), "links": len(links),
                    "content_sha256": sha256(demo.canonical([entities, links]).encode()).hexdigest()}

    with connection() as db, db.cursor() as cursor:
        cursor.execute("SELECT TABLE_NAME FROM information_schema.tables WHERE table_schema=DATABASE()")
        if cursor.fetchall():
            raise ValueError("First rehearsal requires empty staging schema; no destructive reset")
        for sql in demo.DDL:
            cursor.execute(sql)
        cursor.execute("SELECT TABLE_NAME,ENGINE FROM information_schema.tables WHERE table_schema=DATABASE() ORDER BY TABLE_NAME")
        tables = cursor.fetchall()
        if len(tables) != 3 or any(engine != "InnoDB" for _, engine in tables):
            raise ValueError("MySQL InnoDB staging DDL did not match")
        cursor.execute("SELECT COUNT(*) FROM information_schema.referential_constraints WHERE constraint_schema=DATABASE()")
        if cursor.fetchone()[0] != 3:
            raise ValueError("Expected three actual foreign keys")
        # Independent dataset proves rollback ownership; never add fake owner evidence.
        cursor.execute("INSERT INTO demo_runs VALUES (%s,%s,%s)", ("UNRELATED_SENTINEL", "0" * 64, "SIMULATED_DEMO"))
        cursor.execute("INSERT INTO demo_entities VALUES (%s,%s,%s,%s,%s)",
                       ("UNRELATED_SENTINEL", "catalog_db", "sentinel", "00000000-0000-0000-0000-000000000001", '{"unrelated":true}'))
        db.commit()
    steps.append({"step": "validate_mysql_schema", "status": "PASS", "tables": 3, "foreign_keys": 3})

    with patch("getpass.getpass", return_value=secret["demo_password"]):
        for action in ["seed", "validate", "seed", "validate"]:
            args.action = action
            steps.append({"step": action if len(steps) < 3 else "re" + action, **demo.run(args)})
            if len(steps) == 2:
                first = digest()
        repeated = digest()
        if repeated != first:
            raise ValueError("Reseed changed content/counts")
        args.action = "rollback"
        steps.append({"step": "rollback", **demo.run(args)})
        with connection() as db, db.cursor() as cursor:
            cursor.execute("SELECT COUNT(*) FROM demo_entities WHERE dataset_id=%s", (features["dataset_id"],))
            assert cursor.fetchone()[0] == 0
            cursor.execute("SELECT body FROM demo_entities WHERE dataset_id='UNRELATED_SENTINEL'")
            assert json.loads(cursor.fetchone()[0]) == {"unrelated": True}
            for table in ["demo_links", "demo_runs"]:
                cursor.execute("SELECT COUNT(*) FROM " + table + " WHERE dataset_id=%s", (features["dataset_id"],))
                assert cursor.fetchone()[0] == 0
        for action in ["seed", "validate"]:
            args.action = action
            steps.append({"step": "after_rollback_" + action, **demo.run(args)})
    final = digest()
    if first != final or final["entities"] != len(expected) or final["links"] != len(expected_links):
        raise ValueError("Post-rollback reseed differs from frozen data")
    report = {"status": "MYSQL_8_0_45_STAGING_REHEARSAL_PASS", "server_uuid": identity["server_uuid"],
              "version": identity["version"], "port": identity["port"], "steps": steps,
              "initial": first, "reseed": repeated, "final": final,
              "unrelated_sentinel_preserved": True, "operational_seeded": False,
              "signed_receipts_created": 0, "future_labels_used": False,
              "shared_database_writes": 0}
    Path(report_path).write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--credentials", type=Path, required=True)
    parser.add_argument("--identity", type=Path, required=True)
    parser.add_argument("--report", type=Path, required=True)
    options = parser.parse_args()
    result = rehearse(options.credentials, options.identity, options.report)
    print(json.dumps({key: result[key] for key in ("status", "version", "initial", "final", "operational_seeded")}, indent=2))
