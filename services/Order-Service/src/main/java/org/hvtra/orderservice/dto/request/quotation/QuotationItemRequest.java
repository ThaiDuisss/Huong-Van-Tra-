package org.hvtra.orderservice.dto.request.quotation;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.util.UUID;

public record QuotationItemRequest(
        @NotNull(message = "Vui lòng chọn sản phẩm") UUID productVariantId,
        @NotNull(message = "Vui lòng nhập số lượng")
        @DecimalMin(value = "0.01", message = "Số lượng phải lớn hơn 0") BigDecimal quantity
) {
}
