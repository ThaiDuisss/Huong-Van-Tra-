package org.hvtra.iventoryservice.replenishmentpolicy.dto.response;

import org.hvtra.iventoryservice.domain.enums.InventoryItemType;

import java.math.BigDecimal;
import java.util.UUID;

public record ReplenishmentMonitoringRowResponse(
        UUID inventoryItemId,
        UUID referenceId,
        String itemCode,
        String itemName,
        InventoryItemType itemType,
        MonitoringCell warehouse,
        MonitoringCell shelf
) {
    public record MonitoringCell(
            BigDecimal availableQuantity,
            BigDecimal minimumStock,
            BigDecimal maximumStock,
            BigDecimal productionBatchQuantity,
            Boolean policyEnabled,
            String status,
            BigDecimal suggestedQuantity
    ) {
    }
}
