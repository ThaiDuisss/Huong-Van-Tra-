"""Export only verified recommendation-relevant fields; no customer contact data."""
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from decimal import Decimal
import hashlib
import json
import sys
from uuid import UUID

from audit_databases import OUT, SERVICES, connect

FIELDS = {
    "Catalog": {
        "products": "id category_id product_code name status is_deleted",
        "categories": "id category_code status is_deleted",
        "product_variants": "id product_id sku variant_name unit_id quantity selling_price status is_deleted product_type sellable_quantity composition_revision composition_sha256",
        "ingredients": "id ingredient_code name unit_id retail_price_per_unit type status is_deleted base_unit_id conversion_ratio",
        "bom_items": "id product_variant_id ingredient_id quantity unit_id waste_rate is_deleted",
        "units": "id symbol type precision_scale base_unit_id conversion_rate status is_deleted",
        "variant_taste_profiles": "id variant_id taxonomy_version_id profile_revision composition_revision composition_sha256 preparation_code preparation_protocol preparation_sha256 values_json source_method assessed_at approved_at profile_sha256 status",
        "taste_taxonomy_versions": "id version_code manifest manifest_sha256 state is_current published_at",
        "flyway_schema_history": "installed_rank version description type script checksum installed_on success",
    },
    "Customer": {
        "customers": "id customer_code status is_deleted",
        "customer_taste_surveys": "id customer_id criteria_json taxonomy_version taxonomy_sha256 criteria_sha256 status created_at submitted_at linked_at expires_at",
    },
    "Order": {
        "orders": "id customer_id branch_id status payment_status return_status final_amount paid_amount is_deleted created_at updated_at sold_at offline_sale",
        "order_items": "id order_id product_variant_id quantity actual_unit_price item_type is_deleted created_at",
        "order_item_components": "id order_item_id ingredient_id quantity unit_snapshot is_deleted",
        "order_returns": "id order_id status refund_required created_at updated_at is_deleted",
        "order_return_items": "id return_id order_item_id quantity reason product_condition is_deleted",
    },
    "Inventory": {
        "inventory_items": "id reference_id reference_code item_type unit_id status is_deleted",
        "inventory_balances": "id inventory_batch_id inventory_item_id location_id quantity_on_hand quantity_reserved quantity_blocked is_deleted",
        "inventory_locations": "id code type status branch_id is_deleted",
        "inventory_batches": "id inventory_item_id expiry_date status is_deleted",
    },
    "Payment": {"payments": "id order_id customer_id status amount_required amount_paid amount_refunded completed_at is_deleted"},
    "Recommendation": {
        "products": "id category_id product_code name status is_deleted",
        "categories": "id category_code status is_deleted",
        "product_variants": "id product_id sku selling_price status is_deleted",
        "ingredients": "id ingredient_code name type status is_deleted",
        "product_ingredients": "id product_id ingredient_id ingredient_code source_variant_id bom_version is_active_bom",
        "interaction_events": "id source_event_id order_item_id return_item_id customer_id product_variant_id product_id event_type quantity order_id return_id return_reason event_time created_at",
        "report_purchase_orders": "id source_event_id customer_id occurred_at observed_at evidence_hash lines",
        "order_event_inbox": "event_id order_id event_type key_id status observed_at",
        "order_return_lines": "return_item_id order_id order_item_id customer_id product_variant_id purchase_type quantity reason occurred_at observed_at",
        "taste_catalog_projection": "source_key projection_revision source_read_at synced_at payload_sha256 payload",
    },
}


def encode(value):
    if isinstance(value, bytes):
        return str(UUID(bytes=value)) if len(value) == 16 else value.hex()
    if isinstance(value, Decimal):
        return str(value)
    if isinstance(value, datetime):
        return value.isoformat()
    return str(value)


def collect(service):
    schema = json.loads((OUT / "database_audit.json").read_text(encoding="utf-8"))
    verified = next(x for x in schema if x["service"] == service)
    if verified["status"] != "VERIFIED_READ_ONLY":
        return service, {"status": "UNAVAILABLE"}
    data = {"captured_at_utc": datetime.now(timezone.utc).isoformat(), "tables": {}}
    with connect(service) as db, db.cursor() as c:
        for table, fields in FIELDS[service].items():
            names = fields.split()
            actual = {x["COLUMN_NAME"] for x in verified["columns"] if x["TABLE_NAME"] == table}
            if set(names) - actual:
                raise ValueError("Unverified column in " + service + "." + table)
            c.execute("SELECT " + ",".join("`" + n + "`" for n in names) + " FROM `" + table + "`")
            rows = c.fetchall()
            # Driver JSON columns are text. Decode only database-declared JSON fields.
            json_fields = {x["COLUMN_NAME"] for x in verified["columns"]
                           if x["TABLE_NAME"] == table and x["COLUMN_TYPE"] == "json"}
            for row in rows:
                for field in json_fields & row.keys():
                    if isinstance(row[field], str):
                        row[field] = json.loads(row[field])
            data["tables"][table] = rows
        db.rollback()
    data["status"] = "VERIFIED_READ_ONLY"
    return service, data


def main():
    if "--signed-only" in sys.argv:
        with connect("Recommendation") as db, db.cursor() as c:
            c.execute("SELECT event_id, order_id, event_type, key_id, status, observed_at FROM order_event_inbox")
            rows = c.fetchall()
            c.execute("SELECT id, source_event_id FROM report_purchase_orders")
            receipts = c.fetchall()
            db.rollback()
        result = {"captured_at_utc": datetime.now(timezone.utc).isoformat(),
                  "order_event_inbox": rows, "receipt_sources": receipts}
        (OUT / "signed_metadata.local.json").write_text(json.dumps(result, default=encode), encoding="utf-8")
        print(json.dumps({"inbox_rows": len(rows), "receipt_rows": len(receipts)}))
        return
    with ThreadPoolExecutor(max_workers=6) as pool:
        data = dict(pool.map(collect, SERVICES))
    raw = json.dumps(data, ensure_ascii=False, sort_keys=True, default=encode) + "\n"
    (OUT / "live_inputs.local.json").write_bytes(raw.encode("utf-8"))
    summary = {"sha256": hashlib.sha256(raw.encode()).hexdigest(),
               "bytes": len(raw.encode()), "cross_service_atomic_snapshot": False,
               "services": {s: {"captured_at_utc": d["captured_at_utc"],
                                  "counts": {t: len(r) for t, r in d["tables"].items()}}
                            for s, d in data.items()}}
    (OUT / "input_manifest.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
    print(json.dumps(summary, indent=2))


if __name__ == "__main__":
    try:
        main()
    except pymysql.MySQLError as exc:
        print(json.dumps({"status": "UNAVAILABLE", "error_code": exc.args[0]}))
        raise SystemExit(1) from None
