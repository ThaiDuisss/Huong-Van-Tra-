package org.hvtra.paymentservice.outbox.polling;

import com.fasterxml.jackson.core.JsonProcessingException;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.errors.InvalidTopicException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.support.SendResult;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Slf4j
final class PaymentOutboxPollingPublisher implements AutoCloseable {
    private final PaymentOutboxPublicationStore publications;
    private final PaymentOutboxRecordFactory records;
    private final KafkaOperations<String, String> kafka;
    private final PaymentOutboxPollingProperties settings;
    private final Runnable closeProducer;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("payment-outbox-poll").daemon().factory());

    PaymentOutboxPollingPublisher(PaymentOutboxPublicationStore publications,
                                  PaymentOutboxRecordFactory records,
                                  KafkaOperations<String, String> kafka,
                                  PaymentOutboxPollingProperties settings,
                                  Runnable closeProducer) {
        this.publications = publications;
        this.records = records;
        this.kafka = kafka;
        this.settings = settings;
        this.closeProducer = closeProducer;
    }

    void start() {
        scheduler.scheduleWithFixedDelay(this::pollSafely, 0, settings.intervalMs(), TimeUnit.MILLISECONDS);
    }

    private void pollSafely() {
        try {
            pollOnce();
        } catch (RuntimeException exception) {
            log.warn("Payment Outbox polling interrupted", exception);
        }
    }

    void pollOnce() {
        for (long sequence : publications.due(settings.batchSize())) {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            publications.claim(sequence, settings.leaseMs()).ifPresent(this::publish);
        }
    }

    private void publish(PollingPaymentEvent event) {
        ProducerRecord<String, String> record;
        try {
            record = records.create(event);
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            quarantine(event, "INVALID_OUTBOX_RECORD");
            return;
        }

        SendResult<String, String> result;
        try {
            result = kafka.send(record).get(settings.ackTimeoutMs(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return;
        } catch (TimeoutException exception) {
            retry(event, "KAFKA_ACK_TIMEOUT");
            return;
        } catch (ExecutionException | RuntimeException exception) {
            recordKafkaFailure(event, exception);
            return;
        }
        if (result == null || !result.getRecordMetadata().hasOffset()) {
            retry(event, "KAFKA_ACK_MISSING_OFFSET");
        } else if (!publications.sent(event)) {
            log.warn("Payment Outbox ACK arrived after claim changed. eventId={}", event.eventId());
        }
    }

    private void recordKafkaFailure(PollingPaymentEvent event, Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof RecordTooLargeException || cause instanceof InvalidTopicException
                    || cause instanceof SerializationException) {
                quarantine(event, "KAFKA_TERMINAL_RECORD");
                return;
            }
        }
        retry(event, "KAFKA_SEND_FAILED");
    }

    private void retry(PollingPaymentEvent event, String code) {
        if (publications.retry(event, settings.retryDelayMs(event.attempts()), code)
                && (event.attempts() == 1 || event.attempts() % 10 == 0)) {
            log.warn("Payment Outbox retry. eventId={} eventType={} attempts={} code={}",
                    event.eventId(), event.eventType(), event.attempts(), code);
        }
    }

    private void quarantine(PollingPaymentEvent event, String code) {
        if (publications.quarantine(event, code)) {
            log.error("Payment Outbox event quarantined. eventId={} eventType={} code={}",
                    event.eventId(), event.eventType(), code);
        }
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
        closeProducer.run();
    }
}
