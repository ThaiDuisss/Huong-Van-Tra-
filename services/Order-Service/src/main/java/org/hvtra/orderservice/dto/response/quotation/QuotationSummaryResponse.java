package org.hvtra.orderservice.dto.response.quotation;

import org.hvtra.orderservice.domain.enums.QuotationStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record QuotationSummaryResponse(
        UUID id,
        String quotationCode,
        QuotationStatus status,
        String customerName,
        String customerPhone,
        boolean urgent,
        BigDecimal totalAmount,
        LocalDate expectedDeliveryDate,
        LocalDate validUntil,
        UUID orderId,
        Instant createdAt
) {
}
