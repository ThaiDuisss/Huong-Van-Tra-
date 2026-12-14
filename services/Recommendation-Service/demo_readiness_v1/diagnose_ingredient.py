"""Explain validation-only initial Ingredient errors without changing a scorer."""
from collections import Counter
from datetime import datetime
import json
from pathlib import Path
from uuid import UUID

from predict_demo import prepare
from app.core.settings import Settings
from app.repositories.ingredient_history_repository import _retain
from app.service.ingredient_recommendation_service import behavioral_profile, build_catalog_signals

HERE = Path(__file__).resolve().parent


def main():
    features = json.loads((HERE / "dataset/features.json").read_text(encoding="utf-8"))
    labels = json.loads((HERE / "dataset/labels.json").read_text(encoding="utf-8"))
    roster = json.loads((HERE / "dataset/roster.json").read_text(encoding="utf-8"))
    validation = [r for r in roster if r["window"] == "validation"]
    _products, recipes, orders, _artifact, _popularity = prepare(features)
    cfg = Settings(_env_file=None, mysql_user="offline", mysql_password="offline")
    prior, _neighbors = build_catalog_signals(recipes.values(), cfg.ingredient_min_pair_boms)
    names = {UUID(r["id"]): r["ingredient_code"] for r in features["ingredients"]}
    preferred = {r["customer_id"]: set(r["relevant_ingredients"]) for r in labels["preferences"]}
    counts, examples = Counter(), []
    for query in validation:
        cid = query["customer_id"]
        own = [o for o in orders if o.customer_id == cid]
        returned = [r for r in features["returns"] if r["customer_id"] == cid]
        lines = _retain(own, ((r["order_id"], r["order_item_id"], r["product_variant_id"], r["purchase_type"], r["quantity"])
                              for r in returned), True)
        b, _sources = behavioral_profile(lines, recipes, datetime.fromisoformat(query["cutoff"]), cfg)
        candidates = [{"ingredient_id": str(i), "code": names[i], "behavior": b.get(i, 0), "prior": prior.get(i, 0),
                       "score": min(1., .85 * b.get(i, 0) + .15 * prior.get(i, 0)),
                       "relevant": str(i) in preferred[cid]} for i in names]
        candidates.sort(key=lambda r: (-r["score"], -r["behavior"], r["ingredient_id"]))
        top5 = candidates[:5]
        for r in top5:
            counts["top5_slots"] += 1
            if not r["relevant"]:
                counts["irrelevant_slots"] += 1
                if r["behavior"] == 0:
                    counts["irrelevant_prior_only_slots"] += 1
        if len(examples) < 3:
            examples.append({"customer_id": cid, "top5": top5,
                             "relevant_missed": [r for r in candidates[5:] if r["relevant"]]})
    output = {"window": "validation_only", "customers": len(validation), "counts": dict(counts), "examples": examples,
              "weights_changed": False, "proposed_policy_not_implemented":
              "Review evidence-backed initial candidates when adequate retained history exists; preserve pair-supported selected mode and explicit prior fallback when evidence is insufficient. Validate on a new untouched cohort before promotion."}
    (HERE / "evidence/ingredient_diagnosis.json").write_text(json.dumps(output, indent=2), encoding="utf-8")
    print(json.dumps({"customers": len(validation), "counts": dict(counts)}))


if __name__ == "__main__":
    main()
