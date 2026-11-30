package org.hvtra.iventoryservice.replenishmentAlert.event;

import java.util.Set;
import java.util.UUID;

/**
 * Sự kiện nội bộ phát ra khi tồn kho của một hoặc nhiều cặp (inventoryItemId, locationId) thay đổi.
 */
public record InventoryStockChangedEvent(Set<StockTarget> targets) {

    public record StockTarget(UUID inventoryItemId, UUID locationId) {
    }
}
