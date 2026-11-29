package org.hvtra.iventoryservice.alert;

import lombok.RequiredArgsConstructor;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.InventoryReplenishmentAlert;
import org.hvtra.iventoryservice.domain.entity.InventoryReplenishmentPolicy;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryLocationType;
import org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertType;
import org.hvtra.iventoryservice.domain.enums.InventoryStatus;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.replenishmentpolicy.repository.InventoryReplenishmentPolicyRepository;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ProductionRequiredAlertService {
    private final InventoryItemRepository itemRepository;
    private final InventoryLocationRepository locationRepository;
    private final InventoryReplenishmentAlertRepository alertRepository;
    private final InventoryReplenishmentPolicyRepository policyRepository;
    private final InventoryBalanceRepository balanceRepository;

    @Transactional
    public void createIfAbsent(ProductionRequiredAlertRequest request) {
        InventoryItem item = itemRepository.findByReferenceIdAndItemType(request.variantId(), InventoryItemType.PRODUCT_VARIANT)
                .orElseThrow(() -> new BadRequestException("Product variant inventory item not found"));
        var location = request.branchId() == null
                ? locationRepository.findFirstByTypeAndStatus(InventoryLocationType.WAREHOUSE, InventoryStatus.ACTIVE)
                : locationRepository.findFirstByBranchIdAndTypeAndStatus(request.branchId(),
                        InventoryLocationType.WAREHOUSE, InventoryStatus.ACTIVE);
        InventoryLocation warehouse = location.orElseThrow(() -> new BadRequestException("Active warehouse not found"));

        InventoryReplenishmentPolicy policy = policyRepository
                .findByInventoryItemIdAndLocationTypeAndIsDeletedFalse(item.getId(), InventoryLocationType.WAREHOUSE)
                .filter(p -> Boolean.TRUE.equals(p.getEnabled()))
                .orElse(null);
        if (policy == null || policy.getMinimumStock() == null) {
            return;
        }

        BigDecimal warehouseAvailable = BigDecimal.ZERO;
        for (Object[] row : balanceRepository.sumAvailableByItemsAndLocations(
                List.of(item.getId()), List.of(warehouse.getId()))) {
            if (row[2] instanceof BigDecimal qty) {
                warehouseAvailable = qty;
            }
        }
        checkAndCreateIfNeeded(item, warehouse, warehouseAvailable, policy);
    }

    @Transactional
    public void checkAndCreateIfNeeded(
            InventoryItem item,
            InventoryLocation warehouse,
            BigDecimal warehouseRemaining,
            InventoryReplenishmentPolicy policy) {
        if (policy == null || policy.getMinimumStock() == null) {
            return;
        }
        if (warehouseRemaining.compareTo(policy.getMinimumStock()) > 0) {
            return;
        }
        if (alertRepository.existsOpenProductionAlert(item.getId(), warehouse.getId())) {
            return;
        }
        BigDecimal toTarget = policy.getMaximumStock() != null
                ? policy.getMaximumStock().subtract(warehouseRemaining)
                : BigDecimal.ZERO;
        BigDecimal suggested = toTarget.compareTo(BigDecimal.ZERO) > 0
                ? toTarget
                : (policy.getProductionBatchQuantity() != null ? policy.getProductionBatchQuantity() : BigDecimal.ZERO);

        InventoryReplenishmentAlert alert = new InventoryReplenishmentAlert();
        alert.setInventoryItem(item);
        alert.setLocation(warehouse);
        alert.setAlertType(InventoryReplenishmentAlertType.PRODUCTION_REQUIRED);
        alert.setAvailableQuantitySnapshot(warehouseRemaining);
        alert.setReorderPointSnapshot(policy.getMinimumStock());
        alert.setSuggestedQuantity(suggested);
        alert.setOpenedAt(Instant.now());
        alertRepository.save(alert);
    }
}
