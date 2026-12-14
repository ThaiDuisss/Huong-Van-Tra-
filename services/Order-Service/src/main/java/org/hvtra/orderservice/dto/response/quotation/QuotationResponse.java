package org.hvtra.orderservice.dto.response.quotation;

import org.hvtra.orderservice.domain.enums.QuotationStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Chi tiết báo giá. Không bao giờ chứa giá vốn. */
public record QuotationResponse(
        UUID id,
        String quotationCode,
        QuotationStatus status,
        UUID branchId,
        UUID customerId,
        String customerName,
        String customerPhone,
        String recipientName,
        String recipientPhone,
        String shippingAddress,
        boolean urgent,
        String note,
        BigDecimal totalAmount,
        LocalDate expectedDeliveryDate,
        LocalDate validUntil,
        Instant pricedAt,
        Instant sentAt,
        UUID orderId,
        String orderCode,
        String rejectReason,
        String cancelReason,
        Instant createdAt,
        List<QuotationItemResponse> items,
        List<QuotationHistoryResponse> histories
) {
}
