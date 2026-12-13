"""Analyze captured shared snapshots with existing pure serving rules; no DB client."""
from collections import Counter, defaultdict
from datetime import datetime, timezone
from decimal import Decimal
import hashlib
from itertools import combinations
import json
from pathlib import Path
import sys
from types import SimpleNamespace as Row

ROOT = Path(__file__).resolve().parents[2]
SERVICE = ROOT / "services/Recommendation-Service"
sys.path.insert(0, str(SERVICE))
from app.repositories.explore_history_repository import build_history
from app.repositories.ingredient_history_repository import _retain

OUT = Path("E:/HVTRA-Documentation/Shared-Database-Demo-V1/evidence")


def read(path):
    return json.loads(Path(path).read_text(encoding="utf-8"))


def dt(value):
    return datetime.fromisoformat(value).replace(tzinfo=None) if value else None


def main():
    captured = read(OUT / "live_inputs.local.json")
    extra = read(OUT / "supplemental_inputs.local.json")
    cat, cus, orders, inv, pay, rec = [captured[s]["tables"] for s in ("Catalog", "Customer", "Order", "Inventory", "Payment", "Recommendation")]
    cutoff = datetime.now(timezone.utc).replace(tzinfo=None)
    customer = {r["id"]: r for r in cus["customers"]}
    variants = {r["id"]: r for r in cat["product_variants"]}
    ingredients = {r["id"]: r for r in cat["ingredients"]}
    products = {r["id"]: r for r in cat["products"]}
    owner_orders = {r["id"]: r for r in orders["orders"]}
    inbox = {r["event_id"]: r for r in rec["order_event_inbox"]}
    return_events = {r["return_item_id"]: r["event_id"] for r in extra["Recommendation"]["order_return_lines"]["rows"]}
    evidence = []
    for cid in sorted(customer):
        receipts = [r for r in rec["report_purchase_orders"] if r["customer_id"] == cid
                    and dt(r["occurred_at"]) <= cutoff and dt(r["observed_at"]) <= cutoff]
        signed = [r for r in receipts if (item := inbox.get(r["source_event_id"]))
                  and item["order_id"] == r["id"] and item["status"] == "APPLIED"
                  and item["event_type"] == "ORDER_COMPLETED" and item["key_id"] is not None]
        returns = [r for r in rec["order_return_lines"] if r["customer_id"] == cid
                   and dt(r["occurred_at"]) <= cutoff and dt(r["observed_at"]) <= cutoff]
        signed_returns = [r for r in returns if (item := inbox.get(return_events.get(r["return_item_id"])))
                          and item["order_id"] == r["order_id"] and item["status"] == "APPLIED"
                          and item["event_type"] == "RETURN_COMPLETED" and item["key_id"] is not None]
        receipt_ids = {r["id"] for r in receipts}
        interactions = [r for r in rec["interaction_events"] if r["customer_id"] == cid
                        and dt(r["event_time"]) <= cutoff and dt(r["created_at"]) <= cutoff]
        row = {"customer_id": cid, "customer_code": customer[cid]["customer_code"],
               "customer_active": customer[cid]["status"] == "ACTIVE" and not customer[cid]["is_deleted"],
               "durable_receipts": len(receipts), "applied_signed_receipt_metadata": len(signed),
               "applied_signed_return_lines": len(signed_returns)}
        try:
            history = build_history(cid,
                ((r["id"], dt(r["occurred_at"]), r["evidence_hash"], r["lines"]) for r in receipts),
                (r["product_id"] for r in interactions if r["event_type"] == "PURCHASE" and r["product_id"]),
                ((r["return_item_id"], r["order_id"], r["order_item_id"], r["product_variant_id"], r["quantity"], r["reason"])
                 for r in returns if r["purchase_type"] == "PRODUCT"),
                ((r["return_item_id"], r["order_id"], r["order_item_id"], r["product_variant_id"], r["quantity"], r["return_reason"])
                 for r in interactions if r["event_type"] == "RETURN" and r["order_id"] in receipt_ids))
            row.update({"product_retained_valid_orders": history.valid_order_count,
                        "familiar_distinct_retained_products": len(history.product_counts),
                        "product_level2_history_eligible": history.valid_order_count >= 5})
        except Exception as failure:
            row["product_history_error"] = type(failure).__name__
        try:
            retained = _retain([Row(**{**r, "occurred_at": dt(r["occurred_at"])}) for r in signed],
                              ((r["order_id"], r["order_item_id"], r["product_variant_id"], r["purchase_type"], r["quantity"])
                               for r in signed_returns), True)
            count = len({r.order_id for r in retained if r.quantity > 0 and (r.purchase_type == "PRODUCT" or r.components)})
            row.update({"ingredient_retained_valid_orders": count, "ingredient_level2_history_eligible": count >= 5,
                        "retained_direct_bundle_lines": sum(r.quantity > 0 and r.purchase_type == "CUSTOM_BUNDLE" for r in retained)})
        except Exception as failure:
            row["ingredient_history_error"] = type(failure).__name__
        evidence.append(row)
    mismatches = {
        "orders_customer_missing": [r["id"] for r in orders["orders"] if r["customer_id"] and r["customer_id"] not in customer],
        "order_lines_variant_missing": [r["id"] for r in orders["order_items"] if r["product_variant_id"] not in variants],
        "payment_orders_missing": [r["id"] for r in pay["payments"] if r["order_id"] not in owner_orders],
        "receipt_orders_missing": [r["id"] for r in rec["report_purchase_orders"] if r["id"] not in owner_orders],
        "component_ingredients_missing": [r["id"] for r in orders["order_item_components"] if r["ingredient_id"] not in ingredients],
        "inventory_ingredient_references_missing": [r["id"] for r in inv["inventory_items"]
            if r["item_type"] == "INGREDIENT" and r["reference_id"] not in ingredients],
    }
    locations = {r["id"]: r for r in inv["inventory_locations"]}
    batches = {r["id"]: r for r in inv["inventory_batches"]}
    items = {r["id"]: r for r in inv["inventory_items"]}
    available = defaultdict(Decimal)
    for balance in inv["inventory_balances"]:
        location, batch, item = locations.get(balance["location_id"]), batches.get(balance["inventory_batch_id"]), items.get(balance["inventory_item_id"])
        if not all((location, batch, item)) or balance["is_deleted"] or location["is_deleted"] or batch["is_deleted"] or item["is_deleted"]:
            continue
        if location["type"] != "WAREHOUSE" or location["status"] != "ACTIVE" or item["status"] != "ACTIVE" or batch["status"] != "AVAILABLE":
            continue
        if batch["expiry_date"] and dt(batch["expiry_date"]).date() < cutoff.date():
            continue
        quantity = Decimal(balance["quantity_on_hand"]) - Decimal(balance["quantity_reserved"]) - Decimal(balance["quantity_blocked"])
        if quantity > 0:
            available[item["item_type"], item["reference_id"], item["unit_id"], location["branch_id"]] += quantity
    retail = [r for r in ingredients.values() if r["type"] == 1 and r["status"] == "ACTIVE" and not r["is_deleted"]
              and r["retail_price_per_unit"] is not None and Decimal(r["retail_price_per_unit"]) > 0]
    approved = [r for r in cat["variant_taste_profiles"] if r["status"] == "APPROVED"]
    aligned = [r for r in approved if (v := variants.get(r["variant_id"])) and r["composition_sha256"] == v["composition_sha256"]
               and r["composition_revision"] == v["composition_revision"] and not v["is_deleted"] and v["status"] == "ACTIVE"]
    stocked_profiles = [r for r in aligned if any(key[0] == "PRODUCT_VARIANT" and key[1] == r["variant_id"] for key in available)]
    member_sets = defaultdict(set)
    for row in cat["bom_items"]:
        if not row["is_deleted"]:
            member_sets[row["product_variant_id"]].add(row["ingredient_id"])
    unique = {tuple(sorted(members)) for members in member_sets.values()}
    pairs = Counter(pair for members in unique for pair in combinations(members, 2))
    comparison = read(OUT / "v1_input_comparison.json")
    history = captured["Catalog"]["histories"]
    backup = read("E:/HVTRA-Documentation/Ingredient-Combination-V1/backups/catalog_flyway_history_backup_20261207.json")
    summary = {"captured_at_utc": cutoff.replace(tzinfo=timezone.utc).isoformat(), "mode": "SNAPSHOT_ONLY_NO_DB_WRITES",
               "catalog_history_rows_equal_backup": history == backup["rows"],
               "catalog_history_legacy_sha256": hashlib.sha256(json.dumps(history, sort_keys=True, ensure_ascii=False).encode()).hexdigest(),
               "unchanged_v1_tables": sum(v["same_as_v1"] for tables in comparison.values() for v in tables.values()),
               "checked_v1_tables": sum(len(tables) for tables in comparison.values()),
               "mismatch_counts": {k: len(v) for k, v in mismatches.items()},
               "customers": len(customer), "product_history_eligible_customers": sum(r.get("product_level2_history_eligible", False) for r in evidence),
               "ingredient_history_eligible_customers": sum(r.get("ingredient_level2_history_eligible", False) for r in evidence),
               "history_errors": [r for r in evidence if "product_history_error" in r or "ingredient_history_error" in r],
               "approved_profiles": len(approved), "composition_aligned_approved_profiles": len(aligned),
               "stocked_aligned_profile_rows_sql_proxy": len(stocked_profiles), "retail_ingredients": len(retail),
               "retail_stock_positive_sql_proxy": sum(any(k[0] == "INGREDIENT" and k[1] == r["id"] and k[2] == r["unit_id"] for k in available) for r in retail),
               "submitted_surveys": sum(r["status"] == "SUBMITTED" for r in cus["customer_taste_surveys"]),
               "expired_surveys": sum(bool(r["expires_at"]) and dt(r["expires_at"]) < cutoff for r in cus["customer_taste_surveys"]),
               "nondeleted_bom_rows": sum(not r["is_deleted"] for r in cat["bom_items"]),
               "bom_variants": len(member_sets), "distinct_bom_member_sets": len(unique),
               "distinct_member_set_pairs_supported_twice": sum(n >= 2 for n in pairs.values()),
               "customer_bundle_links": len(extra["Catalog"]["customer_bundle_links"]["rows"]),
               "custom_bundle_packings": len(extra["Inventory"]["custom_bundle_packings"]["rows"]),
               "source_receipt_signature_reverified": False,
               "stock_is_sql_proxy_not_inventory_api_reservation_proof": True,
               "api_eligibility_still_requires_catalog_stock_profile_runtime": True}
    for name, value in [("shared_analysis.json", summary), ("customer_history_eligibility.local.json", evidence),
                        ("id_mismatches.local.json", mismatches),
                        ("stock_availability_proxy.local.json", [{"item_type": k[0], "reference_id": k[1], "unit_id": k[2], "branch_id": k[3], "available": str(v)} for k, v in sorted(available.items())])]:
        (OUT / name).write_text(json.dumps(value, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(summary))
    print(json.dumps([r for r in evidence if r["durable_receipts"]]))


if __name__ == "__main__":
    main()
