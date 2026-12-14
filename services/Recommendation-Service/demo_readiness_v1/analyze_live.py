"""Cross-source reconciliation of captured data, without cross-database SQL joins."""
from collections import Counter, defaultdict
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import sys

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
from app.core.settings import Settings


def main():
    evidence = HERE / "evidence"
    data = json.loads((evidence / "live_inputs.local.json").read_text(encoding="utf-8"))
    cat, cus, order, inv, pay, rec = (data[s]["tables"] for s in ("Catalog", "Customer", "Order", "Inventory", "Payment", "Recommendation"))
    ids = {"customers": {r["id"] for r in cus["customers"]}, "orders": {r["id"] for r in order["orders"]},
           "variants": {r["id"] for r in cat["product_variants"]}, "ingredients": {r["id"] for r in cat["ingredients"]}}
    counts = {
        "owner_orders_nonnull_customer_not_in_customer_db": sum(bool(r["customer_id"]) and r["customer_id"] not in ids["customers"] for r in order["orders"]),
        "order_lines_variant_not_in_catalog": sum(r["product_variant_id"] not in ids["variants"] for r in order["order_items"]),
        "receipt_order_ids_in_order_db": sum(r["id"] in ids["orders"] for r in rec["report_purchase_orders"]),
        "receipt_order_ids_missing_order_db": sum(r["id"] not in ids["orders"] for r in rec["report_purchase_orders"]),
        "payment_order_ids_missing_order_db": sum(r["order_id"] not in ids["orders"] for r in pay["payments"]),
        "ingredient_component_ids_missing_catalog": sum(r["ingredient_id"] not in ids["ingredients"] for r in order["order_item_components"]),
        "inventory_ingredient_references_missing_catalog": sum(r["item_type"] == "INGREDIENT" and r["reference_id"] not in ids["ingredients"] for r in inv["inventory_items"]),
    }
    metadata = json.loads((evidence / "signed_metadata.local.json").read_text(encoding="utf-8"))
    sources = {r["id"]: r["source_event_id"] for r in metadata["receipt_sources"]}
    inbox = {r["event_id"]: r for r in metadata["order_event_inbox"]}
    valid_signed, per_customer = 0, Counter()
    for row in rec["report_purchase_orders"]:
        item = inbox.get(sources[row["id"]])
        if item and item["order_id"] == row["id"] and item["event_type"] == "ORDER_COMPLETED" and item["status"] == "APPLIED" and item["key_id"] is not None:
            valid_signed += 1
            per_customer[row["customer_id"]] += 1
    counts["signed_applied_receipts"] = valid_signed
    counts["signed_receipt_count_distribution_before_returns"] = sorted(per_customer.values())
    counts["pending_purchase_inbox_records"] = sum(r["status"] == "PENDING_PURCHASE" for r in metadata["order_event_inbox"])
    member_sets = defaultdict(set)
    for row in cat["bom_items"]:
        if not row["is_deleted"]:
            member_sets[row["product_variant_id"]].add(row["ingredient_id"])
    pair_variants, pair_unique = Counter(), Counter()
    from itertools import combinations
    for members in member_sets.values():
        pair_variants.update(combinations(sorted(members), 2))
    for members in {tuple(sorted(m)) for m in member_sets.values()}:
        pair_unique.update(combinations(members, 2))
    counts["raw_bom_size_histogram"] = dict(Counter(map(len, member_sets.values())))
    counts["raw_unique_bom_member_sets"] = len({tuple(sorted(m)) for m in member_sets.values()})
    counts["raw_pairs_supported_by_2_variants"] = sum(n >= 2 for n in pair_variants.values())
    counts["raw_pairs_supported_by_2_distinct_member_sets"] = sum(n >= 2 for n in pair_unique.values())
    safe_fields = ("mysql_database", "catalog_service_url", "customer_service_url", "level2_inventory_service_url",
                   "level2_stock_timeout_seconds", "v1_artifact_path", "model_artifact_path",
                   "taste_ranking_activation_manifest", "level2_demo_manifest", "level2_demo_scoring_enabled",
                   "level2_demo_live_enabled", "taste_catalog_auto_refresh", "taste_catalog_ttl_seconds",
                   "ingredient_initial_weights", "ingredient_selected_weights", "ingredient_proxy_weight",
                   "ingredient_direct_weight", "ingredient_retained_quantity_cap", "ingredient_recency_half_life_days",
                   "ingredient_min_pair_boms", "ingredient_combo_candidate_pool_size", "ingredient_combo_min_size",
                   "ingredient_combo_max_size", "ai_report_data_source")
    configs = {}
    for name in ("recommend.env", ".env"):
        cfg = Settings(_env_file=HERE.parent / name)
        configs[name] = {field: getattr(cfg, field) for field in safe_fields}
    output = {"counts": counts, "source_snapshot_sha256": hashlib.sha256((evidence / "live_inputs.local.json").read_bytes()).hexdigest(),
              "cross_service_atomic_snapshot": False,
              "raw_bom_stats_are_not_verified_normalized_api_recipes": True,
              "configuration_files_effective_in_this_audit_process_only": configs,
              "running_process_environment_verified": False,
              "runtime_overrides_status": "UNVERIFIED", "captured_at_utc": datetime.now(timezone.utc).isoformat()}
    (evidence / "reconciliation.json").write_text(json.dumps(output, indent=2, default=str), encoding="utf-8")
    print(json.dumps(output, indent=2, default=str))


if __name__ == "__main__":
    main()
