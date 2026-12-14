"""Score FEATURES ONLY with existing serving code; freeze before reading labels.

This is an in-memory adapter, not HTTP/auth/Kafka/Flyway/browser acceptance.
"""
from collections import Counter
from concurrent.futures import Future
from datetime import datetime, timezone
from decimal import Decimal
import hashlib
import json
from pathlib import Path
import sys
from types import SimpleNamespace as Obj
from uuid import UUID

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
SCORING_SOURCES = (
    "app/service/taste_recommendation_service.py", "app/recommendation/taste_rules.py",
    "app/service/explore_recommendation_service.py", "app/recommendation/taste_ranking_features.py",
    "app/recommendation/v1_model.py", "app/service/ingredient_recommendation_service.py",
    "app/service/ingredient_combination.py", "app/service/personalized_taste_features.py",
    "app/repositories/explore_history_repository.py", "app/repositories/ingredient_history_repository.py",
)

from app.core.settings import Settings
from app.recommendation.taste_ranking_features import MIN_VALID_ORDERS, eligible_products
from app.recommendation.v1_model import CatalogProduct, PurchaseCount, build_artifact
from app.repositories.explore_history_repository import build_history
from app.repositories.ingredient_history_repository import _retain
from app.schemas.ingredient_recommendation import IngredientRecommendations
from app.schemas.taste_recommendation import TastePreviewRequest
from app.service.evidence_fingerprint import fingerprint
from app.service.explore_recommendation_service import ExploreRecommendationService
from app.service.ingredient_recommendation_service import (
    IngredientRecommendationService, behavioral_profile, build_catalog_signals,
)
from app.service.personalized_taste_features import (
    ProductTasteFeatures, TasteFeatureBatch, _variant_features,
)
from app.service.taste_catalog_sync_service import RankableVariant
from app.service.taste_recommendation_service import normalize_criteria, preview_taste


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def dt(value):
    return datetime.fromisoformat(value)


def combo_key(members):
    return "+".join(sorted(map(str, members)))


class ImmediateIO:
    @staticmethod
    def submit(fn, *args):
        future = Future()
        try:
            future.set_result(fn(*args))
        except Exception as exc:
            future.set_exception(exc)
        return future


def prepare(features):
    cutoff = dt(features["train_end"])
    for collection in (features["orders"], features["returns"]):
        if any(dt(r[key]) > cutoff for r in collection for key in ("occurred_at", "observed_at")):
            raise ValueError("Future purchase/return in feature inputs")
    if any(dt(s["submitted_at"]) > cutoff for s in features["surveys"]):
        raise ValueError("Future survey in features")
    if any(dt(p["available_at"]) > cutoff for p in features["products"]):
        raise ValueError("Future product in features")
    if any(dt(b["available_at"]) > cutoff for b in features["boms"]):
        raise ValueError("Future BOM in features")
    if any(dt(s["observed_at"]) > cutoff for s in features["stock"]):
        raise ValueError("Future stock in features")
    if any(k in features for k in ("preferences", "labels", "future_orders", "future_returns")):
        raise ValueError("Labels in feature document")
    recipes = {UUID(b["variant_id"]): Obj(
        grams={UUID(i): Decimal(q) for i, q in b["grams"].items()},
        row=Obj(productId=UUID(b["product_id"]), compositionSha256=fingerprint(b["grams"]))) for b in features["boms"]}
    bom_by_product = {b["product_id"]: b for b in features["boms"]}
    ingredients = {r["id"]: r for r in features["ingredients"]}
    products = tuple(sorted((CatalogProduct(
        p["id"], p["product_code"], p["name"], p["category_code"],
        tuple(sorted(ingredients[i]["ingredient_code"] for i in bom_by_product[p["id"]]["grams"])))
        for p in features["products"] if p["status"] == "ACTIVE"), key=lambda p: p.product_id))
    counts, popularity = Counter(), Counter()
    receipts = []
    for raw in features["orders"]:
        order = Obj(**raw)
        order.occurred_at = dt(raw["occurred_at"])
        order.evidence_hash = fingerprint({"customer_id": order.customer_id,
                                           "occurred_at": order.occurred_at.isoformat(), "lines": order.lines})
        receipts.append(order)
        for line in order.lines:
            if line["purchase_type"] == "PRODUCT":
                counts[order.customer_id, line["product_id"]] += 1
                popularity[line["product_id"]] += 1
    artifact = build_artifact(products, tuple(PurchaseCount(c, p, n) for (c, p), n in sorted(counts.items())))
    return products, recipes, tuple(receipts), artifact, popularity


def projection(features):
    rows = []
    attributes = {}
    for p in features["products"]:
        for attr, values in p["sensory"].items():
            attributes.setdefault(attr, set()).update(values)
    manifest = {"attributes": [{"attributeCode": a, "label": a, "selectionKind": "ENUM_MULTI",
                                 "maxSelections": 1, "values": [{"valueCode": v, "label": v} for v in sorted(values)]}
                                for a, values in sorted(attributes.items())]}
    taxonomy_hash = fingerprint(manifest)
    for p in features["products"]:
        profile = Obj(id=p["variant_id"], profileRevision=1, compositionRevision=1,
                      compositionSha256=fingerprint(p), preparationCode=p["preparation_code"],
                      preparationSha256=fingerprint({"method": p["preparation_code"]}),
                      profileSha256=fingerprint(p["sensory"]), taxonomyVersion="HVTRA-DEMO-V1",
                      taxonomySha256=taxonomy_hash, sensoryValues=p["sensory"])
        rows.append(RankableVariant(Obj(id=p["id"], name=p["name"]),
                                   Obj(id=p["variant_id"], name=p["name"], sku=p["product_code"]), profile))
    view = Obj(status="READY", payload=Obj(taxonomies=[Obj(versionCode="HVTRA-DEMO-V1", manifestSha256=taxonomy_hash,
                                                         manifest=manifest)]), supported_taxonomies=("HVTRA-DEMO-V1",),
               projection_revision=1, source_read_at=dt(features["catalog_at"]).replace(tzinfo=timezone.utc),
               consultation_variants=lambda version, preparation: tuple(rows))
    return view, tuple(rows), taxonomy_hash


def infer(features, roster):
    products, recipes, receipts, artifact, popularity = prepare(features)
    view, rankable, taxonomy_hash = projection(features)
    variants = {p["variant_id"]: p["id"] for p in features["products"] if p["sellable"] and p["status"] == "ACTIVE"}
    surveys = {s["customer_id"]: s for s in features["surveys"]}
    # Constructor values take precedence over unrelated shell environment overrides.
    cfg = Settings(_env_file=None, mysql_user="isolated-no-db", mysql_password="isolated-no-db",
                   ingredient_initial_weights=(.85, .15), ingredient_selected_weights=(.65, .25, .10),
                   ingredient_proxy_weight=1., ingredient_direct_weight=1.5,
                   ingredient_retained_quantity_cap=5, ingredient_recency_half_life_days=60.,
                   ingredient_min_pair_boms=2, ingredient_combo_min_size=2, ingredient_combo_max_size=4,
                   ingredient_combo_bundle_limit=10, ingredient_combo_candidate_pool_size=12,
                   ingredient_combo_seed_count=10, ingredient_combo_min_relevant_boms=3,
                   ingredient_combo_size_plausibility=.60, ingredient_combo_max_recommended_sizes=3)
    retail = {UUID(i["id"]): Obj(ingredientCode=i["ingredient_code"], name=i["name"], unitId=UUID(i["unit_id"]),
                                 unitSymbol=i["unit_symbol"], retailPricePerUnit=Decimal(i["retail_price_per_unit"]))
              for i in features["ingredients"] if i["type"] == 1 and i["status"] == "ACTIVE" and Decimal(i["retail_price_per_unit"]) > 0}
    prior, neighbors = build_catalog_signals(recipes.values(), cfg.ingredient_min_pair_boms)
    predictions = []
    for query in roster:
        cid, cutoff = query["customer_id"], dt(query["cutoff"])
        if cutoff <= dt(features["train_end"]):
            raise ValueError("Query precedes feature freeze")
        stock = {UUID(s["ingredient_id"]): Decimal(s["available_grams"]) for s in features["stock"]
                 if (UUID(s["ingredient_id"]) in retail and Decimal(s["available_grams"]) >= Decimal("0.001")
                     and s["location_type"] == "WAREHOUSE" and s["batch_status"] == "AVAILABLE"
                     and s["branch_id"] == features["branch_id"] and dt(s["expires_at"]).date() >= cutoff.date()
                     and UUID(s["unit_id"]) == retail[UUID(s["ingredient_id"])].unitId)}
        orders = [o for o in receipts if o.customer_id == cid]
        returns = [r for r in features["returns"] if r["customer_id"] == cid]
        bought = {line["product_id"] for o in orders for line in o.lines if line["purchase_type"] == "PRODUCT"}
        history = build_history(cid, ((o.id, o.occurred_at, o.evidence_hash, o.lines) for o in orders), bought,
                                ((r["return_item_id"], r["order_id"], r["order_item_id"], r["product_variant_id"],
                                  r["quantity"], r["reason"]) for r in returns if r["purchase_type"] == "PRODUCT"))
        survey = surveys[cid]
        request = TastePreviewRequest(
            taxonomyVersion="HVTRA-DEMO-V1", taxonomySha256=taxonomy_hash, preparationCode="DEMO_DRY_BLEND", requestSequence=1,
            hardGroups=[{"attribute": a, "allowedValues": v} for a, v in survey["hard"].items()],
            softGroups=[{"attribute": a, "priorities": [{"value": v, "weight": w} for v, w in values.items()]}
                        for a, values in survey["soft"].items()])
        criteria = normalize_criteria(request, taxonomy_hash)
        taste = TasteFeatureBatch("TASTE_FEATURE_READY", products={
            row.product.id: ProductTasteFeatures("AVAILABLE", (_variant_features(row, criteria),)) for row in rankable})
        l1 = preview_taste(request, lambda: view, lambda ids: set(ids) & variants.keys())
        common = {"customer_id": cid, "cutoff": query["cutoff"], "window": query["window"]}
        predictions.append(common | {"recommendation": "Taste Level 1", "status": l1.status,
                                      "candidate_ids": sorted(p.product_id for p in products),
                                      "items": [{"id": r.productId, "score": float(r.score)} for r in l1.items]})
        service = ExploreRecommendationService(
            Obj(load=lambda: artifact),
            history_repository=Obj(commercial_variants=lambda db: variants),
            catalog_repository=Obj(active_catalog=lambda db: products),
            taste_features=Obj(prepare=lambda *args: taste),
            availability=Obj(available_variants=lambda scoped: scoped),
            serving_inputs=Obj(io=ImmediateIO(), product_mirror=lambda db, repo: products,
                               popularity_totals=lambda db: popularity))
        for mode in ("EXPLORE", "FAMILIAR"):
            result = (service._products(None, history, 5, customer_id=cid,
                                        as_of=cutoff.replace(tzinfo=timezone.utc), familiar=mode == "FAMILIAR")
                      if history.valid_order_count >= MIN_VALID_ORDERS else None)
            predictions.append(common | {"recommendation": mode,
                "status": result.status if result else "INSUFFICIENT_VALID_ORDERS",
                "valid_order_count": history.valid_order_count,
                "candidate_ids": sorted(eligible_products(mode, set(variants.values()), history)),
                "items": [{"id": r.product_id, "score": r.score} for r in result.items] if result else []})
        retained = _retain(orders, ((r["order_id"], r["order_item_id"], r["product_variant_id"], r["purchase_type"], r["quantity"])
                                    for r in returns), True)
        ingredient_valid_orders = len({r.order_id for r in retained if r.quantity > 0 and (r.purchase_type == "PRODUCT" or r.components)})
        behavior, sources = behavioral_profile(retained, recipes, cutoff, cfg)
        response = IngredientRecommendations(customerId=UUID(cid), validOrderCount=ingredient_valid_orders,
                                             status="INSUFFICIENT_VALID_ORDERS")
        if ingredient_valid_orders >= MIN_VALID_ORDERS:
            response = IngredientRecommendationService(cfg)._rank_with_combinations(
                response, 5, set(), retail, stock, behavior, sources, prior, neighbors, tuple(recipes.values()))
        predictions.append(common | {"recommendation": "Personalized Ingredient", "status": response.status,
                                     "valid_order_count": ingredient_valid_orders,
                                     "candidate_ids": sorted(map(str, stock)),
                                     "items": [{"id": str(r.ingredientId), "score": r.finalScore} for r in response.items]})
        predictions.append(common | {"recommendation": "Ingredient Combination", "status": response.status,
                                     "valid_order_count": ingredient_valid_orders,
                                     "recommended_sizes": response.recommendedSizes,
                                     "items": [{"id": combo_key(r.ingredientIds), "score": r.finalScore}
                                               for r in response.combinations]})
    return predictions


def main():
    directory = HERE / "dataset"
    manifest = json.loads((directory / "manifest.json").read_text(encoding="utf-8"))
    # Only check the feature/protocol/roster files here. This process never opens labels.json.
    for name in ("features.json", "protocol.json", "roster.json"):
        if sha(directory / name) != manifest["sha256"][name]:
            raise ValueError("Feature/protocol/roster differs from frozen manifest")
    features = json.loads((directory / "features.json").read_text(encoding="utf-8"))
    roster = json.loads((directory / "roster.json").read_text(encoding="utf-8"))
    roster = [{k: row[k] for k in ("customer_id", "window", "cutoff")} for row in roster]
    predictions = infer(features, roster)
    raw = (json.dumps(predictions, sort_keys=True, indent=2, allow_nan=False) + "\n").encode()
    output = HERE / "evidence/demo_predictions.json"
    output.write_bytes(raw)
    freeze = {"sha256": hashlib.sha256(raw).hexdigest(), "source_kind": "SIMULATED_DEMO",
              "labels_opened_during_inference": False, "features_sha256": manifest["sha256"]["features.json"],
              "protocol_sha256": manifest["sha256"]["protocol.json"],
              "scoring_source_sha256": {name: sha(HERE.parent / name) for name in SCORING_SOURCES},
              "adapter_source_sha256": sha(Path(__file__)),
              "scope": "existing scoring + candidate/return/eligibility functions via in-memory adapters",
              "http_auth_kafka_db_browser_verified": False,
              "model_artifact_persisted_or_activated": False,
              "query_count": len(predictions), "created_at_utc": datetime.now(timezone.utc).isoformat()}
    (HERE / "evidence/prediction_freeze.json").write_text(json.dumps(freeze, indent=2), encoding="utf-8")
    print(json.dumps(freeze, indent=2))


if __name__ == "__main__":
    main()
