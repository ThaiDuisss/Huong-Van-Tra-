CREATE TABLE payment_outbox_publication (
    sequence_no BIGINT NOT NULL AUTO_INCREMENT,
    outbox_id BINARY(16) NOT NULL,
    message_key VARCHAR(100) NOT NULL,
    state VARCHAR(16) NOT NULL,
    available_at DATETIME(6) NOT NULL,
    claim_token CHAR(36) NULL,
    attempts INT NOT NULL DEFAULT 0,
    sent_at DATETIME(6) NULL,
    last_error VARCHAR(64) NULL,

    PRIMARY KEY (sequence_no),
    UNIQUE KEY uk_payment_outbox_publication_event (outbox_id),
    INDEX idx_payment_outbox_publication_due (state, available_at, sequence_no),
    INDEX idx_payment_outbox_publication_order (message_key, sequence_no, state),
    CONSTRAINT fk_payment_outbox_publication_event
        FOREIGN KEY (outbox_id) REFERENCES outbox_events (id)
);
