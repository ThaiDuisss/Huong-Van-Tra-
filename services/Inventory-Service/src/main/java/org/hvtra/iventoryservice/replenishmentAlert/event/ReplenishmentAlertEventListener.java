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
import org.springframework.dao.TransientDataAccessException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.hvtra.iventoryservice.replenishmentAlert.event.InventoryStockChangedEvent.StockTarget;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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

    private final PlatformTransactionManager transactionManager;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onStockChanged(InventoryStockChangedEvent event) {
        if (event == null || event.targets() == null || event.targets().isEmpty()) {
            return;
        }
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        List<StockTarget> targets = event.targets().stream()
                .filter(t -> t != null && t.inventoryItemId() != null && t.locationId() != null)
                .toList();
        for (int start = 0; start < targets.size(); start += 50) {
            evaluateBatch(transaction, targets.subList(start, Math.min(start + 50, targets.size())));
        }
    }

    //Chạy transaction đánh giá cho 1 cụm targets kèm cơ chế chống lỗi/chống chết chùm.
    private void evaluateBatch(TransactionTemplate transaction, List<StockTarget> targets) {
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                transaction.executeWithoutResult(status -> evaluateTargets(targets));
                return;
            } catch (RuntimeException ex) {
                if (ex instanceof TransientDataAccessException && attempt < 3) {
                    log.warn("Retrying replenishment evaluation for {} targets after attempt {}", targets.size(), attempt, ex);
                    continue;
                }
                if (targets.size() == 1) {
                    log.error("Failed to evaluate replenishment threshold for {}", targets.get(0), ex);
                    return;
                }
                int middle = targets.size() / 2;
                evaluateBatch(transaction, targets.subList(0, middle));
                evaluateBatch(transaction, targets.subList(middle, targets.size()));
                return;
            }
        }
    }

//    Phân loại các targets theo loại vị trí (SHELF hay WAREHOUSE).
    private void evaluateTargets(List<StockTarget> targets) {
        Set<UUID> locationIds = targets.stream().map(StockTarget::locationId).collect(Collectors.toSet());
        Map<UUID, InventoryLocation> locationMap = locationRepository.findAllById(locationIds).stream()
                .filter(l -> !Boolean.TRUE.equals(l.getIsDeleted()) && l.getStatus() == InventoryStatus.ACTIVE)
                .collect(Collectors.toMap(InventoryLocation::getId, l -> l, (a, b) -> a));
        Map<UUID, InventoryLocation> shelves = new HashMap<>();
        List<StockTarget> warehouses = new ArrayList<>();
        for (StockTarget target : targets) {
            InventoryLocation location = locationMap.get(target.locationId());
            if (location == null) {
                continue;
            }
            if (location.getType() == InventoryLocationType.SHELF) {
                shelves.putIfAbsent(target.inventoryItemId(), location);
            } else if (location.getType() == InventoryLocationType.WAREHOUSE) {
                warehouses.add(target);
            }
        }
        if (!shelves.isEmpty()) {
            evaluateShelfAlerts(shelves);
        }
        if (!warehouses.isEmpty()) {
            evaluateWarehouseAlerts(warehouses, locationMap);
        }
    }

    //    Đánh giá và cập nhật cảnh báo LOW_STOCK cho thành phẩm (PRODUCT_VARIANT) trên kệ (SHELF).
    private void evaluateShelfAlerts(Map<UUID, InventoryLocation> shelves) {
        Set<UUID> itemIds = shelves.keySet();
        List<InventoryItem> items = itemRepository.findByIdInForUpdate(itemIds);
        Map<UUID, List<InventoryReplenishmentAlert>> alerts = alertRepository.findShelfAlertsByItemIdsForUpdate(itemIds)
                .stream().collect(Collectors.groupingBy(a -> a.getInventoryItem().getId()));
        Map<UUID, InventoryReplenishmentPolicy> policies = policyRepository.findByInventoryItemIdInAndIsDeletedFalse(itemIds)
                .stream().filter(p -> p.getLocationType() == InventoryLocationType.SHELF && Boolean.TRUE.equals(p.getEnabled()))
                .collect(Collectors.toMap(p -> p.getInventoryItem().getId(), p -> p));
        Map<UUID, BigDecimal> totals = new HashMap<>();
        for (Object[] row : balanceRepository.sumAvailableByItemsAndLocationTypes(itemIds, null)) {
            if (row[1] == InventoryLocationType.SHELF) {
                totals.put((UUID) row[0], (BigDecimal) row[2]);
            }
        }

        Instant now = Instant.now();
        List<InventoryReplenishmentAlert> created = new ArrayList<>();
        for (InventoryItem item : items) {
            UUID itemId = item.getId();
            InventoryReplenishmentPolicy policy = policies.get(itemId);
            BigDecimal available = totals.getOrDefault(itemId, BigDecimal.ZERO);
            boolean below = item.getItemType() == InventoryItemType.PRODUCT_VARIANT
                    && item.getStatus() == InventoryStatus.ACTIVE && !Boolean.TRUE.equals(item.getIsDeleted())
                    && policy != null && policy.getMinimumStock() != null
                    && available.compareTo(policy.getMinimumStock()) <= 0;
            List<InventoryReplenishmentAlert> previous = alerts.getOrDefault(itemId, List.of());
            InventoryReplenishmentAlert current = below ? previous.stream()
                    .max(Comparator.comparingInt(this::shelfAlertPriority)).orElse(null) : null;
            for (InventoryReplenishmentAlert alert : previous) {
                if (alert != current && ACTIVE_STATUSES.contains(alert.getStatus())) {
                    alert.setStatus(InventoryReplenishmentAlertStatus.RESOLVED);
                    alert.setResolvedAt(now);
                }
            }
            if (!below) {
                continue;
            }
            if (current == null) {
                current = new InventoryReplenishmentAlert();
                current.setInventoryItem(item);
                current.setLocation(shelves.get(itemId));
                current.setAlertType(InventoryReplenishmentAlertType.LOW_STOCK);
                current.setOpenedAt(now);
                created.add(current);
            } else if (current.getStatus() == InventoryReplenishmentAlertStatus.RESOLVED) {
                current.setStatus(InventoryReplenishmentAlertStatus.OPEN);
                current.setOpenedAt(now);
                current.setAcknowledgedBy(null);
                current.setAcknowledgedAt(null);
                current.setOrderedAt(null);
                current.setResolvedAt(null);
            }
            current.setAvailableQuantitySnapshot(available);
            current.setReorderPointSnapshot(policy.getMinimumStock());
            current.setSuggestedQuantity(resolveSuggestedQuantity(available, policy, current.getAlertType()));
        }
        if (!created.isEmpty()) {
            alertRepository.saveAll(created);
        }
    }

    //Xếp hạng độ ưu tiên khi 1 item trên kệ có nhiều cảnh báo cũ.
    private int shelfAlertPriority(InventoryReplenishmentAlert alert) {
        return switch (alert.getStatus()) {
            case ORDERED -> 3;
            case ACKNOWLEDGED -> 2;
            case OPEN -> 1;
            case RESOLVED -> 0;
        };
    }

    // Chuẩn bị dữ liệu hàng loạt (batch query) cho các cặp (itemId, locationId) tại kho (WAREHOUSE)
    private void evaluateWarehouseAlerts(List<StockTarget> targets, Map<UUID, InventoryLocation> locationMap) {
        Set<UUID> itemIds = targets.stream().map(StockTarget::inventoryItemId).collect(Collectors.toSet());
        Set<UUID> locationIds = targets.stream().map(StockTarget::locationId).collect(Collectors.toSet());
        Map<StockTarget, List<InventoryReplenishmentAlert>> alerts = alertRepository
                .findByItemsAndLocationsAndStatusInForUpdate(itemIds, locationIds, ACTIVE_STATUSES).stream()
                .collect(Collectors.groupingBy(a -> new StockTarget(a.getInventoryItem().getId(), a.getLocation().getId())));
        Map<UUID, InventoryItem> itemMap = itemRepository.findAllById(itemIds).stream()
                .filter(i -> !Boolean.TRUE.equals(i.getIsDeleted()) && i.getStatus() == InventoryStatus.ACTIVE)
                .collect(Collectors.toMap(InventoryItem::getId, i -> i, (a, b) -> a));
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

        for (StockTarget target : targets) {
            evaluateTarget(target.inventoryItemId(), target.locationId(),
                    itemMap.get(target.inventoryItemId()), locationMap.get(target.locationId()),
                    policyMap, availableMap, alerts.getOrDefault(target, List.of()));
        }
    }

    // Xử lý nghiệp vụ mở/cập nhật/đóng cảnh báo cho 1 cặp
    private void evaluateTarget(
            UUID itemId,
            UUID locationId,
            InventoryItem item,
            InventoryLocation location,
            Map<String, InventoryReplenishmentPolicy> policyMap,
            Map<String, BigDecimal> availableMap,
            List<InventoryReplenishmentAlert> activeAlerts) {
        if (item == null || location == null) {
            return;
        }
        InventoryLocationType locationType = location.getType();
        if (locationType != InventoryLocationType.WAREHOUSE) {
            return;
        }

        BigDecimal available = availableMap.getOrDefault(itemId + ":" + locationId, BigDecimal.ZERO);
        InventoryReplenishmentPolicy policy = policyMap.get(itemId + ":" + locationType.name());
        if (policy == null || policy.getMinimumStock() == null) {
            resolveCoveredMaterialAlerts(activeAlerts, item.getItemType(), locationType, available);
            return;
        }

        if (available.compareTo(policy.getMinimumStock()) <= 0) {
            InventoryReplenishmentAlertType alertType = resolveAlertType(item.getItemType(), locationType);
            if (alertType == null) {
                return;
            }
            BigDecimal suggestedQuantity = resolveSuggestedQuantity(available, policy, alertType);
            List<InventoryReplenishmentAlertType> relatedTypes = resolveRelatedAlertTypes(alertType);
            List<InventoryReplenishmentAlert> relatedActiveAlerts = activeAlerts.stream()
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

        if (!activeAlerts.isEmpty()) {
            Instant now = Instant.now();
            for (InventoryReplenishmentAlert alert : activeAlerts) {
                alert.setStatus(InventoryReplenishmentAlertStatus.RESOLVED);
                alert.setResolvedAt(now);
            }
        }
    }

    // Riêng cho nguyên liệu (INGREDIENT) tại kho khi không còn policy: tự động đóng cảnh báo nếu tồn kho
    // hiện tại đã bù đủ lượng thiếu của cảnh báo đó (available >= availableQuantitySnapshot + suggestedQuantity).
    private void resolveCoveredMaterialAlerts(
            List<InventoryReplenishmentAlert> activeAlerts,
            InventoryItemType itemType,
            InventoryLocationType locationType,
            BigDecimal available) {
        if (itemType != InventoryItemType.INGREDIENT || locationType != InventoryLocationType.WAREHOUSE) {
            return;
        }
        List<InventoryReplenishmentAlert> coveredAlerts = activeAlerts.stream()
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
    }

    // Gom nhóm các loại cảnh báo tương đương để tránh mở trùng.
    private List<InventoryReplenishmentAlertType> resolveRelatedAlertTypes(InventoryReplenishmentAlertType alertType) {
        return MATERIAL_ALERT_TYPES.contains(alertType) ? MATERIAL_ALERT_TYPES : List.of(alertType);
    }

    // Cập nhật các cảnh báo đang active khi tồn kho vẫn dưới ngưỡng.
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
    }

    // Map loại hàng + loại vị trí sang loại cảnh báo tại kho
    private InventoryReplenishmentAlertType resolveAlertType(
            InventoryItemType itemType,
            InventoryLocationType locationType) {
        if (itemType == InventoryItemType.INGREDIENT && locationType == InventoryLocationType.WAREHOUSE) {
            return InventoryReplenishmentAlertType.REORDER_REQUIRED;
        }
        if (itemType == InventoryItemType.PRODUCT_VARIANT && locationType == InventoryLocationType.WAREHOUSE) {
            return InventoryReplenishmentAlertType.PRODUCTION_REQUIRED;
        }
        return null;
    }

    // Tính số lượng đề xuất nhập thêm/sản xuất theo thứ tự ưu tiên:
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
