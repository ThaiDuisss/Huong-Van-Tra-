"""Offline acceptance probes for the benchmark boundary and fixture consistency."""
from copy import deepcopy
from datetime import datetime
import hashlib
import json
from pathlib import Path
import socket
from unittest.mock import patch

from predict_demo import infer, prepare

HERE = Path(__file__).resolve().parent


def main():
    dataset, evidence = HERE / "dataset", HERE / "evidence"
    features = json.loads((dataset / "features.json").read_text(encoding="utf-8"))
    labels = json.loads((dataset / "labels.json").read_text(encoding="utf-8"))
    roster = [{k: r[k] for k in ("customer_id", "window", "cutoff")}
              for r in json.loads((dataset / "roster.json").read_text(encoding="utf-8"))]
    expected = json.loads((evidence / "demo_predictions.json").read_text(encoding="utf-8"))
    checks = {}
    with patch.object(socket.socket, "connect", side_effect=AssertionError("Network forbidden in offline replay")):
        repeated = infer(features, roster)
        if repeated != expected:
            raise ValueError("Frozen predictions did not reproduce")
        checks["deterministic_replay_without_network"] = True
        permuted = deepcopy(features)
        for key in ("orders", "returns", "products", "ingredients", "boms", "surveys", "stock"):
            permuted[key].reverse()
        if infer(permuted, roster) != expected:
            raise ValueError("Input order changed frozen ranking")
        checks["input_permutation_invariance"] = True
    for collection, timestamp in (("orders", "observed_at"), ("returns", "observed_at"),
                                  ("surveys", "submitted_at"), ("products", "available_at"),
                                  ("boms", "available_at"), ("stock", "observed_at")):
        changed = deepcopy(features)
        changed[collection][0][timestamp] = "2027-01-01T00:00:00"
        try:
            prepare(changed)
        except ValueError:
            checks["reject_future_" + collection] = True
        else:
            raise ValueError("Future feature was accepted: " + collection)
    injected = deepcopy(features)
    injected["future_orders"] = labels["future_orders"]
    try:
        prepare(injected)
    except ValueError:
        checks["reject_label_document_as_features"] = True
    else:
        raise ValueError("Label injection was accepted")
    train_ids = {r["id"] for r in features["orders"]}
    future_ids = {r["id"] for r in labels["future_orders"]}
    if train_ids & future_ids:
        raise ValueError("A future order is in TRAIN")
    checks["whole_order_train_holdout_disjoint"] = True
    by_customer = {r["customer_id"]: r for r in roster}
    if any(datetime.fromisoformat(r["occurred_at"]) <= datetime.fromisoformat(by_customer[r["customer_id"]]["cutoff"])
           for r in labels["future_orders"] + labels["future_returns"]):
        raise ValueError("Future labels precede query cutoff")
    checks["all_labels_after_customer_cutoff"] = True
    cohorts = {window: {r["customer_id"] for r in roster if r["window"] == window} for window in ("validation", "test")}
    if cohorts["validation"] & cohorts["test"]:
        raise ValueError("Validation and test customers overlap")
    checks["validation_test_customers_disjoint"] = True
    if len({tuple(sorted(r["grams"])) for r in features["boms"]}) != len(features["boms"]):
        raise ValueError("Duplicate member sets inflate Pair Score corpus")
    checks["unique_bom_member_sets"] = True
    products = {r["id"]: r for r in features["products"]}
    ingredients = {r["id"] for r in features["ingredients"]}
    variants = {r["variant_id"] for r in features["products"]} | {features["custom_bundle_variant_id"]}
    customers = {r["id"] for r in features["customers"]}
    for order in features["orders"] + labels["future_orders"]:
        if order["customer_id"] not in customers:
            raise ValueError("Unknown customer")
        for line in order["lines"]:
            if line["product_variant_id"] not in variants:
                raise ValueError("Unknown variant")
            if line["purchase_type"] == "PRODUCT" and products[line["product_id"]]["variant_id"] != line["product_variant_id"]:
                raise ValueError("Product/variant mismatch")
            if any(r["ingredient_id"] not in ingredients for r in line.get("components", [])):
                raise ValueError("Unknown bundle ingredient")
    checks["customer_product_variant_component_identity_consistency"] = True
    fixture = json.loads((dataset / "service_fixtures.json").read_text(encoding="utf-8"))["services"]
    order_map = {r["id"]: r for r in fixture["order_db"]["orders"]}
    if any(r["order_id"] not in order_map or r["amount_paid"] != order_map[r["order_id"]]["paid_amount"]
           for r in fixture["payment_db"]["payments"]):
        raise ValueError("Order/payment mismatch")
    checks["order_payment_identity_and_amount_consistency"] = True
    output = {"status": "PASS", "checks": checks, "check_count": len(checks),
              "scope": "offline fixture/benchmark only; no database, HMAC, Kafka or UI acceptance",
              "prediction_sha256": hashlib.sha256((evidence / "demo_predictions.json").read_bytes()).hexdigest()}
    (evidence / "validation.json").write_text(json.dumps(output, indent=2), encoding="utf-8")
    print(json.dumps(output, indent=2))


if __name__ == "__main__":
    main()
