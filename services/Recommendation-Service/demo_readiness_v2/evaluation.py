"""Relevance attachment and oracle bounds; never called by scoring code."""
from collections import defaultdict
from dataclasses import asdict
from math import comb, fsum

from common import INTERACTIVE, METRICS, NAMES, PROTOCOLS, combo_key
from app.recommendation.taste_ranking_features import eligible_products
from offline_benchmark.metrics.ranking_metrics import ranking_metrics


def label_maps(labels):
    preferences = {r["customer_id"]: r for r in labels["preferences"]}
    future = {kind: defaultdict(set) for kind in ("products", "ingredients", "combinations")}
    returned = {r["order_item_id"] for r in labels["future_returns"]}
    for order in labels["future_orders"]:
        compositions = {r["order_item_id"]: r["grams"] for r in order.get("evaluation_only_compositions", [])}
        for line in order["lines"]:
            if line["order_item_id"] in returned:
                continue
            cid = order["customer_id"]
            if line.get("purchase_type", "PRODUCT") == "PRODUCT":
                future["products"][cid].add(line["product_id"])
            members = compositions.get(line["order_item_id"], order.get("components_for_evaluation_only"))
            if members is None:
                raise ValueError("Future composition evidence missing")
            future["ingredients"][cid].update(members)
            future["combinations"][cid].add(combo_key(members))
    return preferences, future


def evaluate(engine, predictions, labels, queries):
    pref, future = label_maps(labels)
    roster = {q["customer_id"]: q for q in queries}
    domains = {n: len(engine.products) for n in NAMES}
    domains.update({"Personalized Ingredient": len(engine.retail), "Ingredient Interactive": len(engine.retail),
                    "Ingredient Combination": sum(comb(len(engine.retail), s) for s in (2, 3, 4)),
                    "Combination Interactive": sum(comb(len(engine.retail), s) for s in (2, 3, 4))})
    rows = []
    for prediction in predictions:
        cid, flow = prediction["customer_id"], prediction["recommendation"]
        ctx = engine.context(roster[cid])
        selected = set(prediction.get("selected_ids", []))
        entity = "ingredients" if flow in ("Personalized Ingredient", "Ingredient Interactive") else "combinations" if flow in ("Ingredient Combination", "Combination Interactive") else "products"
        for protocol in PROTOCOLS:
            truth = set(pref[cid]["relevant_" + entity]) if protocol == PROTOCOLS[0] else set(future[entity][cid])
            if entity == "products":
                # Stock/commercial feasibility is separate from a possibly mistaken hard survey.
                truth &= set(engine.variants.values())
                if flow in ("EXPLORE", "FAMILIAR"):
                    truth &= eligible_products(flow, set(engine.variants.values()), ctx.history)
            elif entity == "ingredients":
                truth &= set(map(str, ctx.stock))
                truth -= selected
            else:
                stock = set(map(str, ctx.stock))
                truth = {key for key in truth if (set(key.split("+")) <= stock and selected <= set(key.split("+"))
                                                   and len(key.split("+")) > len(selected) and 2 <= len(key.split("+")) <= 4)}
            ranked = tuple(item["id"] for item in prediction["items"])
            if len(ranked) > 5 or len(set(ranked)) != len(ranked):
                raise ValueError("Invalid recommendation cardinality")
            candidates = set(prediction["candidate_ids"])
            if not set(ranked) <= candidates:
                raise ValueError("Prediction outside verified candidates")
            reachable = truth & candidates
            metrics = None
            if truth:
                m = asdict(ranking_metrics(ranked, tuple(sorted(truth))))
                metrics = dict(zip(METRICS[:4], (m["precision_at_5"], m["recall_at_5"], m["ndcg_at_5"], m["ap_at_5"])))
                metrics["HitRate@5"] = float(bool(set(ranked) & truth))
            rows.append({"customer_id": cid, "block": prediction.get("block", "UNSPECIFIED"), "recommendation": flow,
                         "protocol": protocol, "truth": sorted(truth), "ranked": ranked, "metrics": metrics,
                         "relevant_count": len(truth), "reachable_relevant_count": len(reachable),
                         "oracle_precision_at_5": min(5, len(reachable)) / 5,
                         "protocol_precision_ceiling_at_5": min(5, len(truth)) / 5,
                         "status": "EVALUATED" if truth else "INSUFFICIENT_DATA"})
    summaries = []
    for protocol in PROTOCOLS:
        for flow in (*NAMES, *INTERACTIVE):
            subset = [r for r in rows if r["recommendation"] == flow and r["protocol"] == protocol]
            valid = [r for r in subset if r["metrics"] is not None]
            metrics = {name: fsum(r["metrics"][name] for r in valid) / len(valid) if valid else None for name in METRICS[:5]}
            metrics["Coverage"] = len({i for r in subset for i in r["ranked"]}) / domains[flow]
            blocks = {}
            for block in ("A", "B"):
                part = [r for r in valid if r["block"] == block]
                blocks[block] = fsum(r["metrics"]["Precision@5"] for r in part) / len(part) if part else None
            summaries.append({"protocol": protocol, "recommendation": flow, "metrics": metrics,
                              "opportunities": len(subset), "evaluated_opportunities": len(valid),
                              "insufficient_data_opportunities": len(subset) - len(valid), "coverage_universe": domains[flow],
                              "block_precision_at_5": blocks,
                              "oracle": {"mean_precision_at_5": fsum(r["oracle_precision_at_5"] for r in valid) / len(valid) if valid else None,
                                         "protocol_mean_precision_ceiling_at_5": fsum(r["protocol_precision_ceiling_at_5"] for r in valid) / len(valid) if valid else None,
                                         "opportunities_with_at_least_3_reachable_relevant": sum(r["reachable_relevant_count"] >= 3 for r in valid),
                                         "opportunities_below_60_ceiling": sum(r["reachable_relevant_count"] < 3 for r in valid),
                                         "relevant_count_histogram": {str(n): sum(r["relevant_count"] == n for r in valid) for n in sorted({r["relevant_count"] for r in valid})},
                                         "reachable_count_histogram": {str(n): sum(r["reachable_relevant_count"] == n for r in valid) for n in sorted({r["reachable_relevant_count"] for r in valid})}}})
    return {"summaries": summaries, "rows": rows}


def flow_rows(evaluation, flow):
    return [r for r in evaluation["summaries"] if r["recommendation"] == flow]


def stable_minimum(evaluation, flows):
    selected = [r for r in evaluation["summaries"] if r["recommendation"] in flows]
    return bool(selected) and all(r["metrics"]["Precision@5"] is not None and r["metrics"]["Precision@5"] >= .60 - 1e-12
                                  and all(v is not None and v >= .60 - 1e-12 for v in r["block_precision_at_5"].values()) for r in selected)
