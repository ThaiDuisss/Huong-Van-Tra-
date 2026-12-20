import logging
import os
from functools import cached_property
from typing import Any, Callable

from confluent_kafka import Consumer, KafkaError
from sqlalchemy.orm import Session, sessionmaker

from app.core.config import Settings, get_settings
from app.database.session import SessionLocal
from app.kafka.offset_commit import commit_message_offset
from app.kafka.signed_order_event import OrderIngressError, load_keyring, verify_order_event
from app.models.interaction_event import InteractionEvent
from app.repositories.customer_interaction_repository import CustomerInteractionRepository
from app.repositories.interaction_event_repository import InteractionEventRepository
from app.repositories.product_variant_repository import ProductVariantRepository
from app.service.interaction_service import InteractionService
from app.service.order_inbox_service import OrderInboxService
from app.service.product_resolver import ProductResolver

logger = logging.getLogger(__name__)


def validate_kafka_security_settings(
    settings: Settings,
    environment: dict[str, str] | None = None,
) -> None:
    """Fail closed on unsupported Kafka security protocols or SASL/TLS settings."""
    protocol = (getattr(settings, "kafka_security_protocol", "PLAINTEXT") or "").strip().upper()
    if protocol != "PLAINTEXT":
        raise ValueError("Unsupported Kafka security protocol")
    if environment is None:
        if getattr(settings, "kafka_unsupported_security_config_present", False):
            raise ValueError("Unsupported Kafka security configuration")
        env = os.environ
    else:
        env = environment
    for variable in env:
        if variable.upper().startswith(("KAFKA_SASL_", "KAFKA_SSL_")):
            raise ValueError("Unsupported Kafka security configuration")


def create_kafka_consumer(
    settings: Settings | None = None,
    *,
    error_callback: Callable[[Any], None] | None = None,
) -> Consumer:
    cfg = settings or get_settings()
    if cfg.kafka_enable_auto_commit:
        raise ValueError("Kafka auto-commit must be disabled for transactional ingestion")
    if cfg.kafka_auto_offset_reset != "error":
        raise ValueError("Kafka auto.offset.reset must be 'error' for durable ingestion")
    validate_kafka_security_settings(cfg)
    options: dict[str, Any] = {
        "bootstrap.servers": cfg.kafka_bootstrap_servers,
        "group.id": cfg.kafka_group_id,
        "auto.offset.reset": cfg.kafka_auto_offset_reset,
        "enable.auto.commit": False,
        "enable.auto.offset.store": False,
    }
    if error_callback is not None:
        options["error_cb"] = error_callback
    return Consumer(options)


class OrderKafkaConsumer:
    def __init__(
        self,
        consumer: Consumer | None = None,
        interaction_service: InteractionService | None = None,
        session_factory: sessionmaker[Session] = SessionLocal,
        settings: Settings | None = None,
    ) -> None:
        self.settings = settings or get_settings()
        self.consumer = consumer
        self.session_factory = session_factory
        self.inbox = OrderInboxService(interaction_service or InteractionService(
            product_resolver=ProductResolver(ProductVariantRepository()),
            interaction_event_repository=InteractionEventRepository(),
            customer_interaction_repository=CustomerInteractionRepository(),
        ))

    @cached_property
    def signing_keys(self):
        return load_keyring(self.settings.order_kafka_verification_keys.get_secret_value())

    def consume_message(self, msg: Any) -> list[InteractionEvent]:
        error = msg.error()
        if error is not None:
            if error.code() == KafkaError._PARTITION_EOF:
                return []
            raise RuntimeError("KAFKA_MESSAGE_ERROR")

        event = verify_order_event(msg, event_type=self.event_type,
                                   topic=getattr(self.settings, self.topic_setting), keys=self.signing_keys)
        key = self.signing_keys[event.key_id, event.key_version]
        with self.session_factory() as db:
            with db.begin():
                events, receipt = self.inbox.stage(db, event, key)
                replayable = receipt.receipt.get("replay_level") == "POLICY_PROJECTION"
                status, error_code = receipt.status, receipt.error_code
            for interaction in events:
                db.refresh(interaction)

        if not replayable:
            raise OrderIngressError("RECEIPT_DIAGNOSTIC_ONLY")
        if self.consumer is not None:
            commit_message_offset(self.consumer, msg)
            if status == "UNRESOLVED":
                logger.warning(
                    "Acknowledged durable unresolved receipt topic=%s partition=%s offset=%s reason=%s",
                    event.topic, event.partition, event.offset, error_code,
                )
        return events


class PurchaseKafkaConsumer(OrderKafkaConsumer):
    event_type = "ORDER_COMPLETED"
    topic_setting = "kafka_order_completed_topic"
