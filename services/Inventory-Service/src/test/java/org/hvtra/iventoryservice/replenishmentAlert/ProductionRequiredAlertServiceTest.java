package org.hvtra.iventoryservice.replenishmentAlert;

import static org.mockito.Mockito.mock;
import org.springframework.transaction.PlatformTransactionManager;
import org.hvtra.iventoryservice.replenishmentAlert.service.ReplenishmentAlertWriter;
import org.hvtra.iventoryservice.replenishmentAlert.dto.request.ProductionRequiredAlertRequest;
import org.hvtra.iventoryservice.replenishmentAlert.repository.InventoryReplenishmentAlertRepository;
import org.hvtra.iventoryservice.replenishmentAlert.service.impl.ReplenishmentAlertServiceImpl;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.InventoryReplenishmentPolicy;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryLocationType;
import org.hvtra.iventoryservice.domain.enums.InventoryStatus;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.replenishmentAlert.repository.InventoryReplenishmentPolicyRepository;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProductionRequiredAlertServiceTest {
    @Mock InventoryItemRepository itemRepository;
    @Mock InventoryLocationRepository locationRepository;
    @Mock InventoryReplenishmentAlertRepository alertRepository;
    @Mock InventoryReplenishmentPolicyRepository policyRepository;
    @Mock InventoryBalanceRepository balanceRepository;

    @Test
    void crossingCreatesOneProductionRequiredAlert() {
        UUID variantId = UUID.randomUUID();
        UUID branchId = UUID.randomUUID();
        InventoryItem item = new InventoryItem();
        item.setId(UUID.randomUUID());
        item.setStatus(InventoryStatus.ACTIVE);
        InventoryLocation location = new InventoryLocation();
        location.setId(UUID.randomUUID());
        location.setStatus(InventoryStatus.ACTIVE);
        InventoryReplenishmentPolicy policy = new InventoryReplenishmentPolicy();
        policy.setInventoryItem(item);
        policy.setLocationType(InventoryLocationType.WAREHOUSE);
        policy.setMinimumStock(new BigDecimal("30"));
        policy.setProductionBatchQuantity(new BigDecimal("100"));
        policy.setEnabled(true);

        when(itemRepository.findByReferenceIdAndItemType(variantId, InventoryItemType.PRODUCT_VARIANT))
                .thenReturn(Optional.of(item));
        when(locationRepository.findFirstByBranchIdAndTypeAndStatus(branchId, InventoryLocationType.WAREHOUSE, InventoryStatus.ACTIVE))
                .thenReturn(Optional.of(location));
        when(policyRepository.findByInventoryItemIdAndLocationTypeAndIsDeletedFalse(item.getId(), InventoryLocationType.WAREHOUSE))
                .thenReturn(Optional.of(policy));
        when(balanceRepository.sumAvailableByItemsAndLocations(List.of(item.getId()), List.of(location.getId())))
                .thenReturn(List.<Object[]>of(new Object[]{item.getId(), location.getId(), new BigDecimal("30")}));

        ReplenishmentAlertServiceImpl service = new ReplenishmentAlertServiceImpl(
                alertRepository, itemRepository, locationRepository, policyRepository, balanceRepository,
                new ReplenishmentAlertWriter(alertRepository, mock(PlatformTransactionManager.class)));
        service.createProductionAlertIfAbsent(new ProductionRequiredAlertRequest(variantId, branchId));

        verify(alertRepository).saveAndFlush(org.mockito.ArgumentMatchers.argThat(alert ->
                alert.getAlertType().name().equals("PRODUCTION_REQUIRED")
                        && alert.getSuggestedQuantity().compareTo(new BigDecimal("100")) == 0));
    }

    @Test
    void openAlertPreventsDuplicate() {
        UUID variantId = UUID.randomUUID();
        UUID branchId = UUID.randomUUID();
        InventoryItem item = new InventoryItem();
        item.setId(UUID.randomUUID());
        item.setStatus(InventoryStatus.ACTIVE);
        InventoryLocation location = new InventoryLocation();
        location.setId(UUID.randomUUID());
        location.setStatus(InventoryStatus.ACTIVE);
        InventoryReplenishmentPolicy policy = new InventoryReplenishmentPolicy();
        policy.setInventoryItem(item);
        policy.setLocationType(InventoryLocationType.WAREHOUSE);
        policy.setMinimumStock(new BigDecimal("30"));
        policy.setProductionBatchQuantity(new BigDecimal("100"));
        policy.setEnabled(true);

        when(itemRepository.findByReferenceIdAndItemType(variantId, InventoryItemType.PRODUCT_VARIANT))
                .thenReturn(Optional.of(item));
        when(locationRepository.findFirstByBranchIdAndTypeAndStatus(branchId, InventoryLocationType.WAREHOUSE, InventoryStatus.ACTIVE))
                .thenReturn(Optional.of(location));
        when(policyRepository.findByInventoryItemIdAndLocationTypeAndIsDeletedFalse(item.getId(), InventoryLocationType.WAREHOUSE))
                .thenReturn(Optional.of(policy));
        when(balanceRepository.sumAvailableByItemsAndLocations(List.of(item.getId()), List.of(location.getId())))
                .thenReturn(List.<Object[]>of(new Object[]{item.getId(), location.getId(), new BigDecimal("29")}));
        when(alertRepository.existsOpenProductionAlert(item.getId(), location.getId())).thenReturn(true);

        ReplenishmentAlertServiceImpl service = new ReplenishmentAlertServiceImpl(
                alertRepository, itemRepository, locationRepository, policyRepository, balanceRepository,
                new ReplenishmentAlertWriter(alertRepository, mock(PlatformTransactionManager.class)));
        service.createProductionAlertIfAbsent(new ProductionRequiredAlertRequest(variantId, branchId));

        verify(alertRepository, never()).saveAndFlush(any());
    }
}
