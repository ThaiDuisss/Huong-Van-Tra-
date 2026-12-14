from types import SimpleNamespace
from unittest import TestCase
from unittest.mock import Mock, patch

from fastapi import Response

from app.api.taste_recommendations import taste_preview


class TastePreviewTransportTests(TestCase):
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
