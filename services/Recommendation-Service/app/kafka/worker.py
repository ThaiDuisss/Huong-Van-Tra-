import asyncio
from contextlib import asynccontextmanager
from dataclasses import dataclass
import logging
import signal
import threading
from typing import Any, Callable

from confluent_kafka import Consumer, KafkaError, TopicPartition

from app.core.config import Settings, get_settings
from app.kafka.purchase_consumer import (
    PurchaseKafkaConsumer,
    create_kafka_consumer,
    validate_kafka_security_settings,
)
from app.kafka.return_consumer import ReturnKafkaConsumer
from app.kafka.signed_order_event import OrderIngressError, load_keyring

logger = logging.getLogger(__name__)


class WorkerProtectiveStop(RuntimeError):
    """A fatal stop that must never be reported as a requested shutdown."""


class EmbeddedConsumerConfigError(ValueError):
    """Controlled configuration failure code without secret or endpoint values."""

    def __init__(self, code: str) -> None:
        self.code = code
        super().__init__(code)


@dataclass(frozen=True)
class ConsumerHealthSnapshot:
    state: str
    error_code: str | None = None
    assigned_partitions: int = 0
    paused_partitions: int = 0


def _non_empty(value: object) -> str | None:
    if not isinstance(value, str):
        return None
    stripped = value.strip()
    return stripped if stripped and stripped == value else None


def _validate_embedded_kafka_settings(
    settings: Settings,
    environment: dict[str, str] | None = None,
) -> None:
    """Validate minimal embedded consumer configuration before constructing Kafka clients."""
    required_values = (
        getattr(settings, "mysql_host", None),
        getattr(settings, "mysql_database", None),
        getattr(settings, "mysql_user", None),
        getattr(settings, "kafka_bootstrap_servers", None),
        getattr(settings, "kafka_group_id", None),
        getattr(settings, "kafka_order_completed_topic", None),
        getattr(settings, "kafka_return_completed_topic", None),
    )
    if any(_non_empty(value) is None for value in required_values):
        raise EmbeddedConsumerConfigError("INVALID_KAFKA_CONFIG")
    password_secret = getattr(settings, "mysql_password", None)
    password = password_secret.get_secret_value() if password_secret is not None else ""
    if not password:
        raise EmbeddedConsumerConfigError("INVALID_KAFKA_CONFIG")
    if any(ch in settings.mysql_host for ch in "/@?#") or any(
        ch in settings.kafka_bootstrap_servers for ch in "/@?#"
    ):
        raise EmbeddedConsumerConfigError("ENDPOINT_MUST_NOT_CONTAIN_CREDENTIALS")
    if settings.kafka_order_completed_topic == settings.kafka_return_completed_topic:
        raise EmbeddedConsumerConfigError("INVALID_KAFKA_CONFIG")
    if settings.kafka_enable_auto_commit:
        raise EmbeddedConsumerConfigError("MANUAL_COMMIT_REQUIRED")
    if settings.kafka_auto_offset_reset != "error":
        raise EmbeddedConsumerConfigError("INVALID_OFFSET_RESET_POLICY")
    try:
        validate_kafka_security_settings(settings, environment=environment)
    except ValueError:
        raise EmbeddedConsumerConfigError("UNSUPPORTED_SECURITY_PROTOCOL") from None

    bindings = (
        (settings.kafka_consumer_expected_mysql_host, settings.mysql_host),
        (settings.kafka_consumer_expected_mysql_database, settings.mysql_database),
        (settings.kafka_consumer_expected_bootstrap_servers, settings.kafka_bootstrap_servers),
    )
    if getattr(settings, "app_environment", "production") == "production":
        if any(_non_empty(expected) is None for expected, _ in bindings):
            raise EmbeddedConsumerConfigError("MISSING_TARGET_BINDING")
    for expected, actual in bindings:
        if expected is not None and _non_empty(expected) != actual:
            raise EmbeddedConsumerConfigError("TARGET_MISMATCH")

    try:
        load_keyring(settings.order_kafka_verification_keys.get_secret_value())
    except Exception:
        raise EmbeddedConsumerConfigError("INVALID_KEYRING") from None


def _error_code(error: Any) -> Any:
    code = getattr(error, "code", None)
    return code() if callable(code) else code


class KafkaWorker:
    """
    Kafka Worker Runtime for Recommendation-Service (standalone or embedded).
    Subscribes to 'order.completed' and 'notification.return.completed',
    verifies signatures, persists inbox + business effects before synchronous
    manual offset commit, and pauses poisoned partitions.
    """

    def __init__(
        self,
        consumer: Consumer | None = None,
        purchase_consumer: PurchaseKafkaConsumer | None = None,
        return_consumer: ReturnKafkaConsumer | None = None,
        settings: Settings | None = None,
        poll_timeout: float = 1.0,
        error_backoff: float = 1.0,
        *,
        install_signals: bool = True,
        on_state: Callable[[ConsumerHealthSnapshot], None] | None = None,
    ) -> None:
        self.settings = settings or get_settings()
        self.poll_timeout = poll_timeout
        self.error_backoff = error_backoff
        self.install_signals = install_signals
        self._on_state = on_state
        self._state_lock = threading.Lock()
        self._stop_event = threading.Event()
        self.running = False
        self.shutdown_requested = False
        self._assigned_partitions: set[tuple[str, int]] = set()
        self._blocked_partitions: set[tuple[str, int]] = set()
        self._assignment_seen = False
        self._transient_error: str | None = None

        if consumer is None:
            load_keyring(self.settings.order_kafka_verification_keys.get_secret_value())
        self.consumer = consumer or create_kafka_consumer(
            self.settings,
            error_callback=self._handle_broker_error,
        )
        self.purchase_consumer = purchase_consumer or PurchaseKafkaConsumer(
            consumer=self.consumer,
            settings=self.settings,
        )
        self.return_consumer = return_consumer or ReturnKafkaConsumer(
            consumer=self.consumer,
            settings=self.settings,
        )

    def _emit_snapshot(self, state: str, error_code: str | None = None) -> None:
        if self._on_state is None:
            return
        with self._state_lock:
            assigned_count = len(self._assigned_partitions)
            paused_count = len(self._blocked_partitions)
        self._on_state(
            ConsumerHealthSnapshot(
                state=state,
                error_code=error_code,
                assigned_partitions=assigned_count,
                paused_partitions=paused_count,
            )
        )

    def _emit_live_health(self) -> None:
        if self._on_state is None or self._stop_event.is_set():
            return
        with self._state_lock:
            if self._blocked_partitions:
                state, error_code = "DEGRADED", "PARTITION_PAUSED"
            elif self._transient_error is not None:
                state, error_code = "DEGRADED", self._transient_error
            elif not self._assignment_seen:
                state, error_code = "STARTING", None
            elif self._assigned_partitions:
                state, error_code = "RUNNING", None
            else:
                state, error_code = "STANDBY", None
            assigned_count = len(self._assigned_partitions)
            paused_count = len(self._blocked_partitions)
        self._on_state(
            ConsumerHealthSnapshot(
                state=state,
                error_code=error_code,
                assigned_partitions=assigned_count,
                paused_partitions=paused_count,
            )
        )

    def _handle_broker_error(self, error: Any) -> None:
        code = _error_code(error)
        logger.error("Kafka client error reported code=%s", code)
        with self._state_lock:
            self._transient_error = "KAFKA_BROKER_ERROR"
        self._emit_live_health()

    def _on_assign(self, _consumer: Any, partitions: list[Any]) -> None:
        assigned = {
            (getattr(tp, "topic", None), getattr(tp, "partition", None))
            for tp in (partitions or [])
            if getattr(tp, "topic", None) is not None and getattr(tp, "partition", None) is not None
        }
        with self._state_lock:
            self._assignment_seen = True
            self._assigned_partitions = assigned
            # Non-empty assignment confirms coordinator connectivity, not poll() health.
            if assigned and self._transient_error == "KAFKA_BROKER_ERROR":
                self._transient_error = None
        self._emit_live_health()

    def _on_revoke(self, _consumer: Any, partitions: list[Any]) -> None:
        revoked = {
            (getattr(tp, "topic", None), getattr(tp, "partition", None))
            for tp in (partitions or [])
        }
        with self._state_lock:
            self._assigned_partitions.difference_update(revoked)
            # Reassigned partitions restart unpaused in librdkafka; keep Python state in sync.
            self._blocked_partitions.difference_update(revoked)
        self._emit_live_health()

    def request_stop(self) -> None:
        """Monotonic stop request safe to call from another thread before run() starts."""
        self.shutdown_requested = True
        self.running = False
        self._stop_event.set()

    def _signal_handler(self, signum: int, frame: Any) -> None:
        signame = (
            signal.Signals(signum).name
            if signum in signal.Signals.__members__.values()
            else str(signum)
        )
        logger.info("Shutdown signal received (%s), stopping poll loop...", signame)
        self.request_stop()

    def setup_signals(self) -> None:
        if not self.install_signals:
            return
        try:
            signal.signal(signal.SIGINT, self._signal_handler)
            signal.signal(signal.SIGTERM, self._signal_handler)
        except (ValueError, AttributeError):
            logger.debug("Could not register signal handlers outside main thread")

    def _pause_failed_partition(self, msg: Any) -> bool:
        topic = msg.topic() if callable(getattr(msg, "topic", None)) else None
        partition = msg.partition() if callable(getattr(msg, "partition", None)) else None
        offset = msg.offset() if callable(getattr(msg, "offset", None)) else None

        if topic is None or partition is None:
            logger.critical(
                "Cannot pause failed Kafka message because topic/partition metadata is missing. "
                "Stopping worker to protect offsets."
            )
            return False

        try:
            self.consumer.pause([TopicPartition(topic, partition)])
        except Exception as pause_exc:
            logger.critical(
                "Failed to pause poisoned Kafka partition topic=%s partition=%s offset=%s error=%s",
                topic,
                partition,
                offset,
                type(pause_exc).__name__,
            )
            return False

        logger.error(
            "Paused poisoned Kafka partition topic=%s partition=%s at failed offset=%s",
            topic,
            partition,
            offset,
        )
        return True

    def _wait_backoff(self) -> None:
        if self.error_backoff > 0:
            self._stop_event.wait(self.error_backoff)

    def run(self) -> int:
        topics = [
            self.settings.kafka_order_completed_topic,
            self.settings.kafka_return_completed_topic,
        ]
        logger.info(
            "Recommendation Kafka worker starting. group=%s topics=%s auto_commit=false",
            self.settings.kafka_group_id,
            topics,
        )

        self.setup_signals()
        if self._stop_event.is_set():
            logger.info("Stop requested before subscribe; exiting worker cleanly.")
            return 0
        self.running = True
        self._emit_live_health()

        fatal_exc: BaseException | None = None
        try:
            self.consumer.subscribe(
                topics,
                on_assign=self._on_assign,
                on_revoke=self._on_revoke,
            )
            logger.info("Subscribed to topics: %s", topics)
            while self.running and not self._stop_event.is_set():
                try:
                    msg = self.consumer.poll(timeout=self.poll_timeout)
                except Exception as poll_exc:
                    logger.error("Error during Kafka consumer poll error=%s", type(poll_exc).__name__)
                    with self._state_lock:
                        self._transient_error = "POLL_ERROR"
                    self._emit_live_health()
                    self._wait_backoff()
                    continue

                if msg is None:
                    continue

                if hasattr(msg, "error") and callable(msg.error):
                    err = msg.error()
                    if err is not None:
                        error_code = _error_code(err)
                        if error_code in (
                            KafkaError._AUTO_OFFSET_RESET,
                            KafkaError.OFFSET_OUT_OF_RANGE,
                            KafkaError._NO_OFFSET,
                        ):
                            logger.error(
                                "Kafka offset requires operator review topic=%s partition=%s error_code=%s",
                                msg.topic(),
                                msg.partition(),
                                error_code,
                            )
                            self._emit_snapshot("FAILED", "KAFKA_OFFSET_REVIEW_REQUIRED")
                            raise RuntimeError("KAFKA_OFFSET_REVIEW_REQUIRED")
                        if error_code == KafkaError._PARTITION_EOF:
                            logger.debug(
                                "Reached end of partition topic=%s partition=%s offset=%s",
                                msg.topic(),
                                msg.partition(),
                                msg.offset(),
                            )
                        else:
                            logger.error(
                                "Kafka consumer error topic=%s partition=%s offset=%s error_code=%s",
                                msg.topic(),
                                msg.partition(),
                                msg.offset(),
                                error_code,
                            )
                            with self._state_lock:
                                self._transient_error = "KAFKA_BROKER_ERROR"
                            self._emit_live_health()
                        continue

                msg_topic = (
                    msg.topic()
                    if hasattr(msg, "topic") and callable(msg.topic)
                    else getattr(msg, "topic", None)
                )
                partition = msg.partition()
                with self._state_lock:
                    is_blocked = (msg_topic, partition) in self._blocked_partitions
                if is_blocked:
                    continue

                try:
                    if msg_topic == self.settings.kafka_order_completed_topic:
                        self.purchase_consumer.consume_message(msg)
                    elif msg_topic == self.settings.kafka_return_completed_topic:
                        self.return_consumer.consume_message(msg)
                    else:
                        logger.warning(
                            "Received message from unexpected topic=%s partition=%s offset=%s",
                            msg_topic,
                            getattr(msg, "partition", lambda: "unknown")(),
                            getattr(msg, "offset", lambda: "unknown")(),
                        )
                        continue
                except Exception as proc_exc:
                    reason = (
                        str(proc_exc)
                        if isinstance(proc_exc, OrderIngressError)
                        else type(proc_exc).__name__
                    )
                    logger.error(
                        "Processing failed topic=%s partition=%s offset=%s reason=%s",
                        msg_topic,
                        getattr(msg, "partition", lambda: "unknown")(),
                        getattr(msg, "offset", lambda: "unknown")(),
                        reason,
                    )
                    with self._state_lock:
                        self._blocked_partitions.add((msg_topic, partition))
                    if not self._pause_failed_partition(msg):
                        self._emit_snapshot("FAILED", "KAFKA_PARTITION_PAUSE_FAILED")
                        raise WorkerProtectiveStop("KAFKA_PARTITION_PAUSE_FAILED") from None
                    self._emit_live_health()
                    self._wait_backoff()
                    continue

                with self._state_lock:
                    had_transient = self._transient_error is not None
                    if had_transient:
                        self._transient_error = None
                if had_transient:
                    self._emit_live_health()

        except BaseException as exc:
            fatal_exc = exc
            raise
        finally:
            self.running = False
            logger.info("Stopping poll loop and closing Kafka consumer...")
            try:
                self.consumer.close()
            except Exception as close_exc:
                logger.error("Error while closing Kafka consumer error=%s", type(close_exc).__name__)
                if fatal_exc is None:
                    self._emit_snapshot("FAILED", "KAFKA_CONSUMER_CLOSE_FAILED")
                    raise WorkerProtectiveStop("KAFKA_CONSUMER_CLOSE_FAILED") from None
            logger.info("Kafka consumer closed. Worker stopped.")
        return 0 if self.shutdown_requested else 70


# Backward compatibility alias
PurchaseWorker = KafkaWorker


class EmbeddedKafkaConsumer:
    """Thread-managed lifecycle wrapper around KafkaWorker for FastAPI lifespan."""

    def __init__(
        self,
        settings: Settings,
        *,
        worker_factory: Callable[..., KafkaWorker] | None = None,
        environment: dict[str, str] | None = None,
    ) -> None:
        self.settings = settings
        self._worker_factory = worker_factory or KafkaWorker
        self._environment = environment
        self._lock = threading.Lock()
        self._worker: KafkaWorker | None = None
        self._thread: threading.Thread | None = None
        self._starting = False
        self._stop_requested = False
        self._snapshot = ConsumerHealthSnapshot(
            state="DISABLED" if not settings.kafka_consumer_enabled else "STARTING"
        )
        self._exit_code: int | None = None

    def _set_snapshot(self, snapshot: ConsumerHealthSnapshot) -> None:
        with self._lock:
            if self._snapshot.state in ("STOPPING", "STOPPED", "FAILED") and snapshot.state not in (
                "STOPPED",
                "FAILED",
            ):
                return
            self._snapshot = snapshot

    def snapshot(self) -> ConsumerHealthSnapshot:
        with self._lock:
            current = self._snapshot
            thread = self._thread
            if (
                thread is not None
                and not thread.is_alive()
                and current.state in ("STARTING", "RUNNING", "STANDBY", "DEGRADED", "STOPPING")
            ):
                return ConsumerHealthSnapshot(
                    state="FAILED",
                    error_code=current.error_code or "WORKER_EXITED",
                    assigned_partitions=current.assigned_partitions,
                    paused_partitions=current.paused_partitions,
                )
            return current

    def start(self) -> None:
        if not self.settings.kafka_consumer_enabled:
            self._set_snapshot(ConsumerHealthSnapshot(state="DISABLED"))
            return
        with self._lock:
            if self._stop_requested or self._starting or (self._thread is not None and self._thread.is_alive()):
                return
            self._starting = True
            self._snapshot = ConsumerHealthSnapshot(state="STARTING")
            self._exit_code = None

        try:
            _validate_embedded_kafka_settings(self.settings, environment=self._environment)
            worker = self._worker_factory(
                settings=self.settings,
                poll_timeout=self.settings.kafka_consumer_poll_timeout_seconds,
                install_signals=False,
                on_state=self._set_snapshot,
            )
        except EmbeddedConsumerConfigError as exc:
            logger.error("Embedded Kafka consumer configuration rejected code=%s", exc.code)
            with self._lock:
                self._starting = False
                if not self._stop_requested:
                    self._snapshot = ConsumerHealthSnapshot(state="FAILED", error_code=exc.code)
            return
        except Exception as exc:
            logger.error("Embedded Kafka consumer initialization failed error=%s", type(exc).__name__)
            with self._lock:
                self._starting = False
                if not self._stop_requested:
                    self._snapshot = ConsumerHealthSnapshot(state="FAILED", error_code="WORKER_INIT_FAILED")
            return

        def runner() -> None:
            try:
                exit_code = worker.run()
            except RuntimeError as exc:
                code = (
                    str(exc)
                    if str(exc)
                    in (
                        "KAFKA_OFFSET_REVIEW_REQUIRED",
                        "KAFKA_PARTITION_PAUSE_FAILED",
                        "KAFKA_CONSUMER_CLOSE_FAILED",
                    )
                    else "WORKER_RUNTIME_FAILURE"
                )
                logger.error("Embedded Kafka consumer stopped code=%s", code)
                with self._lock:
                    self._exit_code = 70
                    self._snapshot = ConsumerHealthSnapshot(state="FAILED", error_code=code)
                return
            except Exception as exc:
                logger.error("Embedded Kafka consumer crashed error=%s", type(exc).__name__)
                with self._lock:
                    self._exit_code = 70
                    self._snapshot = ConsumerHealthSnapshot(
                        state="FAILED", error_code="WORKER_RUNTIME_FAILURE"
                    )
                return
            with self._lock:
                self._exit_code = exit_code
                if exit_code == 0 and worker.shutdown_requested:
                    self._snapshot = ConsumerHealthSnapshot(state="STOPPED")
                elif self._snapshot.state != "FAILED":
                    self._snapshot = ConsumerHealthSnapshot(
                        state="FAILED", error_code="WORKER_UNEXPECTED_EXIT"
                    )

        thread = threading.Thread(
            target=runner,
            name="recommendation-kafka-consumer",
            daemon=True,
        )
        discarded_worker: KafkaWorker | None = None
        with self._lock:
            self._starting = False
            if self._stop_requested:
                discarded_worker = worker
            else:
                self._worker = worker
                self._thread = thread
                thread.start()
        if discarded_worker is not None:
            discarded_worker.request_stop()
            consumer = getattr(discarded_worker, "consumer", None)
            close = getattr(consumer, "close", None)
            if callable(close):
                try:
                    close()
                except Exception as close_exc:
                    logger.error(
                        "Error closing cancelled Kafka consumer error=%s",
                        type(close_exc).__name__,
                    )

    def stop(self) -> None:
        with self._lock:
            self._stop_requested = True
            worker = self._worker
            thread = self._thread
            if worker is None or thread is None:
                if self._snapshot.state not in ("DISABLED", "FAILED"):
                    self._snapshot = ConsumerHealthSnapshot(state="STOPPED")
                return
            if self._snapshot.state not in ("FAILED", "STOPPED"):
                self._snapshot = ConsumerHealthSnapshot(
                    state="STOPPING",
                    error_code=self._snapshot.error_code,
                    assigned_partitions=self._snapshot.assigned_partitions,
                    paused_partitions=self._snapshot.paused_partitions,
                )
        worker.request_stop()
        thread.join(timeout=self.settings.kafka_consumer_shutdown_timeout_seconds)
        with self._lock:
            if thread.is_alive():
                logger.error("Embedded Kafka consumer shutdown timed out")
                self._snapshot = ConsumerHealthSnapshot(
                    state="FAILED",
                    error_code="SHUTDOWN_TIMEOUT",
                    assigned_partitions=self._snapshot.assigned_partitions,
                    paused_partitions=self._snapshot.paused_partitions,
                )
                return
            if self._exit_code == 0:
                self._snapshot = ConsumerHealthSnapshot(state="STOPPED")
            elif self._snapshot.state != "FAILED":
                self._snapshot = ConsumerHealthSnapshot(
                    state="FAILED", error_code="WORKER_UNEXPECTED_EXIT"
                )


@asynccontextmanager
async def kafka_consumer_lifespan(
    application: Any,
    *,
    settings: Settings | None = None,
    worker_factory: Callable[..., KafkaWorker] | None = None,
    environment: dict[str, str] | None = None,
):
    cfg = settings or get_settings()
    embedded = EmbeddedKafkaConsumer(
        cfg,
        worker_factory=worker_factory,
        environment=environment,
    )
    application.state.kafka_consumer = embedded
    if cfg.kafka_consumer_enabled:
        await asyncio.to_thread(embedded.start)
    try:
        yield
    finally:
        if cfg.kafka_consumer_enabled:
            await asyncio.to_thread(embedded.stop)


def main() -> int:
    logging.basicConfig(
        level=logging.INFO,
        format="%(asctime)s [%(levelname)s] %(name)s: %(message)s",
    )
    try:
        worker = KafkaWorker()
        return worker.run()
    except KeyboardInterrupt:
        return 130
    except Exception as exc:
        logger.error("Worker failed: %s", type(exc).__name__)
        return 70


if __name__ == "__main__":
    raise SystemExit(main())
