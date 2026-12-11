"""Fixture-only worker exit classification; never creates a broker client."""
import signal
import unittest
from types import SimpleNamespace
from unittest.mock import MagicMock, patch

from confluent_kafka import KafkaError
from app.kafka import worker as module
from tests import test_worker_launch as launch_fixtures


class WorkerExitTests(unittest.TestCase):
    def setUp(self):
        self.consumer = MagicMock()
        self.purchase = MagicMock()
        self.worker = module.KafkaWorker(
            consumer=self.consumer, purchase_consumer=self.purchase, return_consumer=MagicMock(),
            settings=SimpleNamespace(kafka_order_completed_topic="order.completed",
                kafka_return_completed_topic="notification.return.completed",
                kafka_bootstrap_servers="fixture.invalid", kafka_group_id="fixture"), error_backoff=0)
        self.message = MagicMock()
        self.message.error.return_value = None
        self.message.topic.return_value = "order.completed"
        self.message.partition.return_value = 0
        self.message.offset.return_value = 10

    def test_requested_shutdown_closes_consumer_and_returns_zero(self):
        def poll(**kwargs):
            self.worker._signal_handler(signal.SIGTERM, None)
            return None
        self.consumer.poll.side_effect = poll
        with patch.object(self.worker, "setup_signals"):
            self.assertEqual(self.worker.run(), 0)
        self.consumer.close.assert_called_once()
        self.consumer.commit.assert_not_called()

    def test_pause_failure_is_fatal_and_never_commits(self):
        self.consumer.poll.return_value = self.message
        self.purchase.consume_message.side_effect = RuntimeError("fixture DB failure")
        self.consumer.pause.side_effect = RuntimeError("fixture pause failure")
        with patch.object(self.worker, "setup_signals"), self.assertLogs("app.kafka.worker", "ERROR"):
            with self.assertRaises(module.WorkerProtectiveStop):
                self.worker.run()
        self.consumer.close.assert_called_once()
        self.consumer.commit.assert_not_called()

    def test_missing_offset_remains_fatal_and_closes_consumer(self):
        self.message.error.return_value = SimpleNamespace(code=lambda: KafkaError._NO_OFFSET)
        self.consumer.poll.return_value = self.message
        with patch.object(self.worker, "setup_signals"), self.assertLogs("app.kafka.worker", "ERROR"):
            with self.assertRaisesRegex(RuntimeError, "KAFKA_OFFSET_REVIEW_REQUIRED"):
                self.worker.run()
        self.consumer.close.assert_called_once()
        self.consumer.commit.assert_not_called()

    def test_subscribe_failure_still_closes_consumer(self):
        self.consumer.subscribe.side_effect = RuntimeError("fixture subscribe failure")
        with patch.object(self.worker, "setup_signals"), self.assertRaises(RuntimeError):
            self.worker.run()
        self.consumer.close.assert_called_once()

    def test_direct_main_reports_fatal_nonzero_and_requested_shutdown_zero(self):
        for result in (0, 70):
            with patch.object(module, "KafkaWorker", return_value=self.worker), patch.object(
                    self.worker, "run", return_value=result):
                self.assertEqual(module.main(), result)
        with patch.object(module, "KafkaWorker", return_value=self.worker), patch.object(
                self.worker, "run", side_effect=module.WorkerProtectiveStop("fixture")), self.assertLogs(
                    "app.kafka.worker", "ERROR"):
            self.assertEqual(module.main(), 70)

    def test_managed_launcher_accepts_only_explicit_success(self):
        import io
        for result in (0, 70, None, False):
            output = io.StringIO()
            code = launch_fixtures.launcher.main(launch_fixtures.environment(),
                read_file=launch_fixtures.reader(), now=launch_fixtures.NOW,
                runtime=lambda plan: result, stderr=output)
            self.assertEqual(code, 0 if type(result) is int and result == 0 else 70)

    def test_close_failure_is_nonzero_even_during_requested_shutdown(self):
        def poll(**kwargs):
            self.worker._signal_handler(signal.SIGTERM, None)
            return None
        self.consumer.poll.side_effect = poll
        self.consumer.close.side_effect = RuntimeError("fixture close failure")
        with patch.object(self.worker, "setup_signals"), self.assertLogs("app.kafka.worker", "ERROR"):
            with self.assertRaises(module.WorkerProtectiveStop):
                self.worker.run()
