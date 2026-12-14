package org.hvtra.orderservice.dto.response.quotation;

import java.math.BigDecimal;
import java.util.UUID;

public record QuotationItemResponse(
        UUID id,
        int lineNo,
        UUID productVariantId,
        String sku,
        String productName,
        String variantName,
        BigDecimal quantity,
        BigDecimal productPrice,
        BigDecimal finalUnitPrice,
        BigDecimal lineAmount,
        BigDecimal shortQuantity,
        boolean priceChanged
) {
}
