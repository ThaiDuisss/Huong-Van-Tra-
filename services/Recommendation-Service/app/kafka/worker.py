import logging
import signal
import sys
import time
from typing import Any

from confluent_kafka import Consumer, KafkaError, TopicPartition

from app.core.config import Settings, get_settings
from app.kafka.purchase_consumer import (
    PurchaseKafkaConsumer,
    create_kafka_consumer,
)
from app.kafka.return_consumer import ReturnKafkaConsumer
from app.kafka.signed_order_event import OrderIngressError, load_keyring

logger = logging.getLogger(__name__)


class WorkerProtectiveStop(RuntimeError):
    """A fatal stop that must never be reported as a requested shutdown."""


class KafkaWorker:
    """
    Standalone Kafka Worker Runtime for Recommendation-Service.
    Subscribes to 'order.completed' and 'notification.return.completed',
    polls messages in a controlled loop, dispatches processing to
    PurchaseKafkaConsumer or ReturnKafkaConsumer based on topic,
    and supports graceful shutdown.
    """

    def __init__(
        self,
        consumer: Consumer | None = None,
        purchase_consumer: PurchaseKafkaConsumer | None = None,
        return_consumer: ReturnKafkaConsumer | None = None,
        settings: Settings | None = None,
        poll_timeout: float = 1.0,
        error_backoff: float = 1.0,
    ) -> None:
        self.settings = settings or get_settings()
        self.poll_timeout = poll_timeout
        self.error_backoff = error_backoff
        self.running = False
        self.shutdown_requested = False

        if consumer is None:
            load_keyring(self.settings.order_kafka_verification_keys.get_secret_value())
        self.consumer = consumer or create_kafka_consumer(self.settings)
        self.purchase_consumer = purchase_consumer or PurchaseKafkaConsumer(
            consumer=self.consumer,
            settings=self.settings,
        )
        self.return_consumer = return_consumer or ReturnKafkaConsumer(
            consumer=self.consumer,
            settings=self.settings,
        )

    def _signal_handler(self, signum: int, frame: Any) -> None:
        signame = (
            signal.Signals(signum).name
            if signum in signal.Signals.__members__.values()
            else str(signum)
        )
        logger.info("Shutdown signal received (%s), stopping poll loop...", signame)
        self.shutdown_requested = True
        self.running = False

    def setup_signals(self) -> None:
        try:
            signal.signal(signal.SIGINT, self._signal_handler)
            signal.signal(signal.SIGTERM, self._signal_handler)
        except (ValueError, AttributeError) as exc:
            logger.debug(
                "Could not register signal handlers (likely running outside main thread): %s",
                exc,
            )

    def _pause_failed_partition(self, msg: Any) -> bool:
        topic = msg.topic() if callable(getattr(msg, "topic", None)) else None
        partition = (
            msg.partition() if callable(getattr(msg, "partition", None)) else None
        )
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
                "Failed to pause poisoned Kafka partition topic=%s, partition=%s, offset=%s: %s. "
                "Stopping worker to prevent committing past the failed message.",
                topic,
                partition,
                offset,
                pause_exc,
                exc_info=True,
            )
            return False

        logger.error(
            "Paused poisoned Kafka partition topic=%s, partition=%s at failed offset=%s. "
            "No later offset from this partition will be processed or committed in this worker session.",
            topic,
            partition,
            offset,
        )
        return True

    def run(self) -> int:
        topics = [
            self.settings.kafka_order_completed_topic,
            self.settings.kafka_return_completed_topic,
        ]
        logger.info(
            "Recommendation Kafka worker starting. "
            "Kafka bootstrap: %s, consumer group: %s, topics: %s, auto commit = false",
            self.settings.kafka_bootstrap_servers,
            self.settings.kafka_group_id,
            topics,
        )

        self.setup_signals()
        self.running = True
        self.shutdown_requested = False
        blocked_partitions = set()

        try:
            self.consumer.subscribe(topics)
            logger.info("Subscribed to topics: %s", topics)
            while self.running:
                try:
                    msg = self.consumer.poll(timeout=self.poll_timeout)
                except Exception as poll_exc:
                    logger.error(
                        "Error during Kafka consumer poll: %s",
                        poll_exc,
                        exc_info=True,
                    )
                    time.sleep(self.error_backoff)
                    continue

                if msg is None:
                    continue

                if hasattr(msg, "error") and callable(msg.error):
                    err = msg.error()
                    if err is not None:
                        error_code = err.code()
                        if error_code in (KafkaError._AUTO_OFFSET_RESET, KafkaError.OFFSET_OUT_OF_RANGE,
                                          KafkaError._NO_OFFSET):
                            logger.error(
                                "Kafka offset requires operator review topic=%s partition=%s error_code=%s",
                                msg.topic(), msg.partition(), error_code,
                            )
                            raise RuntimeError("KAFKA_OFFSET_REVIEW_REQUIRED")
                        if error_code == KafkaError._PARTITION_EOF:
                            logger.debug(
                                "Reached end of partition: topic=%s, partition=%s, offset=%s",
                                msg.topic(),
                                msg.partition(),
                                msg.offset(),
                            )
                        else:
                            logger.error(
                                "Kafka consumer error received: topic=%s, partition=%s, offset=%s, error=%s",
                                msg.topic(),
                                msg.partition(),
                                msg.offset(),
                                err,
                            )
                        continue

                # Dispatch message by topic
                msg_topic = (
                    msg.topic()
                    if hasattr(msg, "topic") and callable(msg.topic)
                    else getattr(msg, "topic", None)
                )
                partition = msg.partition()
                if (msg_topic, partition) in blocked_partitions:
                    continue

                try:
                    if msg_topic == self.settings.kafka_order_completed_topic:
                        self.purchase_consumer.consume_message(msg)
                    elif msg_topic == self.settings.kafka_return_completed_topic:
                        self.return_consumer.consume_message(msg)
                    else:
                        logger.warning(
                            "Received message from unexpected topic '%s' (partition=%s, offset=%s). Skipping.",
                            msg_topic,
                            getattr(msg, "partition", lambda: "unknown")(),
                            getattr(msg, "offset", lambda: "unknown")(),
                        )
                except Exception as proc_exc:
                    logger.error(
                        "Processing failed for message from topic=%s, partition=%s, offset=%s: %s",
                        msg_topic,
                        getattr(msg, "partition", lambda: "unknown")(),
                        getattr(msg, "offset", lambda: "unknown")(),
                        str(proc_exc) if isinstance(proc_exc, OrderIngressError) else type(proc_exc).__name__,
                    )
                    blocked_partitions.add((msg_topic, partition))
                    if not self._pause_failed_partition(msg):
                        raise WorkerProtectiveStop("KAFKA_PARTITION_PAUSE_FAILED") from None
                    # Keep polling other assigned partitions after a bounded backoff.
                    time.sleep(self.error_backoff)

        finally:
            self.running = False
            logger.info("Stopping poll loop and closing Kafka consumer...")
            try:
                self.consumer.close()
            except Exception as close_exc:
                logger.error("Error while closing Kafka consumer: %s", type(close_exc).__name__)
                raise WorkerProtectiveStop("KAFKA_CONSUMER_CLOSE_FAILED") from None
            logger.info("Kafka consumer closed. Worker stopped.")
        return 0 if self.shutdown_requested else 70


# Backward compatibility alias
PurchaseWorker = KafkaWorker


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
