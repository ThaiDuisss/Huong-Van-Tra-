package org.hvtra.paymentservice.outbox.polling;

import java.time.Instant;

public record PollingPaymentEvent(
        long sequence,
        String claimToken,
        int attempts,
        String eventId,
        String eventType,
        int eventVersion,
        String aggregateType,
        String aggregateId,
        String key,
        String businessKey,
        String topic,
        String source,
        String sagaId,
        String correlationId,
        String causationId,
        String payload,
        Instant occurredAt
) {
}
