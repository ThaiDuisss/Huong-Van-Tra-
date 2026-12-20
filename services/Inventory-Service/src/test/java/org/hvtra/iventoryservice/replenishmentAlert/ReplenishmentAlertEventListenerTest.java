package org.hvtra.iventoryservice.replenishmentAlert;

import org.hvtra.iventoryservice.domain.entity.InventoryBalance;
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
import org.hvtra.iventoryservice.replenishmentAlert.event.InventoryStockChangedEvent;
import org.hvtra.iventoryservice.replenishmentAlert.event.ReplenishmentAlertEventListener;
import org.hvtra.iventoryservice.replenishmentAlert.repository.InventoryReplenishmentAlertRepository;
import org.hvtra.iventoryservice.replenishmentAlert.repository.InventoryReplenishmentPolicyRepository;
import org.hvtra.iventoryservice.replenishmentAlert.service.ReplenishmentAlertWriter;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.hvtra.iventoryservice.replenishmentAlert.event.StockChangePublisher;
import org.hvtra.iventoryservice.stock.service.InventoryStockMutationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionalEventListenerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReplenishmentAlertEventListenerTest {
    @Mock PlatformTransactionManager transactionManager;
    @Mock InventoryItemRepository itemRepository;
    @Mock InventoryLocationRepository locationRepository;
    @Mock InventoryBalanceRepository balanceRepository;
    @Mock InventoryReplenishmentPolicyRepository policyRepository;
    @Mock InventoryReplenishmentAlertRepository alertRepository;
    @Mock ReplenishmentAlertWriter alertWriter;

    private InventoryItem item;
    private InventoryLocation warehouse;
    private InventoryReplenishmentPolicy policy;
    private ReplenishmentAlertEventListener listener;

    @BeforeEach
    void setUp() {
        item = new InventoryItem();
        item.setId(UUID.randomUUID());
        item.setStatus(InventoryStatus.ACTIVE);
        item.setItemType(InventoryItemType.INGREDIENT);
        warehouse = new InventoryLocation();
        warehouse.setId(UUID.randomUUID());
        warehouse.setStatus(InventoryStatus.ACTIVE);
        warehouse.setType(InventoryLocationType.WAREHOUSE);
        policy = new InventoryReplenishmentPolicy();
        policy.setInventoryItem(item);
        policy.setLocationType(InventoryLocationType.WAREHOUSE);
        policy.setMinimumStock(new BigDecimal("500"));
        policy.setMaximumStock(new BigDecimal("2000"));
        policy.setEnabled(true);

        when(locationRepository.findAllById(any())).thenReturn(List.of(warehouse));
        when(policyRepository.findByInventoryItemIdInAndIsDeletedFalse(any())).thenReturn(List.of(policy));
        listener = new ReplenishmentAlertEventListener(itemRepository, locationRepository, balanceRepository,
                policyRepository, alertRepository, alertWriter, transactionManager);
    }

    @Test
    void restockBelowReorderPointKeepsExistingAlertTypeAndAccumulatedQuantity() {
        InventoryReplenishmentAlert outOfStock = alert(InventoryReplenishmentAlertType.OUT_OF_STOCK);
        outOfStock.setSuggestedQuantity(new BigDecimal("2000"));
        stubAvailable(new BigDecimal("469.5"));
        when(alertRepository.findByItemsAndLocationsAndStatusInForUpdate(anyCollection(), anyCollection(), anyCollection()))
                .thenReturn(List.of(outOfStock));

        listener.onStockChanged(event());

        assertEquals(InventoryReplenishmentAlertType.OUT_OF_STOCK, outOfStock.getAlertType());
        assertEquals(InventoryReplenishmentAlertStatus.OPEN, outOfStock.getStatus());
        assertEquals(0, new BigDecimal("2000").compareTo(outOfStock.getSuggestedQuantity()));
        assertEquals(0, new BigDecimal("469.5").compareTo(outOfStock.getAvailableQuantitySnapshot()));
        verify(alertWriter, never()).openIfAbsent(any(), any());
    }

    @Test
    void duplicatedOpenAlertsAreMergedIntoOne() {
        InventoryReplenishmentAlert outOfStock = alert(InventoryReplenishmentAlertType.OUT_OF_STOCK);
        InventoryReplenishmentAlert reorder = alert(InventoryReplenishmentAlertType.REORDER_REQUIRED);
        stubAvailable(new BigDecimal("469.5"));
        when(alertRepository.findByItemsAndLocationsAndStatusInForUpdate(anyCollection(), anyCollection(), anyCollection()))
                .thenReturn(List.of(outOfStock, reorder));

        listener.onStockChanged(event());

        assertEquals(InventoryReplenishmentAlertStatus.RESOLVED, outOfStock.getStatus());
        assertEquals(InventoryReplenishmentAlertStatus.OPEN, reorder.getStatus());
        assertEquals(0, new BigDecimal("1530.5").compareTo(reorder.getSuggestedQuantity()));
    }

    @Test
    void reservationAtZeroAvailableTriggersAlertOnlyAfterCommit() {
        InventoryBalance balance = new InventoryBalance();
        balance.setInventoryItem(item);
        balance.setLocation(warehouse);
        balance.setQuantityOnHand(new BigDecimal("600"));
        balance.setQuantityReserved(new BigDecimal("600"));
        stubAvailable(balance.getAvailableQuantity());

        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(TransactionalEventListenerFactory.class);
            context.registerBean(ReplenishmentAlertEventListener.class, () -> listener);
            context.refresh();
            var mutations = new InventoryStockMutationService(balanceRepository, new StockChangePublisher(context));

            for (int status : List.of(TransactionSynchronization.STATUS_ROLLED_BACK, TransactionSynchronization.STATUS_COMMITTED)) {
                TransactionSynchronizationManager.setActualTransactionActive(true);
                TransactionSynchronizationManager.initSynchronization();
                try {
                    mutations.recordStockChange(balance);
                    TransactionSynchronizationUtils.triggerBeforeCommit(false);
                    verify(balanceRepository, never()).sumAvailableByItemsAndLocations(any(), any());
                    TransactionSynchronizationUtils.triggerAfterCompletion(status);
                } finally {
                    TransactionSynchronizationManager.clear();
                }
            }
        }

        verify(balanceRepository).sumAvailableByItemsAndLocations(Set.of(item.getId()), Set.of(warehouse.getId()));
        verify(alertWriter).openOrAccumulate(argThat(alert ->
                alert.getAlertType() == InventoryReplenishmentAlertType.REORDER_REQUIRED
                        && alert.getAvailableQuantitySnapshot().signum() == 0), isNull(), anyCollection());
    }

    @Test
    void noActiveAlertOpensNewAlert() {
        stubAvailable(BigDecimal.ZERO);
        when(alertRepository.findByItemsAndLocationsAndStatusInForUpdate(anyCollection(), anyCollection(), anyCollection()))
                .thenReturn(List.of());

        listener.onStockChanged(event());

        verify(alertWriter).openOrAccumulate(argThat(a ->
                a.getAlertType() == InventoryReplenishmentAlertType.REORDER_REQUIRED
                        && a.getSuggestedQuantity().compareTo(new BigDecimal("2000")) == 0), isNull(), anyCollection());
        verify(alertWriter, never()).openIfAbsent(any(), any());
    }

    @Test
    void availableAboveReorderPointResolvesActiveAlerts() {
        InventoryReplenishmentAlert outOfStock = alert(InventoryReplenishmentAlertType.OUT_OF_STOCK);
        stubAvailable(new BigDecimal("800"));
        when(alertRepository.findByItemsAndLocationsAndStatusInForUpdate(anyCollection(), anyCollection(), anyCollection()))
                .thenReturn(List.of(outOfStock));

        listener.onStockChanged(event());

        assertEquals(InventoryReplenishmentAlertStatus.RESOLVED, outOfStock.getStatus());
        verify(alertWriter, never()).openIfAbsent(any(), any());
    }

    @Test
    void withoutPolicyReceiptCoveringTheAlertQuantityResolvesIt() {
        when(policyRepository.findByInventoryItemIdInAndIsDeletedFalse(any())).thenReturn(List.of());
        InventoryReplenishmentAlert reorder = alert(InventoryReplenishmentAlertType.REORDER_REQUIRED);
        reorder.setAvailableQuantitySnapshot(BigDecimal.ZERO);
        reorder.setSuggestedQuantity(new BigDecimal("10"));
        stubAvailable(new BigDecimal("9990"));
        when(alertRepository.findByItemsAndLocationsAndStatusInForUpdate(anyCollection(), anyCollection(), anyCollection()))
                .thenReturn(List.of(reorder));

        listener.onStockChanged(event());

        assertEquals(InventoryReplenishmentAlertStatus.RESOLVED, reorder.getStatus());
        verify(alertWriter, never()).openOrAccumulate(any(), any(), anyCollection());
    }

    @Test
    void withoutPolicyPartialReceiptKeepsTheAlertOpen() {
        when(policyRepository.findByInventoryItemIdInAndIsDeletedFalse(any())).thenReturn(List.of());
        InventoryReplenishmentAlert reorder = alert(InventoryReplenishmentAlertType.REORDER_REQUIRED);
        reorder.setAvailableQuantitySnapshot(new BigDecimal("30"));
        reorder.setSuggestedQuantity(new BigDecimal("70"));
        stubAvailable(new BigDecimal("60"));
        when(alertRepository.findByItemsAndLocationsAndStatusInForUpdate(anyCollection(), anyCollection(), anyCollection()))
                .thenReturn(List.of(reorder));

        listener.onStockChanged(event());

        assertEquals(InventoryReplenishmentAlertStatus.OPEN, reorder.getStatus());
    }

    @Test
    void commitConflictReloadsAlertsAndRechecksAvailableStock() {
        when(itemRepository.findAllById(any())).thenReturn(List.of(item));
        InventoryReplenishmentAlert stale = alert(InventoryReplenishmentAlertType.REORDER_REQUIRED);
        InventoryReplenishmentAlert current = alert(InventoryReplenishmentAlertType.REORDER_REQUIRED);
        when(alertRepository.findByItemsAndLocationsAndStatusInForUpdate(anyCollection(), anyCollection(), anyCollection()))
                .thenReturn(List.of(stale), List.of(current));
        when(balanceRepository.sumAvailableByItemsAndLocations(any(), any()))
                .thenReturn(List.<Object[]>of(new Object[]{item.getId(), warehouse.getId(), new BigDecimal("800")}),
                        List.<Object[]>of(new Object[]{item.getId(), warehouse.getId(), new BigDecimal("400")}));
        doThrow(new OptimisticLockingFailureException("version")).doNothing().when(transactionManager).commit(any());

        listener.onStockChanged(event());

        verify(transactionManager, times(2)).getTransaction(any());
        verify(transactionManager, times(2)).commit(any());
        assertEquals(InventoryReplenishmentAlertStatus.OPEN, current.getStatus());
        assertEquals(new BigDecimal("400"), current.getAvailableQuantitySnapshot());
    }

    @Test
    void sufficientAcrossShelvesResolvesAllShelfAlerts() {
        InventoryLocation shelf = stubShelves(new BigDecimal("750"));
        InventoryReplenishmentAlert first = alert(InventoryReplenishmentAlertType.LOW_STOCK);
        InventoryReplenishmentAlert second = alert(InventoryReplenishmentAlertType.LOW_STOCK);
        second.setLocation(shelf);
        when(alertRepository.findShelfAlertsByItemIdsForUpdate(Set.of(item.getId()))).thenReturn(List.of(first, second));

        listener.onStockChanged(event());

        assertEquals(InventoryReplenishmentAlertStatus.RESOLVED, first.getStatus());
        assertEquals(InventoryReplenishmentAlertStatus.RESOLVED, second.getStatus());
        verify(alertRepository, never()).saveAll(any());
    }

    @Test
    void twoShelfChangesCreateOneAlertUsingOnlyShelfTotal() {
        InventoryLocation shelf = stubShelves(new BigDecimal("125"));
        listener.onStockChanged(new InventoryStockChangedEvent(Set.of(
                new InventoryStockChangedEvent.StockTarget(item.getId(), warehouse.getId()),
                new InventoryStockChangedEvent.StockTarget(item.getId(), shelf.getId()))));

        ArgumentCaptor<List<InventoryReplenishmentAlert>> saved = ArgumentCaptor.captor();
        verify(alertRepository).saveAll(saved.capture());
        assertEquals(1, saved.getValue().size());
        InventoryReplenishmentAlert alert = saved.getValue().get(0);
        assertEquals(InventoryReplenishmentAlertType.LOW_STOCK, alert.getAlertType());
        assertEquals(new BigDecimal("125"), alert.getAvailableQuantitySnapshot());
        assertEquals(new BigDecimal("1875"), alert.getSuggestedQuantity());
        verify(balanceRepository, never()).sumAvailableByItemsAndLocations(any(), any());
    }

    @Test
    void shelfShortageKeepsAcknowledgedAlertAndResolvesDuplicate() {
        InventoryLocation shelf = stubShelves(new BigDecimal("500"));
        InventoryReplenishmentAlert first = alert(InventoryReplenishmentAlertType.LOW_STOCK);
        InventoryReplenishmentAlert second = alert(InventoryReplenishmentAlertType.LOW_STOCK);
        second.setLocation(shelf);
        second.setStatus(InventoryReplenishmentAlertStatus.ACKNOWLEDGED);
        when(alertRepository.findShelfAlertsByItemIdsForUpdate(Set.of(item.getId()))).thenReturn(List.of(first, second));

        listener.onStockChanged(event());

        assertEquals(InventoryReplenishmentAlertStatus.RESOLVED, first.getStatus());
        assertEquals(InventoryReplenishmentAlertStatus.ACKNOWLEDGED, second.getStatus());
        assertEquals(new BigDecimal("1500"), second.getSuggestedQuantity());
        verify(alertRepository, never()).saveAll(any());
    }

    private InventoryLocation stubShelves(BigDecimal total) {
        item.setItemType(InventoryItemType.PRODUCT_VARIANT);
        warehouse.setType(InventoryLocationType.SHELF);
        policy.setLocationType(InventoryLocationType.SHELF);
        InventoryLocation other = new InventoryLocation();
        other.setId(UUID.randomUUID());
        other.setStatus(InventoryStatus.ACTIVE);
        other.setType(InventoryLocationType.SHELF);
        when(locationRepository.findAllById(any())).thenReturn(List.of(warehouse, other));
        when(itemRepository.findByIdInForUpdate(Set.of(item.getId()))).thenReturn(List.of(item));
        when(balanceRepository.sumAvailableByItemsAndLocationTypes(Set.of(item.getId()), null)).thenReturn(List.of(
                new Object[]{item.getId(), InventoryLocationType.WAREHOUSE, new BigDecimal("3000")},
                new Object[]{item.getId(), InventoryLocationType.SHELF, total}));
        return other;
    }

    private InventoryReplenishmentAlert alert(InventoryReplenishmentAlertType type) {
        InventoryReplenishmentAlert alert = new InventoryReplenishmentAlert();
        alert.setId(UUID.randomUUID());
        alert.setInventoryItem(item);
        alert.setLocation(warehouse);
        alert.setAlertType(type);
        return alert;
    }

    private void stubAvailable(BigDecimal available) {
        when(itemRepository.findAllById(any())).thenReturn(List.of(item));
        when(balanceRepository.sumAvailableByItemsAndLocations(any(), any()))
                .thenReturn(List.<Object[]>of(new Object[]{item.getId(), warehouse.getId(), available}));
    }

    private InventoryStockChangedEvent event() {
        return new InventoryStockChangedEvent(Set.of(
                new InventoryStockChangedEvent.StockTarget(item.getId(), warehouse.getId())));
    }
}
