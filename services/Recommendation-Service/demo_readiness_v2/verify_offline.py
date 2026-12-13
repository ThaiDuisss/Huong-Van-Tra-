"""Meaningful offline parity, leakage and inventory checks; no live resources."""
import argparse
from copy import deepcopy
from datetime import datetime, timezone
from pathlib import Path
import socket
from types import SimpleNamespace as Obj
from unittest.mock import patch

from common import DEFAULT_OUTPUT, NAMES, V1, guard_v1, read, sha, write
from engine import BASELINE, Engine
from predict_demo import ImmediateIO
from refine_and_holdout import TasteBlendEngine
from app.service.explore_recommendation_service import ExploreRecommendationService


def verify(output):
    guard_v1(output)
    f, queries = read(output / "dataset/features.json"), read(output / "dataset/validation_queries.json")
    frozen = read(output / "FINAL_FROZEN_CONFIGURATION.json")
    checks = {}
    with patch.object(socket.socket, "connect", side_effect=AssertionError("Network forbidden")):
        engine = TasteBlendEngine(f)
        first = engine.predict(queries[:4], frozen["config"])
        if engine.predict(queries[:4], frozen["config"]) != first:
            raise ValueError("Non-deterministic ranking")
        checks["network_forbidden_deterministic_replay"] = True
        for query in queries[:4]:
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
                adapter, _ids = engine.product(ctx, mode, BASELINE)
                if [r.product_id for r in direct.items] != [r["id"] for r in adapter]:
                    raise ValueError("Production product ranking parity failed")
                if any(abs(a.score - b["score"]) > 1e-12 for a, b in zip(direct.items, adapter)):
                    raise ValueError("Production product score parity failed")
        checks["direct_production_product_service_parity"] = True
        original_features, old_queries = read(V1 / "dataset/features.json"), read(V1 / "dataset/roster.json")
        old_engine = Engine(original_features)
        replay = old_engine.predict(old_queries, BASELINE)
        expected = read(V1 / "evidence/demo_predictions.json")
        old = {(r["customer_id"], r["recommendation"]): r for r in expected}
        for row in replay:
            if row["recommendation"] not in NAMES:
                continue
            other = old[row["customer_id"], row["recommendation"]]
            if [i["id"] for i in row["items"]] != [i["id"] for i in other["items"]]:
                raise ValueError("Frozen V1 ranking parity failed")
            if any(abs(a["score"] - b["score"]) > 1e-10 for a, b in zip(row["items"], other["items"])):
                raise ValueError("Frozen V1 score parity failed")
        checks["unchanged_v1_frozen_predictions_reproduced"] = True
        for collection, field in (("orders", "observed_at"), ("returns", "observed_at"),
                                  ("surveys", "submitted_at"), ("products", "available_at"), ("boms", "available_at"), ("stock", "observed_at")):
            changed = deepcopy(f)
            changed[collection][0][field] = "2027-01-01T00:00:00"
            try:
                Engine(changed)
            except ValueError:
                checks["reject_future_" + collection] = True
            else:
                raise ValueError("Future feature accepted")
        try:
            read(output / "dataset/holdout_labels.json")
        except ValueError:
            checks["holdout_label_guard"] = True
        else:
            raise ValueError("Holdout labels opened without release")
        for field, value in (("available_grams", "0"), ("batch_status", "QUARANTINED"),
                             ("location_type", "SHELF"), ("expires_at", "2020-01-01"),
                             ("branch_id", "ffffffff-ffff-ffff-ffff-ffffffffffff"),
                             ("unit_id", "ffffffff-ffff-ffff-ffff-ffffffffffff")):
            changed = deepcopy(f)
            for stock in changed["stock"]:
                stock[field] = value
            denied = Engine(changed)
            ctx = denied.context(queries[0])
            if ctx.stock:
                raise ValueError("Inventory filtering bypassed: " + field)
            items, combos, _ids, _meta = denied.ingredients(ctx, frozen["config"], set())
            if items or combos:
                raise ValueError("Unavailable ingredient recommended")
            checks["inventory_filter_" + field] = True
        ctx = engine.context(queries[0])
        selected = set(map(__import__("uuid").UUID, queries[0]["selectedIngredientIds"]))
        with patch.object(engine, "behavior", return_value=({}, {})):
            items, _combos, _ids, _meta = engine.ingredients(ctx, frozen["config"], selected)
        if not items or not any(i["pair"] > 0 and i["behavior"] == 0 for i in items):
            raise ValueError("Interactive pair-only discovery was lost")
        if any(i["id"] in set(map(str, selected)) for i in items):
            raise ValueError("Selected ingredient suggested again")
        checks["pair_only_novel_discovery_preserved"] = True
        config = deepcopy(frozen["config"])
        config["policy"] = "score"
        before = engine.predict(queries[:4], config)
        after = engine.predict(queries[:4], frozen["config"])
        a = [r["items"] for r in before if "Combination" in r["recommendation"]]
        b = [r["items"] for r in after if "Combination" in r["recommendation"]]
        if a != b:
            raise ValueError("Item-only policy changed Combination")
        checks["ingredient_policy_preserves_combination"] = True
        for row in first:
            if row["recommendation"] == "Taste Level 1" and not {r["id"] for r in row["items"]} <= set(row["candidate_ids"]):
                raise ValueError("Taste refinement bypassed hard matching")
        checks["taste_hard_filters_preserved"] = True
    # No labels are needed for this identity / time-boundary validation.
    validation_ids = {q["customer_id"] for q in queries}
    holdout_queries = read(output / "dataset/holdout_queries.json")
    if validation_ids & {q["customer_id"] for q in holdout_queries}:
        raise ValueError("Customer partitions overlap")
    checks["validation_holdout_customers_disjoint"] = True
    if len({tuple(sorted(b["grams"])) for b in f["boms"]}) != len(f["boms"]):
        raise ValueError("Duplicate BOM member sets")
    checks["no_duplicate_bom_support_inflation"] = True
    guard_v1(output)
    result = {"status": "PASS", "checks": checks, "check_count": len(checks),
              "holdout_labels_read": False, "production_and_v1_unchanged": True,
              "final_config_sha256": sha(output / "FINAL_FROZEN_CONFIGURATION.json")}
    write(output / "evidence/offline_verification.json", result)
    print(result)


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    verify(p.parse_args().output)
