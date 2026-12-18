from datetime import datetime
from decimal import Decimal
from io import BytesIO
from types import SimpleNamespace
from unittest import TestCase
from unittest.mock import Mock, patch
from uuid import UUID

from fastapi import BackgroundTasks, FastAPI, Response
from fastapi.testclient import TestClient
from openpyxl import load_workbook

from app.api.recommendations import authorize_customer, get_db, recommend_ingredients, router
from app.core.settings import Settings
from app.repositories.ingredient_history_repository import RetainedLine
from app.schemas.ingredient_recommendation import IngredientRecommendations
from app.service.ingredient_combination import analyze_bom_sizes, generate_combinations, rank_combinations
from app.service.ingredient_recommendation_service import IngredientRecommendationService
from app.service.ingredient_report_workbook import build_ingredient_workbook


class IngredientCombinationTests(TestCase):
    def setUp(self):
        self.cfg = Settings(_env_file=None, mysql_user="fixture", mysql_password="fixture")
        self.ids = [UUID(int=index) for index in range(1, 25)]
        self.a, self.b, self.c, self.d, self.e = self.ids[:5]
        self.retail = {member: SimpleNamespace(
            ingredientCode="FIXTURE", name="Fixture", unitId=UUID(int=100), unitSymbol="g",
            retailPricePerUnit=Decimal(1),
        ) for member in self.ids}
        self.stock = dict.fromkeys(self.ids, Decimal(20))
        self.result = IngredientRecommendations(customerId=UUID(int=200), validOrderCount=5, status="OK")
        self.service = IngredientRecommendationService(self.cfg)

    def serve(self, selected, behavior, prior=None, neighbors=None, stock=None, requested_size=None):
        return self.service._rank_with_combinations(
            self.result, 10, selected, self.retail, self.stock if stock is None else stock,
            behavior, {}, prior or {}, neighbors or {}, [],
            requested_size=requested_size,
        )

    def test_requested_sizes_constrain_generation_before_top_five(self):
        behavior = dict.fromkeys(self.ids[:8], .8)
        self.assertEqual(self.serve(set(), behavior).recommendedSizes, [2, 3])
        for size in (2, 3, 4, 5):
            with self.subTest(size=size):
                result = self.serve(set(), behavior, requested_size=size)
                self.assertEqual(result.requestedCombinationSize, size)
                self.assertEqual(result.recommendedSizes, [size])
                self.assertEqual(len(result.combinations), 5)
                self.assertTrue(all(combo.size == size for combo in result.combinations))
                self.assertEqual(result, self.serve(set(), behavior, requested_size=size))

    def test_requested_size_extends_fixed_selection_and_keeps_scores(self):
        behavior = dict.fromkeys(self.ids[:7], .8)
        for size in (3, 4, 5):
            result = self.serve({self.a, self.b}, behavior, requested_size=size)
            candidates = generate_combinations(behavior, {self.a, self.b}, {}, [size], pool_limit=12)
            expected = rank_combinations(candidates, behavior, {}, {}, [size],
                                         weights=self.cfg.ingredient_selected_weights, limit=5,
                                         selected=frozenset({self.a, self.b}))
            self.assertEqual([combo.finalScore for combo in result.combinations],
                             [combo.final_score for combo in expected])
            self.assertTrue(all({self.a, self.b} <= set(combo.ingredientIds) and combo.size == size
                                for combo in result.combinations))

    def test_requested_size_has_no_padding_or_other_size_fallback(self):
        result = self.serve(set(), {self.a: 1, self.b: .8}, requested_size=4)
        self.assertEqual(result.combinations, [])
        self.assertEqual(result.combinationUnavailableReason, "NO_COMBINATION_FOR_REQUESTED_SIZE")
        result = self.serve({self.a}, {}, requested_size=2)
        self.assertEqual(result.combinations, [])
        self.assertEqual(result.status, "NO_INGREDIENT_EVIDENCE")
        self.assertEqual(result.combinationUnavailableReason, "NO_COMBINATION_FOR_REQUESTED_SIZE")
        # Selected zero-signal members remain fixed, without adding unsupported candidates.
        result = self.serve({self.a, self.b}, {self.c: 1}, requested_size=3)
        self.assertEqual(result.combinations[0].ingredientIds, [self.a, self.b, self.c])
        self.assertEqual(len(result.combinations), 1)

    def test_requested_size_reasons_distinguish_selection_and_size_limits(self):
        scores = dict.fromkeys(self.ids[:8], 1)
        self.assertEqual(self.serve({self.a, self.b}, scores, requested_size=2).combinationUnavailableReason,
                         "REQUESTED_SIZE_NOT_EXPANDABLE")
        self.assertEqual(self.serve({self.a}, scores, stock={self.b: Decimal(1)},
                                    requested_size=3).combinationUnavailableReason, "SELECTION_UNAVAILABLE")
        self.assertEqual(self.serve(set(self.ids[:5]), scores, requested_size=5).combinationUnavailableReason,
                         "SIZE_LIMIT_REACHED")

    def test_requested_size_api_validation_and_legacy_optional_contract(self):
        # Isolated router: mocked DB/service, no application startup or background log writes.
        app = FastAPI()
        app.include_router(router)
        app.dependency_overrides[authorize_customer] = lambda: str(self.result.customerId)
        app.dependency_overrides[get_db] = lambda: Mock()
        with (TestClient(app) as client, patch("app.api.recommendations.get_level2_inputs"),
              patch("app.api.recommendations.IngredientRecommendationService") as service):
            service.return_value.recommend.return_value = self.result
            path = f"/recommendations/{self.result.customerId}/ingredients"
            for size in (1, 6, "2.5", "invalid"):
                self.assertEqual(client.get(path, params={"requestedCombinationSize": size}).status_code, 422)
            service.return_value.recommend.assert_not_called()
            for size in (2, 3, 4, 5):
                self.assertEqual(client.get(path, params={"requestedCombinationSize": size}).status_code, 200)
                self.assertEqual(service.return_value.recommend.call_args.kwargs["requested_size"], size)
            self.assertEqual(client.get(path).status_code, 200)
            self.assertIsNone(service.return_value.recommend.call_args.kwargs["requested_size"])

    def test_completed_or_overfilled_explicit_size_never_generates_a_larger_combination(self):
        scores = dict.fromkeys(self.ids[:12], 1)
        for size in (2, 3, 4, 5):
            for count in range(size, 11):
                with self.subTest(size=size, count=count):
                    with patch("app.service.ingredient_recommendation_service.generate_combinations") as generate:
                        result = self.serve(set(self.ids[:count]), scores, requested_size=size)
                    generate.assert_not_called()
                    self.assertEqual(result.requestedCombinationSize, size)
                    self.assertEqual(result.combinations, [])
                    self.assertEqual(result.combinationUnavailableReason,
                                     "SIZE_LIMIT_REACHED" if count >= 5 else "REQUESTED_SIZE_NOT_EXPANDABLE")

    def test_requested_size_keeps_eligibility_guard_without_upstream_calls(self):
        inputs = Mock()
        inputs.ingredient_history.return_value = []
        result = IngredientRecommendationService(self.cfg, inputs).recommend(
            Mock(), str(self.result.customerId), 5, None, set(), requested_size=5)
        self.assertEqual(result.status, "INSUFFICIENT_VALID_ORDERS")
        self.assertEqual(result.requestedCombinationSize, 5)
        inputs.io.submit.assert_not_called()

    def test_size_fallback_respects_selection_availability_and_limits(self):
        def analyze(count, available, cfg=self.cfg):
            return analyze_bom_sizes([{self.a}], {self.a: 1},
                                     available_count=available, selected_count=count, settings=cfg)
        self.assertEqual(analyze(0, 4).sizes, (2, 3))
        self.assertEqual(analyze(2, 4).sizes, (3,))
        self.assertEqual((analyze(3, 4).sizes, analyze(3, 4).source), ((4,), "DEFAULT_SIZES"))
        self.assertEqual(analyze(3, 3).sizes, ())
        self.assertEqual((analyze(4, 8).sizes, analyze(4, 8).source), ((5,), "DEFAULT_SIZES"))
        self.assertEqual(analyze(4, 4).sizes, ())
        self.assertEqual(analyze(5, 8).sizes, ())
        smaller = self.cfg.model_copy(update={"ingredient_combo_bundle_limit": 3})
        self.assertEqual(analyze(3, 8, smaller).sizes, ())
        minimum = self.cfg.model_copy(update={"ingredient_combo_min_size": 4})
        self.assertEqual(analyze(0, 4, minimum).sizes, (4,))

    def test_multiple_strong_partners_survive_and_weak_links_do_not_dominate(self):
        normal, partners = self.ids[1:13], self.ids[13:16]
        scores = {self.a: .455, **dict.fromkeys(normal, .22), **dict.fromkeys(partners, .1775)}
        links = {self.a: dict(zip(partners, (.9, .85, .8)))}
        links.update({member: {self.a: score} for member, score in links[self.a].items()})
        generated = list(generate_combinations(scores, {self.a}, links, [2], pool_limit=12))
        pool = {member for combo in generated for member in combo} - {self.a}
        self.assertEqual(len(pool), 12)
        self.assertTrue(set(partners) <= pool)
        weak = {self.a: dict.fromkeys(partners, .001)}
        weak.update({member: {self.a: .001} for member in partners})
        generated = list(generate_combinations(scores, {self.a}, weak, [2], pool_limit=12))
        self.assertEqual({combo[1] for combo in generated}, set(normal))

    def test_no_unsupported_padding_and_selected_zero_signal_members_survive(self):
        unsupported = self.serve({self.a}, {self.a: 1})
        self.assertEqual(unsupported.status, "NO_INGREDIENT_EVIDENCE")
        self.assertEqual(unsupported.combinations, [])
        self.assertEqual(unsupported.recommendedSizes, [])
        completed = self.serve({self.a, self.b, self.c}, {self.d: 1})
        self.assertEqual(completed.recommendedSizes, [4])
        self.assertEqual(completed.sizeInferenceSource, "DEFAULT_SIZES")
        self.assertEqual(completed.combinations[0].ingredientIds, [self.a, self.b, self.c, self.d])
        five = self.serve(set(self.ids[:4]), {self.e: 1})
        self.assertEqual(five.recommendedSizes, [5])
        self.assertEqual(five.sizeInferenceSource, "DEFAULT_SIZES")
        self.assertEqual(five.combinations[0].ingredientIds, list(self.ids[:5]))
        self.assertEqual(five.combinations[0].size, 5)
        self.assertIsNone(five.combinationUnavailableReason)
        self.assertEqual(self.serve(set(self.ids[:5]), {self.e: 1}).combinationUnavailableReason,
                         "SIZE_LIMIT_REACHED")
        self.assertEqual(self.serve(set(self.ids[:6]), {self.e: 1}).combinationUnavailableReason,
                         "SIZE_LIMIT_REACHED")

    def test_pair_support_must_be_inside_actual_combination(self):
        links = {self.b: {self.c: .9}, self.c: {self.b: .9}}
        ranked = rank_combinations([(self.a, self.b), (self.a, self.b, self.c)], {}, {}, links, [2, 3],
                                   weights=self.cfg.ingredient_selected_weights, limit=5, selected=frozenset({self.a}))
        self.assertEqual([item.ingredient_ids for item in ranked], [(self.a, self.b, self.c)])
        self.assertAlmostEqual(ranked[0].pair_score, .3)
        self.assertAlmostEqual(ranked[0].final_score, .075)
        result = self.serve({self.a}, {}, neighbors=links)
        self.assertEqual(result.items, [])
        self.assertEqual(result.status, "FALLBACK_SIMILAR_RETAIL")
        self.assertTrue(result.combinations)

    def test_deterministic_ids_uniqueness_sizes_and_result_limit(self):
        behavior = dict.fromkeys(self.ids[:8], .8)
        first = self.serve({self.b, self.a}, behavior)
        second = self.serve(set([self.a, self.b, self.a]), behavior)
        self.assertEqual(first, second)
        self.assertLessEqual(len(first.combinations), 5)
        sets = [tuple(combo.ingredientIds) for combo in first.combinations]
        self.assertEqual(len(sets), len(set(sets)))
        for combo in first.combinations:
            self.assertTrue({self.a, self.b} <= set(combo.ingredientIds))
            self.assertLessEqual(combo.size, 5)
            self.assertEqual(combo.size, len(set(combo.ingredientIds)))

    def test_shared_and_live_serving_paths_match(self):
        product, variant = UUID(int=90), UUID(int=91)
        recipe = SimpleNamespace(grams={self.a: Decimal(1), self.b: Decimal(1)},
                                 row=SimpleNamespace(productId=product, compositionSha256="fixture"))
        lines = [RetainedLine(UUID(int=100+i), product, variant, Decimal(1), str(i), datetime(2026, 12, 1))
                 for i in range(5)]
        inputs = Mock()
        inputs.io.submit.side_effect = lambda fn, *args: SimpleNamespace(result=lambda: fn(*args), cancel=lambda: None)
        inputs.ingredient_history.return_value = lines
        inputs.retail_ingredients.return_value = self.retail
        inputs.warehouse_stock.return_value = self.stock
        inputs.ingredient_market.side_effect = lambda build: ({variant}, {variant: recipe}, build([recipe]))
        inputs.ingredient_profiles.get.side_effect = lambda key, build: build()
        cutoff = datetime(2026, 12, 5)
        shared = IngredientRecommendationService(self.cfg, inputs)._with_shared_inputs(
            self.result, lines, cutoff, 5, None, {self.a})
        with (patch("app.service.ingredient_recommendation_service.load_retail_catalog", return_value=self.retail),
              patch("app.service.ingredient_recommendation_service.CatalogClient") as catalog,
              patch("app.service.ingredient_recommendation_service.fetch_bom_recipes", return_value={variant: recipe}),
              patch("app.service.ingredient_recommendation_service.warehouse_ingredient_stock", return_value=self.stock)):
            catalog.return_value.__enter__.return_value.get_product_variants.return_value = [
                SimpleNamespace(id=str(variant), status="ACTIVE", productStatus="INACTIVE", sku="FIXTURE",
                                sellable=True, sellingPrice=Decimal("10"), productType="FINISHED_PRODUCT")]
            live = self.service._with_live_inputs(self.result, lines, cutoff, 5, None, {self.a})
            catalog.return_value.__enter__.return_value.get_product_variants.assert_called_once_with(sellable_only=True)
        self.assertEqual(shared, live)

    def test_api_log_and_workbook_keep_baseline_statistics(self):
        result = self.serve(set(), {self.a: 1, self.b: .8})
        db, tasks = Mock(), BackgroundTasks()
        db.get_bind.return_value.dialect.name = "mysql"
        with patch("app.api.recommendations.IngredientRecommendationService") as service:
            service.return_value.recommend.return_value = result
            returned = recommend_ingredients(Response(), tasks, str(self.result.customerId), db, 5, [], None)
        self.assertEqual(returned.combinationModelVersion, "hvtra-ingredient-combo-v1")
        version, items = tasks.tasks[0].args
        self.assertEqual(version, "hvtra-ingredient-baseline-v1")
        self.assertEqual(len(items), len(result.items))
        self.assertTrue(all(set(item) == {"ingredientId", "ingredientCode", "ingredientName", "evidenceSources"}
                            for item in items))
        now = datetime(2026, 12, 5)
        db.scalars.return_value.all.return_value = [
            SimpleNamespace(id="fixture", generated_at=now, items=items + [{"combinationId": "metadata"}])]
        with patch("app.service.ingredient_report_workbook.retained_lines", return_value=[]):
            output, metadata = build_ingredient_workbook(db, self.cfg, now.date(), now.date(), now)
        book = load_workbook(BytesIO(output), read_only=True)
        self.assertEqual(len(book.sheetnames), 4)
        self.assertEqual(metadata["recommended_ingredients"], len(items))
        book.close()
        pair_only = self.serve(set(), {}, neighbors={self.a: {self.b: .8}, self.b: {self.a: .8}})
        tasks = BackgroundTasks()
        with patch("app.api.recommendations.IngredientRecommendationService") as service:
            service.return_value.recommend.return_value = pair_only
            recommend_ingredients(Response(), tasks, str(self.result.customerId), db, 5, [], None)
        self.assertTrue(pair_only.combinations)
        self.assertEqual(tasks.tasks, [])
