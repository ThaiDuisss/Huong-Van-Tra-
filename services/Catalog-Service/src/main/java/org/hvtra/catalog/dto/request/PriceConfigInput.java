package org.hvtra.catalog.dto.request;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;

import java.math.BigDecimal;

public record PriceConfigInput(
        @DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal productionCost,
        @DecimalMin("-100") @Digits(integer = 10, fraction = 6) BigDecimal profitPercent,
        @DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal manualSellingPrice
) {
}
