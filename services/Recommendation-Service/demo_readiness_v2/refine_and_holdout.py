"""Necessary validation-only Taste refinement, then immutable final holdout release.

The first selection freeze remains intact as an audit trail. Only validation is
used to refine an unmet flow; final selection and both prediction sets are frozen
before the first holdout-label read.
"""
import argparse
from copy import deepcopy
from pathlib import Path

from common import DEFAULT_OUTPUT, NAMES, guard_v1, read, sha, utc_now, write
from engine import BASELINE, Engine
from evaluation import evaluate, flow_rows, stable_minimum
from run_experiments import quality
from app.recommendation.taste_rules import maximum_points, rank_variants
from app.recommendation.taste_ranking_features import level2_hybrid_scores


class TasteBlendEngine(Engine):
    def predict(self, queries, config):
        predictions = super().predict(queries, config)
        alpha = config.get("taste_blend_alpha")
        if alpha is None:
            return predictions
        roster = {q["customer_id"]: q for q in queries}
        for row in predictions:
            if row["recommendation"] != "Taste Level 1":
                continue
            ctx = self.context(roster[row["customer_id"]])
            matches = rank_variants(tuple(r for r in self.rankable if r.variant.id in self.variants), ctx.criteria)
            ids = tuple(sorted({r.candidate.product.id for r in matches}))
            scores, has_signal = level2_hybrid_scores(ctx.content, ctx.cf, ids)
            if ctx.history.valid_order_count < 5 or not has_signal:
                continue  # Retain the actual rule response when personal evidence is absent.
            denominator = maximum_points(ctx.criteria)
            by_id = {r.candidate.product.id: r for r in matches}
            combined = {pid: alpha * by_id[pid].points / denominator + (1 - alpha) * scores[pid] for pid in ids}
            row["items"] = [{"id": pid, "score": combined[pid]} for pid in sorted(ids, key=lambda p: (-combined[p], p))[:5]]
        return predictions


def verify_first_freeze(output):
    guard_v1(output)
    frozen = read(output / "FROZEN_CONFIGURATION.json")
    for name, checksum in frozen["algorithm_source_sha256"].items():
        if sha(Path(__file__).parent / name) != checksum:
            raise ValueError("SOURCE_CHANGED_AFTER_FIRST_SELECTION")
    if sha(output / "DEMO_DATASET_MANIFEST.json") != frozen["dataset_manifest_sha256"]:
        raise ValueError("DATASET_CHANGED")
    return frozen


def refine(output):
    initial = verify_first_freeze(output)
    if (output / "HOLDOUT_RELEASE.json").exists():
        raise ValueError("HOLDOUT_ALREADY_USED_NO_FURTHER_SELECTION_ALLOWED")
    configs = [{**deepcopy(initial["config"]), "key": f"TASTE_BLEND_{alpha}", "taste_blend_alpha": alpha,
                "taste_tie": "uuid"} for alpha in (.9, .7, .5, .3)]
    write(output / "TASTE_VALIDATION_REFINEMENT_PLAN.json", {"created_at_utc": utc_now(), "flow": "Taste Level 1",
                "reason": "Future-purchase validation minimum not met by exact rules or retained-only tie policy",
                "candidates": configs, "hard_matching_unchanged": True,
                "components": "Actual taste matching points and actual V1 60/40 TF-IDF/item-CF hybrid; no new fitted model",
                "cold_start_fallback": "Original taste rules when fewer than five valid retained orders or no behavior signal",
                "stop_rule": "First config attaining minimum in both protocols and both validation blocks; no holdout reads"})
    engine = TasteBlendEngine(read(output / "dataset/features.json"))
    queries, labels = read(output / "dataset/validation_queries.json"), read(output / "dataset/validation_labels.json")
    previous_result = read(output / "evidence/validation_selected.json")
    selected, best_result = deepcopy(initial["config"]), previous_result
    tested = []
    for config in configs:
        result = evaluate(engine, engine.predict(queries, config), labels, queries)
        tested.append({"config": config, "summaries": flow_rows(result, "Taste Level 1")})
        if quality(result, ("Taste Level 1",)) > quality(best_result, ("Taste Level 1",)):
            selected, best_result = config, result
        print({"config": config["key"], "taste_worst_protocol_precision": quality(result, ("Taste Level 1",))[0],
               "stable_minimum": stable_minimum(result, ("Taste Level 1",))}, flush=True)
        if stable_minimum(result, ("Taste Level 1",)):
            selected, best_result = config, result
            break
    predictions = engine.predict(queries, selected)
    write(output / "evidence/taste_validation_refinement.json", tested)
    write(output / "evidence/final_validation_predictions.json", predictions)
    write(output / "evidence/final_validation.json", best_result)
    write(output / "FINAL_FROZEN_CONFIGURATION.json", {
        **initial, "config": selected, "frozen_at_utc": utc_now(),
        "first_selection_freeze_sha256": sha(output / "FROZEN_CONFIGURATION.json"),
        "refinement_source_sha256": sha(__file__), "holdout_labels_opened": False,
        "validation_stable_minimum_all_five": stable_minimum(best_result, NAMES)})
    print({"final_config": selected, "validation_stable_minimum_all_five": stable_minimum(best_result, NAMES)}, flush=True)


def holdout(output):
    verify_first_freeze(output)
    frozen = read(output / "FINAL_FROZEN_CONFIGURATION.json")
    if frozen["refinement_source_sha256"] != sha(__file__):
        raise ValueError("REFINEMENT_CODE_CHANGED_AFTER_SELECTION")
    manifest = read(output / "DEMO_DATASET_MANIFEST.json")
    for name in ("features.json", "holdout_queries.json"):
        if sha(output / "dataset" / name) != manifest["sha256"][name]:
            raise ValueError("HOLDOUT_INPUT_CHANGED")
    engine = TasteBlendEngine(read(output / "dataset/features.json"))
    queries = read(output / "dataset/holdout_queries.json")
    baseline_predictions, candidate_predictions = engine.predict(queries, BASELINE), engine.predict(queries, frozen["config"])
    hashes = {"baseline": write(output / "evidence/holdout_baseline_predictions.json", baseline_predictions),
              "candidate": write(output / "evidence/holdout_candidate_predictions.json", candidate_predictions)}
    write(output / "PREDICTION_FREEZE.json", {"created_at_utc": utc_now(), "prediction_sha256": hashes,
          "configuration_sha256": sha(output / "FINAL_FROZEN_CONFIGURATION.json"), "holdout_labels_opened": False})
    if sha(output / "dataset/holdout_labels.json") != manifest["sha256"]["holdout_labels.json"]:
        raise ValueError("SEALED_LABELS_CHANGED")
    labels = read(output / "dataset/holdout_labels.json", release_holdout=True)
    original, candidate = evaluate(engine, baseline_predictions, labels, queries), evaluate(engine, candidate_predictions, labels, queries)
    write(output / "evidence/holdout_baseline.json", original)
    write(output / "evidence/holdout_candidate.json", candidate)
    write(output / "HOLDOUT_RELEASE.json", {"released_at_utc": utc_now(), "holdout_labels_sha256": sha(output / "dataset/holdout_labels.json"),
          "prediction_freeze_sha256": sha(output / "PREDICTION_FREEZE.json"), "no_post_holdout_selection": True})
    for r in candidate["summaries"]:
        print({"protocol": r["protocol"], "flow": r["recommendation"], "precision": r["metrics"]["Precision@5"],
               "oracle": r["oracle"]["mean_precision_at_5"], "blocks": r["block_precision_at_5"]}, flush=True)
    print({"holdout_point_target_all_five": all(r["metrics"]["Precision@5"] is not None and r["metrics"]["Precision@5"] >= .60 - 1e-12
          for r in candidate["summaries"] if r["recommendation"] in NAMES), "holdout_block_stability_all_five": stable_minimum(candidate, NAMES)}, flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("stage", choices=["refine", "holdout"])
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    args = parser.parse_args()
    {"refine": refine, "holdout": holdout}[args.stage](args.output)
