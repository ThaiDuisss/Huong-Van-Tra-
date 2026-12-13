"""Replay the existing V1 benchmark; report readiness for the five requested flows.

This does not start an application, connect to DB, or substitute V1 for L1/L2.
"""
from collections import Counter, defaultdict
from dataclasses import asdict
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import sys

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))

from app.recommendation.v1_model import CatalogProduct
from app.repositories.explore_history_repository import build_history
from offline_benchmark.common.types import CatalogProduct as BinaryProduct, DatabaseSnapshot, PurchaseEvent
from offline_benchmark.evaluation.runner import evaluate, freeze_predictions
from offline_benchmark.evaluation.v1_state import build_opportunities
from offline_benchmark.split.chronological_split import chronological_split

NAMES = ("Taste Level 1", "EXPLORE", "FAMILIAR", "Personalized Ingredient", "Ingredient Combination")
METRICS = ("Precision@5", "Recall@5", "NDCG@5", "MAP@5", "HitRate@5", "Coverage")


def dt(value):
    return datetime.fromisoformat(value)


def main():
    source = HERE / "evidence/live_inputs.local.json"
    data = json.loads(source.read_text(encoding="utf-8"))
    rec = data["Recommendation"]["tables"]
    catalog = data["Catalog"]["tables"]
    customer = data["Customer"]["tables"]
    order = data["Order"]["tables"]
    categories = {r["id"]: r["category_code"] for r in rec["categories"]}
    ingredients = {r["id"]: r for r in rec["ingredients"]}
    features = defaultdict(set)
    for row in rec["product_ingredients"]:
        ing = ingredients.get(row["ingredient_id"])
        if row["is_active_bom"] and ing and ing["type"] == 1:
            features[row["product_id"]].add(ing["ingredient_code"].strip())
    products = tuple(sorted((CatalogProduct(r["id"], r["product_code"], r["name"],
                                            categories.get(r["category_id"]), tuple(sorted(features[r["id"]])))
                             for r in rec["products"] if r["status"] == "ACTIVE" and not r["is_deleted"]),
                            key=lambda p: p.product_id))
    purchases = tuple(sorted((PurchaseEvent(r["id"], r["customer_id"], r["product_id"], dt(r["event_time"]),
                                            r["order_id"], r["event_type"])
                              for r in rec["interaction_events"]
                              if r["event_type"] == "PURCHASE" and (r["customer_id"] or "").strip()),
                             key=lambda e: (e.customer_id, e.event_time, e.event_id)))
    snapshot = DatabaseSnapshot(purchases, tuple(BinaryProduct(p.product_id, p.category_code, p.ingredient_codes)
                                                 for p in products))
    splits = chronological_split(snapshot.purchases)
    print("Replaying existing V1 benchmark: " + str(len(splits)) + " customers", flush=True)
    opportunities = build_opportunities(splits)
    frozen = freeze_predictions(opportunities, products)
    result = evaluate(frozen, splits, products)
    keys = ("precision_at_5", "recall_at_5", "ndcg_at_5", "map_at_5", "hit_rate_at_5", "product_coverage")
    diagnostic = {"algorithm": "EXISTING_V1_HYBRID_DIAGNOSTIC_ONLY", "scope_match": False,
                  "source_kind": "MIXED_PROVENANCE_SEED_STAGING_PRESENT",
                  "limitations": ["Current retrospective Catalog; historical stock unavailable",
                                  "Interaction event_time without reconstructed observed_at",
                                  "V1 general endpoint; not Taste, EXPLORE/FAMILIAR or Ingredient serving"],
                  "customers": len(splits), "products": len(products),
                  "orders_train": len({e.order_id for s in splits for e in s.train}),
                  "orders_test": len({e.order_id for s in splits for e in s.test}),
                  "opportunities": len(opportunities), "prediction_sha256": frozen.sha256,
                  "metrics": dict(zip(METRICS, (result.metrics[k] for k in keys)))}
    (HERE / "evidence/v1_diagnostic_predictions.local.json").write_text(
        json.dumps([asdict(r) for r in result.rows], default=str), encoding="utf-8")

    receipts = rec["report_purchase_orders"]
    receipt_users = {r["customer_id"] for r in receipts if r["customer_id"]}
    valid, failures = {}, Counter()
    for user in receipt_users:
        own = [r for r in receipts if r["customer_id"] == user]
        returns = [r for r in rec["order_return_lines"] if r["customer_id"] == user and r["purchase_type"] == "PRODUCT"]
        try:
            history = build_history(user, ((r["id"], dt(r["occurred_at"]), r["evidence_hash"], r["lines"]) for r in own),
                                    (e.product_id for e in purchases if e.customer_id == user),
                                    ((r["return_item_id"], r["order_id"], r["order_item_id"], r["product_variant_id"],
                                      r["quantity"], r["reason"]) for r in returns))
            valid[user] = history.valid_order_count
        except (ValueError, RuntimeError, TypeError):
            failures["RECEIPT_VALIDATION_FAILURE"] += 1
    stats = {"source_sha256": hashlib.sha256(source.read_bytes()).hexdigest(),
             "customers_owner": len(customer["customers"]), "products_owner": len(catalog["products"]),
             "variants_owner": len(catalog["product_variants"]), "ingredients_owner": len(catalog["ingredients"]),
             "orders_owner": len(order["orders"]),
             "completed_orders_owner": sum(r["status"] == "COMPLETED" for r in order["orders"]),
             "bom_lines": sum(not r["is_deleted"] for r in catalog["bom_items"]),
             "bom_variants": len({r["product_variant_id"] for r in catalog["bom_items"] if not r["is_deleted"]}),
             "durable_completion_receipts": len(receipts), "receipt_customers": len(receipt_users),
             "valid_order_count_distribution": sorted(valid.values()),
             "currently_l2_eligible_customers": sum(n >= 5 for n in valid.values()),
             "receipt_validation_failures": dict(failures),
             "interaction_events": len(rec["interaction_events"]),
             "purchase_events": len(purchases), "return_events": sum(r["event_type"] == "RETURN" for r in rec["interaction_events"]),
             "surveys": len(customer["customer_taste_surveys"]),
             "approved_profiles": sum(r["status"] == "APPROVED" for r in catalog["variant_taste_profiles"]),
             "draft_profiles": sum(r["status"] == "DRAFT" for r in catalog["variant_taste_profiles"]),
             "profiles_in_projection": rec["taste_catalog_projection"][0]["payload"]["counts"]["approvedProfiles"],
             "catalog_flyway_delete_markers": [r["installed_rank"] for r in catalog["flyway_schema_history"] if r["type"] == "DELETE"]}
    for kind in ("customers", "products", "product_variants", "ingredients"):
        owner = {r["id"] for r in (customer if kind == "customers" else catalog)[kind]}
        projection = ({r["customer_id"] for r in rec["interaction_events"] if r["customer_id"]}
                      if kind == "customers" else {r["id"] for r in rec[kind]})
        stats[kind + "_identity"] = {"owner": len(owner), "projection": len(projection),
                                     "overlap": len(owner & projection), "projection_only": len(projection - owner)}
    reasons = {
        "Taste Level 1": "No independent judged relevance or historical point-in-time stock/profile snapshots for submitted surveys",
        "EXPLORE": "Only four receipt customers; observed-at, catalog/stock snapshots and independently scorable unseen-product holdout cohort not established",
        "FAMILIAR": "Only four receipt customers; historical candidate/stock state not established; single-item future orders cap P@5 at 20% per opportunity",
        "Personalized Ingredient": "Signed receipt/return gate, sparse custom bundles, no held-out ingredient judgements; current BOM proxy is not historical composition",
        "Ingredient Combination": "No judged set-level holdout; single exact purchased bundle allows at most one relevant set (P@5 ceiling 20%); operational logs contain flat items only",
    }
    workbench = {"executed_at_utc": datetime.now(timezone.utc).isoformat(),
                 "source_kind": "SHARED_DATABASE_READ_ONLY_AUDIT", "dataset_stats": stats,
                 "baseline": [{"recommendation": n, "status": "INSUFFICIENT_DATA", "metrics": dict.fromkeys(METRICS),
                               "verified_scorable_opportunities": 0, "reason": reasons[n]} for n in NAMES],
                 "existing_benchmark_diagnostic": diagnostic}
    (HERE / "evidence/baseline_workbench.json").write_text(json.dumps(workbench, indent=2), encoding="utf-8")
    print(json.dumps({"stats": stats, "diagnostic": diagnostic}, indent=2))


if __name__ == "__main__":
    main()
