package org.hvtra.iventoryservice.replenishmentAlert.dto.response;

import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryLocationType;
import org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record ReplenishmentAlertResponse(
        UUID id,
        UUID inventoryItemId,
        UUID referenceId,
        String itemCode,
        String itemName,
        InventoryItemType itemType,
        UUID locationId,
        String locationCode,
        String locationName,
        InventoryLocationType locationType,
        UUID branchId,
        InventoryReplenishmentAlertType alertType,
        InventoryReplenishmentAlertStatus status,
        BigDecimal availableQuantitySnapshot,
        BigDecimal reorderPointSnapshot,
        BigDecimal suggestedQuantity,
        Instant openedAt,
        Instant acknowledgedAt,
        Instant orderedAt,
        Instant resolvedAt
) {
}
