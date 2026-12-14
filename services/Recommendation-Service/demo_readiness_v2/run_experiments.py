"""Validation-only selection; holdout release is a separate CLI stage."""
import argparse
from copy import deepcopy
from pathlib import Path

from common import DEFAULT_OUTPUT, V1, NAMES, PROTOCOLS, guard_v1, read, sha, utc_now, write
from engine import BASELINE, Engine
from evaluation import evaluate, stable_minimum, flow_rows


def baseline(output):
    guard_v1(output)
    features = read(output / "dataset/features.json")
    queries = read(output / "dataset/validation_queries.json")
    engine = Engine(features)
    predictions = engine.predict(queries, BASELINE)
    write(output / "evidence/validation_baseline_predictions.json", predictions)
    result = evaluate(engine, predictions, read(output / "dataset/validation_labels.json"), queries)
    write(output / "evidence/validation_baseline.json", result)
    # V1 opportunity-level bounds use unchanged V1 data and algorithms. V1 test is already used.
    old_features = read(V1 / "dataset/features.json")
    old_queries = read(V1 / "dataset/roster.json")
    for q in old_queries:
        q.setdefault("block", "UNSPECIFIED")
    old_engine = Engine(old_features)
    old = evaluate(old_engine, old_engine.predict(old_queries, BASELINE), read(V1 / "dataset/labels.json"), old_queries)
    write(output / "evidence/v1_oracle_opportunities.json", old)
    for r in result["summaries"]:
        print({"protocol": r["protocol"], "flow": r["recommendation"], "precision": r["metrics"]["Precision@5"],
               "oracle": r["oracle"]["mean_precision_at_5"], "blocks": r["block_precision_at_5"]}, flush=True)


def candidate(key, **changes):
    return {**deepcopy(BASELINE), **changes, "key": key}


def quality(result, flows):
    rows = [r for r in result["summaries"] if r["recommendation"] in flows]
    precision = [r["metrics"]["Precision@5"] or 0 for r in rows]
    return (min(precision), sum(r["metrics"]["NDCG@5"] or 0 for r in rows) / len(rows))


def optimize(output):
    guard_v1(output)
    engine = Engine(read(output / "dataset/features.json"))
    queries = read(output / "dataset/validation_queries.json")
    labels = read(output / "dataset/validation_labels.json")
    initial = read(output / "evidence/validation_baseline.json")
    # Search stages/ablations are persisted before running the candidate experiments.
    configs = [candidate("EVIDENCE_FIRST", policy="evidence_first"),
               candidate("EVIDENCE_NO_PADDING", policy="evidence_without_padding"),
               candidate("SQRT_SHARE", policy="evidence_first", normalization="sqrt_share"),
               candidate("PRESENCE_SHARE", policy="evidence_first", normalization="presence_share"),
               candidate("INITIAL_90_10", policy="evidence_first", initial_weights=[.90, .10]),
               candidate("INITIAL_95_05", policy="evidence_first", initial_weights=[.95, .05]),
               candidate("SELECTED_70_25_05", policy="evidence_first", selected_weights=[.70, .25, .05]),
               candidate("SELECTED_60_35_05", policy="evidence_first", selected_weights=[.60, .35, .05]),
               candidate("QUANTITY_CAP_1", policy="evidence_first", quantity_cap=1),
               candidate("RECENCY_30", policy="evidence_first", half_life=30),
               candidate("DIRECT_RELIABILITY_1", policy="evidence_first", direct_weight=1.),
               candidate("PAIR_OBSERVED", policy="evidence_first", combo_policy="all_pairs_observed")]
    product_configs = [candidate("EXPLORE_TASTE_55", explore_weights=[.55, .35, .10]),
                       candidate("EXPLORE_AFFINITY_55", explore_weights=[.35, .55, .10]),
                       candidate("EXPLORE_NO_POP", explore_weights=[.50, .50, .00]),
                       candidate("TASTE_RETAINED_TIE", taste_tie="retained"),
                       candidate("FAMILIAR_BEHAVIOR_75", familiar_weights=[.75, .25]),
                       candidate("FAMILIAR_TASTE_50", familiar_weights=[.50, .50])]
    write(output / "EXPERIMENT_SEARCH_PLAN.json", {"created_at_utc": utc_now(), "ingredient_candidates": configs,
                "product_candidates_if_baseline_not_stable": product_configs,
                "selection": "First stable minimum config in stage order; additional Ingredient ablations verify B2/B3 only, not a pursuit of higher precision",
                "stable_minimum": "Both relevance protocols >=0.60 overall and in predeclared customer blocks A/B",
                "holdout_used_for_selection": False})
    results, summaries = {"V1_BASELINE": initial}, []
    ingredient_flows = ("Personalized Ingredient", "Ingredient Combination", "Ingredient Interactive", "Combination Interactive")
    winner = deepcopy(BASELINE)
    already_met = stable_minimum(initial, ingredient_flows)
    for config in configs:
        predictions = engine.predict(queries, config)
        result = evaluate(engine, predictions, labels, queries)
        results[config["key"]] = result
        summaries.append({"config": config, "summaries": [r for r in result["summaries"] if r["recommendation"] in ingredient_flows]})
        if not already_met and stable_minimum(result, ingredient_flows):
            winner, already_met = deepcopy(config), True
        print({"candidate": config["key"], "ingredient_worst_protocol": quality(result, ("Personalized Ingredient",))[0],
               "selected": winner["key"]}, flush=True)
    if not already_met:
        winner = max([BASELINE, *configs], key=lambda c: quality(results[c["key"]], ingredient_flows))
    # Preserve each baseline product flow once both protocol/block minimums are met.
    selected = deepcopy(winner)
    selected["key"] = "V2_VALIDATION_SELECTED"
    product_selection = {}
    for flow, field in (("EXPLORE", "explore_weights"), ("Taste Level 1", "taste_tie"), ("FAMILIAR", "familiar_weights")):
        if stable_minimum(initial, (flow,)):
            product_selection[flow] = {"key": "V1_BASELINE", "reason": "Minimum already met; no further optimization"}
            continue
        relevant_configs = [c for c in product_configs if c[field] != BASELINE[field]]
        best, chosen = BASELINE, None
        for config in relevant_configs:
            result = evaluate(engine, engine.predict(queries, config), labels, queries)
            results[config["key"]] = result
            summaries.append({"config": config, "summaries": flow_rows(result, flow)})
            if quality(result, (flow,)) > quality(results[best["key"]], (flow,)):
                best = config
            print({"candidate": config["key"], "flow": flow, "worst_protocol": quality(result, (flow,))[0]}, flush=True)
            if stable_minimum(result, (flow,)):
                chosen = config
                break
        chosen = chosen or best
        selected[field] = chosen[field]
        product_selection[flow] = {"key": chosen["key"], "stable_minimum_met": stable_minimum(results[chosen["key"]], (flow,))}
    validation_predictions = engine.predict(queries, selected)
    validation_result = evaluate(engine, validation_predictions, labels, queries)
    write(output / "evidence/validation_experiments.json", summaries)
    write(output / "evidence/validation_selected_predictions.json", validation_predictions)
    write(output / "evidence/validation_selected.json", validation_result)
    freeze = {"config": selected, "selected_at_utc": utc_now(), "ingredient_selected_from": winner["key"],
              "product_selection": product_selection,
              "validation_stable_minimum_all_five": stable_minimum(validation_result, NAMES),
              "holdout_labels_opened": False, "dataset_manifest_sha256": sha(output / "DEMO_DATASET_MANIFEST.json"),
              "validation_labels_sha256": sha(output / "dataset/validation_labels.json"),
              "algorithm_source_sha256": {name: sha(Path(__file__).parent / name) for name in ("engine.py", "common.py", "evaluation.py", "specification.py", "run_experiments.py")}}
    write(output / "FROZEN_CONFIGURATION.json", freeze)
    print({"frozen_config": selected, "validation_stable_minimum_all_five": freeze["validation_stable_minimum_all_five"]}, flush=True)


def holdout(output):
    guard_v1(output)
    frozen = read(output / "FROZEN_CONFIGURATION.json")
    for name, checksum in frozen["algorithm_source_sha256"].items():
        if sha(Path(__file__).parent / name) != checksum:
            raise ValueError("SCORING_OR_EVALUATION_CODE_CHANGED_AFTER_SELECTION")
    if sha(output / "DEMO_DATASET_MANIFEST.json") != frozen["dataset_manifest_sha256"]:
        raise ValueError("DATASET_MANIFEST_CHANGED")
    features = read(output / "dataset/features.json")
    manifest = read(output / "DEMO_DATASET_MANIFEST.json")
    for name in ("features.json", "holdout_queries.json"):
        if sha(output / "dataset" / name) != manifest["sha256"][name]:
            raise ValueError("FROZEN_HOLDOUT_INPUT_CHANGED")
    engine, queries = Engine(features), read(output / "dataset/holdout_queries.json")
    baseline_predictions = engine.predict(queries, BASELINE)
    candidate_predictions = engine.predict(queries, frozen["config"])
    hashes = {"baseline": write(output / "evidence/holdout_baseline_predictions.json", baseline_predictions),
              "candidate": write(output / "evidence/holdout_candidate_predictions.json", candidate_predictions)}
    write(output / "PREDICTION_FREEZE.json", {"created_at_utc": utc_now(), "prediction_sha256": hashes,
                "configuration_sha256": sha(output / "FROZEN_CONFIGURATION.json"), "holdout_labels_opened": False})
    # This is the first read of holdout labels in the benchmark workflow.
    if sha(output / "dataset/holdout_labels.json") != manifest["sha256"]["holdout_labels.json"]:
        raise ValueError("SEALED_LABELS_CHANGED")
    labels = read(output / "dataset/holdout_labels.json", release_holdout=True)
    baseline_result = evaluate(engine, baseline_predictions, labels, queries)
    candidate_result = evaluate(engine, candidate_predictions, labels, queries)
    write(output / "evidence/holdout_baseline.json", baseline_result)
    write(output / "evidence/holdout_candidate.json", candidate_result)
    write(output / "HOLDOUT_RELEASE.json", {"released_at_utc": utc_now(), "prediction_freeze_sha256": sha(output / "PREDICTION_FREEZE.json"),
                "holdout_labels_sha256": sha(output / "dataset/holdout_labels.json"), "no_post_holdout_selection": True})
    for r in candidate_result["summaries"]:
        print({"protocol": r["protocol"], "flow": r["recommendation"], "precision": r["metrics"]["Precision@5"],
               "oracle": r["oracle"]["mean_precision_at_5"], "blocks": r["block_precision_at_5"]}, flush=True)
    print({"holdout_point_target_all_five": all(r["metrics"]["Precision@5"] is not None and r["metrics"]["Precision@5"] >= .60 - 1e-12
               for r in candidate_result["summaries"] if r["recommendation"] in NAMES),
           "holdout_block_stability_all_five": stable_minimum(candidate_result, NAMES)}, flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("stage", choices=["baseline", "optimize", "holdout"])
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    args = parser.parse_args()
    {"baseline": baseline, "optimize": optimize, "holdout": holdout}[args.stage](args.output)
