"""Freeze a new synthetic cohort, independently of any recommendation output."""
import argparse
from datetime import datetime, timedelta
from decimal import Decimal
from itertools import combinations
import random
from uuid import NAMESPACE_URL, uuid5

from common import DEFAULT_OUTPUT, V1, combo_key, read, sha, source_hashes, tree_hash, utc_now, write
from specification import SPEC
from design_dataset import GROUPS

EXTRA_ADJUNCTS = ("HMTSK-KG-31", "NHHSK-KG-43", "DMSK-KG-27", "CVTLSK-KG-40", "KTDSK-KG-17", "HOHK-G-75")


def uid(value):
    return str(uuid5(NAMESPACE_URL, SPEC["dataset_id"] + ":" + value))


def generate(output):
    write(output / "evidence/v1_preservation.json", {"files": tree_hash(V1), "production_source_files": source_hashes(), "recorded_at_utc": utc_now()})
    # Contract is persisted before any sampling; existing output cannot be overwritten.
    write(output / "DATASET_GENERATION_SPEC.json", SPEC)
    original = read(V1 / "evidence/live_inputs.local.json")["Catalog"]["tables"]
    source_ingredients = {r["ingredient_code"]: r for r in original["ingredients"] if not r["is_deleted"]}
    ingredients, products, boms, groups = {}, [], [], {}
    compatibility = set()
    for g, (name, description, base_code, adjunct_codes) in enumerate(GROUPS):
        members = []
        for code in (base_code, *adjunct_codes, EXTRA_ADJUNCTS[g]):
            source = source_ingredients[code]
            identity = uid("ingredient:" + source["id"])
            members.append(identity)
            ingredients[identity] = {"id": identity, "ingredient_code": "DEMO-V2-" + code,
                                     "source_catalog_id": source["id"], "name": source["name"],
                                     "unit_id": uid("unit:g"), "unit_symbol": "g", "type": 1,
                                     "status": "ACTIVE", "retail_price_per_unit": str(SPEC["ingredient_price_vnd_per_g"]),
                                     "source_kind": "SIMULATED_DEMO"}
        base, *adjuncts = members
        groups[name] = {"members": members, "base": base}
        designs = [(base, a) for a in adjuncts] + [(base, adjuncts[n], adjuncts[(n + 1) % 6]) for n in range(6)]
        for n, recipe in enumerate(designs):
            compatibility.update(tuple(sorted(pair)) for pair in combinations(recipe, 2))
            pid, vid = uid(f"product:{name}:{n}"), uid(f"variant:{name}:{n}")
            amounts = {recipe[0]: "80", recipe[1]: "20"} if len(recipe) == 2 else {recipe[0]: "80", recipe[1]: "10", recipe[2]: "10"}
            products.append({"id": pid, "variant_id": vid, "product_code": f"DEMO-V2-{name}-{n+1:02}",
                             "name": "Demo " + name + " / " + " / ".join(ingredients[i]["name"] for i in recipe),
                             "category_code": "DEMO-V2-" + name, "status": "ACTIVE", "sellable": True,
                             "inventory_available": "0" if n == 11 else "100",
                             "profile_ready": n != 10, "price": str(SPEC["product_price_vnd"]),
                             "sensory": {"TEA_TYPE": [name], "FLAVOR": ["FLORAL" if n % 2 == 0 else "CITRUS"],
                                         "BITTERNESS": ["LOW" if name in ("WHITE", "HERBAL") else "MEDIUM"]},
                             "available_at": SPEC["catalog_at"], "preparation_code": "DEMO_DRY_BLEND",
                             "composition_revision": 1, "source_kind": "SIMULATED_DEMO"})
            boms.append({"variant_id": vid, "product_id": pid, "grams": amounts,
                         "available_at": SPEC["catalog_at"], "source_kind": "SIMULATED_DEMO"})
    product_map, bom_map = {p["id"]: p for p in products}, {b["product_id"]: b for b in boms}
    customers, surveys, prefixes, prefix_returns = [], [], [], []
    queries = {p: [] for p in SPEC["partitions"]}
    labels = {p: {"preferences": [], "future_orders": [], "future_returns": []} for p in SPEC["partitions"]}

    def order(cid, at, selected_products, key, *, custom=False):
        oid = uid("order:" + key)
        lines, evaluations = [], []
        for n, pid in enumerate(selected_products):
            recipe, p = bom_map[pid], product_map[pid]
            line = {"order_item_id": uid(f"line:{key}:{n}"), "product_id": None if custom else pid,
                    "product_variant_id": uid("custom-bundle-variant") if custom else p["variant_id"],
                    "purchase_type": "CUSTOM_BUNDLE" if custom else "PRODUCT", "quantity": "1"}
            if custom:
                line["components"] = [{"ingredient_id": i, "ingredient_code": ingredients[i]["ingredient_code"],
                                        "quantity": q, "unit": "g"} for i, q in recipe["grams"].items()]
            lines.append(line)
            evaluations.append({"order_item_id": line["order_item_id"], "product_id": pid, "grams": recipe["grams"]})
        return {"id": oid, "customer_id": cid, "occurred_at": at.isoformat(),
                "observed_at": (at + timedelta(seconds=2)).isoformat(), "status": "COMPLETED", "payment_status": "PAID",
                "lines": lines, "evaluation_only_compositions": evaluations, "source_kind": "SIMULATED_DEMO"}

    def returned(o, line, reason):
        at = datetime.fromisoformat(o["occurred_at"]) + timedelta(hours=3)
        return {"return_item_id": uid("return:" + line["order_item_id"]), "customer_id": o["customer_id"],
                "order_id": o["id"], "order_item_id": line["order_item_id"], "product_variant_id": line["product_variant_id"],
                "purchase_type": line["purchase_type"], "quantity": line["quantity"], "reason": reason,
                "occurred_at": at.isoformat(), "observed_at": (at + timedelta(seconds=2)).isoformat()}

    for partition_number, partition in enumerate(SPEC["partitions"]):
        for g, (name, *_description) in enumerate(GROUPS):
            own = [p for p in products if p["category_code"] == "DEMO-V2-" + name]
            for n in range(SPEC["customers_per_cohort_per_partition"]):
                cid = uid(f"customer:{partition}:{name}:{n}")
                rng = random.Random(SPEC["seed"] + partition_number * 10000 + g * 100 + n)
                future_rng = random.Random(SPEC["seed"] + 1000000 + partition_number * 10000 + g * 100 + n)
                code = f"DEMO-V2-{partition[:1].upper()}-{g+1}-{n+1:02}"
                customers.append({"id": cid, "customer_code": code, "status": "ACTIVE", "source_kind": "SIMULATED_DEMO"})
                disliked = groups[name]["members"][1 + n % 6] if n % 4 == 0 else None
                allowed = set(groups[name]["members"]) - ({disliked} if disliked else set())
                accepted = {p["id"] for p in own if set(bom_map[p["id"]]["grams"]) <= allowed}
                declared = GROUPS[(g + 1) % 6][0] if n == 10 else name
                hard = {} if n in (2, 8) else {"TEA_TYPE": [declared]}
                surveys.append({"customer_id": cid, "hard": hard,
                                "soft": {"TEA_TYPE": {declared: 3}, "FLAVOR": {"FLORAL" if n % 2 == 0 else "CITRUS": 2}},
                                "submitted_at": "2026-06-15T10:00:00", "taxonomy_version": "HVTRA-DEMO-V1", "source_kind": "SIMULATED_DEMO"})
                available_primary = [p["id"] for p in own if Decimal(p["inventory_available"]) > 0]
                shuffled = available_primary[:]
                rng.shuffle(shuffled)
                seen = shuffled[:SPEC["seen_primary_products"]]
                for j in range(SPEC["prefix_product_orders"]):
                    pid = seen[j % len(seen)]
                    if j == 11 and n % 4 == 1:
                        pid = next(p["id"] for p in products if p["category_code"] == "DEMO-V2-" + GROUPS[(g + 1) % 6][0])
                    at = datetime(2026, 7, 1) + timedelta(days=j * 7, minutes=g * 12 + n)
                    o = order(cid, at, [pid], f"prefix:{cid}:{j}")
                    o.pop("evaluation_only_compositions")
                    o["lines"][0]["quantity"] = str(rng.randint(1, 3))
                    prefixes.append(o)
                    if pid not in accepted and ((pid in {p["id"] for p in own} and rng.random() < .85) or j == 11):
                        prefix_returns.append(returned(o, o["lines"][0], "CHANGE_OF_MIND"))
                    elif j == 9 and n % 6 == 1:
                        prefix_returns.append(returned(o, o["lines"][0], "DAMAGED"))
                acceptable_prefix = [p for p in seen if p in accepted] or sorted(accepted)
                for j in range(SPEC["prefix_custom_bundle_orders"]):
                    at = datetime(2026, 9, 10 + j * 5, 15, n)
                    pid = rng.choice(acceptable_prefix)
                    o = order(cid, at, [pid], f"custom-prefix:{cid}:{j}", custom=True)
                    o.pop("evaluation_only_compositions")
                    if j == 0 and n % 3 == 0:
                        for component in o["lines"][0]["components"]:
                            component["quantity"] = str(Decimal(component["quantity"]) / 1000)
                            component["unit"] = "kg"
                    prefixes.append(o)
                cutoff = SPEC["holdout_cutoff"] if partition == "holdout" else SPEC["validation_cutoff"]
                queries[partition].append({"customer_id": cid, "window": partition, "cutoff": cutoff,
                                           "block": "A" if n < 6 else "B",
                                           "selectedIngredientIds": [groups[name]["base"]]})
                relevant_combos = []
                for size in (2, 3, 4):
                    for members in combinations(sorted(allowed), size):
                        if groups[name]["base"] in members and all(tuple(sorted(pair)) in compatibility for pair in combinations(members, 2)):
                            relevant_combos.append(combo_key(members))
                labels[partition]["preferences"].append({"customer_id": cid, "cohort": name,
                                                          "relevant_products": sorted(accepted), "relevant_ingredients": sorted(allowed),
                                                          "relevant_combinations": sorted(relevant_combos),
                                                          "source_kind": "SIMULATED_LATENT_PREFERENCE"})
                preferred_available = sorted(accepted & set(available_primary))
                repeat_pool = sorted(set(seen) & set(preferred_available)) or preferred_available
                discovery_pool = sorted(set(preferred_available) - set(seen)) or preferred_available
                for j in range(SPEC["future_visits"]):
                    chosen = []
                    for repeat_choice in (True, False):
                        probability = (SPEC["first_choice_repeat_probability"] if repeat_choice else SPEC["second_choice_discovery_probability"])
                        pool = (repeat_pool if repeat_choice else discovery_pool) if future_rng.random() < probability else preferred_available
                        if future_rng.random() < SPEC["purchase_noise_probability"]:
                            pool = [p["id"] for p in products if p["id"] not in accepted and Decimal(p["inventory_available"]) > 0]
                        pool = [pid for pid in pool if pid not in chosen] or preferred_available
                        chosen.append(future_rng.choice(pool))
                    at = datetime.fromisoformat(cutoff) + timedelta(days=2 + 7 * j, hours=11)
                    o = order(cid, at, chosen, f"future:{cid}:{j}")
                    labels[partition]["future_orders"].append(o)
                    for line in o["lines"]:
                        if future_rng.random() < SPEC["future_full_return_probability"]:
                            labels[partition]["future_returns"].append(returned(o, line, "CHANGE_OF_MIND"))
                for j in range(SPEC["future_custom_bundle_visits"]):
                    at = datetime.fromisoformat(cutoff) + timedelta(days=13 + 14 * j, hours=14)
                    pid = future_rng.choice(preferred_available)
                    labels[partition]["future_orders"].append(order(cid, at, [pid], f"future-custom:{cid}:{j}", custom=True))
    # No future evaluation fields enter the feature snapshot.
    features = {"dataset_id": SPEC["dataset_id"], "source_kind": "SIMULATED_DEMO", "train_end": SPEC["train_end"],
                "catalog_at": SPEC["catalog_at"], "products": products, "boms": boms, "ingredients": list(ingredients.values()),
                "customers": customers, "surveys": surveys, "orders": prefixes, "returns": prefix_returns,
                "units": [{"id": uid("unit:g"), "symbol": "g", "type": "WEIGHT"}],
                "branch_id": uid("branch"), "custom_bundle_variant_id": uid("custom-bundle-variant"),
                "stock": [{"ingredient_id": i, "unit_id": uid("unit:g"), "branch_id": uid("branch"),
                            "location_type": "WAREHOUSE", "batch_status": "AVAILABLE", "expires_at": "2027-06-01",
                            "available_grams": "500000", "observed_at": SPEC["train_end"]} for i in sorted(ingredients)]}
    write(output / "dataset/features.json", features)
    hashes = {"features.json": sha(output / "dataset/features.json")}
    for partition in SPEC["partitions"]:
        for kind, document in (("queries", queries[partition]), ("labels", labels[partition])):
            filename = partition + "_" + kind + ".json"
            hashes[filename] = write(output / "dataset" / filename, document)
    manifest = {"dataset_id": SPEC["dataset_id"], "source_kind": "SIMULATED_DEMO", "created_at_utc": utc_now(),
                "spec_sha256": sha(output / "DATASET_GENERATION_SPEC.json"), "sha256": hashes,
                "generator_source_sha256": sha(__file__), "no_prediction_imported": True,
                "counts": {"customers": len(customers), "commercial_products": len(products), "variants_including_packaging": len(products) + 1,
                           "ingredients": len(ingredients), "bom_member_sets": len(boms), "train_orders": len(prefixes),
                           "train_returns": len(prefix_returns), "customers_per_partition": {p: len(queries[p]) for p in queries}}}
    write(output / "DEMO_DATASET_MANIFEST.json", manifest)
    print({"dataset": manifest["dataset_id"], "counts": manifest["counts"], "holdout_labels": "SEALED"})


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=__import__("pathlib").Path, default=DEFAULT_OUTPUT)
    generate(parser.parse_args().output)
