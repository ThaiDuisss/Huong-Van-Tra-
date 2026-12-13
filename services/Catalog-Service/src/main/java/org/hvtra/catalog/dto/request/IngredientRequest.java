package org.hvtra.catalog.dto.request;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.hvtra.catalog.enums.Status;

import java.math.BigDecimal;
import java.util.UUID;

public record IngredientRequest(
        @NotBlank @Size(max = 255) String name,
        @Size(max = 500) String imageUrl,
        UUID unitId,
        @Min(1) @Max(2) Integer type,
        @NotNull Status status,
        @DecimalMin(value = "0", inclusive = false) @Digits(integer = 16, fraction = 2) BigDecimal retailPricePerUnit,
        @DecimalMin("0") @Digits(integer = 12, fraction = 6) BigDecimal purchasePricePerUnit,
        boolean clearPurchasePrice
) {
    public IngredientRequest(String name, String imageUrl, UUID unitId, Integer type,
                             Status status, BigDecimal retailPricePerUnit) {
        this(name, imageUrl, unitId, type, status, retailPricePerUnit, null, false);
    }
}
