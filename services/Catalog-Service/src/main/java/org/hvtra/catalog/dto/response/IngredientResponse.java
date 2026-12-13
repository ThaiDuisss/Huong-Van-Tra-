package org.hvtra.catalog.dto.response;

import org.hvtra.catalog.enums.Status;

import java.math.BigDecimal;
import java.util.UUID;

public record IngredientResponse(
        UUID id,
        String ingredientCode,
        String name,
        String imageUrl,
        UUID unitId,
        String unitName,
        String unitSymbol,
        Integer type,
        Status status,
        BigDecimal retailPricePerUnit,
        BigDecimal purchasePricePerUnit
) {
    public IngredientResponse(UUID id, String ingredientCode, String name, String imageUrl,
                              UUID unitId, String unitName, String unitSymbol, Integer type,
                              Status status, BigDecimal retailPricePerUnit) {
        this(id, ingredientCode, name, imageUrl, unitId, unitName, unitSymbol, type,
                status, retailPricePerUnit, null);
    }
}
