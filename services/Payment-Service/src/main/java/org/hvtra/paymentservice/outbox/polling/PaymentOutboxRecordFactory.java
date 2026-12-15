package org.hvtra.paymentservice.outbox.polling;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.hvtra.commonservice.common_core.kafka.event.EventHeaders;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;

final class PaymentOutboxRecordFactory {
    private final ObjectMapper mapper;

    PaymentOutboxRecordFactory(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    ProducerRecord<String, String> create(PollingPaymentEvent event) throws JsonProcessingException {
        JsonNode body = mapper.readTree(event.payload());
        if (body == null || !body.isObject()
                || !event.eventId().equals(body.path("eventId").textValue())
                || !event.eventType().equals(body.path("eventType").textValue())
                || !StringUtils.hasText(event.topic())
                || !StringUtils.hasText(event.key())) {
            throw new IllegalArgumentException("Invalid Payment outbox event");
        }

        RecordHeaders headers = new RecordHeaders();
        header(headers, EventHeaders.EVENT_ID, event.eventId());
        header(headers, EventHeaders.EVENT_TYPE, event.eventType());
        header(headers, EventHeaders.EVENT_VERSION, Integer.toString(event.eventVersion()));
        header(headers, EventHeaders.SOURCE_SERVICE, event.source());
        header(headers, EventHeaders.SAGA_ID, event.sagaId());
        header(headers, EventHeaders.CORRELATION_ID, event.correlationId());
        header(headers, EventHeaders.CAUSATION_ID, event.causationId());
        header(headers, "aggregate_type", event.aggregateType());
        header(headers, "aggregate_id", event.aggregateId());
        header(headers, "business_key", event.businessKey());

        return new ProducerRecord<>(event.topic(), null, event.occurredAt().toEpochMilli(),
                event.key(), event.payload(), headers);
    }

    private static void header(RecordHeaders headers, String name, String value) {
        if (value != null) {
            headers.add(name, value.getBytes(StandardCharsets.UTF_8));
        }
    }
}
