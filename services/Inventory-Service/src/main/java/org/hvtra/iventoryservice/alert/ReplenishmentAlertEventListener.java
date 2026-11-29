package org.hvtra.iventoryservice.alert;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.InventoryReplenishmentAlert;
import org.hvtra.iventoryservice.domain.entity.InventoryReplenishmentPolicy;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryLocationType;
import org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertType;
import org.hvtra.iventoryservice.domain.enums.InventoryStatus;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.replenishmentpolicy.repository.InventoryReplenishmentPolicyRepository;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Lắng nghe sự kiện biến động tồn kho sau khi commit để tự động mở hoặc đóng cảnh báo ngưỡng tồn kho.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReplenishmentAlertEventListener {

    private static final List<InventoryReplenishmentAlertStatus> ACTIVE_STATUSES = List.of(
            InventoryReplenishmentAlertStatus.OPEN,
            InventoryReplenishmentAlertStatus.ACKNOWLEDGED,
            InventoryReplenishmentAlertStatus.ORDERED
    );

    private final InventoryItemRepository itemRepository;
    private final InventoryLocationRepository locationRepository;
    private final InventoryBalanceRepository balanceRepository;
    private final InventoryReplenishmentPolicyRepository policyRepository;
    private final InventoryReplenishmentAlertRepository alertRepository;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onStockChanged(InventoryStockChangedEvent event) {
        if (event == null || event.targets() == null || event.targets().isEmpty()) {
            return;
        }
        for (InventoryStockChangedEvent.StockTarget target : event.targets()) {
            try {
                evaluateTarget(target.inventoryItemId(), target.locationId());
            } catch (RuntimeException ex) {
                log.warn("Failed to evaluate replenishment threshold for item={} location={}: {}",
                        target.inventoryItemId(), target.locationId(), ex.getMessage());
            }
        }
    }

    private void evaluateTarget(UUID itemId, UUID locationId) {
        InventoryItem item = itemRepository.findById(itemId)
                .filter(i -> !Boolean.TRUE.equals(i.getIsDeleted()) && i.getStatus() == InventoryStatus.ACTIVE)
                .orElse(null);
        InventoryLocation location = locationRepository.findById(locationId)
                .filter(l -> !Boolean.TRUE.equals(l.getIsDeleted()) && l.getStatus() == InventoryStatus.ACTIVE)
                .orElse(null);
        if (item == null || location == null) {
            return;
        }
        InventoryLocationType locationType = location.getType();
        if (locationType != InventoryLocationType.WAREHOUSE && locationType != InventoryLocationType.SHELF) {
            return;
        }

        InventoryReplenishmentPolicy policy = policyRepository
                .findByInventoryItemIdAndLocationTypeAndIsDeletedFalse(itemId, locationType)
                .filter(p -> Boolean.TRUE.equals(p.getEnabled()))
                .orElse(null);
        if (policy == null || policy.getMinimumStock() == null) {
            return;
        }

        BigDecimal available = BigDecimal.ZERO;
        for (Object[] row : balanceRepository.sumAvailableByItemsAndLocations(List.of(itemId), List.of(locationId))) {
            if (row[2] instanceof BigDecimal qty) {
                available = qty;
            }
        }

        if (available.compareTo(policy.getMinimumStock()) <= 0) {
            InventoryReplenishmentAlertType alertType = resolveAlertType(item.getItemType(), locationType, available);
            if (alertType == null || alertRepository.existsOpenAlert(itemId, locationId, List.of(alertType))) {
                return;
            }
            InventoryReplenishmentAlert alert = new InventoryReplenishmentAlert();
            alert.setInventoryItem(item);
            alert.setLocation(location);
            alert.setAlertType(alertType);
            alert.setAvailableQuantitySnapshot(available);
            alert.setReorderPointSnapshot(policy.getMinimumStock());
            alert.setSuggestedQuantity(resolveSuggestedQuantity(available, policy, alertType));
            alert.setOpenedAt(Instant.now());
            alertRepository.save(alert);
            return;
        }

        List<InventoryReplenishmentAlert> activeAlerts =
                alertRepository.findByItemAndLocationAndStatusIn(itemId, locationId, ACTIVE_STATUSES);
        if (!activeAlerts.isEmpty()) {
            Instant now = Instant.now();
            for (InventoryReplenishmentAlert alert : activeAlerts) {
                alert.setStatus(InventoryReplenishmentAlertStatus.RESOLVED);
                alert.setResolvedAt(now);
            }
            alertRepository.saveAll(activeAlerts);
        }
    }

    private InventoryReplenishmentAlertType resolveAlertType(
            InventoryItemType itemType,
            InventoryLocationType locationType,
            BigDecimal available) {
        if (itemType == InventoryItemType.INGREDIENT && locationType == InventoryLocationType.WAREHOUSE) {
            return available.compareTo(BigDecimal.ZERO) <= 0
                    ? InventoryReplenishmentAlertType.OUT_OF_STOCK
                    : InventoryReplenishmentAlertType.REORDER_REQUIRED;
        }
        if (itemType == InventoryItemType.PRODUCT_VARIANT && locationType == InventoryLocationType.WAREHOUSE) {
            return InventoryReplenishmentAlertType.PRODUCTION_REQUIRED;
        }
        if (itemType == InventoryItemType.PRODUCT_VARIANT && locationType == InventoryLocationType.SHELF) {
            return InventoryReplenishmentAlertType.LOW_STOCK;
        }
        return null;
    }

    private BigDecimal resolveSuggestedQuantity(
            BigDecimal available,
            InventoryReplenishmentPolicy policy,
            InventoryReplenishmentAlertType alertType) {
        BigDecimal toMax = policy.getMaximumStock() != null
                ? policy.getMaximumStock().subtract(available).max(BigDecimal.ZERO)
                : BigDecimal.ZERO;
        if (toMax.compareTo(BigDecimal.ZERO) > 0) {
            return toMax;
        }
        if (alertType == InventoryReplenishmentAlertType.PRODUCTION_REQUIRED
                && policy.getProductionBatchQuantity() != null) {
            return policy.getProductionBatchQuantity();
        }
        return policy.getMinimumStock().subtract(available).max(BigDecimal.ZERO);
    }
}
