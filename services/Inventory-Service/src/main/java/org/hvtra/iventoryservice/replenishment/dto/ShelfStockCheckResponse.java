package org.hvtra.iventoryservice.replenishment.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record ShelfStockCheckResponse(
        UUID productVariantId,
        UUID inventoryItemId,
        String itemName,
        BigDecimal requestedQuantity,
        BigDecimal availableQuantity,
        BigDecimal shortageQuantity,
        BigDecimal pendingProductionQuantity,
        List<String> pendingProductionCodes
) {
}
