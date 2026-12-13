"""Materialize service ownership and cross-service IDs for fixture review, not SQL import.

Records are logical demo fixtures, not executable inserts or forged signed events.
Mandatory auditing, taxonomy/composition digests, IAM actors and real HMAC transport
must be supplied by the owning services if a later isolated runtime is provisioned.
"""
from collections import Counter
from decimal import Decimal
import json
from pathlib import Path
from uuid import NAMESPACE_URL, uuid5

HERE = Path(__file__).resolve().parent


def identity(value):
    return str(uuid5(NAMESPACE_URL, "HVTRA-DEMO-READINESS-V1:fixture:" + value))


def main():
    features = json.loads((HERE / "dataset/features.json").read_text(encoding="utf-8"))
    labels = json.loads((HERE / "dataset/labels.json").read_text(encoding="utf-8"))
    customers = {x["id"] for x in features["customers"]}
    products = {x["id"]: x for x in features["products"]}
    ingredients = {x["id"]: x for x in features["ingredients"]}
    all_orders = features["orders"] + labels["future_orders"]
    all_returns = features["returns"] + labels["future_returns"]
    bundles = {db: {} for db in ("catalog_db", "customer_db", "order_db", "inventory_db", "payment_db", "recommend_app")}
    bundles["catalog_db"] = {"commercial_products": features["products"], "ingredients": features["ingredients"],
                              "bom_compositions_in_grams": features["boms"], "units": features["units"],
                              "custom_bundle_variant": {"id": features["custom_bundle_variant_id"],
                                                         "product_id": identity("custom-bundle-product"), "sku": "CUSTOM-BUNDLE"},
                              "taste_profiles": [{"variant_id": p["variant_id"], "values_json": p["sensory"],
                                                   "source_method": "SIMULATED_DEMO", "approval_kind": "SIMULATED_ONLY"}
                                                  for p in features["products"]]}
    bundles["customer_db"] = {"customers": features["customers"], "taste_surveys": features["surveys"]}
    order_rows, line_rows, component_rows, payments, receipt_rows, events = [], [], [], [], [], []
    unit_price = {p["variant_id"]: Decimal(p["price"]) for p in products.values()}
    unit_price[features["custom_bundle_variant_id"]] = Decimal("15.00")
    price_by_line, original_by_line = {}, {}
    returned_by_line = Counter()
    for returned in all_returns:
        returned_by_line[returned["order_item_id"]] += Decimal(returned["quantity"])
    for order in all_orders:
        if order["customer_id"] not in customers:
            raise ValueError("Order customer has no owner fixture")
        amount, refund = Decimal(0), Decimal(0)
        for line in order["lines"]:
            variant, pid = line["product_variant_id"], line["product_id"]
            if line["purchase_type"] == "PRODUCT" and products[pid]["variant_id"] != variant:
                raise ValueError("Order Product/Variant identity mismatch")
            quantity, price = Decimal(line["quantity"]), unit_price[variant]
            price_by_line[line["order_item_id"]] = price
            original_by_line[line["order_item_id"]] = line
            if returned_by_line[line["order_item_id"]] > quantity:
                raise ValueError("Returns exceed purchased quantity")
            amount += price * quantity
            refund += price * returned_by_line[line["order_item_id"]]
            line_rows.append({"id": line["order_item_id"], "order_id": order["id"], "product_variant_id": variant,
                              "item_type": line["purchase_type"], "quantity": str(quantity),
                              "actual_unit_price": str(price), "line_total": str(price * quantity)})
            for component in line.get("components", []):
                ingredient = ingredients[component["ingredient_id"]]
                component_rows.append({"id": identity(line["order_item_id"] + ingredient["id"]),
                                       "order_item_id": line["order_item_id"], "ingredient_id": ingredient["id"],
                                       "ingredient_code_snapshot": ingredient["ingredient_code"],
                                       "quantity": component["quantity"], "unit_snapshot": component["unit"]})
            if line["purchase_type"] == "PRODUCT":
                events.append({"id": identity("purchase:" + line["order_item_id"]), "customer_id": order["customer_id"],
                               "order_id": order["id"], "order_item_id": line["order_item_id"], "product_id": pid,
                               "product_variant_id": variant, "event_type": "PURCHASE", "quantity": str(quantity),
                               "event_time": order["occurred_at"], "created_at": order["observed_at"]})
        status = "REFUNDED" if refund == amount else "PARTIALLY_REFUNDED" if refund else "PAID"
        order_rows.append({"id": order["id"], "customer_id": order["customer_id"], "branch_id": features["branch_id"],
                           "status": "COMPLETED", "payment_status": status,
                           "final_amount": str(amount), "paid_amount": str(amount), "sold_at": order["occurred_at"]})
        payments.append({"id": identity("payment:" + order["id"]), "order_id": order["id"],
                         "customer_id": order["customer_id"], "status": status,
                         "amount_required": str(amount), "amount_paid": str(amount), "amount_refunded": str(refund)})
        receipt_rows.append({"id": order["id"], "source_event_id": identity("completion:" + order["id"]),
                             "customer_id": order["customer_id"], "occurred_at": order["occurred_at"],
                             "observed_at": order["observed_at"], "lines": order["lines"],
                             "transport_verification": "NOT_CREATED_LOGICAL_FIXTURE_ONLY"})
    return_rows = []
    for returned in all_returns:
        line = original_by_line[returned["order_item_id"]]
        return_rows.append({"id": identity("return:" + returned["order_item_id"]), "order_id": returned["order_id"],
                            "order_item_id": returned["order_item_id"], "customer_id": returned["customer_id"],
                            "quantity": returned["quantity"], "reason": returned["reason"], "status": "COMPLETED"})
        if line["purchase_type"] == "PRODUCT":
            events.append({"id": identity("return-event:" + returned["order_item_id"]),
                           "customer_id": returned["customer_id"], "order_id": returned["order_id"],
                           "order_item_id": returned["order_item_id"], "product_id": line["product_id"],
                           "product_variant_id": line["product_variant_id"], "event_type": "RETURN",
                           "quantity": returned["quantity"], "return_reason": returned["reason"],
                           "event_time": returned["occurred_at"], "created_at": returned["observed_at"]})
    bundles["order_db"] = {"orders": order_rows, "order_items": line_rows,
                            "order_item_components": component_rows, "completed_returns_logical": return_rows}
    bundles["payment_db"] = {"payments": payments}
    bundles["inventory_db"] = {"warehouse_ingredient_availability_snapshots": features["stock"],
                                "finished_variant_availability": [{"product_variant_id": p["variant_id"],
                                                                    "available_quantity": "500", "observed_at": features["train_end"]}
                                                                   for p in products.values()]}
    bundles["recommend_app"] = {"report_purchase_orders": receipt_rows, "interaction_events": events,
                                 "return_lines_logical": return_rows, "products": features["products"],
                                 "ingredients": features["ingredients"], "taste_profiles_source": "catalog_db"}
    result = {"dataset_id": features["dataset_id"], "source_kind": "SIMULATED_DEMO",
              "format": "LOGICAL_SERVICE_FIXTURES_NOT_SQL_OR_SIGNED_TRANSPORT",
              "not_database_import_ready": True, "shared_database_write_authorized": False,
              "future_records_present": True, "inference_must_never_read_this_file": True,
              "services": bundles}
    output = HERE / "dataset/service_fixtures.json"
    output.write_bytes((json.dumps(result, ensure_ascii=False, indent=2) + "\n").encode("utf-8"))
    print(json.dumps({"file": output.name, "services": {db: {t: len(rows) for t, rows in tables.items()
                                                               if isinstance(rows, list)} for db, tables in bundles.items()}}))


if __name__ == "__main__":
    main()
