package org.hvtra.catalog.dto.response;

import java.math.BigDecimal;

public record PriceConfigQuote(
        BigDecimal costPrice,
        BigDecimal productionCost,
        BigDecimal profitPercent,
        BigDecimal sellingPrice
) {
}
