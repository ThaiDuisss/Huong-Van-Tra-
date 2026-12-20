package org.hvtra.iventoryservice.production.dto.response;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record ProductionMaterialCheckResponse(
        UUID inventoryItemId,
        UUID ingredientId,
        String ingredientName,
        String unitSymbol,
        BigDecimal requiredQuantity,
        BigDecimal availableQuantity,
        BigDecimal shortageQuantity,
        BigDecimal pendingReceiptQuantity,
        List<String> pendingReceiptCodes
) {
}
