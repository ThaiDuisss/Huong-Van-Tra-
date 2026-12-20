package org.hvtra.iventoryservice.replenishmentAlert.dto.response;

import org.hvtra.iventoryservice.domain.enums.InventoryItemType;

import java.math.BigDecimal;
import java.util.UUID;

public record ReplenishmentPolicyMatrixRowResponse(
        UUID inventoryItemId,
        String itemCode,
        String itemName,
        InventoryItemType itemType,
        String unitSymbol,
        PolicyCell warehousePolicy,
        PolicyCell shelfPolicy
) {
    public record PolicyCell(
            UUID id,
            BigDecimal minimumStock,
            BigDecimal maximumStock,
            BigDecimal productionBatchQuantity,
            Boolean enabled
    ) {
    }
}
