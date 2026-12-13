"""Create an isolated, deterministic tea demo; never writes to any database.

Latent preferences and labels are not exported to the inference feature document.
Source identities are reused as provenance, with a separate demo UUID namespace.
"""
from collections import Counter
from datetime import datetime, timedelta
from decimal import Decimal
from itertools import combinations
import hashlib
import json
from pathlib import Path
import random
from uuid import NAMESPACE_URL, uuid5

HERE = Path(__file__).resolve().parent
DATA = HERE / "dataset"
SEED = 20261208
DATASET = "HVTRA-DEMO-READINESS-V1"
TRAIN_END = "2026-10-31T23:59:59"
CATALOG_AT = "2026-09-30T00:00:00"
GROUPS = (
    ("GREEN", "Green tea and light floral", "BTXMC-KG-39", ("NLM00001", "ING-SEN-BACH-DIEP", "ING-HOA-CUC-KHO", "LBHSK-KG-33", "CVTLSK-KG-40")),
    ("OOLONG", "Oolong and aromatic blends", "TOKT-G-08", ("HMTSK-KG-31", "NLM00002", "CDS-G-72", "DMSK-KG-27", "VBK-G-78")),
    ("BLACK", "Black tea and warming citrus", "HTTD-KG-10", ("NHHSK-KG-43", "TDVCB-G-22", "VQSK-KG-16", "GLS-G-52", "CVTLSK-KG-40")),
    ("WHITE", "White tea and gentle flowers", "BBHNC-G-71", ("NHHSK-KG-43", "HMTSK-KG-31", "NLM00002", "KTDSK-KG-17", "HOHK-G-75")),
    ("PUER", "Fermented tea and roasted notes", "LPNC-G-53", ("ING-HOA-CUC-KHO", "VQK-G-59", "GLR-KG-14", "GLS-G-52", "VQSK-KG-16")),
    ("HERBAL", "Rooibos and herbal fruit", "RDK-G-77", ("LBHSK-KG-33", "DBGK-G-76", "CVTLSK-KG-40", "GLS-G-52", "TDTLSK-KG-13")),
)


def uid(value):
    return str(uuid5(NAMESPACE_URL, DATASET + ":" + value))


def dump(path, data):
    path.write_bytes((json.dumps(data, indent=2, ensure_ascii=False, sort_keys=True) + "\n").encode("utf-8"))


def file_hash(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def combo_key(members):
    return "+".join(sorted(members))


def main():
    DATA.mkdir(exist_ok=True)
    source = json.loads((HERE / "evidence/live_inputs.local.json").read_text(encoding="utf-8"))
    catalog = source["Catalog"]["tables"]
    ing_source = {r["ingredient_code"]: r for r in catalog["ingredients"] if not r["is_deleted"]}
    source_products = sorted((r for r in catalog["products"] if r["product_code"].startswith("TRA-B20-")), key=lambda r: r["product_code"])
    source_customers = sorted(source["Customer"]["tables"]["customers"], key=lambda r: r["customer_code"])
    rng = random.Random(SEED)
    ingredients, products, boms = {}, [], []
    groups, compatibility = {}, set()
    unit_id = uid("unit:g")
    for number, (group, description, base_code, adjunct_codes) in enumerate(GROUPS):
        codes = (base_code, *adjunct_codes)
        ids = []
        for code in codes:
            original = ing_source[code]
            identity = uid("ingredient:" + original["id"])
            ids.append(identity)
            ingredients[identity] = {"id": identity, "ingredient_code": "DEMO-" + code,
                                     "name": original["name"], "source_catalog_id": original["id"],
                                     "source_kind": "SIMULATED_DEMO", "unit_id": unit_id, "unit_symbol": "g",
                                     "status": "ACTIVE", "type": 1, "retail_price_per_unit": "1.50"}
        base, *adjuncts = ids
        groups[group] = {"description": description, "base": base, "members": ids}
        # Independent recipe design: a tea base with one/two additions, not synthetic hit counts.
        member_sets = [(base, a) for a in adjuncts]
        member_sets += [(base, adjuncts[j], adjuncts[(j + 1) % 5]) for j in range(5)]
        for members in member_sets:
            compatibility.update(tuple(sorted(pair)) for pair in combinations(members, 2))
        for j, members in enumerate(member_sets):
            original = source_products[(number * 8 + j) % len(source_products)]
            pid, vid = uid("product:" + group + ":" + str(j)), uid("variant:" + group + ":" + str(j))
            amounts = ({members[0]: "8", members[1]: "2"} if len(members) == 2 else
                       {members[0]: "8", members[1]: "1", members[2]: "1"})
            # Products are newly designed blends. Original product ID is inspiration only, not a false recipe claim.
            names = [ingredients[i]["name"] for i in members]
            product = {"id": pid, "variant_id": vid, "product_code": "DEMO-" + group + "-" + str(j + 1).zfill(2),
                       "name": "Demo " + group + " - " + " / ".join(names), "category_code": "DEMO-" + group,
                       "sensory": {"TEA_TYPE": [group], "FLAVOR": ["FLORAL" if j % 2 == 0 else "CITRUS"],
                                   "BITTERNESS": ["LOW" if group in ("WHITE", "HERBAL") else "MEDIUM"]},
                       "status": "ACTIVE", "sellable": True, "price": "45000.00",
                       "source_catalog_inspiration_id": original["id"],
                       "source_kind": "SIMULATED_DEMO", "available_at": CATALOG_AT,
                       "preparation_code": "DEMO_DRY_BLEND", "composition_revision": 1}
            products.append(product)
            boms.append({"variant_id": vid, "product_id": pid, "grams": amounts,
                         "source_kind": "SIMULATED_DEMO", "available_at": CATALOG_AT})

    customers, surveys, orders, returns = [], [], [], []
    labels, heldout_orders, heldout_returns, roster = [], [], [], []
    product_map = {p["id"]: p for p in products}
    bom_map = {r["product_id"]: r for r in boms}
    for group_number, (group, *_rest) in enumerate(GROUPS):
        own = [p for p in products if p["category_code"] == "DEMO-" + group]
        for index in range(12):
            sequence = 12 * group_number + index
            cid = uid("customer:" + str(sequence))
            original = source_customers[sequence % len(source_customers)]
            # Six validation and six test customers per cohort; all contribute October TRAIN only.
            window = "validation" if index < 6 else "test"
            cutoff = "2026-11-01T00:00:00" if window == "validation" else "2026-11-15T00:00:00"
            customers.append({"id": cid, "customer_code": "DEMO-" + str(sequence + 1).zfill(3),
                              "source_customer_id": original["id"], "source_kind": "SIMULATED_DEMO", "status": "ACTIVE"})
            roster.append({"customer_id": cid, "window": window, "cutoff": cutoff, "cohort": group})
            # Some surveys are incomplete and some have a mistaken tea-type response; labels retain latent taste.
            declared = GROUPS[(group_number + 1) % 6][0] if index == 10 else group
            hard = {} if index in (2, 8) else {"TEA_TYPE": [declared]}
            soft = {"FLAVOR": {"FLORAL" if index % 2 == 0 else "CITRUS": 2}, "TEA_TYPE": {declared: 3}}
            surveys.append({"customer_id": cid, "hard": hard, "soft": soft, "submitted_at": "2026-09-30T12:00:00",
                            "taxonomy_version": "HVTRA-DEMO-V1", "source_kind": "SIMULATED_DEMO"})
            shuffled = own[:]
            rng.shuffle(shuffled)
            seen = shuffled[:6]
            # One individual aversion is not encoded by group membership or leaked to the recommender.
            disliked = groups[group]["members"][1 + (index % 5)] if index % 3 == 0 else None
            # Keep curiosity/accidental purchase and a fully returned line in the feature history.
            for n in range(10):
                product = seen[n % 6]
                if n == 9 and index % 4 == 0:
                    product = next(p for p in products if p["category_code"] == "DEMO-" + GROUPS[(group_number + 1) % 6][0])
                at = datetime(2026, 10, 1) + timedelta(days=n * 3, minutes=sequence)
                oid, lid = uid("order:" + cid + ":" + str(n)), uid("line:" + cid + ":" + str(n))
                quantity = str(1 + rng.randrange(3))
                line = {"order_item_id": lid, "product_id": product["id"], "product_variant_id": product["variant_id"],
                        "quantity": quantity, "purchase_type": "PRODUCT"}
                orders.append({"id": oid, "customer_id": cid, "occurred_at": at.isoformat(),
                               "observed_at": (at + timedelta(seconds=2)).isoformat(), "status": "COMPLETED",
                               "payment_status": "PAID", "lines": [line], "source_kind": "SIMULATED_DEMO"})
                if n == 9 and index % 4 == 0:
                    returns.append({"return_item_id": uid("return:" + lid), "order_id": oid,
                                    "customer_id": cid, "order_item_id": lid, "product_variant_id": product["variant_id"],
                                    "quantity": quantity, "reason": "CHANGE_OF_MIND", "purchase_type": "PRODUCT",
                                    "occurred_at": (at + timedelta(hours=1)).isoformat(),
                                    "observed_at": (at + timedelta(hours=1, seconds=2)).isoformat()})
                elif n == 8 and index % 4 == 1:
                    returns.append({"return_item_id": uid("return:" + lid), "order_id": oid,
                                    "customer_id": cid, "order_item_id": lid, "product_variant_id": product["variant_id"],
                                    "quantity": "1", "reason": "DAMAGED", "purchase_type": "PRODUCT",
                                    "occurred_at": (at + timedelta(hours=1)).isoformat(),
                                    "observed_at": (at + timedelta(hours=1, seconds=2)).isoformat()})
            for n in range(2):
                recipe = bom_map[seen[(index + n) % len(seen)]["id"]]
                at = datetime(2026, 10, 26 + n, 16, sequence % 60)
                oid = uid("bundleorder:" + cid + ":" + str(n))
                line = {"order_item_id": uid("bundleline:" + oid), "product_id": None,
                        "product_variant_id": uid("custom-bundle-variant"), "purchase_type": "CUSTOM_BUNDLE", "quantity": "1",
                        "components": [{"ingredient_id": i, "quantity": q, "unit": "g"} for i, q in recipe["grams"].items()]}
                orders.append({"id": oid, "customer_id": cid, "occurred_at": at.isoformat(),
                               "observed_at": (at + timedelta(seconds=2)).isoformat(), "status": "COMPLETED",
                               "payment_status": "PAID", "lines": [line], "source_kind": "SIMULATED_DEMO"})

            allowed = set(groups[group]["members"]) - ({disliked} if disliked else set())
            relevant_products = {p["id"] for p in own if set(bom_map[p["id"]]["grams"]) <= allowed}
            # Independent simulated assessor rubric: preferred tea family, no individual aversion,
            # a base present, all members accepted, and every pair from the recipe design whitelist.
            relevant_combos = []
            for size in (2, 3, 4):
                for members in combinations(sorted(allowed), size):
                    if (groups[group]["base"] in members
                            and all(tuple(sorted(pair)) in compatibility for pair in combinations(members, 2))):
                        relevant_combos.append(combo_key(members))
            labels.append({"customer_id": cid, "preferred_group": group, "disliked_ingredient": disliked,
                           "relevant_products": sorted(relevant_products), "relevant_ingredients": sorted(allowed),
                           "relevant_combinations": sorted(relevant_combos), "assessor": "SIMULATED_LATENT_PREFERENCE_RUBRIC"})
            # Future orders use their own RNG stream, never model output. No future row goes into features.json.
            future_rng = random.Random(SEED + 10000 + sequence)
            acceptable = sorted(relevant_products)
            future_rng.shuffle(acceptable)
            for n, pid in enumerate(acceptable[:6]):
                at = datetime.fromisoformat(cutoff) + timedelta(days=n + 1, hours=10)
                product, recipe = product_map[pid], bom_map[pid]
                oid, lid = uid("heldoutorder:" + cid + ":" + str(n)), uid("heldoutline:" + cid + ":" + str(n))
                heldout_orders.append({"id": oid, "customer_id": cid, "occurred_at": at.isoformat(),
                                       "observed_at": (at + timedelta(seconds=2)).isoformat(), "status": "COMPLETED",
                                       "payment_status": "PAID", "lines": [{"order_item_id": lid, "product_id": pid,
                                        "product_variant_id": product["variant_id"], "quantity": "1", "purchase_type": "PRODUCT"}],
                                       "components_for_evaluation_only": recipe["grams"], "source_kind": "SIMULATED_DEMO"})
            if index % 6 == 0 and acceptable:
                target = next(x for x in heldout_orders if x["customer_id"] == cid)
                line = target["lines"][0]
                at = datetime.fromisoformat(target["occurred_at"]) + timedelta(hours=2)
                heldout_returns.append({"customer_id": cid, "order_id": target["id"], "order_item_id": line["order_item_id"],
                                        "product_id": line["product_id"], "quantity": "1", "reason": "CHANGE_OF_MIND",
                                        "occurred_at": at.isoformat(), "observed_at": (at + timedelta(seconds=2)).isoformat()})

    stock = [{"ingredient_id": i, "unit_id": unit_id, "branch_id": uid("branch"), "location_type": "WAREHOUSE",
              "batch_status": "AVAILABLE", "expires_at": "2027-06-01", "available_grams": "50000",
              "observed_at": TRAIN_END} for i in sorted(ingredients)]
    contract = {"dataset_id": DATASET, "source_kind": "SIMULATED_DEMO", "seed": SEED, "train_end": TRAIN_END,
                "created_at_is_not_event_time": True, "shared_db_writes": False,
                "inference_inputs": "features.json only; no latent preferences, labels, future interactions or roster cohort",
                "algorithm_policy": "Unmodified serving scoring functions, default weights; no test-based selection",
                "primary_relevance": "Independent deterministic simulated preference rubric; not human validation or observed purchase accuracy",
                "combination_relevance": "Unordered exact ingredient-ID set in the independently enumerated acceptable sets; base required, no disliked members, every pair on design compatibility whitelist; quantities unassessed",
                "secondary_relevance": "Retained unique future purchases; Ingredient uses union of future BOM members, Combination uses exact future BOM sets",
                "metrics": ["Precision@5", "Recall@5", "NDCG@5", "MAP@5", "HitRate@5", "Coverage"],
                "precision_denominator": 5, "map_denominator": "min(5, number of relevant items)",
                "empty_truth": "INSUFFICIENT_DATA, keep count; never assign perfect or zero metric",
                "coverage": "unique recommended entities / fixed pre-cutoff domain universe; combos use all size-2..4 retail ingredient sets, including sets outside generator pool",
                "windows": {"validation": "2026-11-01; first 6 members per cohort", "test": "2026-11-15; other 6 members per cohort"}}
    dump(DATA / "protocol.json", contract)
    features = {"dataset_id": DATASET, "source_kind": "SIMULATED_DEMO", "train_end": TRAIN_END,
                "catalog_at": CATALOG_AT, "ingredients": list(ingredients.values()), "products": products, "boms": boms,
                "customers": customers, "surveys": surveys, "orders": orders, "returns": returns,
                "stock": stock, "units": [{"id": unit_id, "symbol": "g", "type": "WEIGHT"}],
                "custom_bundle_variant_id": uid("custom-bundle-variant"), "branch_id": uid("branch")}
    dump(DATA / "features.json", features)
    dump(DATA / "labels.json", {"preferences": labels, "future_orders": heldout_orders, "future_returns": heldout_returns})
    dump(DATA / "roster.json", roster)
    manifest = {"dataset_id": DATASET, "source_kind": "SIMULATED_DEMO", "counts": {
        "customers": len(customers), "products": len(products), "variants": len(products) + 1,
        "ingredients": len(ingredients), "boms": len(boms), "distinct_bom_member_sets": len({combo_key(r["grams"]) for r in boms}),
        "train_orders": len(orders), "train_returns": len(returns), "train_custom_bundle_orders": 2 * len(customers),
        "future_orders": len(heldout_orders), "future_returns": len(heldout_returns),
        "validation_customers": sum(r["window"] == "validation" for r in roster), "test_customers": sum(r["window"] == "test" for r in roster)},
        "sha256": {p.name: file_hash(p) for p in (DATA / "protocol.json", DATA / "features.json", DATA / "labels.json", DATA / "roster.json")}}
    dump(DATA / "manifest.json", manifest)
    print(json.dumps(manifest, indent=2))


if __name__ == "__main__":
    main()
