package org.hvtra.catalog.dto.request;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

public record PriceConfigUpdate(
        @Size(max = 100) String code,
        UUID id,
        @DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal productionCost,
        @DecimalMin("-100") @Digits(integer = 10, fraction = 6) BigDecimal profitPercent,
        @DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal sellingPrice,
        @DecimalMin("0") @Digits(integer = 12, fraction = 6) BigDecimal purchasePrice
) {
    public PriceConfigUpdate(String code, BigDecimal productionCost, BigDecimal profitPercent,
                             BigDecimal sellingPrice, BigDecimal purchasePrice) {
        this(code, null, productionCost, profitPercent, sellingPrice, purchasePrice);
    }
}
