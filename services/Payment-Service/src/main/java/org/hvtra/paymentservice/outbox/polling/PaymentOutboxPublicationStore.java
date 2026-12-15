package org.hvtra.paymentservice.outbox.polling;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class PaymentOutboxPublicationStore {
    private static final String DUE = """
            p.state IN ('PENDING', 'RETRY', 'IN_FLIGHT') AND p.available_at <= UTC_TIMESTAMP(6)
            AND NOT EXISTS (
                SELECT 1 FROM payment_outbox_publication previous
                WHERE previous.message_key = p.message_key AND previous.sequence_no < p.sequence_no
                  AND previous.state IN ('PENDING', 'RETRY', 'IN_FLIGHT')
            )
            """;

    private final JdbcTemplate jdbc;

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(String eventId) {
        int inserted = jdbc.update("""
                INSERT INTO payment_outbox_publication (outbox_id, message_key, state, available_at)
                SELECT id, message_key, 'PENDING', UTC_TIMESTAMP(6) FROM outbox_events WHERE event_id = ?
                """, eventId);
        if (inserted != 1) {
            throw new IllegalStateException("Payment Outbox event is missing from its transaction");
        }
    }

    public List<Long> due(int limit) {
        return jdbc.queryForList("""
                SELECT p.sequence_no FROM payment_outbox_publication p WHERE
                """ + DUE + " ORDER BY p.available_at, p.sequence_no LIMIT ?", Long.class, limit);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public Optional<PollingPaymentEvent> claim(long sequence, long leaseMs) {
        List<Long> locked = jdbc.queryForList("""
                SELECT p.sequence_no FROM payment_outbox_publication p WHERE p.sequence_no = ? AND
                """ + DUE + " FOR UPDATE SKIP LOCKED", Long.class, sequence);
        if (locked.isEmpty()) {
            return Optional.empty();
        }
        String token = UUID.randomUUID().toString();
        jdbc.update("""
                UPDATE payment_outbox_publication
                SET state = 'IN_FLIGHT', claim_token = ?, attempts = LEAST(attempts + 1, 1000000),
                    available_at = TIMESTAMPADD(MICROSECOND, ?, UTC_TIMESTAMP(6))
                WHERE sequence_no = ?
                """, token, leaseMs * 1000, sequence);
        return Optional.ofNullable(jdbc.queryForObject("""
                SELECT p.attempts, o.event_id, o.event_type, o.event_version, o.aggregate_type, o.aggregate_id,
                       o.message_key, o.business_key, o.topic, o.source_service, o.saga_id, o.correlation_id,
                       o.causation_id, o.payload, o.occurred_at
                FROM payment_outbox_publication p JOIN outbox_events o ON o.id = p.outbox_id
                WHERE p.sequence_no = ?
                """, (rs, row) -> new PollingPaymentEvent(sequence, token, rs.getInt("attempts"),
                rs.getString("event_id"), rs.getString("event_type"), rs.getInt("event_version"),
                rs.getString("aggregate_type"), rs.getString("aggregate_id"), rs.getString("message_key"),
                rs.getString("business_key"), rs.getString("topic"), rs.getString("source_service"),
                rs.getString("saga_id"), rs.getString("correlation_id"), rs.getString("causation_id"),
                rs.getString("payload"), rs.getObject("occurred_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)),
                sequence));
    }

    public boolean sent(PollingPaymentEvent event) {
        return jdbc.update("""
                UPDATE payment_outbox_publication SET state = 'SENT', sent_at = UTC_TIMESTAMP(6),
                    claim_token = NULL, last_error = NULL
                WHERE sequence_no = ? AND state = 'IN_FLIGHT' AND claim_token = ?
                """, event.sequence(), event.claimToken()) == 1;
    }

    public boolean retry(PollingPaymentEvent event, long delayMs, String error) {
        return jdbc.update("""
                UPDATE payment_outbox_publication SET state = 'RETRY', claim_token = NULL, last_error = ?,
                    available_at = TIMESTAMPADD(MICROSECOND, ?, UTC_TIMESTAMP(6))
                WHERE sequence_no = ? AND state = 'IN_FLIGHT' AND claim_token = ?
                """, error, delayMs * 1000, event.sequence(), event.claimToken()) == 1;
    }

    public boolean quarantine(PollingPaymentEvent event, String error) {
        return jdbc.update("""
                UPDATE payment_outbox_publication SET state = 'QUARANTINED', claim_token = NULL, last_error = ?
                WHERE sequence_no = ? AND state = 'IN_FLIGHT' AND claim_token = ?
                """, error, event.sequence(), event.claimToken()) == 1;
    }
}
