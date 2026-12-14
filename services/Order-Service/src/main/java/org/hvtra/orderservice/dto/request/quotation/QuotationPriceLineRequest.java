package org.hvtra.orderservice.dto.request.quotation;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.util.UUID;

public record QuotationPriceLineRequest(
        @NotNull(message = "Thiếu dòng báo giá") UUID itemId,
        @NotNull(message = "Vui lòng nhập giá chốt")
        @DecimalMin(value = "0.01", message = "Giá chốt phải lớn hơn 0") BigDecimal finalUnitPrice
) {
}
