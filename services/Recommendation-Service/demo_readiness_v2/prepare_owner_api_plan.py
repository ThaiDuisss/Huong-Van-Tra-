"""Prepare reviewable owning-service requests; never sends them or invents receipts.

UUID placeholders require the actual service responses and an isolated target
manifest. Requests are not import-ready until those dependencies are resolved.
"""
import argparse
from pathlib import Path

from common import DEFAULT_OUTPUT, SERVICE, V1, read, sha, write

SOURCES = (
    "Customer-Service/src/main/java/org/hvtra/customer/controller/CustomerController.java",
    "Customer-Service/src/main/java/org/hvtra/customer/constant/ApiPath.java",
    "Customer-Service/src/main/java/org/hvtra/customer/dto/request/CustomerRequest.java",
    "Customer-Service/src/main/java/org/hvtra/customer/taste/TasteSurveyController.java",
    "Customer-Service/src/main/java/org/hvtra/customer/taste/TasteSurveyDto.java",
    "Catalog-Service/src/main/java/org/hvtra/catalog/controller/UnitController.java",
    "Catalog-Service/src/main/java/org/hvtra/catalog/controller/IngredientController.java",
    "Catalog-Service/src/main/java/org/hvtra/catalog/controller/ProductController.java",
    "Catalog-Service/src/main/java/org/hvtra/catalog/controller/BomItemController.java",
    "Catalog-Service/src/main/java/org/hvtra/catalog/dto/request/ProductRequest.java",
    "Catalog-Service/src/main/java/org/hvtra/catalog/dto/request/ProductVariantRequest.java",
    "Order-Service/src/main/java/org/hvtra/orderservice/controller/OrderController.java",
    "Order-Service/src/main/java/org/hvtra/orderservice/dto/request/AddDraftOrderItemRequest.java",
    "Order-Service/src/main/java/org/hvtra/orderservice/dto/request/CheckoutDraftOrderRequest.java",
)


def ref(key):
    return "${OWNER_ID:" + key + "}"


def prepare(output):
    f = read(output / "dataset/features.json")
    taxonomies = read(V1 / "evidence/live_inputs.local.json")["Catalog"]["tables"]["taste_taxonomy_versions"]
    taxonomy = next(t for t in taxonomies if t["version_code"] == "hvtra-tea-v4")
    allowed = {a["attributeCode"]: {v["valueCode"] for v in a["values"]} for a in taxonomy["manifest"]["attributes"]}
    tea_mapping = {"GREEN": "GREEN_TEA", "OOLONG": "OOLONG", "BLACK": "BLACK_TEA",
                   "WHITE": "WHITE_TEA", "PUER": "DARK_TEA", "HERBAL": "HERBAL"}
    if not set(tea_mapping.values()) <= allowed["TEA_TYPE"]:
        raise ValueError("Unverified target taxonomy mapping")
    def value(attribute, code):
        mapped = tea_mapping.get(code, code) if attribute == "TEA_TYPE" else code
        if mapped not in allowed[attribute]:
            raise ValueError("Unverified target taste value")
        return mapped
    operations = []

    def op(key, service, method, path, body, *, prerequisites=(), headers=None):
        operations.append({"key": key, "service": service, "method": method, "path": path, "body": body,
                           "prerequisites": list(prerequisites), "headers": headers or {},
                           "execution_status": "NOT_SENT_UNRESOLVED_ISOLATED_RUNTIME"})

    op("unit:g", "Catalog-Service", "POST", "/api/catalog/units",
       {"name": "Demo V2 gram", "symbol": "g", "precisionScale": 3, "type": "WEIGHT",
        "baseUnitId": None, "conversionRate": None, "status": "ACTIVE"})
    for i in f["ingredients"]:
        op("ingredient:" + i["id"], "Catalog-Service", "POST", "/api/catalog/ingredients",
           {"name": "DEMO V2 " + i["name"], "unitId": ref("unit:g"), "type": 1, "status": "ACTIVE",
            "retailPricePerUnit": i["retail_price_per_unit"]}, prerequisites=("unit:g",))
    for p in f["products"]:
        op("product:" + p["id"], "Catalog-Service", "POST", "/api/catalog/products",
           {"categoryId": ref("category:" + p["category_code"]), "productCode": p["product_code"],
            "name": p["name"][:255], "description": "SIMULATED_DEMO; not a measured commercial sensory profile", "status": "ACTIVE", "fieldId": None},
           prerequisites=("approved_category_mapping",))
        op("variant:" + p["variant_id"], "Catalog-Service", "POST", "/api/catalog/products/" + ref("product:" + p["id"]) + "/variants",
           {"quantity": "100", "sellingPrice": p["price"], "costPrice": "15000", "unitId": ref("unit:g"),
            "inventoryPolicy": "TRACK_STOCK", "status": "ACTIVE", "barcode": None}, prerequisites=("product:" + p["id"], "unit:g"))
    for b in f["boms"]:
        op("bom:" + b["variant_id"], "Catalog-Service", "PUT", "/api/catalog/product-variants/" + ref("variant:" + b["variant_id"]) + "/bom-items",
           [{"ingredientId": ref("ingredient:" + i), "quantity": q, "unitId": ref("unit:g"), "wasteRate": "0"} for i, q in b["grams"].items()],
           prerequisites=("variant:" + b["variant_id"], "all_ingredient_owner_ids"))
    # A small live-demo roster is chosen by business role/code, not by prediction outcomes.
    demo_customers = [c for c in f["customers"] if c["customer_code"].startswith("DEMO-V2-H-") and c["customer_code"].endswith("-02")]
    for n, customer in enumerate(demo_customers):
        key = "customer:" + customer["id"]
        op(key, "Customer-Service", "POST", "/api/customer",
           {"customerCode": customer["customer_code"], "fullName": "DEMO V2 " + customer["customer_code"],
            "phone": "000000" + str(n + 1).zfill(4), "email": None, "dateOfBirth": None, "status": "ACTIVE"})
        prefix = sorted((o for o in f["orders"] if o["customer_id"] == customer["id"] and o["lines"][0]["purchase_type"] == "PRODUCT"),
                        key=lambda o: o["occurred_at"])[:5]
        for j, order in enumerate(prefix):
            line = order["lines"][0]
            draft = "draft:" + order["id"]
            op(draft, "Order-Service", "POST", "/api/orders/pos/draft/items",
               {"tenantId": ref("tenant"), "branchId": ref("branch"), "terminalId": ref("terminal"), "shiftId": ref("shift"),
                "cashierId": ref("cashier"), "customerId": ref(key), "productVariantId": ref("variant:" + line["product_variant_id"]),
                "quantity": line["quantity"], "allowBackorder": False}, prerequisites=(key, "inventory_owner_receipt_posted", "active_pos_session"))
            if j == 0:
                s = next(s for s in f["surveys"] if s["customer_id"] == customer["id"])
                criteria = {"hardGroups": [{"attribute": a, "allowedValues": [value(a, code) for code in v]} for a, v in s["hard"].items()],
                            "softGroups": [{"attribute": a, "priorities": [{"value": value(a, v), "weight": w} for v, w in values.items()]}
                                           for a, values in s["soft"].items()]}
                op("survey:" + customer["id"], "Customer-Service", "POST", "/api/customer/taste-surveys",
                   {"customerId": ref(key), "originInvoiceId": ref(draft), "taxonomyVersion": "${PUBLISHED_TAXONOMY_VERSION}",
                    "taxonomySha256": "${OWNER_COMPUTED_TAXONOMY_SHA256}", "criteria": criteria, "rawDescription": "SIMULATED_DEMO"},
                   prerequisites=(draft, "published_compatible_taxonomy"), headers={"Idempotency-Key": "${REQUEST_UUID}"})
                op("survey-submit:" + customer["id"], "Customer-Service", "POST",
                   "/api/customer/taste-surveys/" + ref("survey:" + customer["id"]) + "/submit", None,
                   prerequisites=("survey:" + customer["id"],), headers={"Idempotency-Key": "${REQUEST_UUID}", "If-Match": "${OWNER_ROW_VERSION_ETAG}"})
            op("checkout:" + order["id"], "Order-Service", "POST", "/api/orders/pos/" + ref(draft) + "/checkout",
               {"paidAmount": "${OWNER_FINAL_AMOUNT}", "paymentMethod": "CASH", "allowBackorder": False}, prerequisites=(draft,))
    result = {"format": "OWNER_API_REQUEST_PLAN_NOT_EXECUTED", "source_kind": "SIMULATED_DEMO",
              "minimum_demo_customer_count": len(demo_customers), "minimum_product_checkouts": 5 * len(demo_customers),
              "operations": operations, "no_http_requests_sent": True, "no_signed_receipts_created": True,
              "unresolved_gates": ["Isolated six-service DB/server identities and migration validation", "Published categories/taxonomy and owner-computed BOM/profile digests",
                                    "Inventory receiving and finished-product stock through owning flows", "Valid IAM/POS session and customer phone validation",
                                    "Custom bundle packing/order DTO flow and returns/QC/refund flow", "Real completion signing/CDC/consumer intake and fresh taste projection"],
              "taxonomy_reference": {"source_version": taxonomy["version_code"], "source_manifest_sha256": taxonomy["manifest_sha256"],
                                     "target_release_must_be_verified": True, "proposed_tea_type_mapping": tea_mapping,
                                     "puer_to_dark_tea_requires_owner_semantic_approval": True},
              "profile_values_proposed_for_owner_validation": {p["variant_id"]: {a: [value(a, v) for v in values] for a, values in p["sensory"].items()}
                                                               for p in f["products"]},
              "source_sha256": {p: sha(SERVICE.parent / p) for p in SOURCES}}
    write(output / "OWNING_SERVICE_API_SEED_PLAN.json", result, exclusive=False)
    print({"operations_prepared": len(operations), "minimum_live_demo_customers": len(demo_customers), "requests_sent": 0})


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    prepare(p.parse_args().output)
