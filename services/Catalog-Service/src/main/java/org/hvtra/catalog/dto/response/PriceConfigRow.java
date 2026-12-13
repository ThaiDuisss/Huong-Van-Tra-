package org.hvtra.catalog.dto.response;

import java.math.BigDecimal;
import java.util.UUID;

public record PriceConfigRow(
        UUID id,
        String code,
        String name,
        String unit,
        BigDecimal costPrice,
        BigDecimal sellingPrice,
        BigDecimal productionCost,
        BigDecimal profitPercent
) {
}
