"""Offline adapters around the application's actual matching/scoring functions.

Candidates are never activated by production routing. No label object is accepted.
"""
from collections import Counter
from copy import deepcopy
from dataclasses import replace
from datetime import datetime, timezone
from decimal import Decimal
from itertools import combinations
from math import sqrt
from types import SimpleNamespace as Obj
from uuid import UUID

from common import combo_key
from predict_demo import prepare, projection
from app.core.settings import Settings
from app.recommendation.taste_rules import rank_variants, maximum_points
from app.recommendation.taste_ranking_features import eligible_products, level2_hybrid_scores, ranking_features
from app.recommendation.v1_model import normalize_scores
from app.repositories.explore_history_repository import build_history
from app.repositories.ingredient_history_repository import _retain
from app.schemas.ingredient_recommendation import IngredientRecommendations
from app.schemas.taste_recommendation import TastePreviewRequest
from app.service.explore_recommendation_service import _baseline_scores, _taste_compatibility_score
from app.service.ingredient_combination import analyze_bom_sizes, combination_candidate_pool, generate_combinations, rank_combinations
from app.service.ingredient_recommendation_service import (
    IngredientRecommendationService, behavioral_profile, build_catalog_signals, direct_grams, selected_pair_scores,
)
from app.service.personalized_taste_features import ProductTasteFeatures, TasteFeatureBatch, _variant_features
from app.service.taste_recommendation_service import normalize_criteria, preview_taste

BASELINE = {"key": "V1_BASELINE", "policy": "score", "normalization": "gram_share", "initial_weights": [.85, .15],
            "selected_weights": [.65, .25, .10], "combo_policy": "unrestricted", "taste_tie": "uuid",
            "explore_weights": [.45, .40, .15], "familiar_weights": [.65, .35]}


def settings(config):
    return Settings(_env_file=None, mysql_user="offline", mysql_password="offline",
                    ingredient_initial_weights=tuple(config["initial_weights"]),
                    ingredient_selected_weights=tuple(config["selected_weights"]),
                    ingredient_proxy_weight=config.get("proxy_weight", 1.), ingredient_direct_weight=config.get("direct_weight", 1.5),
                    ingredient_recency_half_life_days=config.get("half_life", 60),
                    ingredient_retained_quantity_cap=config.get("quantity_cap", 5),
                    ingredient_min_pair_boms=2, ingredient_combo_min_size=2, ingredient_combo_max_size=4,
                    ingredient_combo_bundle_limit=10, ingredient_combo_candidate_pool_size=12, ingredient_combo_seed_count=10,
                    ingredient_combo_min_relevant_boms=3, ingredient_combo_size_plausibility=.6,
                    ingredient_combo_max_recommended_sizes=3)


class Engine:
    def __init__(self, features):
        if any(k in features for k in ("preferences", "future_orders", "future_returns", "labels")):
            raise ValueError("LABELS_NOT_ALLOWED_IN_INFERENCE")
        self.f = features
        self.products, self.recipes, self.receipts, self.artifact, self.popularity = prepare(features)
        self.catalog = {p.product_id: p for p in self.products}
        profiled = {**features, "products": [p for p in features["products"] if p.get("profile_ready", True)]}
        self.view, self.rankable, self.taxonomy = projection(profiled)
        self.variants = {p["variant_id"]: p["id"] for p in features["products"]
                         if (p["sellable"] and p["status"] == "ACTIVE" and Decimal(p["price"]) >= 0
                             and Decimal(p.get("inventory_available", "1")) > 0)}
        self.surveys = {s["customer_id"]: s for s in features["surveys"]}
        self.retail = {UUID(i["id"]): Obj(ingredientCode=i["ingredient_code"], name=i["name"], unitId=UUID(i["unit_id"]),
                                         unitSymbol=i["unit_symbol"], retailPricePerUnit=Decimal(i["retail_price_per_unit"]))
                       for i in features["ingredients"] if i["type"] == 1 and i["status"] == "ACTIVE" and Decimal(i["retail_price_per_unit"]) > 0}
        self.prior, self.neighbors = build_catalog_signals(self.recipes.values(), 2)
        self.raw_pairs = set()
        for recipe in self.recipes.values():
            self.raw_pairs.update(frozenset(pair) for pair in combinations(recipe.grams, 2))
        self.context_cache, self.behavior_cache = {}, {}

    def stock(self, cutoff):
        return {UUID(s["ingredient_id"]): Decimal(s["available_grams"]) for s in self.f["stock"]
                if (UUID(s["ingredient_id"]) in self.retail and Decimal(s["available_grams"]) >= Decimal(".001")
                    and s["branch_id"] == self.f["branch_id"] and s["location_type"] == "WAREHOUSE"
                    and s["batch_status"] == "AVAILABLE" and datetime.fromisoformat(s["expires_at"]).date() >= cutoff.date()
                    and UUID(s["unit_id"]) == self.retail[UUID(s["ingredient_id"])].unitId)}

    def context(self, query):
        key = query["customer_id"], query["cutoff"]
        if key in self.context_cache:
            return self.context_cache[key]
        cid, cutoff = key[0], datetime.fromisoformat(key[1])
        if cutoff <= datetime.fromisoformat(self.f["train_end"]):
            raise ValueError("QUERY_PRECEDES_FEATURE_FREEZE")
        own = [r for r in self.receipts if r.customer_id == cid]
        returned = [r for r in self.f["returns"] if r["customer_id"] == cid]
        bought = {l["product_id"] for o in own for l in o.lines if l["purchase_type"] == "PRODUCT"}
        history = build_history(cid, ((o.id, o.occurred_at, o.evidence_hash, o.lines) for o in own), bought,
                                ((r["return_item_id"], r["order_id"], r["order_item_id"], r["product_variant_id"], r["quantity"], r["reason"])
                                 for r in returned if r["purchase_type"] == "PRODUCT"))
        retained = _retain(own, ((r["order_id"], r["order_item_id"], r["product_variant_id"], r["purchase_type"], r["quantity"])
                                 for r in returned), True)
        s = self.surveys[cid]
        request = TastePreviewRequest(taxonomyVersion="HVTRA-DEMO-V1", taxonomySha256=self.taxonomy,
                    preparationCode="DEMO_DRY_BLEND", requestSequence=1,
                    hardGroups=[{"attribute": a, "allowedValues": v} for a, v in s["hard"].items()],
                    softGroups=[{"attribute": a, "priorities": [{"value": v, "weight": w} for v, w in values.items()]}
                                for a, values in s["soft"].items()])
        criteria = normalize_criteria(request, self.taxonomy)
        taste = TasteFeatureBatch("TASTE_FEATURE_READY", products={r.product.id: ProductTasteFeatures("AVAILABLE", (_variant_features(r, criteria),))
                                                                  for r in self.rankable})
        content, cf = self.artifact.components(history.product_counts)
        stock = self.stock(cutoff)
        result = Obj(query=query, cid=cid, cutoff=cutoff, history=history, retained=retained, request=request,
                     criteria=criteria, taste=taste, stock=stock, content=content, cf=cf,
                     ingredient_orders=len({r.order_id for r in retained if r.quantity > 0 and (r.purchase_type == "PRODUCT" or r.components)}))
        self.context_cache[key] = result
        return result

    def behavior(self, ctx, config):
        cfg = settings(config)
        key = (ctx.cid, ctx.cutoff, config["normalization"], cfg.ingredient_proxy_weight, cfg.ingredient_direct_weight,
               cfg.ingredient_recency_half_life_days, cfg.ingredient_retained_quantity_cap)
        if key in self.behavior_cache:
            return self.behavior_cache[key]
        norm = config["normalization"]
        recipes, lines = self.recipes, ctx.retained
        if norm != "gram_share":
            # Feature-only transform: raw physical BOMs and labels remain untouched.
            transform = (lambda amounts: {i: Decimal(str(sqrt(float(q)))) for i, q in amounts.items()}) if norm == "sqrt_share" else (lambda amounts: dict.fromkeys(amounts, Decimal(1)))
            recipes = {v: Obj(row=r.row, grams=transform(r.grams)) for v, r in self.recipes.items()}
            lines = [replace(l, components=tuple({"ingredient_id": str(i), "quantity": str(q), "unit": "g"}
                                                for i, q in transform(direct_grams(l)).items()))
                     if l.purchase_type == "CUSTOM_BUNDLE" else l for l in lines]
        result = behavioral_profile(lines, recipes, ctx.cutoff, cfg)
        self.behavior_cache[key] = result
        return result

    def product(self, ctx, mode, config):
        ids = eligible_products(mode, set(self.variants.values()), ctx.history) & self.catalog.keys()
        candidates = {pid: self.catalog[pid] for pid in sorted(ids)}
        if ctx.history.valid_order_count < 5 or not candidates:
            return [], sorted(ids)
        hybrid, _ = level2_hybrid_scores(ctx.content, ctx.cf, tuple(candidates))
        rows = {pid: ranking_features(p, ctx.history, ctx.cutoff.replace(tzinfo=timezone.utc), hybrid[pid],
                                      ctx.content.get(pid, 0), ctx.cf.get(pid, 0), ctx.taste,
                                      {v for v, product in self.variants.items() if product == pid}) for pid, p in candidates.items()}
        pop = normalize_scores({pid: self.popularity[pid] for pid in candidates if pid in self.popularity})
        args = dict(mode=mode, catalog_by_id=self.catalog, candidates=candidates, history=ctx.history, rows=rows)
        original = _baseline_scores(**args, taste=ctx.taste, popularity=pop)
        if mode == "EXPLORE":
            no_taste = _baseline_scores(**args, taste=TasteFeatureBatch("SURVEY_MISSING"), popularity={})
            weights = config["explore_weights"]
            scores = {pid: weights[0] * _taste_compatibility_score(row, True) + weights[1] * no_taste[pid] / .75
                           + weights[2] * pop.get(pid, 0) for pid, row in rows.items()}
            if weights == BASELINE["explore_weights"]:
                assert all(abs(scores[p] - original[p]) < 1e-12 for p in scores)
                scores = original
        else:
            behavior = _baseline_scores(**args, taste=TasteFeatureBatch("SURVEY_MISSING"), popularity=pop)
            weights = config["familiar_weights"]
            scores = {pid: weights[0] * behavior[pid] + weights[1] * _taste_compatibility_score(row, True) for pid, row in rows.items()}
            if weights == BASELINE["familiar_weights"]:
                assert all(abs(scores[p] - original[p]) < 1e-12 for p in scores)
                scores = original
        return [{"id": p, "score": scores[p]} for p in sorted(scores, key=lambda p: (-scores[p], p))[:5]], sorted(ids)

    def ingredients(self, ctx, config, selected):
        cfg = settings(config)
        b, sources = self.behavior(ctx, config)
        empty = IngredientRecommendations(customerId=UUID(ctx.cid), validOrderCount=ctx.ingredient_orders, status="INSUFFICIENT_VALID_ORDERS")
        if ctx.ingredient_orders < 5:
            return [], [], [], {"behavior": b, "combo_candidates": []}
        service = IngredientRecommendationService(cfg)
        result = service._rank_with_combinations(empty, 5, selected, self.retail, ctx.stock, b, sources,
                                                  self.prior, self.neighbors, tuple(self.recipes.values()))
        pair = selected_pair_scores(self.neighbors, selected)
        all_items = service._rank(empty, len(ctx.stock), selected, self.retail,
                                  {i: q for i, q in ctx.stock.items() if i not in selected}, b, sources, self.prior, pair).items
        if config["policy"] != "score":
            def supported(item):
                return item.behavioralScore > 0 or (bool(selected) and item.pairScore > 0)
            all_items.sort(key=lambda item: (not supported(item), -item.finalScore, -item.behavioralScore, -item.pairScore, item.ingredientId))
            if config["policy"] == "evidence_without_padding":
                all_items = [item for item in all_items if supported(item)]
        initial = {i: min(1., cfg.ingredient_initial_weights[0] * b.get(i, 0) + cfg.ingredient_initial_weights[1] * self.prior.get(i, 0)) for i in ctx.stock}
        pool = combination_candidate_pool(initial, selected, self.neighbors, pool_limit=cfg.ingredient_combo_candidate_pool_size,
                                          pair_weight=cfg.ingredient_selected_weights[1])
        analysis = analyze_bom_sizes((r.grams for r in self.recipes.values()), pool, available_count=len(pool), selected_count=len(selected), settings=cfg)
        generated = list(generate_combinations(pool, selected, self.neighbors, analysis.sizes,
                                               pool_limit=cfg.ingredient_combo_candidate_pool_size, pair_weight=cfg.ingredient_selected_weights[1]))
        if config["combo_policy"] == "all_pairs_observed":
            generated = [members for members in generated if all(frozenset(pair) in self.raw_pairs for pair in combinations(members, 2))]
        ranked = rank_combinations(generated, b, self.prior, self.neighbors, analysis.sizes,
                                   weights=cfg.ingredient_selected_weights, limit=5, selected=frozenset(selected))
        combos = [{"id": combo_key(r.ingredient_ids), "score": r.final_score} for r in ranked]
        if config["combo_policy"] == "unrestricted":
            assert combos == [{"id": combo_key(r.ingredientIds), "score": r.finalScore} for r in result.combinations]
        return ([{"id": str(r.ingredientId), "score": r.finalScore, "behavior": r.behavioralScore, "pair": r.pairScore}
                 for r in all_items[:5]], combos, sorted(map(str, ctx.stock.keys() - selected)),
                {"behavior": b, "combo_candidates": [combo_key(m) for m in generated]})

    def predict(self, queries, config):
        out = []
        for query in queries:
            ctx = self.context(query)
            common = {k: query[k] for k in ("customer_id", "window", "cutoff", "block") if k in query}
            matches = rank_variants(tuple(r for r in self.rankable if r.variant.id in self.variants), ctx.criteria)
            l1 = preview_taste(ctx.request, lambda: self.view, lambda ids: set(ids) & self.variants.keys())
            taste_items = [{"id": r.productId, "score": float(r.score)} for r in l1.items]
            if config.get("taste_tie") == "retained":
                matches.sort(key=lambda r: (-r.points, -ctx.history.product_counts.get(r.candidate.product.id, 0), r.candidate.product.id))
                taste_items = [{"id": r.candidate.product.id, "score": r.points / maximum_points(ctx.criteria)} for r in matches[:5]]
            out.append(common | {"recommendation": "Taste Level 1", "items": taste_items,
                                 "candidate_ids": sorted({r.candidate.product.id for r in matches})})
            for mode in ("EXPLORE", "FAMILIAR"):
                items, candidates = self.product(ctx, mode, config)
                out.append(common | {"recommendation": mode, "items": items, "candidate_ids": candidates})
            for selected, ingredient_name, combo_name in ((set(), "Personalized Ingredient", "Ingredient Combination"),
                                                         (set(map(UUID, query.get("selectedIngredientIds", []))), "Ingredient Interactive", "Combination Interactive")):
                items, combos, candidates, meta = self.ingredients(ctx, config, selected)
                out.append(common | {"recommendation": ingredient_name, "items": items, "candidate_ids": candidates,
                                     "selected_ids": sorted(map(str, selected))})
                out.append(common | {"recommendation": combo_name, "items": combos, "candidate_ids": meta["combo_candidates"],
                                     "selected_ids": sorted(map(str, selected))})
        return out
