"""Attach held-out labels only AFTER verifying the independent prediction freeze."""
from collections import defaultdict
from dataclasses import asdict
from math import comb, fsum
import hashlib
import json
from pathlib import Path
import sys

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
from offline_benchmark.metrics.ranking_metrics import ranking_metrics

METRICS = ("Precision@5", "Recall@5", "NDCG@5", "MAP@5", "HitRate@5", "Coverage")
NAMES = ("Taste Level 1", "EXPLORE", "FAMILIAR", "Personalized Ingredient", "Ingredient Combination")


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def combo_key(members):
    return "+".join(sorted(members))


def main():
    evidence, dataset = HERE / "evidence", HERE / "dataset"
    freeze = json.loads((evidence / "prediction_freeze.json").read_text(encoding="utf-8"))
    prediction_path = evidence / "demo_predictions.json"
    if sha(prediction_path) != freeze["sha256"]:
        raise ValueError("Predictions changed before evaluation")
    if any(sha(HERE.parent / name) != checksum for name, checksum in freeze["scoring_source_sha256"].items()):
        raise ValueError("Serving scoring source changed after inference")
    if sha(HERE / "predict_demo.py") != freeze["adapter_source_sha256"]:
        raise ValueError("Offline adapter changed after inference")
    manifest = json.loads((dataset / "manifest.json").read_text(encoding="utf-8"))
    if any(sha(dataset / name) != checksum for name, checksum in manifest["sha256"].items()):
        raise ValueError("Dataset changed before evaluation")
    if manifest["sha256"]["features.json"] != freeze["features_sha256"] or manifest["sha256"]["protocol.json"] != freeze["protocol_sha256"]:
        raise ValueError("Inference and evaluator use different feature/protocol versions")
    predictions = json.loads(prediction_path.read_text(encoding="utf-8"))
    labels = json.loads((dataset / "labels.json").read_text(encoding="utf-8"))
    features = json.loads((dataset / "features.json").read_text(encoding="utf-8"))
    preferred = {r["customer_id"]: r for r in labels["preferences"]}
    future_products, future_ingredients, future_combos = defaultdict(set), defaultdict(set), defaultdict(set)
    returned = {r["order_item_id"] for r in labels["future_returns"]}
    for order in labels["future_orders"]:
        for line in order["lines"]:
            if line["order_item_id"] in returned:
                continue
            cid = order["customer_id"]
            future_products[cid].add(line["product_id"])
            members = order["components_for_evaluation_only"]
            future_ingredients[cid].update(members)
            future_combos[cid].add(combo_key(members))
    domains = {n: len(features["products"]) for n in NAMES}
    domains["Personalized Ingredient"] = len(features["ingredients"])
    domains["Ingredient Combination"] = sum(comb(len(features["ingredients"]), size) for size in (2, 3, 4))
    rows, panels = [], []
    identities = set()
    for row in predictions:
        key = row["customer_id"], row["window"], row["recommendation"]
        if key in identities:
            raise ValueError("Repeated evaluation opportunity")
        identities.add(key)
        ranked = tuple(r["id"] for r in row["items"])
        n, cid = row["recommendation"], row["customer_id"]
        if n in ("EXPLORE", "FAMILIAR"):
            if not set(ranked) <= set(row["candidate_ids"]) or row["valid_order_count"] < 5:
                raise ValueError("Invalid Level 2 candidate/eligibility")
        for protocol in ("SIMULATED_PREFERENCE_JUDGEMENTS", "SIMULATED_FUTURE_PURCHASES"):
            if protocol == "SIMULATED_PREFERENCE_JUDGEMENTS":
                field = ("relevant_ingredients" if n == "Personalized Ingredient" else
                         "relevant_combinations" if n == "Ingredient Combination" else "relevant_products")
                truth = set(preferred[cid][field])
            else:
                truth = (future_ingredients[cid] if n == "Personalized Ingredient" else
                         future_combos[cid] if n == "Ingredient Combination" else future_products[cid])
            if n in ("EXPLORE", "FAMILIAR"):
                truth = truth & set(row["candidate_ids"])
            truth = tuple(sorted(truth))
            metrics = None
            if truth:
                m = asdict(ranking_metrics(ranked, truth))
                metrics = dict(zip(METRICS[:4], (m["precision_at_5"], m["recall_at_5"], m["ndcg_at_5"], m["ap_at_5"])))
                metrics["HitRate@5"] = float(bool(set(ranked) & set(truth)))
            rows.append({"customer_id": cid, "window": row["window"], "recommendation": n,
                         "protocol": protocol, "truth": truth, "ranked": ranked,
                         "status": "EVALUATED" if truth else "INSUFFICIENT_DATA", "metrics": metrics})
    for protocol in ("SIMULATED_PREFERENCE_JUDGEMENTS", "SIMULATED_FUTURE_PURCHASES"):
        for window in ("validation", "test"):
            summaries = []
            for name in NAMES:
                subset = [r for r in rows if r["recommendation"] == name and r["window"] == window and r["protocol"] == protocol]
                valid = [r for r in subset if r["metrics"] is not None]
                metrics = {m: fsum(r["metrics"][m] for r in valid) / len(valid) if valid else None for m in METRICS[:5]}
                metrics["Coverage"] = len({i for r in subset for i in r["ranked"]}) / domains[name]
                summaries.append({"recommendation": name, "status": "SIMULATED_MEASURED" if valid else "INSUFFICIENT_DATA",
                                  "opportunities": len(subset), "evaluated_opportunities": len(valid),
                                  "empty_truth_opportunities": len(subset) - len(valid),
                                  "coverage_universe": domains[name], "metrics": metrics,
                                  "precision_target_met": metrics["Precision@5"] is not None and metrics["Precision@5"] >= .6})
            panels.append({"protocol": protocol, "window": window, "recommendations": summaries})
    workbench = {"dataset_id": manifest["dataset_id"], "source_kind": "SIMULATED_DEMO",
                 "prediction_sha256": freeze["sha256"], "labels_sha256": manifest["sha256"]["labels.json"],
                 "human_judged": False, "live_system_acceptance": False, "panels": panels,
                 "limitations": ["Controlled synthetic cohorts with explicit simulated preferences; not real-user quality",
                                 "No learned demo/reranker model activation and no shared DB changes",
                                 "Combo relevance is ingredient-set only, not gram-ratio or safety/recipe approval",
                                 "Fixed frozen scenario windows; no hyperparameter or test-set tuning performed"]}
    (evidence / "demo_workbench.json").write_text(json.dumps(workbench, indent=2), encoding="utf-8")
    (evidence / "demo_evaluation_rows.json").write_text(json.dumps(rows, indent=2), encoding="utf-8")
    if sha(prediction_path) != freeze["sha256"]:
        raise ValueError("Predictions changed during evaluation")
    for panel in panels:
        print(panel["protocol"], panel["window"])
        for r in panel["recommendations"]:
            print(json.dumps({"name": r["recommendation"], "opportunities": r["evaluated_opportunities"],
                              "metrics": r["metrics"], "target_met": r["precision_target_met"]}))


if __name__ == "__main__":
    main()
