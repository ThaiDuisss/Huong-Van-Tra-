package org.hvtra.paymentservice.outbox.polling;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.hvtra.commonservice.common_core.kafka.outbox.dto.OutboxSaveCommand;
import org.hvtra.paymentservice.outbox.factory.PaymentOutboxEventFactory;
import org.hvtra.paymentservice.outbox.repository.OutboxEventRepository;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PaymentOutboxPollingPublisherTest {
    private static final Instant OCCURRED = Instant.parse("2026-12-10T15:06:20Z");
    private final ObjectMapper mapper = new ObjectMapper();
    private final PaymentOutboxRecordFactory records = new PaymentOutboxRecordFactory(mapper);
    private final PaymentOutboxPublicationStore publications = mock(PaymentOutboxPublicationStore.class);
    @SuppressWarnings("unchecked")
    private final KafkaOperations<String, String> kafka = mock(KafkaOperations.class);
    private final PaymentOutboxPollingProperties settings = new PaymentOutboxPollingProperties(
            PaymentOutboxPollingProperties.Mode.POLLING, 1000, 25, 200, 500, 1000, 120000);

    @Test
    void buildsRecordWithKeyPayloadAndHeadersExpectedByOrderService() throws Exception {
        PollingPaymentEvent event = event(1, "PAYMENT_SUCCEEDED");

        ProducerRecord<String, String> record = records.create(event);

        assertEquals("payment.succeeded", record.topic());
        assertEquals(event.key(), record.key());
        assertEquals(event.payload(), record.value());
        assertEquals(OCCURRED.toEpochMilli(), record.timestamp());
        assertEquals(event.eventId(), header(record, "event_id"));
        assertEquals("PAYMENT_SUCCEEDED", header(record, "event_type"));
        assertEquals("payment-service", header(record, "source_service"));
        assertEquals(event.sagaId(), header(record, "saga_id"));
        assertNull(record.headers().lastHeader("correlation_id"));
    }

    @Test
    void ackMarksSentAndTimeoutRetries() throws Exception {
        PollingPaymentEvent valid = event(1, "PAYMENT_SUCCEEDED");
        PollingPaymentEvent timeout = event(2, "PAYMENT_SUCCEEDED");
        due(valid, timeout);
        when(kafka.send(any(ProducerRecord.class)))
                .thenAnswer(call -> ack(call.getArgument(0)))
                .thenReturn(new CompletableFuture<>());
        when(publications.sent(valid)).thenReturn(true);

        poll();

        verify(publications).sent(valid);
        verify(publications).retry(timeout, 2000L, "KAFKA_ACK_TIMEOUT");
        verify(publications, never()).sent(timeout);
    }

    @Test
    void invalidPayloadIsQuarantinedWithoutSending() throws Exception {
        PollingPaymentEvent valid = event(1, "PAYMENT_SUCCEEDED");
        PollingPaymentEvent invalid = new PollingPaymentEvent(valid.sequence(), valid.claimToken(), valid.attempts(),
                UUID.randomUUID().toString(), valid.eventType(), valid.eventVersion(), valid.aggregateType(),
                valid.aggregateId(), valid.key(), valid.businessKey(), valid.topic(), valid.source(), valid.sagaId(),
                valid.correlationId(), valid.causationId(), valid.payload(), valid.occurredAt());
        due(invalid);

        poll();

        verify(publications).quarantine(invalid, "INVALID_OUTBOX_RECORD");
        verifyNoInteractions(kafka);
    }

    @Test
    void terminalKafkaErrorQuarantinesAndOtherErrorRetries() throws Exception {
        PollingPaymentEvent oversize = event(1, "PAYMENT_SUCCEEDED");
        PollingPaymentEvent broken = event(2, "PAYMENT_SUCCEEDED");
        due(oversize, broken);
        when(kafka.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new RecordTooLargeException()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException()));

        poll();

        verify(publications).quarantine(oversize, "KAFKA_TERMINAL_RECORD");
        verify(publications).retry(broken, 2000L, "KAFKA_SEND_FAILED");
    }

    @Test
    void savingEventEnqueuesInsideTransactionAndFailsOutside() {
        OutboxEventRepository repository = mock(OutboxEventRepository.class);
        TransactionalPaymentOutboxEventService service = new TransactionalPaymentOutboxEventService(
                repository, new PaymentOutboxEventFactory(mapper), publications);
        String eventId = UUID.randomUUID().toString();
        String paymentId = UUID.randomUUID().toString();
        OutboxSaveCommand command = new OutboxSaveCommand(eventId, "PAYMENT", paymentId, paymentId,
                "PAYMENT_SUCCEEDED", paymentId, "payment.succeeded", "payment-service", null, null, null,
                Map.of("eventId", eventId), Map.of());

        assertThrows(IllegalStateException.class, () -> service.saveEvent(command));
        verifyNoInteractions(repository);

        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            service.saveEvent(command);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        verify(repository).saveAndFlush(any());
        verify(publications).enqueue(eventId);
    }

    private void due(PollingPaymentEvent... events) {
        when(publications.due(settings.batchSize()))
                .thenReturn(List.of(events).stream().map(PollingPaymentEvent::sequence).toList());
        for (PollingPaymentEvent event : events) {
            when(publications.claim(event.sequence(), settings.leaseMs())).thenReturn(Optional.of(event));
        }
    }

    private void poll() {
        try (PaymentOutboxPollingPublisher publisher = new PaymentOutboxPollingPublisher(
                publications, records, kafka, settings, () -> { })) {
            publisher.pollOnce();
        }
    }

    private PollingPaymentEvent event(long sequence, String eventType) throws Exception {
        String eventId = UUID.randomUUID().toString();
        String paymentId = UUID.randomUUID().toString();
        String payload = mapper.writeValueAsString(Map.of("eventId", eventId, "eventType", eventType));
        return new PollingPaymentEvent(sequence, "token", 2, eventId, eventType, 1, "PAYMENT", paymentId,
                UUID.randomUUID().toString(), paymentId + ":attempt:1", "payment.succeeded", "payment-service",
                UUID.randomUUID().toString(), null, null, payload, OCCURRED);
    }

    private static CompletableFuture<SendResult<String, String>> ack(ProducerRecord<String, String> record) {
        RecordMetadata metadata = new RecordMetadata(new TopicPartition(record.topic(), 0), 1L, 0, 0L, 0, 0);
        return CompletableFuture.completedFuture(new SendResult<>(record, metadata));
    }

    private static String header(ProducerRecord<String, String> record, String name) {
        return new String(record.headers().lastHeader(name).value(), StandardCharsets.UTF_8);
    }
}
