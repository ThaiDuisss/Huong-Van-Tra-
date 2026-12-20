package org.hvtra.iventoryservice.warehouse.service.impl;

import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hvtra.iventoryservice.domain.entity.InventoryBalance;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryReplenishmentPolicy;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryLocationType;
import org.hvtra.iventoryservice.integration.catalog.client.CatalogClient;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.replenishmentAlert.repository.InventoryReplenishmentPolicyRepository;
import org.hvtra.iventoryservice.warehouse.dto.LocationInventoryDetailResponse;
import org.hvtra.iventoryservice.warehouse.dto.WarehouseInventorySummaryResponse;
import org.hvtra.iventoryservice.warehouse.service.WarehouseInventoryService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
@Slf4j
public class WarehouseInventoryServiceImpl implements WarehouseInventoryService {

    private final org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository balanceRepository;
    private final InventoryItemRepository itemRepository;
    private final InventoryReplenishmentPolicyRepository policyRepository;
    private final CatalogClient catalogClient;

    @Override
    public Page<WarehouseInventorySummaryResponse> getProductInventorySummary(
        UUID branchId,
        String keyword,
        String itemType,
        Pageable pageable
    ) {
        String trimmedKeyword = (keyword != null && !keyword.isBlank()) ? keyword.trim() : null;
        InventoryItemType parsedItemType = null;
        if (itemType != null && !itemType.isBlank() && !"ALL".equalsIgnoreCase(itemType)) {
            parsedItemType = InventoryItemType.valueOf(itemType.trim().toUpperCase());
        }

        Page<InventoryItem> itemsPage = itemRepository.lookupActiveItems(trimmedKeyword, parsedItemType, pageable);
        List<InventoryItem> items = itemsPage.getContent();
        if (items.isEmpty()) {
            return new PageImpl<>(List.of(), pageable, itemsPage.getTotalElements());
        }

        List<UUID> itemIds = items.stream().map(InventoryItem::getId).toList();

        Specification<InventoryBalance> spec = (root, query, cb) -> cb.and(
            cb.equal(root.get("location").get("branchId"), branchId),
            root.get("inventoryItem").get("id").in(itemIds)
        );
        var balances = balanceRepository.findAll(spec);

        Map<UUID, List<InventoryBalance>> groupedByItem = balances.stream()
            .collect(Collectors.groupingBy(b -> b.getInventoryItem().getId()));

        var unitIds = items.stream()
            .map(InventoryItem::getUnitId)
            .filter(uuid -> uuid != null)
            .distinct()
            .collect(Collectors.toList());

        Map<UUID, CatalogClient.UnitResponse> unitMap = new java.util.HashMap<>();
        if (!unitIds.isEmpty()) {
            try {
                var units = catalogClient.getUnitsBatch(unitIds);
                if (units != null) {
                    for (var unit : units) {
                        if (unit != null && unit.id() != null) {
                            unitMap.put(unit.id(), unit);
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("Failed to fetch units batch from Catalog-Service: {}", e.getMessage());
            }
        }

        Map<UUID, BigDecimal> warehouseMinStockMap = policyRepository.findByInventoryItemIdInAndIsDeletedFalse(itemIds).stream()
            .filter(p -> p.getLocationType() == InventoryLocationType.WAREHOUSE
                && Boolean.TRUE.equals(p.getEnabled())
                && p.getMinimumStock() != null)
            .collect(Collectors.toMap(
                p -> p.getInventoryItem().getId(),
                InventoryReplenishmentPolicy::getMinimumStock,
                (a, b) -> a
            ));

        List<WarehouseInventorySummaryResponse> summaries = items.stream()
            .map(item -> createSummary(
                item,
                groupedByItem.getOrDefault(item.getId(), List.of()),
                unitMap,
                warehouseMinStockMap.getOrDefault(item.getId(), BigDecimal.ZERO)))
            .collect(Collectors.toList());

        return new PageImpl<>(summaries, pageable, itemsPage.getTotalElements());
    }

    @Override
    public List<LocationInventoryDetailResponse> getProductLocationInventory(UUID itemId) {
        Specification<InventoryBalance> spec = (root, query, cb) ->
            cb.equal(root.get("inventoryItem").get("id"), itemId);

        var balances = balanceRepository.findAll(spec);

        final String unitSymbol = getUnitSymbolFromBalance(balances);

        // Group by location
        Map<UUID, List<InventoryBalance>> groupedByLocation = balances.stream()
            .collect(Collectors.groupingBy(b -> b.getLocation().getId()));

        return groupedByLocation.entrySet().stream()
            .map(entry -> createLocationDetail(entry.getValue(), unitSymbol))
            .collect(Collectors.toList());
    }

    private WarehouseInventorySummaryResponse createSummary(
        InventoryItem item,
        List<InventoryBalance> balances,
        Map<UUID, CatalogClient.UnitResponse> unitMap,
        BigDecimal reorderPoint
    ) {

        BigDecimal totalOnHand = BigDecimal.ZERO;
        BigDecimal shelfQuantity = BigDecimal.ZERO;
        BigDecimal warehouseQuantity = BigDecimal.ZERO;
        BigDecimal shelfAvailableQuantity = BigDecimal.ZERO;
        BigDecimal warehouseAvailableQuantity = BigDecimal.ZERO;

        for (InventoryBalance balance : balances) {
            BigDecimal qty = balance.getQuantityOnHand() != null ? balance.getQuantityOnHand() : BigDecimal.ZERO;
            totalOnHand = totalOnHand.add(qty);

            if (balance.getLocation() != null && balance.getLocation().getType() != null) {
                String locationType = balance.getLocation().getType().name();
                if ("SHELF".equals(locationType)) {
                    shelfQuantity = shelfQuantity.add(qty);
                    shelfAvailableQuantity = shelfAvailableQuantity.add(balance.getAvailableQuantity());
                } else if ("WAREHOUSE".equals(locationType)) {
                    warehouseQuantity = warehouseQuantity.add(qty);
                    warehouseAvailableQuantity = warehouseAvailableQuantity.add(balance.getAvailableQuantity());
                }
            }
        }

        String stockStatus = getStockStatus(totalOnHand, reorderPoint);

        String unitSymbol = null;
        if (item.getUnitId() != null && unitMap.containsKey(item.getUnitId())) {
            unitSymbol = unitMap.get(item.getUnitId()).symbol();
        }

        return new WarehouseInventorySummaryResponse(
            item.getId().toString(),
            item.getReferenceCode(),
            item.getName(),
            "-",
            "-",
            "-",
            unitSymbol,
            BigDecimal.ZERO,
            totalOnHand,
            shelfQuantity,
            warehouseQuantity,
            shelfAvailableQuantity,
            warehouseAvailableQuantity,
            reorderPoint,
            stockStatus
        );
    }

    private LocationInventoryDetailResponse createLocationDetail(
        List<InventoryBalance> balances,
        String unitSymbol
    ) {
        var location = balances.get(0).getLocation();

        BigDecimal totalOnHand = BigDecimal.ZERO;
        BigDecimal totalReserved = BigDecimal.ZERO;
        BigDecimal totalBlocked = BigDecimal.ZERO;
        BigDecimal totalAvailable = BigDecimal.ZERO;
        long batchCount = 0;

        for (InventoryBalance balance : balances) {
            totalOnHand = totalOnHand.add(balance.getQuantityOnHand());
            totalReserved = totalReserved.add(balance.getQuantityReserved());
            totalBlocked = totalBlocked.add(balance.getQuantityBlocked());
            totalAvailable = totalAvailable.add(balance.getAvailableQuantity());
            batchCount++;
        }

        return new LocationInventoryDetailResponse(
            location.getId(),
            location.getName(),
            location.getType().name(),
            unitSymbol,
            totalOnHand,
            totalReserved,
            totalBlocked,
            totalAvailable,
            batchCount
        );
    }

    private String getUnitSymbolFromBalance(List<InventoryBalance> balances) {
        if (!balances.isEmpty()) {
            var item = balances.get(0).getInventoryItem();
            if (item.getUnitId() != null) {
                try {
                    return catalogClient.getUnitsBatch(List.of(item.getUnitId())).stream()
                            .findFirst()
                            .map(CatalogClient.UnitResponse::symbol)
                            .orElse(null);
                } catch (Exception e) {
                    log.error("Exception occurred while processing request", e);
                }
            }
        }
        return null;
    }

    private String getStockStatus(BigDecimal quantity, BigDecimal reorderPoint) {
        if (quantity.compareTo(BigDecimal.ZERO) <= 0) {
            return "OUT_OF_STOCK";
        }
        if (quantity.compareTo(reorderPoint) <= 0) {
            return "LOW_STOCK";
        }
        return "SUFFICIENT";
    }
}
