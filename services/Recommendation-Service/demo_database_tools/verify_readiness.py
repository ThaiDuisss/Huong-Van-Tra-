"""Read-only design/isolated DB checks and application baseline parity; no labels."""
import argparse
from collections import Counter
from datetime import timezone
from itertools import combinations
import json
from pathlib import Path
import socket
from types import SimpleNamespace as Obj
from unittest.mock import patch

import mysql_demo as demo
from common import guard_v1, read
from engine import BASELINE, Engine
from predict_demo import ImmediateIO
from app.core.settings import Settings
from app.service.explore_recommendation_service import ExploreRecommendationService


def verify(output, credentials_path, identity_path):
    output = Path(output)
    v2 = Path("E:/HVTRA-Documentation/Recommendation-Demo-V2")
    guard_v1(v2)
    features, entities, links = demo.load_dataset(v2)
    engine = Engine(features)
    queries = sum((read(v2 / ("dataset/" + split + "_queries.json"))
                   for split in ("training", "validation", "holdout")), [])
    with patch.object(socket.socket, "connect", side_effect=AssertionError("Network forbidden during algorithm checks")):
        contexts = [engine.context(query) for query in queries]
        assert len({ctx.cid for ctx in contexts}) == len(features["customers"]) == 216
        assert all(ctx.history.valid_order_count >= 5 and ctx.ingredient_orders >= 5 for ctx in contexts)
        # Same already-frozen holdout opportunities, no labels/selection or new metrics.
        parity_rows = 0
        for query in read(v2 / "dataset/holdout_queries.json"):
            ctx = engine.context(query)
            actual = ExploreRecommendationService(Obj(load=lambda: engine.artifact),
                history_repository=Obj(commercial_variants=lambda db: engine.variants),
                catalog_repository=Obj(active_catalog=lambda db: engine.products),
                taste_features=Obj(prepare=lambda *args: ctx.taste), availability=Obj(available_variants=lambda scoped: scoped),
                serving_inputs=Obj(io=ImmediateIO(), product_mirror=lambda db, repo: engine.products,
                                   popularity_totals=lambda db: engine.popularity))
            for mode in ("EXPLORE", "FAMILIAR"):
                direct = actual._products(None, ctx.history, 5, customer_id=ctx.cid,
                                         as_of=ctx.cutoff.replace(tzinfo=timezone.utc), familiar=mode == "FAMILIAR")
                adapter, _ = engine.product(ctx, mode, BASELINE)
                assert [r.product_id for r in direct.items] == [r["id"] for r in adapter]
                assert all(abs(a.score - b["score"]) < 1e-12 for a, b in zip(direct.items, adapter))
                parity_rows += 1
    pairs = Counter(tuple(sorted(pair)) for bom in features["boms"] for pair in combinations(bom["grams"], 2))
    design = {"source_kind": "SIMULATED_DEMO", "customers": len(features["customers"]),
              "surveys_design_only": len(features["surveys"]), "products": len(features["products"]),
              "ingredients": len(features["ingredients"]), "prefix_orders": len(features["orders"]),
              "prefix_return_items": len(features["returns"]), "boms": len(features["boms"]),
              "bom_size_histogram": dict(Counter(len(b["grams"]) for b in features["boms"])),
              "unique_bom_member_sets": len({tuple(sorted(b["grams"])) for b in features["boms"]}),
              "unique_observed_pairs": len(pairs), "pairs_with_at_least_two_boms": sum(n >= 2 for n in pairs.values()),
              "offline_profile_ready_variants": sum(p.get("profile_ready", True) for p in features["products"]),
              "offline_profile_missing_variants": sum(not p.get("profile_ready", True) for p in features["products"]),
              "product_stockout_variants": sum(float(p["inventory_available"]) <= 0 for p in features["products"]),
              "custom_bundle_lines": sum(line["purchase_type"] == "CUSTOM_BUNDLE" for o in features["orders"] for line in o["lines"]),
              "minimum_retained_product_orders_offline": min(ctx.history.valid_order_count for ctx in contexts),
              "minimum_retained_ingredient_orders_offline": min(ctx.ingredient_orders for ctx in contexts),
              "minimum_available_retail_ingredients_offline": min(len(ctx.stock) for ctx in contexts),
              "all_logical_references_verified": len(links), "entities": len(entities),
              "approved_profiles_or_signed_receipts_created": 0, "future_labels_read": False}
    config = Settings()
    consistency = {"production_source_and_v1_guard": "PASS", "baseline_application_parity_rows": parity_rows,
                   "baseline_application_parity": "PASS_RANKS_AND_SCORES_OFFLINE",
                   "production_http_runtime_parity": "NOT_RUN", "candidate_configuration_promoted": False,
                   "candidate_configuration": read(v2 / "FINAL_FROZEN_CONFIGURATION.json")["config"],
                   "production_baseline_source_configuration": BASELINE,
                   "local_settings_only_not_deployed_runtime": {
                       "ingredient_initial_weights": config.ingredient_initial_weights,
                       "ingredient_selected_weights": config.ingredient_selected_weights,
                       "ingredient_combo_min_size": config.ingredient_combo_min_size,
                       "ingredient_combo_max_size": config.ingredient_combo_max_size},
                   "taste_candidate_decision": "DO_NOT_PROMOTE_HISTORY_DEPENDENT_BLEND_FOR_COLD_START",
                   "single_ingredient_evidence_first_decision": "NOT_NEEDED_FOR_COMBINATION_DO_NOT_PROMOTE",
                   "explore_candidate_decision": "OPTIONAL_SEPARATE_APPROVAL_AND_APPLICATION_PARITY_REQUIRED",
                   "benchmark_retuned": False, "future_labels_read": False}

    import pymysql
    secret = json.loads(Path(credentials_path).read_text())
    identity = json.loads(Path(identity_path).read_text())
    operational = {}
    wanted = {"catalog_db": ["products", "product_variants", "ingredients", "bom_items", "variant_taste_profiles", "customer_bundle_links"],
              "customer_db": ["customers", "customer_taste_surveys"],
              "order_db": ["orders", "order_items", "order_item_components", "order_returns", "order_return_items"],
              "inventory_db": ["inventory_items", "inventory_balances"], "payment_db": ["payments"],
              "recommend_app": ["report_purchase_orders", "order_event_inbox", "order_return_lines", "taste_catalog_projection"]}
    with pymysql.connect(host="127.0.0.1", port=13317, user="root", password=secret["root_password"], database="mysql") as db, db.cursor() as cursor:
        cursor.execute("SELECT @@server_uuid,@@datadir,@@port")
        actual_uuid, datadir, port = cursor.fetchone()
        assert actual_uuid == identity["server_uuid"] and Path(datadir).resolve() == Path(identity["datadir"]).resolve() and port == 13317
        cursor.execute("START TRANSACTION READ ONLY")
        for database, tables in wanted.items():
            cursor.execute("SELECT TABLE_NAME FROM information_schema.tables WHERE table_schema=%s", (database,))
            present = {r[0] for r in cursor.fetchall()}
            counts = {}
            for table in tables:
                if table not in present:
                    counts[table] = "MISSING_SCHEMA_BLOCKER"
                else:
                    cursor.execute("SELECT COUNT(*) FROM " + database + "." + table)
                    counts[table] = cursor.fetchone()[0]
            if "flyway_schema_history" in present:
                cursor.execute("SELECT version,success FROM " + database + ".flyway_schema_history ORDER BY installed_rank")
                counts["flyway_history_read_only"] = list(cursor.fetchall())
            operational[database] = counts
        db.rollback()
    for name, value in [("demo_data_verification.json", {"design": design, "isolated_operational_counts": operational,
                       "operational_seeded": False, "readiness": "BLOCKED_OWNER_FLOWS_NOT_RUN"}),
                        ("benchmark_configuration_consistency.json", consistency)]:
        (output / name).write_text(json.dumps(value, indent=2) + "\n", encoding="utf-8")
    guard_v1(v2)
    print(json.dumps({"design": design, "application_baseline_parity_rows": parity_rows,
                      "operational_seeded": False}, indent=2))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--credentials", type=Path, required=True)
    parser.add_argument("--identity", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    verify(args.output, args.credentials, args.identity)
