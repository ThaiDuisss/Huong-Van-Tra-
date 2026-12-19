from types import SimpleNamespace
from unittest import TestCase
from unittest.mock import Mock, patch

from fastapi import Response

from app.api.taste_recommendations import taste_preview
from app.schemas.taste_recommendation import TastePreviewRequest
from app.service.taste_recommendation_service import preview_taste


class TastePreviewTransportTests(TestCase):
    def test_profile_stock_and_hard_filter_are_distinct(self):
        request = TastePreviewRequest(
            taxonomyVersion="hvtra-tea-v4", taxonomySha256="a" * 64, requestSequence=1,
            hardGroups=[{"attribute": "BODY", "allowedValues": ["LIGHT"]}],
        )
        release = SimpleNamespace(versionCode=request.taxonomyVersion, manifestSha256=request.taxonomySha256,
                                  manifest={"attributes": [{"attributeCode": "BODY", "label": "Body",
                                            "selectionKind": "ENUM_SINGLE",
                                            "values": [{"valueCode": "LIGHT", "label": "Light"}]}]})
        view = Mock(status="EMPTY", projection_revision=32, source_read_at=None,
                    supported_taxonomies=(release.versionCode,), payload=SimpleNamespace(taxonomies=[release]))
        view.consultation_variants.return_value = ()
        stock = Mock(return_value=set())
        result = preview_taste(request, lambda: view, stock)
        self.assertEqual((result.status, result.reasonCode), ("TASTE_PROFILE_NOT_READY", "NO_ELIGIBLE_PROFILE"))
        stock.assert_not_called()

        view.status = "READY"
        view.consultation_variants.return_value = (SimpleNamespace(
            variant=SimpleNamespace(id="v"), not_applicable=(),
            profile=SimpleNamespace(taxonomyVersion=release.versionCode, sensoryValues={"BODY": ["FULL"]})),)
        result = preview_taste(request, lambda: view, stock)
        stock.assert_called_once_with(("v",))
        self.assertEqual((result.status, result.reasonCode), ("TASTE_PROFILE_NOT_READY", "OUT_OF_STOCK"))

        stock.return_value = {"v"}
        result = preview_taste(request, lambda: view, stock)
        self.assertEqual((result.status, result.reasonCode, result.eligibleVariantCount), ("NO_MATCH", None, 1))

    def test_reuses_transport_but_reads_stock_for_every_preview(self):
        request, settings, projection, inputs = Mock(), Mock(), Mock(), Mock()
        ids = ("00000000-0000-0000-0000-000000000001",)
        result = SimpleNamespace(status="OK")

        def preview(given_request, read, available):
            self.assertIs(given_request, request)
            self.assertEqual(read, projection.read)
            self.assertEqual(available(ids), set(ids))
            return result

        with (patch("app.api.taste_recommendations.get_level2_inputs", return_value=inputs),
              patch("app.api.taste_recommendations.fetch_available_variant_ids", return_value=set(ids)) as stock,
              patch("app.api.taste_recommendations.preview_taste", side_effect=preview)):
            for _ in range(2):
                self.assertIs(taste_preview(request, Response(), projection, settings), result)
            self.assertEqual(stock.call_count, 2)
            stock.assert_called_with(ids, settings, client=inputs.http, executor=inputs.io)
            inputs.available_variant_ids.assert_not_called()  # No stock TTL cache added.
