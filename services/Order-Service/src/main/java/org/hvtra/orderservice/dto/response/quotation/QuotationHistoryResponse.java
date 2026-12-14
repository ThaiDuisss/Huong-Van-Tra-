package org.hvtra.orderservice.dto.response.quotation;

import org.hvtra.orderservice.domain.enums.QuotationStatus;

import java.time.Instant;

public record QuotationHistoryResponse(
        QuotationStatus fromStatus,
        QuotationStatus toStatus,
        String reason,
        String changedByName,
        Instant changedAt
) {
}
