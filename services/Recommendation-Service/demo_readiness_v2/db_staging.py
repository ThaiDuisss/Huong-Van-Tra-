"""Executable isolated SQLite staging, NEVER an operational microservice seed.

All six owning domains share explicit canonical demo IDs here. Operational
receipts/HMAC/outbox evidence must later come from actual owning-service flows.
No MySQL connector, HTTP client or Kafka producer is used by this module.
"""
from collections import Counter
from decimal import Decimal
import json
from pathlib import Path
import sqlite3
from uuid import NAMESPACE_URL, uuid5

from common import guard_v1, read, sha, utc_now, write


def uid(dataset_id, key):
    return str(uuid5(NAMESPACE_URL, dataset_id + ":staging:" + key))


def database_path(output):
    output = Path(output).resolve()
    target = (output / "staging/hvtra_demo_v2.sqlite3").resolve()
    if not target.is_relative_to(output) or target.suffix != ".sqlite3":
        raise ValueError("ISOLATED_STAGING_PATH_REQUIRED")
    return target


def connect(output, *, create=False):
    path = database_path(output)
    if create:
        path.parent.mkdir(parents=True, exist_ok=True)
    elif not path.is_file():
        raise ValueError("STAGING_DATABASE_MISSING")
    db = sqlite3.connect(path)
    db.execute("PRAGMA foreign_keys=ON")
    return db


def materialize(features):
    dataset_id = features["dataset_id"]
    entities, links = {}, []

    def put(service, kind, identity, body):
        key = service, kind, identity
        if key in entities:
            raise ValueError("Duplicate staging entity")
        entities[key] = body

    def link(source, relation, target):
        links.append((*source, relation, *target))

    unit = features["units"][0]
    put("catalog_db", "units", unit["id"], unit)
    ingredient_by_id = {r["id"]: r for r in features["ingredients"]}
    product_by_id = {r["id"]: r for r in features["products"]}
    for customer in features["customers"]:
        put("customer_db", "customers", customer["id"], customer)
    for survey in features["surveys"]:
        identity = uid(dataset_id, "survey:" + survey["customer_id"])
        put("customer_db", "customer_taste_surveys", identity, {**survey, "status": "DESIGN_NOT_SUBMITTED"})
        link(("customer_db", "customer_taste_surveys", identity), "customer_id", ("customer_db", "customers", survey["customer_id"]))
    for ingredient in features["ingredients"]:
        put("catalog_db", "ingredients", ingredient["id"], ingredient)
        put("recommend_app", "ingredients", ingredient["id"], ingredient)
        link(("recommend_app", "ingredients", ingredient["id"]), "source_id", ("catalog_db", "ingredients", ingredient["id"]))
        link(("catalog_db", "ingredients", ingredient["id"]), "unit_id", ("catalog_db", "units", ingredient["unit_id"]))
    for product in features["products"]:
        put("catalog_db", "products", product["id"], product)
        put("catalog_db", "product_variants", product["variant_id"], {"id": product["variant_id"], "product_id": product["id"],
              "sku": product["product_code"], "selling_price": product["price"], "status": "ACTIVE", "available_quantity": product["inventory_available"]})
        link(("catalog_db", "product_variants", product["variant_id"]), "product_id", ("catalog_db", "products", product["id"]))
        put("catalog_db", "variant_taste_profiles", product["variant_id"], {"variant_id": product["variant_id"],
              "values_json": product["sensory"], "status": "DRAFT", "source_method": "SIMULATED_DEMO",
              "requires_owner_validation_and_approval": True})
        link(("catalog_db", "variant_taste_profiles", product["variant_id"]), "variant_id", ("catalog_db", "product_variants", product["variant_id"]))
        put("recommend_app", "products", product["id"], product)
        link(("recommend_app", "products", product["id"]), "source_id", ("catalog_db", "products", product["id"]))
    packaging = uid(dataset_id, "packaging-product")
    put("catalog_db", "products", packaging, {"id": packaging, "product_code": "DEMO-V2-CUSTOM-BUNDLE", "category_code": "CUSTOMER-BUNDLE"})
    put("catalog_db", "product_variants", features["custom_bundle_variant_id"], {"id": features["custom_bundle_variant_id"], "product_id": packaging, "sku": "CUSTOM-BUNDLE"})
    link(("catalog_db", "product_variants", features["custom_bundle_variant_id"]), "product_id", ("catalog_db", "products", packaging))
    for recipe in features["boms"]:
        for ingredient_id, grams in recipe["grams"].items():
            identity = uid(dataset_id, "bom:" + recipe["variant_id"] + ":" + ingredient_id)
            put("catalog_db", "bom_items", identity, {"id": identity, "product_variant_id": recipe["variant_id"],
                 "ingredient_id": ingredient_id, "quantity": grams, "unit_id": unit["id"]})
            link(("catalog_db", "bom_items", identity), "variant_id", ("catalog_db", "product_variants", recipe["variant_id"]))
            link(("catalog_db", "bom_items", identity), "ingredient_id", ("catalog_db", "ingredients", ingredient_id))
    for stock in features["stock"]:
        iid = uid(dataset_id, "inventory-item:" + stock["ingredient_id"])
        bid = uid(dataset_id, "inventory-balance:" + stock["ingredient_id"])
        put("inventory_db", "inventory_items", iid, {"id": iid, "reference_id": stock["ingredient_id"], "item_type": "INGREDIENT", "unit_id": stock["unit_id"], "status": "ACTIVE"})
        put("inventory_db", "inventory_balances", bid, {"id": bid, "inventory_item_id": iid, **stock})
        link(("inventory_db", "inventory_items", iid), "reference_id", ("catalog_db", "ingredients", stock["ingredient_id"]))
        link(("inventory_db", "inventory_balances", bid), "inventory_item_id", ("inventory_db", "inventory_items", iid))
    returns_by_line = Counter()
    for r in features["returns"]:
        returns_by_line[r["order_item_id"]] += Decimal(r["quantity"])
    for order in features["orders"]:
        amount, refund = Decimal(0), Decimal(0)
        for line in order["lines"]:
            if line["purchase_type"] == "PRODUCT":
                price = Decimal(product_by_id[line["product_id"]]["price"])
            else:
                price = sum(Decimal(c["quantity"]) * (1000 if c["unit"] == "kg" else 1)
                            * Decimal(ingredient_by_id[c["ingredient_id"]]["retail_price_per_unit"]) for c in line["components"])
            qty = Decimal(line["quantity"])
            if returns_by_line[line["order_item_id"]] > qty:
                raise ValueError("Returned more than purchased")
            amount += price * qty
            refund += price * returns_by_line[line["order_item_id"]]
            put("order_db", "order_items", line["order_item_id"], {"id": line["order_item_id"], "order_id": order["id"],
                 "product_variant_id": line["product_variant_id"], "item_type": line["purchase_type"], "quantity": str(qty),
                 "actual_unit_price": str(price), "line_total": str(price * qty)})
            link(("order_db", "order_items", line["order_item_id"]), "order_id", ("order_db", "orders", order["id"]))
            link(("order_db", "order_items", line["order_item_id"]), "variant_id", ("catalog_db", "product_variants", line["product_variant_id"]))
            for c in line.get("components", []):
                identity = uid(dataset_id, "component:" + line["order_item_id"] + c["ingredient_id"])
                put("order_db", "order_item_components", identity, {"id": identity, "order_item_id": line["order_item_id"], **c})
                link(("order_db", "order_item_components", identity), "order_item_id", ("order_db", "order_items", line["order_item_id"]))
                link(("order_db", "order_item_components", identity), "ingredient_id", ("catalog_db", "ingredients", c["ingredient_id"]))
        payment_status = "REFUNDED" if refund == amount else "PARTIALLY_REFUNDED" if refund else "PAID"
        put("order_db", "orders", order["id"], {"id": order["id"], "customer_id": order["customer_id"],
             "status": "COMPLETED", "payment_status": payment_status, "final_amount": str(amount), "paid_amount": str(amount),
             "source_kind": "SIMULATED_DEMO", "occurred_at": order["occurred_at"]})
        link(("order_db", "orders", order["id"]), "customer_id", ("customer_db", "customers", order["customer_id"]))
        payment_id = uid(dataset_id, "payment:" + order["id"])
        put("payment_db", "payments", payment_id, {"id": payment_id, "order_id": order["id"], "customer_id": order["customer_id"],
             "status": payment_status, "amount_required": str(amount), "amount_paid": str(amount), "amount_refunded": str(refund)})
        link(("payment_db", "payments", payment_id), "order_id", ("order_db", "orders", order["id"]))
        # Expected source facts are deliberately not report_purchase_orders or signed inbox rows.
        put("recommend_app", "expected_completion_NOT_INGESTED", order["id"], {"order_id": order["id"],
             "lines": order["lines"], "signed_receipt_exists": False, "ingestion_status": "PENDING_ACTUAL_OWNER_FLOW"})
        link(("recommend_app", "expected_completion_NOT_INGESTED", order["id"]), "order_id", ("order_db", "orders", order["id"]))
    for r in features["returns"]:
        put("order_db", "order_return_items", r["return_item_id"], r)
        link(("order_db", "order_return_items", r["return_item_id"]), "order_item_id", ("order_db", "order_items", r["order_item_id"]))
    if any(tuple(link[:3]) not in entities or tuple(link[4:]) not in entities for link in links):
        raise ValueError("Logical owner reference missing")
    return entities, links


DDL = """
CREATE TABLE IF NOT EXISTS dataset_runs (
 dataset_id TEXT PRIMARY KEY, manifest_sha256 TEXT NOT NULL, source_kind TEXT NOT NULL CHECK(source_kind='SIMULATED_DEMO'), created_at TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS entities (
 dataset_id TEXT NOT NULL, service TEXT NOT NULL, entity_type TEXT NOT NULL, entity_id TEXT NOT NULL, body TEXT NOT NULL CHECK(json_valid(body)),
 PRIMARY KEY(dataset_id,service,entity_type,entity_id), FOREIGN KEY(dataset_id) REFERENCES dataset_runs(dataset_id));
CREATE TABLE IF NOT EXISTS entity_links (
 dataset_id TEXT NOT NULL, from_service TEXT NOT NULL, from_type TEXT NOT NULL, from_id TEXT NOT NULL, relation TEXT NOT NULL,
 to_service TEXT NOT NULL, to_type TEXT NOT NULL, to_id TEXT NOT NULL,
 FOREIGN KEY(dataset_id,from_service,from_type,from_id) REFERENCES entities(dataset_id,service,entity_type,entity_id) ON DELETE CASCADE,
 FOREIGN KEY(dataset_id,to_service,to_type,to_id) REFERENCES entities(dataset_id,service,entity_type,entity_id) ON DELETE CASCADE);
CREATE INDEX IF NOT EXISTS entity_links_from ON entity_links(dataset_id,from_service,from_type,from_id);
CREATE INDEX IF NOT EXISTS entity_links_to ON entity_links(dataset_id,to_service,to_type,to_id);
"""


def seed(output, receipt):
    guard_v1(output)
    f = read(output / "dataset/features.json")
    expected = read(output / "DEMO_DATASET_MANIFEST.json")["sha256"]["features.json"]
    if sha(output / "dataset/features.json") != expected:
        raise ValueError("Dataset feature hash changed")
    entities, links = materialize(f)
    with connect(output, create=True) as db:
        db.executescript(DDL)
        previous = db.execute("SELECT manifest_sha256 FROM dataset_runs WHERE dataset_id=?", (f["dataset_id"],)).fetchone()
        if previous:
            raise ValueError("DATASET_ALREADY_SEEDED_USE_VALIDATOR_OR_SCOPED_ROLLBACK")
        db.execute("INSERT INTO dataset_runs VALUES (?,?,?,?)", (f["dataset_id"], sha(output / "DEMO_DATASET_MANIFEST.json"), "SIMULATED_DEMO", utc_now()))
        db.executemany("INSERT INTO entities VALUES (?,?,?,?,?)", [(f["dataset_id"], *key, json.dumps(value, sort_keys=True)) for key, value in entities.items()])
        db.executemany("INSERT INTO entity_links VALUES (?,?,?,?,?,?,?,?)", [(f["dataset_id"], *link) for link in links])
        if db.execute("PRAGMA foreign_key_check").fetchall():
            raise ValueError("Staging FK integrity failed")
    result = {"status": "ISOLATED_STAGING_SEEDED", "database": str(database_path(output)), "entities": len(entities),
              "links": len(links), "operational_service_database_seeded": False, "signed_receipts_created": 0, "future_records_loaded": 0}
    write(output / "evidence" / (receipt + ".json"), result)
    return result


def validate(output, receipt):
    f = read(output / "dataset/features.json")
    expected_entities, expected_links = materialize(f)
    with connect(output) as db:
        db.execute("PRAGMA query_only=ON")
        rows = db.execute("SELECT service,entity_type,entity_id,body FROM entities WHERE dataset_id=?", (f["dataset_id"],)).fetchall()
        actual = {(s, t, i): json.loads(body) for s, t, i, body in rows}
        links = db.execute("SELECT from_service,from_type,from_id,relation,to_service,to_type,to_id FROM entity_links WHERE dataset_id=?", (f["dataset_id"],)).fetchall()
        if actual != expected_entities or sorted(links) != sorted(expected_links):
            raise ValueError("Staging differs from manifest / logical identities")
        if db.execute("PRAGMA foreign_key_check").fetchall() or db.execute("PRAGMA integrity_check").fetchone()[0] != "ok":
            raise ValueError("Staging database integrity failed")
        orders = {i: body for (s, t, i), body in actual.items() if (s, t) == ("order_db", "orders")}
        payments = [body for (s, t, i), body in actual.items() if (s, t) == ("payment_db", "payments")]
        for payment in payments:
            order = orders[payment["order_id"]]
            if (Decimal(payment["amount_required"]) != Decimal(order["final_amount"])
                    or Decimal(payment["amount_paid"]) != Decimal(order["paid_amount"])
                    or Decimal(payment["amount_refunded"]) > Decimal(payment["amount_paid"])
                    or payment["status"] != order["payment_status"]):
                raise ValueError("Order/Payment amount mismatch")
    result = {"status": "ISOLATED_STAGING_VALIDATED", "entities": len(actual), "links": len(links),
              "checks": ["manifest_identity", "all_logical_owner_references", "order_payment_quantities_amounts", "foreign_keys", "sqlite_integrity"],
              "operational_database_readiness": "PENDING_OWNER_API_INGESTION", "signed_receipts_created": 0}
    write(output / "evidence" / (receipt + ".json"), result)
    return result


def rollback(output, receipt):
    f = read(output / "dataset/features.json")
    with connect(output) as db:
        record = db.execute("SELECT manifest_sha256 FROM dataset_runs WHERE dataset_id=?", (f["dataset_id"],)).fetchone()
        if not record or record[0] != sha(output / "DEMO_DATASET_MANIFEST.json"):
            raise ValueError("Rollback marker does not match this exact demo dataset")
        other_before = db.execute("SELECT COUNT(*) FROM entities WHERE dataset_id<>?", (f["dataset_id"],)).fetchone()[0]
        owned_before = db.execute("SELECT COUNT(*) FROM entities WHERE dataset_id=?", (f["dataset_id"],)).fetchone()[0]
        db.execute("DELETE FROM entities WHERE dataset_id=?", (f["dataset_id"],))
        db.execute("DELETE FROM dataset_runs WHERE dataset_id=?", (f["dataset_id"],))
        other_after = db.execute("SELECT COUNT(*) FROM entities WHERE dataset_id<>?", (f["dataset_id"],)).fetchone()[0]
        if other_before != other_after or db.execute("PRAGMA foreign_key_check").fetchall():
            raise ValueError("Scoped rollback affected unrelated data")
    result = {"status": "SCOPED_STAGING_ROLLBACK_PASS", "deleted_entities": owned_before,
              "unrelated_entities_preserved": other_before, "database_file_deleted": False, "shared_database_touched": False}
    write(output / "evidence" / (receipt + ".json"), result)
    return result
