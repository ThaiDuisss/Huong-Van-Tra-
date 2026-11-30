package org.hvtra.iventoryservice.replenishmentAlert.event;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class StockChangePublisher {

    private final ApplicationEventPublisher eventPublisher;

    public void publish(UUID inventoryItemId, UUID locationId) {
        if (inventoryItemId == null || locationId == null) {
            return;
        }
        eventPublisher.publishEvent(new InventoryStockChangedEvent(
                Set.of(new InventoryStockChangedEvent.StockTarget(inventoryItemId, locationId))
        ));
    }

    public void publishAll(Collection<InventoryStockChangedEvent.StockTarget> targets) {
        if (targets == null || targets.isEmpty()) {
            return;
        }
        Set<InventoryStockChangedEvent.StockTarget> valid = new LinkedHashSet<>();
        for (InventoryStockChangedEvent.StockTarget target : targets) {
            if (target != null && target.inventoryItemId() != null && target.locationId() != null) {
                valid.add(target);
            }
        }
        if (!valid.isEmpty()) {
            eventPublisher.publishEvent(new InventoryStockChangedEvent(valid));
        }
    }
}
