"""Isolated tests for minimal embedded Kafka consumer integration (no real broker/MySQL)."""
import base64
from datetime import datetime, timezone
import hmac
import json
import logging
from pathlib import Path
import tempfile
import threading
from types import SimpleNamespace
import unittest
from unittest.mock import MagicMock, patch
from uuid import uuid4

from confluent_kafka import KafkaError, TopicPartition
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import create_engine, select, text
from sqlalchemy.orm import sessionmaker

from app.api.health import router as health_router
from app.core.settings import Settings
from app.database.base import Base
from app.database.session import get_db
from app.kafka import worker as worker_module
from app.kafka.payload_decoder import decode_kafka_payload
from app.kafka.purchase_consumer import PurchaseKafkaConsumer, create_kafka_consumer
from app.kafka.return_consumer import ReturnKafkaConsumer
from app.kafka.signed_order_event import POLICY, _node, _text
from app.models.business_report import CompletedPurchaseOrder
from app.models.customer_interaction import CustomerInteraction
from app.models.interaction_event import InteractionEvent
from app.models.order_event_inbox import (
    OrderEventDelivery,
    OrderEventInbox,
    OrderEventStream,
    OrderReturnLine,
)
from app.repositories.customer_interaction_repository import CustomerInteractionRepository
from app.repositories.interaction_event_repository import InteractionEventRepository
from app.service.interaction_service import InteractionService
from app.service.product_resolver import ProductResolver

KEY_SECRET = b"isolated-test-hmac-secret-at-least-32-bytes"
KEY_ID = "test-key"
KEY_VERSION = "1"
KEYRING = json.dumps({KEY_ID: {KEY_VERSION: base64.b64encode(KEY_SECRET).decode("ascii")}})


def sign_test_payload(topic: str, record_key: str, payload: dict) -> list[tuple[str, bytes]]:
    context = b"".join(_text(b"s", field) for field in (POLICY, topic, record_key, KEY_ID, KEY_VERSION))
    body = decode_kafka_payload(json.dumps(payload))
    sig = hmac.digest(KEY_SECRET, context + _node(body), "sha256").hex()
    payload["kafkaAuth"] = {"keyId": KEY_ID, "keyVersion": KEY_VERSION, "signature": sig}
    purchase = payload["eventType"] == "ORDER_COMPLETED"
    return [
        ("event_id", payload["eventId"].encode("utf-8")),
        ("event_type", payload["eventType"].encode("utf-8")),
        ("event_version", b"1"),
        ("source_service", b"order-service"),
        ("aggregate_type", b"ORDER" if purchase else b"ORDER_RETURN"),
        ("aggregate_id", record_key.encode("utf-8")),
        ("business_key", (record_key + (":order-completed" if purchase else ":return-completed")).encode("utf-8")),
    ]


def make_settings(**overrides):
    defaults = dict(
        _env_file=None,
        app_environment="test",
        mysql_host="127.0.0.1",
        mysql_port=3306,
        mysql_database="recommend_test",
        mysql_user="test_user",
        mysql_password="test_password_placeholder",
        kafka_bootstrap_servers="127.0.0.1:1",
        kafka_group_id="recommendation-service-order-completed",
        kafka_order_completed_topic="order.completed",
        kafka_return_completed_topic="notification.return.completed",
        kafka_auto_offset_reset="error",
        kafka_enable_auto_commit=False,
        kafka_security_protocol="PLAINTEXT",
        kafka_consumer_enabled=False,
        kafka_consumer_poll_timeout_seconds=0.05,
        kafka_consumer_shutdown_timeout_seconds=2.0,
        order_kafka_verification_keys=KEYRING,
    )
    defaults.update(overrides)
    return Settings(**defaults)


class FakeKafkaMessage:
    def __init__(self, topic: str, partition: int, offset: int, key: str, body: dict, headers=None):
        self._topic = topic
        self._partition = partition
        self._offset = offset
        self._key = key.encode("utf-8")
        self._value = json.dumps(body).encode("utf-8")
        self._headers = headers or []

    def error(self):
        return None

    def topic(self):
        return self._topic

    def partition(self):
        return self._partition

    def offset(self):
        return self._offset

    def key(self):
        return self._key

    def value(self):
        return self._value

    def headers(self):
        return self._headers


class EmbeddedKafkaConsumerTests(unittest.TestCase):
    def _build_health_client(self, embedded):
        app = FastAPI()
        app.include_router(health_router)
        app.state.kafka_consumer = embedded

        def fake_db():
            session = MagicMock()
            session.execute.return_value = 1
            yield session

        app.dependency_overrides[get_db] = fake_db
        return TestClient(app)

    def test_disabled_by_default_never_creates_worker_and_health_is_up(self):
        cfg = make_settings(kafka_consumer_enabled=False)
        factory = MagicMock()
        embedded = worker_module.EmbeddedKafkaConsumer(cfg, worker_factory=factory, environment={})
        embedded.start()
        try:
            factory.assert_not_called()
            client = self._build_health_client(embedded)
            with patch("app.api.health.get_settings", return_value=cfg):
                resp = client.get("/health")
            self.assertEqual(resp.status_code, 200)
            self.assertEqual(resp.json()["status"], "UP")
            self.assertEqual(resp.json()["kafka_consumer"], "DISABLED")
        finally:
            embedded.stop()

    def test_production_requires_explicit_matching_target_binding(self):
        cases = [
            ("MISSING_TARGET_BINDING", {}),
            (
                "TARGET_MISMATCH",
                {
                    "kafka_consumer_expected_mysql_host": "other-db",
                    "kafka_consumer_expected_mysql_database": "recommend_test",
                    "kafka_consumer_expected_bootstrap_servers": "127.0.0.1:1",
                },
            ),
            (
                "TARGET_MISMATCH",
                {
                    "kafka_consumer_expected_mysql_host": "127.0.0.1",
                    "kafka_consumer_expected_mysql_database": "wrong_schema",
                    "kafka_consumer_expected_bootstrap_servers": "127.0.0.1:1",
                },
            ),
            (
                "TARGET_MISMATCH",
                {
                    "kafka_consumer_expected_mysql_host": "127.0.0.1",
                    "kafka_consumer_expected_mysql_database": "recommend_test",
                    "kafka_consumer_expected_bootstrap_servers": "other-broker:19092",
                },
            ),
        ]
        for expected_code, overrides in cases:
            with self.subTest(expected_code=expected_code, overrides=overrides):
                cfg = make_settings(
                    app_environment="production",
                    kafka_consumer_enabled=True,
                    **overrides,
                )
                factory = MagicMock()
                embedded = worker_module.EmbeddedKafkaConsumer(cfg, worker_factory=factory, environment={})
                embedded.start()
                factory.assert_not_called()
                snap = embedded.snapshot()
                self.assertEqual(snap.state, "FAILED")
                self.assertEqual(snap.error_code, expected_code)

    def test_rejects_unsupported_security_protocol_and_sasl_ssl_env_vars(self):
        cfg_proto = make_settings(kafka_consumer_enabled=True, kafka_security_protocol="SASL_SSL")
        with patch("app.kafka.purchase_consumer.Consumer") as consumer_cls:
            with self.assertRaisesRegex(ValueError, "Unsupported Kafka security protocol"):
                create_kafka_consumer(cfg_proto)
        consumer_cls.assert_not_called()

        for env_key in ("KAFKA_SASL_MECHANISM", "KAFKA_SSL_CA_LOCATION"):
            with self.subTest(env_key=env_key):
                cfg = make_settings(kafka_consumer_enabled=True)
                factory = MagicMock()
                embedded = worker_module.EmbeddedKafkaConsumer(
                    cfg, worker_factory=factory, environment={env_key: "placeholder"}
                )
                embedded.start()
                factory.assert_not_called()
                self.assertEqual(embedded.snapshot().state, "FAILED")
                self.assertEqual(embedded.snapshot().error_code, "UNSUPPORTED_SECURITY_PROTOCOL")

    def test_rejects_invalid_config_fields_before_creating_worker(self):
        cases = [
            ("ENDPOINT_MUST_NOT_CONTAIN_CREDENTIALS", dict(mysql_host="user:pass@127.0.0.1")),
            ("INVALID_KAFKA_CONFIG", dict(kafka_return_completed_topic="order.completed")),
            ("MANUAL_COMMIT_REQUIRED", dict(kafka_enable_auto_commit=True)),
            ("INVALID_OFFSET_RESET_POLICY", dict(kafka_auto_offset_reset="earliest")),
            ("INVALID_KEYRING", dict(order_kafka_verification_keys="not-json")),
        ]
        for expected_code, overrides in cases:
            with self.subTest(expected_code=expected_code):
                cfg = make_settings(kafka_consumer_enabled=True, **overrides)
                factory = MagicMock()
                embedded = worker_module.EmbeddedKafkaConsumer(cfg, worker_factory=factory, environment={})
                embedded.start()
                factory.assert_not_called()
                self.assertEqual(embedded.snapshot().state, "FAILED")
                self.assertEqual(embedded.snapshot().error_code, expected_code)

    def test_readiness_stays_starting_until_assigned_and_handles_revoke_and_standby(self):
        cfg = make_settings(kafka_consumer_enabled=True)
        callbacks = {}
        assigned_event = threading.Event()
        revoked_event = threading.Event()
        consumer = MagicMock()

        def subscribe(topics, on_assign=None, on_revoke=None):
            callbacks["on_assign"] = on_assign
            callbacks["on_revoke"] = on_revoke

        consumer.subscribe.side_effect = subscribe
        consumer.poll.return_value = None

        def worker_factory(**kwargs):
            return worker_module.KafkaWorker(
                consumer=consumer,
                purchase_consumer=MagicMock(),
                return_consumer=MagicMock(),
                settings=cfg,
                poll_timeout=0.02,
                error_backoff=0,
                install_signals=False,
                on_state=kwargs["on_state"],
            )

        embedded = worker_module.EmbeddedKafkaConsumer(cfg, worker_factory=worker_factory, environment={})
        client = self._build_health_client(embedded)
        embedded.start()
        try:
            with patch("app.api.health.get_settings", return_value=cfg):
                # Subscribed with no assignment yet -> must stay STARTING (HTTP 503).
                deadline = threading.Event()
                while "on_assign" not in callbacks and not deadline.is_set():
                    deadline.wait(0.01)
                self.assertIn("on_assign", callbacks)
                resp = client.get("/health")
                self.assertEqual(resp.status_code, 503)
                self.assertEqual(resp.json()["kafka_consumer"], "STARTING")

                # Empty assignment (standby replica) -> STANDBY (HTTP 200).
                callbacks["on_assign"](consumer, [])
                resp = client.get("/health")
                self.assertEqual(resp.status_code, 200)
                self.assertEqual(resp.json()["kafka_consumer"], "STANDBY")
                self.assertEqual(resp.json()["kafka_assigned_partitions"], 0)

                # Assigned partition -> RUNNING (HTTP 200).
                tp0 = TopicPartition("order.completed", 0)
                callbacks["on_assign"](consumer, [tp0])
                assigned_event.set()
                resp = client.get("/health")
                self.assertEqual(resp.status_code, 200)
                self.assertEqual(resp.json()["kafka_consumer"], "RUNNING")
                self.assertEqual(resp.json()["kafka_assigned_partitions"], 1)

                # Revoked -> back to STANDBY.
                callbacks["on_revoke"](consumer, [tp0])
                revoked_event.set()
                resp = client.get("/health")
                self.assertEqual(resp.status_code, 200)
                self.assertEqual(resp.json()["kafka_consumer"], "STANDBY")
        finally:
            embedded.stop()
        self.assertEqual(embedded.snapshot().state, "STOPPED")

    def test_stop_before_run_never_subscribes_and_never_loses_stop_request(self):
        cfg = make_settings(kafka_consumer_enabled=True)
        consumer = MagicMock()
        entered_wrapper = threading.Event()
        release_run = threading.Event()

        class BarrierWorker(worker_module.KafkaWorker):
            def run(self):
                entered_wrapper.set()
                release_run.wait(timeout=2.0)
                return super().run()

        def worker_factory(**kwargs):
            return BarrierWorker(
                consumer=consumer,
                purchase_consumer=MagicMock(),
                return_consumer=MagicMock(),
                settings=cfg,
                poll_timeout=0.02,
                error_backoff=0,
                install_signals=False,
                on_state=kwargs["on_state"],
            )

        embedded = worker_module.EmbeddedKafkaConsumer(cfg, worker_factory=worker_factory, environment={})
        embedded.start()
        self.assertTrue(entered_wrapper.wait(timeout=2.0))
        stopper = threading.Thread(target=embedded.stop)
        stopper.start()
        threading.Event().wait(0.05)
        release_run.set()
        stopper.join(timeout=2.0)
        self.assertFalse(stopper.is_alive())
        consumer.subscribe.assert_not_called()
        self.assertEqual(embedded.snapshot().state, "STOPPED")

    def test_slow_shutdown_reports_shutdown_timeout_failure(self):
        cfg = make_settings(kafka_consumer_enabled=True, kafka_consumer_shutdown_timeout_seconds=0.1)
        release = threading.Event()
        consumer = MagicMock()

        def slow_poll(**_kwargs):
            release.wait(timeout=1.0)
            return None

        consumer.poll.side_effect = slow_poll

        def worker_factory(**kwargs):
            return worker_module.KafkaWorker(
                consumer=consumer,
                purchase_consumer=MagicMock(),
                return_consumer=MagicMock(),
                settings=cfg,
                poll_timeout=0.05,
                error_backoff=0,
                install_signals=False,
                on_state=kwargs["on_state"],
            )

        embedded = worker_module.EmbeddedKafkaConsumer(cfg, worker_factory=worker_factory, environment={})
        embedded.start()
        try:
            threading.Event().wait(0.05)
            embedded.stop()
            snap = embedded.snapshot()
            self.assertEqual(snap.state, "FAILED")
            self.assertEqual(snap.error_code, "SHUTDOWN_TIMEOUT")
        finally:
            release.set()
            embedded._thread.join(timeout=2.0)

    def test_transient_error_recovers_only_after_success_and_keeps_paused_priority(self):
        cfg = make_settings()
        snapshots = []
        consumer = MagicMock()
        purchase = MagicMock()
        good_msg = FakeKafkaMessage("order.completed", 0, 1, "k1", {})
        bad_msg = FakeKafkaMessage("order.completed", 0, 2, "k2", {})
        poll_actions = iter([RuntimeError("temp glitch"), None, good_msg, bad_msg, RuntimeError("second glitch")])

        def subscribe(topics, on_assign=None, on_revoke=None):
            on_assign(consumer, [TopicPartition("order.completed", 0)])
            self.revoke = on_revoke

        def poll(**_kwargs):
            try:
                action = next(poll_actions)
            except StopIteration:
                # Rebalance revoke while still active clears paused partition cleanly.
                self.assertEqual(snapshots[-1].state, "DEGRADED")
                self.assertEqual(snapshots[-1].error_code, "PARTITION_PAUSED")
                self.revoke(consumer, [TopicPartition("order.completed", 0)])
                self.assertEqual(snapshots[-1].paused_partitions, 0)
                worker.request_stop()
                return None
            if isinstance(action, Exception):
                raise action
            return action

        def consume(msg):
            if msg is bad_msg:
                raise RuntimeError("poison record")

        consumer.subscribe.side_effect = subscribe
        consumer.poll.side_effect = poll
        purchase.consume_message.side_effect = consume
        worker = worker_module.KafkaWorker(
            consumer=consumer,
            purchase_consumer=purchase,
            return_consumer=MagicMock(),
            settings=cfg,
            poll_timeout=0.01,
            error_backoff=0,
            install_signals=False,
            on_state=snapshots.append,
        )
        with patch("app.kafka.worker.logger"):
            worker.run()
        # Transient error -> DEGRADED/POLL_ERROR -> None stays DEGRADED -> good_msg recovers to RUNNING
        # -> bad_msg pauses -> DEGRADED/PARTITION_PAUSED -> second glitch must NOT overwrite PARTITION_PAUSED.
        states = [(s.state, s.error_code) for s in snapshots]
        self.assertIn(("DEGRADED", "POLL_ERROR"), states)
        self.assertIn(("RUNNING", None), states)
        self.assertIn(("DEGRADED", "PARTITION_PAUSED"), states)
        # After revoke removes the paused partition, the unrecovered transient POLL_ERROR surfaces.
        self.assertEqual(states[-1], ("DEGRADED", "POLL_ERROR"))

    def test_logs_never_leak_raw_exception_secret_markers(self):
        marker = "FAKE_SECRET_MARKER_DO_NOT_LOG_98765"
        consumer = MagicMock()
        bad_msg = FakeKafkaMessage("order.completed", 0, 5, "k", {})
        calls = iter([RuntimeError(f"poll failed mysql://user:{marker}@host/db"), bad_msg])

        def poll(**_kwargs):
            try:
                item = next(calls)
            except StopIteration:
                worker.request_stop()
                return None
            if isinstance(item, Exception):
                raise item
            return item

        consumer.poll.side_effect = poll
        consumer.pause.side_effect = RuntimeError(f"pause failed {marker}")
        purchase = MagicMock()
        purchase.consume_message.side_effect = RuntimeError(f"db failed {marker}")
        worker = worker_module.KafkaWorker(
            consumer=consumer,
            purchase_consumer=purchase,
            return_consumer=MagicMock(),
            settings=make_settings(),
            error_backoff=0,
            install_signals=False,
        )
        with self.assertLogs("app.kafka.worker", level=logging.ERROR) as captured:
            with self.assertRaises(worker_module.WorkerProtectiveStop):
                worker.run()
        combined = "\n".join(captured.output)
        self.assertNotIn(marker, combined)

    def test_real_main_lifespan_starts_and_stops_consumer_when_enabled(self):
        from app import main as main_module

        started = threading.Event()
        stopped = threading.Event()
        mock_embedded = MagicMock()
        mock_embedded.start.side_effect = started.set
        mock_embedded.stop.side_effect = stopped.set

        @main_module.asynccontextmanager
        async def noop_taste(_app):
            yield

        cfg = make_settings(kafka_consumer_enabled=True)
        fake_inputs = MagicMock()
        with patch.object(main_module, "get_settings", return_value=cfg), \
             patch.object(worker_module, "get_settings", return_value=cfg), \
             patch.object(main_module, "taste_catalog_lifespan", noop_taste), \
             patch.object(main_module, "load_isolated_serving", return_value=None), \
             patch.object(main_module, "load_approved_rerankers", return_value=None), \
             patch.object(main_module, "get_level2_inputs", return_value=fake_inputs), \
             patch("app.kafka.worker.EmbeddedKafkaConsumer", return_value=mock_embedded):
            app = FastAPI(lifespan=main_module.recommendation_lifespan)
            with TestClient(app):
                self.assertTrue(started.is_set())
            self.assertTrue(stopped.is_set())

    def test_two_overlapping_consumers_commit_before_ack_and_stay_idempotent_on_sqlite(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            db_path = Path(tmpdir) / "inbox.sqlite"
            engine = create_engine(
                f"sqlite:///{db_path.as_posix()}",
                connect_args={"check_same_thread": False, "timeout": 15},
            )
            self.addCleanup(engine.dispose)
            for model in (CompletedPurchaseOrder, OrderEventStream, OrderEventInbox, OrderEventDelivery, OrderReturnLine):
                model.__table__.create(engine)
            with engine.begin() as conn:
                conn.execute(text("""CREATE TABLE interaction_events (
                    id TEXT PRIMARY KEY, source_event_id TEXT, order_item_id TEXT, return_item_id TEXT,
                    customer_id TEXT, product_variant_id TEXT, product_id TEXT, event_type TEXT, quantity NUMERIC,
                    unit_price NUMERIC, order_id TEXT, return_id TEXT, return_reason TEXT, event_time DATETIME,
                    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
                    UNIQUE(source_event_id, order_item_id, event_type))"""))
                conn.execute(text("""CREATE TABLE customer_interactions (
                    customer_id TEXT, product_id TEXT, total_purchase_count INTEGER, total_purchase_quantity NUMERIC,
                    total_return_count INTEGER, total_return_quantity NUMERIC, last_interaction_time DATETIME,
                    created_at DATETIME DEFAULT CURRENT_TIMESTAMP, updated_at DATETIME DEFAULT CURRENT_TIMESTAMP,
                    PRIMARY KEY(customer_id, product_id))"""))
            session_factory = sessionmaker(bind=engine, autoflush=False, expire_on_commit=False)

            order_id = str(uuid4())
            order_item_id = str(uuid4())
            customer_id = str(uuid4())
            product_id = str(uuid4())
            variant_id = str(uuid4())
            return_id = str(uuid4())
            return_item_id = str(uuid4())
            now = datetime(2026, 12, 19, 12, 0, tzinfo=timezone.utc).isoformat()

            purchase_payload = {
                "eventId": str(uuid4()),
                "eventKey": order_id,
                "eventType": "ORDER_COMPLETED",
                "eventVersion": 1,
                "sourceService": "order-service",
                "orderId": order_id,
                "orderCode": "ORD-TEST-1",
                "customerId": customer_id,
                "orderStatus": "COMPLETED",
                "paymentStatus": "PAID",
                "occurredAt": now,
                "completedAt": now,
                "items": [{
                    "orderItemId": order_item_id,
                    "productVariantId": variant_id,
                    "quantity": "1.000",
                    "unitPrice": "100000.00",
                    "purchaseType": "PRODUCT",
                    "itemType": "PRODUCT",
                }],
            }
            purchase_headers = sign_test_payload("order.completed", order_id, purchase_payload)
            return_payload = {
                "eventId": str(uuid4()),
                "eventKey": return_id,
                "eventType": "RETURN_COMPLETED",
                "eventVersion": 1,
                "sourceService": "order-service",
                "returnId": return_id,
                "orderId": order_id,
                "customerId": customer_id,
                "newStatus": "COMPLETED",
                "occurredAt": datetime(2026, 12, 19, 12, 5, tzinfo=timezone.utc).isoformat(),
                "items": [{
                    "returnItemId": return_item_id,
                    "orderItemId": order_item_id,
                    "productVariantId": variant_id,
                    "quantity": "1.000",
                    "returnReason": "CHANGE_OF_MIND",
                }],
            }
            return_headers = sign_test_payload("notification.return.completed", return_id, return_payload)

            def make_interaction_service():
                resolver = MagicMock(spec=ProductResolver)
                resolver.resolve_variant.return_value = SimpleNamespace(
                    id=variant_id, product_id=product_id, sku="ATISO-100G"
                )
                return InteractionService(
                    product_resolver=resolver,
                    interaction_event_repository=InteractionEventRepository(),
                    customer_interaction_repository=CustomerInteractionRepository(),
                )

            cfg = make_settings()
            kafka_a = MagicMock()
            kafka_b = MagicMock()
            p_msg_a = FakeKafkaMessage("order.completed", 0, 10, order_id, purchase_payload, purchase_headers)
            p_msg_b = FakeKafkaMessage("order.completed", 0, 10, order_id, purchase_payload, purchase_headers)
            r_msg = FakeKafkaMessage("notification.return.completed", 0, 3, return_id, return_payload, return_headers)

            seen_committed_before_ack = []

            def ack_checking_db(message, asynchronous):
                with session_factory() as check_db:
                    row = check_db.get(OrderEventInbox, json.loads(message.value())["eventId"])
                    seen_committed_before_ack.append(row is not None and row.status == "APPLIED")
                return [SimpleNamespace(topic=message.topic(), partition=message.partition(), offset=message.offset() + 1, error=None)]

            kafka_a.commit.side_effect = ack_checking_db
            kafka_b.commit.side_effect = ack_checking_db

            def run_consumer(kafka_mock, msgs, barrier):
                p_cons = PurchaseKafkaConsumer(kafka_mock, make_interaction_service(), session_factory, cfg)
                r_cons = ReturnKafkaConsumer(kafka_mock, make_interaction_service(), session_factory, cfg)
                for msg in msgs:
                    barrier.wait(timeout=2.0)
                    if msg.topic() == "order.completed":
                        p_cons.consume_message(msg)
                    else:
                        r_cons.consume_message(msg)

            # Both consumers process the same purchase event concurrently (simulated redelivery).
            barrier = threading.Barrier(2)
            errors = []

            def wrapped(fn, *args):
                try:
                    fn(*args)
                except Exception as exc:
                    errors.append(exc)

            t1 = threading.Thread(target=wrapped, args=(run_consumer, kafka_a, [p_msg_a], barrier))
            t2 = threading.Thread(target=wrapped, args=(run_consumer, kafka_b, [p_msg_b], barrier))
            t1.start()
            t2.start()
            t1.join(timeout=5.0)
            t2.join(timeout=5.0)
            self.assertFalse(t1.is_alive())
            self.assertFalse(t2.is_alive())
            self.assertEqual(errors, [])

            # Return event arrives after purchase is APPLIED.
            r_kafka = MagicMock()
            r_kafka.commit.side_effect = ack_checking_db
            ReturnKafkaConsumer(r_kafka, make_interaction_service(), session_factory, cfg).consume_message(r_msg)

            self.assertEqual(len(seen_committed_before_ack), 3)
            self.assertTrue(all(seen_committed_before_ack))
            with session_factory() as db:
                orders = db.scalars(select(CompletedPurchaseOrder)).all()
                inbox = db.scalars(select(OrderEventInbox)).all()
                interactions = db.scalars(select(InteractionEvent)).all()
                self.assertEqual(len(orders), 1)
                self.assertEqual(len([r for r in inbox if r.event_type == "ORDER_COMPLETED"]), 1)
                self.assertEqual(len([r for r in inbox if r.event_type == "RETURN_COMPLETED" and r.status == "APPLIED"]), 1)
                self.assertEqual(len([i for i in interactions if i.event_type == "PURCHASE"]), 1)
                self.assertEqual(len([i for i in interactions if i.event_type == "RETURN"]), 1)
            engine.dispose()

    def test_stop_during_worker_factory_cancels_start_without_spawning_thread(self):
        cfg = make_settings(kafka_consumer_enabled=True)
        entered_factory = threading.Event()
        release_factory = threading.Event()
        consumer = MagicMock()
        consumer.poll.return_value = None

        def slow_factory(**kwargs):
            entered_factory.set()
            release_factory.wait(timeout=2.0)
            return worker_module.KafkaWorker(
                consumer=consumer,
                purchase_consumer=MagicMock(),
                return_consumer=MagicMock(),
                settings=cfg,
                poll_timeout=0.02,
                error_backoff=0,
                install_signals=False,
                on_state=kwargs["on_state"],
            )

        embedded = worker_module.EmbeddedKafkaConsumer(cfg, worker_factory=slow_factory, environment={})
        starter = threading.Thread(target=embedded.start)
        starter.start()
        self.assertTrue(entered_factory.wait(timeout=2.0))
        embedded.stop()
        self.assertEqual(embedded.snapshot().state, "STOPPED")
        release_factory.set()
        starter.join(timeout=2.0)
        self.assertFalse(starter.is_alive())
        self.assertIsNone(embedded._thread)
        consumer.subscribe.assert_not_called()
        consumer.poll.assert_not_called()
        consumer.close.assert_called_once()
        self.assertEqual(embedded.snapshot().state, "STOPPED")

    def test_concurrent_double_start_spawns_only_one_consumer_thread(self):
        cfg = make_settings(kafka_consumer_enabled=True)
        entered_factory = threading.Event()
        release_factory = threading.Event()
        created = []
        consumers = []

        def slow_factory(**kwargs):
            entered_factory.set()
            release_factory.wait(timeout=2.0)
            consumer = MagicMock()
            consumer.poll.return_value = None
            consumers.append(consumer)
            worker = worker_module.KafkaWorker(
                consumer=consumer,
                purchase_consumer=MagicMock(),
                return_consumer=MagicMock(),
                settings=cfg,
                poll_timeout=0.02,
                error_backoff=0,
                install_signals=False,
                on_state=kwargs["on_state"],
            )
            created.append(worker)
            return worker

        embedded = worker_module.EmbeddedKafkaConsumer(cfg, worker_factory=slow_factory, environment={})
        t1 = threading.Thread(target=embedded.start)
        t2 = threading.Thread(target=embedded.start)
        t1.start()
        self.assertTrue(entered_factory.wait(timeout=2.0))
        t2.start()
        t2.join(timeout=2.0)
        self.assertFalse(t2.is_alive())
        release_factory.set()
        t1.join(timeout=2.0)
        self.assertFalse(t1.is_alive())
        try:
            self.assertEqual(len(created), 1)
            self.assertEqual(len(consumers), 1)
        finally:
            embedded.stop()
        self.assertEqual(embedded.snapshot().state, "STOPPED")

    def test_rejects_sasl_ssl_vars_from_dotenv_file_and_ignores_spoofed_flag(self):
        import os

        for extra_line in ("KAFKA_SASL_MECHANISM=PLAIN", "kafka_ssl_ca_location=/tmp/fake.pem"):
            with self.subTest(extra_line=extra_line), tempfile.TemporaryDirectory() as tmpdir:
                env_path = Path(tmpdir) / ".env"
                env_path.write_text(
                    "APP_ENVIRONMENT=production\n"
                    "MYSQL_HOST=db.internal\n"
                    "MYSQL_DATABASE=recommend_app\n"
                    "MYSQL_USER=rec_user\n"
                    "MYSQL_PASSWORD=rec_password_placeholder\n"
                    "KAFKA_BOOTSTRAP_SERVERS=broker.internal:19092\n"
                    "KAFKA_CONSUMER_ENABLED=true\n"
                    "KAFKA_CONSUMER_EXPECTED_MYSQL_HOST=db.internal\n"
                    "KAFKA_CONSUMER_EXPECTED_MYSQL_DATABASE=recommend_app\n"
                    "KAFKA_CONSUMER_EXPECTED_BOOTSTRAP_SERVERS=broker.internal:19092\n"
                    "KAFKA_UNSUPPORTED_SECURITY_CONFIG_PRESENT=false\n"
                    f"ORDER_KAFKA_VERIFICATION_KEYS={KEYRING}\n"
                    f"{extra_line}\n",
                    encoding="utf-8",
                )
                clean_env = {
                    k: v for k, v in os.environ.items()
                    if not k.upper().startswith(("KAFKA_SASL_", "KAFKA_SSL_"))
                    and k.upper() != "KAFKA_CONSUMER_ENABLED"
                }
                with patch.dict(os.environ, clean_env, clear=True):
                    cfg = Settings(_env_file=env_path)
                    self.assertTrue(cfg.kafka_consumer_enabled)
                    self.assertTrue(cfg.kafka_unsupported_security_config_present)
                    factory = MagicMock()
                    embedded = worker_module.EmbeddedKafkaConsumer(cfg, worker_factory=factory)
                    embedded.start()
                    factory.assert_not_called()
                    self.assertEqual(embedded.snapshot().state, "FAILED")
                    self.assertEqual(embedded.snapshot().error_code, "UNSUPPORTED_SECURITY_PROTOCOL")
                    with patch("app.kafka.purchase_consumer.Consumer") as consumer_cls:
                        with self.assertRaisesRegex(ValueError, "Unsupported Kafka security configuration"):
                            create_kafka_consumer(cfg)
                    consumer_cls.assert_not_called()

    def test_offset_review_error_is_preserved_when_close_also_fails(self):
        snapshots = []
        consumer = MagicMock()
        err_msg = MagicMock()
        err_msg.error.return_value = SimpleNamespace(code=lambda: KafkaError.OFFSET_OUT_OF_RANGE)
        err_msg.topic.return_value = "order.completed"
        err_msg.partition.return_value = 0
        consumer.poll.return_value = err_msg
        consumer.close.side_effect = RuntimeError("close failure")
        worker = worker_module.KafkaWorker(
            consumer=consumer,
            purchase_consumer=MagicMock(),
            return_consumer=MagicMock(),
            settings=make_settings(),
            poll_timeout=0.01,
            error_backoff=0,
            install_signals=False,
            on_state=snapshots.append,
        )
        with self.assertLogs("app.kafka.worker", level=logging.ERROR):
            with self.assertRaisesRegex(RuntimeError, "KAFKA_OFFSET_REVIEW_REQUIRED"):
                worker.run()
        self.assertEqual(snapshots[-1].state, "FAILED")
        self.assertEqual(snapshots[-1].error_code, "KAFKA_OFFSET_REVIEW_REQUIRED")

    def test_on_assign_clears_broker_error_but_preserves_poll_error_until_success(self):
        snapshots = []
        consumer = MagicMock()
        purchase = MagicMock()
        good_msg = FakeKafkaMessage("order.completed", 0, 1, "k1", {})
        tp0 = TopicPartition("order.completed", 0)
        worker = worker_module.KafkaWorker(
            consumer=consumer,
            purchase_consumer=purchase,
            return_consumer=MagicMock(),
            settings=make_settings(),
            poll_timeout=0.01,
            error_backoff=0,
            install_signals=False,
            on_state=snapshots.append,
        )
        with self.assertLogs("app.kafka.worker", level=logging.ERROR):
            worker._handle_broker_error(SimpleNamespace(code=lambda: -195))
        self.assertEqual((snapshots[-1].state, snapshots[-1].error_code), ("DEGRADED", "KAFKA_BROKER_ERROR"))
        worker._on_assign(consumer, [tp0])
        self.assertEqual((snapshots[-1].state, snapshots[-1].error_code), ("RUNNING", None))

        poll_actions = iter([RuntimeError("poll boom"), "reassign", good_msg])

        def subscribe(topics, on_assign=None, on_revoke=None):
            on_assign(consumer, [tp0])
            self._test_assign = on_assign

        def poll(**_kwargs):
            try:
                action = next(poll_actions)
            except StopIteration:
                worker.request_stop()
                return None
            if isinstance(action, Exception):
                raise action
            if action == "reassign":
                self._test_assign(consumer, [tp0])
                # Non-empty assignment must NOT clear POLL_ERROR.
                self.assertEqual((snapshots[-1].state, snapshots[-1].error_code), ("DEGRADED", "POLL_ERROR"))
                return None
            return action

        consumer.subscribe.side_effect = subscribe
        consumer.poll.side_effect = poll
        with self.assertLogs("app.kafka.worker", level=logging.ERROR):
            worker.run()
        self.assertEqual((snapshots[-1].state, snapshots[-1].error_code), ("RUNNING", None))


if __name__ == "__main__":
    unittest.main()
