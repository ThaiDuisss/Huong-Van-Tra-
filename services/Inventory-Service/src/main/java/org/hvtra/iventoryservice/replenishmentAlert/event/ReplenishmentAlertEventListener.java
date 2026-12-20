package org.hvtra.iventoryservice.replenishmentAlert.event;

import org.hvtra.iventoryservice.replenishmentAlert.service.ReplenishmentAlertWriter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hvtra.iventoryservice.replenishmentAlert.repository.InventoryReplenishmentAlertRepository;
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
import org.hvtra.iventoryservice.replenishmentAlert.repository.InventoryReplenishmentPolicyRepository;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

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

    private static final List<InventoryReplenishmentAlertType> MATERIAL_ALERT_TYPES = List.of(
            InventoryReplenishmentAlertType.LOW_STOCK,
            InventoryReplenishmentAlertType.OUT_OF_STOCK,
            InventoryReplenishmentAlertType.REORDER_REQUIRED);

    private final InventoryItemRepository itemRepository;
    private final InventoryLocationRepository locationRepository;
    private final InventoryBalanceRepository balanceRepository;
    private final InventoryReplenishmentPolicyRepository policyRepository;
    private final InventoryReplenishmentAlertRepository alertRepository;
    private final ReplenishmentAlertWriter alertWriter;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onStockChanged(InventoryStockChangedEvent event) {
        if (event == null || event.targets() == null || event.targets().isEmpty()) {
            return;
        }
        Set<UUID> itemIds = event.targets().stream()
                .map(InventoryStockChangedEvent.StockTarget::inventoryItemId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Set<UUID> locationIds = event.targets().stream()
                .map(InventoryStockChangedEvent.StockTarget::locationId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (itemIds.isEmpty() || locationIds.isEmpty()) {
            return;
        }

        Map<UUID, InventoryItem> itemMap = itemRepository.findAllById(itemIds).stream()
                .filter(i -> !Boolean.TRUE.equals(i.getIsDeleted()) && i.getStatus() == InventoryStatus.ACTIVE)
                .collect(Collectors.toMap(InventoryItem::getId, i -> i, (a, b) -> a));
        Map<UUID, InventoryLocation> locationMap = locationRepository.findAllById(locationIds).stream()
                .filter(l -> !Boolean.TRUE.equals(l.getIsDeleted()) && l.getStatus() == InventoryStatus.ACTIVE)
                .collect(Collectors.toMap(InventoryLocation::getId, l -> l, (a, b) -> a));
        Map<String, InventoryReplenishmentPolicy> policyMap = policyRepository
                .findByInventoryItemIdInAndIsDeletedFalse(itemIds).stream()
                .filter(p -> Boolean.TRUE.equals(p.getEnabled()))
                .collect(Collectors.toMap(
                        p -> p.getInventoryItem().getId() + ":" + p.getLocationType().name(),
                        p -> p,
                        (a, b) -> a));
        Map<String, BigDecimal> availableMap = new HashMap<>();
        for (Object[] row : balanceRepository.sumAvailableByItemsAndLocations(itemIds, locationIds)) {
            if (row[0] instanceof UUID iId && row[1] instanceof UUID lId && row[2] instanceof BigDecimal qty) {
                availableMap.put(iId + ":" + lId, qty);
            }
        }

        for (InventoryStockChangedEvent.StockTarget target : event.targets()) {
            try {
                evaluateTarget(
                        target.inventoryItemId(),
                        target.locationId(),
                        itemMap.get(target.inventoryItemId()),
                        locationMap.get(target.locationId()),
                        policyMap,
                        availableMap);
            } catch (RuntimeException ex) {
                log.warn("Failed to evaluate replenishment threshold for item={} location={}: {}",
                        target.inventoryItemId(), target.locationId(), ex.getMessage());
            }
        }
    }

    private void evaluateTarget(
            UUID itemId,
            UUID locationId,
            InventoryItem item,
            InventoryLocation location,
            Map<String, InventoryReplenishmentPolicy> policyMap,
            Map<String, BigDecimal> availableMap) {
        if (item == null || location == null) {
            return;
        }
        InventoryLocationType locationType = location.getType();
        if (locationType != InventoryLocationType.WAREHOUSE && locationType != InventoryLocationType.SHELF) {
            return;
        }

        BigDecimal available = availableMap.getOrDefault(itemId + ":" + locationId, BigDecimal.ZERO);
        InventoryReplenishmentPolicy policy = policyMap.get(itemId + ":" + locationType.name());
        if (policy == null || policy.getMinimumStock() == null) {
            resolveCoveredMaterialAlerts(itemId, locationId, item.getItemType(), locationType, available);
            return;
        }

        if (available.compareTo(policy.getMinimumStock()) <= 0) {
            InventoryReplenishmentAlertType alertType = resolveAlertType(item.getItemType(), locationType);
            if (alertType == null) {
                return;
            }
            BigDecimal suggestedQuantity = resolveSuggestedQuantity(available, policy, alertType);
            List<InventoryReplenishmentAlertType> relatedTypes = resolveRelatedAlertTypes(alertType);
            List<InventoryReplenishmentAlert> relatedActiveAlerts = alertRepository
                    .findByItemAndLocationAndStatusIn(itemId, locationId, ACTIVE_STATUSES).stream()
                    .filter(a -> relatedTypes.contains(a.getAlertType()))
                    .toList();
            if (!relatedActiveAlerts.isEmpty()) {
                refreshActiveAlerts(relatedActiveAlerts, alertType, available, policy.getMinimumStock(),
                        suggestedQuantity);
                return;
            }
            InventoryReplenishmentAlert alert = new InventoryReplenishmentAlert();
            alert.setInventoryItem(item);
            alert.setLocation(location);
            alert.setAlertType(alertType);
            alert.setAvailableQuantitySnapshot(available);
            alert.setReorderPointSnapshot(policy.getMinimumStock());
            alert.setSuggestedQuantity(suggestedQuantity);
            alert.setOpenedAt(Instant.now());
            if (alertType == InventoryReplenishmentAlertType.REORDER_REQUIRED) {
                alertWriter.openOrAccumulate(alert, null, relatedTypes);
            } else {
                alertWriter.openIfAbsent(alert,
                        () -> alertRepository.existsOpenAlert(itemId, locationId, relatedTypes));
            }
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

    private void resolveCoveredMaterialAlerts(
            UUID itemId,
            UUID locationId,
            InventoryItemType itemType,
            InventoryLocationType locationType,
            BigDecimal available) {
        if (itemType != InventoryItemType.INGREDIENT || locationType != InventoryLocationType.WAREHOUSE) {
            return;
        }
        List<InventoryReplenishmentAlert> coveredAlerts = alertRepository
                .findByItemAndLocationAndStatusIn(itemId, locationId, ACTIVE_STATUSES).stream()
                .filter(a -> MATERIAL_ALERT_TYPES.contains(a.getAlertType()))
                .filter(a -> available.compareTo(
                        a.getAvailableQuantitySnapshot().add(a.getSuggestedQuantity())) >= 0)
                .toList();
        if (coveredAlerts.isEmpty()) {
            return;
        }
        Instant now = Instant.now();
        for (InventoryReplenishmentAlert alert : coveredAlerts) {
            alert.setStatus(InventoryReplenishmentAlertStatus.RESOLVED);
            alert.setResolvedAt(now);
        }
        alertRepository.saveAll(coveredAlerts);
    }

    private List<InventoryReplenishmentAlertType> resolveRelatedAlertTypes(InventoryReplenishmentAlertType alertType) {
        return MATERIAL_ALERT_TYPES.contains(alertType) ? MATERIAL_ALERT_TYPES : List.of(alertType);
    }

    private void refreshActiveAlerts(
            List<InventoryReplenishmentAlert> activeAlerts,
            InventoryReplenishmentAlertType alertType,
            BigDecimal available,
            BigDecimal reorderPoint,
            BigDecimal suggestedQuantity) {
        InventoryReplenishmentAlert current = activeAlerts.stream()
                .filter(a -> a.getAlertType() == alertType)
                .findFirst()
                .orElse(activeAlerts.get(0));
        Instant now = Instant.now();
        for (InventoryReplenishmentAlert alert : activeAlerts) {
            if (alert != current) {
                alert.setStatus(InventoryReplenishmentAlertStatus.RESOLVED);
                alert.setResolvedAt(now);
            }
        }
        current.setAvailableQuantitySnapshot(available);
        current.setReorderPointSnapshot(reorderPoint);
        current.setSuggestedQuantity(alertType == InventoryReplenishmentAlertType.REORDER_REQUIRED
                ? current.getSuggestedQuantity().max(suggestedQuantity)
                : suggestedQuantity);
        alertRepository.saveAll(activeAlerts);
    }

    private InventoryReplenishmentAlertType resolveAlertType(
            InventoryItemType itemType,
            InventoryLocationType locationType) {
        if (itemType == InventoryItemType.INGREDIENT && locationType == InventoryLocationType.WAREHOUSE) {
            return InventoryReplenishmentAlertType.REORDER_REQUIRED;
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
