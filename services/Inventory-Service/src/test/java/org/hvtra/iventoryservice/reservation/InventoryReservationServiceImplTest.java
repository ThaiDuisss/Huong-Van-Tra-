package org.hvtra.iventoryservice.reservation;

import org.hvtra.iventoryservice.domain.entity.InventoryBalance;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.InventoryReservation;
import org.hvtra.iventoryservice.domain.entity.InventoryReservationBatchAllocation;
import org.hvtra.iventoryservice.domain.entity.batch.InventoryBatch;
import org.hvtra.iventoryservice.domain.enums.InventoryBatchStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryLocationType;
import org.hvtra.iventoryservice.domain.enums.InventoryStatus;
import org.hvtra.iventoryservice.domain.enums.ReservationStatus;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrder;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrderLine;
import org.hvtra.iventoryservice.domain.enums.ReservationReferenceType;
import org.hvtra.iventoryservice.domain.enums.ReservationType;
import org.hvtra.iventoryservice.bundle.repository.CustomBundlePackingRepository;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.reservation.dto.request.ConfirmInventoryReservationOrderRequest;
import org.hvtra.iventoryservice.reservation.dto.request.ReleaseInventoryReservationOrderRequest;
import org.hvtra.iventoryservice.reservation.dto.request.ReserveMaterialLineRequest;
import org.hvtra.iventoryservice.reservation.dto.request.ReserveMaterialOrderRequest;
import org.hvtra.iventoryservice.reservation.repository.InventoryReservationRepository;
import org.hvtra.iventoryservice.reservation.service.InventoryReservationServiceImpl;
import org.hvtra.iventoryservice.shared.exception.MissingInventoryReservationException;
import org.hvtra.iventoryservice.shared.exception.OutOfStockException;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.hvtra.iventoryservice.replenishmentAlert.event.StockChangePublisher;
import org.hvtra.iventoryservice.replenishmentAlert.event.InventoryStockChangedEvent.StockTarget;
import org.hvtra.iventoryservice.stock.service.InventoryStockMutationService;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.hvtra.iventoryservice.transaction.repository.InventoryTransactionRepository;
import org.hvtra.iventoryservice.domain.entity.transaction.InventoryTransaction;
import org.hvtra.iventoryservice.domain.entity.counting.InventoryCountLine;
import org.junit.jupiter.api.BeforeEach;
import org.hvtra.iventoryservice.replenishmentAlert.repository.InventoryReplenishmentPolicyRepository;
import org.hvtra.iventoryservice.reservation.service.PendingMaterialService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InventoryReservationServiceImplTest {

    @Mock
    private InventoryReservationRepository reservationRepository;
    @Mock
    private InventoryItemRepository itemRepository;
    @Mock
    private InventoryLocationRepository locationRepository;
    @Mock
    private InventoryBalanceRepository balanceRepository;
    @Mock
    private InventoryTransactionRepository transactionRepository;
    @Mock
    private CustomBundlePackingRepository customBundlePackingRepository;

    @Mock
    private StockChangePublisher stockChangePublisher;
    @Mock
    private InventoryReplenishmentPolicyRepository policyRepository;
    private InventoryReservationServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new InventoryReservationServiceImpl(
                reservationRepository,
                itemRepository,
                locationRepository,
                balanceRepository,
                transactionRepository,
                customBundlePackingRepository,
                new InventoryStockMutationService(balanceRepository, stockChangePublisher));
    }

    @Test
    void pendingProductionGroupsIngredientsAndClosesOnlyWhenFullyAllocated() {
        var order = new ProductionOrder();
        var product = item(UUID.randomUUID());
        product.setReferenceId(UUID.randomUUID());
        order.setProductVariant(product);
        order.setLocationId(UUID.randomUUID());
        order.setSourceOrderId(UUID.randomUUID());
        var tea = item(UUID.randomUUID());
        tea.setReferenceId(UUID.randomUUID());
        for (int n = 0; n < 2; n++) {
            var line = new ProductionOrderLine();
            line.setIngredient(tea);
            line.setRequiredQuantity(new BigDecimal("50"));
            line.setReservedQuantity(new BigDecimal("30"));
            order.addLine(line);
        }
        var warehouse = location(order.getLocationId());
        when(locationRepository.getReferenceById(order.getLocationId())).thenReturn(warehouse);
        List<InventoryReservation> claims = new ArrayList<>();
        when(reservationRepository.findProductionMaterialsByOrderIdAndProductVariantIdAndLocationIdForUpdate(
                order.getSourceOrderId(), product.getReferenceId(), order.getLocationId())).thenReturn(claims);
        when(reservationRepository.saveAll(any())).thenAnswer(call -> {
            List<InventoryReservation> created = call.getArgument(0);
            claims.addAll(created);
            return created;
        });

        service.syncProductionMaterialPending(order);
        service.syncProductionMaterialPending(order);
        assertEquals(1, claims.size());
        var claim = claims.getFirst();
        assertEquals(ReservationReferenceType.PRODUCTION_ORDER, claim.getReferenceType());
        assertEquals(order.getSourceOrderId(), claim.getOrderId());
        assertEquals(warehouse, claim.getLocation());
        assertEquals(BigDecimal.ZERO, claim.getQuantity());
        assertEquals(new BigDecimal("40"), claim.getQuantityPending());
        assertEquals(ReservationStatus.RESERVED, claim.getStatus());
        order.getLines().forEach(line -> line.setReservedQuantity(line.getRequiredQuantity()));
        service.syncProductionMaterialPending(order);
        assertEquals(BigDecimal.ZERO, claim.getQuantityPending());
        assertEquals(ReservationStatus.RELEASED, claim.getStatus());
    }

    @Test
    void refillUsesFreeStockOnceAndReopensDrainedBatchWithoutDuplicatingIt() {
        var pendingMaterials = new PendingMaterialService(reservationRepository, balanceRepository,
                policyRepository, new InventoryStockMutationService(balanceRepository, stockChangePublisher));
        var tea = item(UUID.randomUUID());
        var warehouse = location(UUID.randomUUID());
        var stock = balance(tea, warehouse, "TEA-1", "30", "0", null);
        var claim = materialReservation(UUID.randomUUID(), tea, warehouse, stock, "0");
        claim.setQuantityPending(new BigDecimal("40"));
        claim.getBatchAllocations().getFirst().setStatus(ReservationStatus.RELEASED);
        when(balanceRepository.findMaterialBalancesByItemsAndLocationForUpdate(any(), any())).thenReturn(List.of(stock));
        when(reservationRepository.findPendingSaleMaterialsForUpdate(Set.of(tea.getId()), warehouse.getId()))
                .thenReturn(List.of(claim));

        pendingMaterials.reservePendingMaterials(warehouse.getId(), Set.of(tea.getId()));
        pendingMaterials.reservePendingMaterials(warehouse.getId(), Set.of(tea.getId()));
        assertEquals(new BigDecimal("10"), claim.getQuantityPending());
        assertEquals(new BigDecimal("30"), stock.getQuantityReserved());
        stock.setQuantityOnHand(new BigDecimal("80"));
        pendingMaterials.reservePendingMaterials(warehouse.getId(), Set.of(tea.getId()));
        assertEquals(BigDecimal.ZERO, claim.getQuantityPending());
        assertEquals(new BigDecimal("40"), claim.getQuantity());
        assertEquals(new BigDecimal("40"), stock.getAvailableQuantity());
        assertEquals(1, claim.getBatchAllocations().size());
        assertEquals(ReservationStatus.RESERVED, claim.getBatchAllocations().getFirst().getStatus());
        assertEquals(new BigDecimal("40"), claim.getBatchAllocations().getFirst().getQuantity());
    }

    @Test
    void reserveBackorderOutput_holdsTheProducedBatchForTheOrder() {
        UUID orderId = UUID.randomUUID();
        UUID variantId = UUID.randomUUID();
        InventoryItem item = item(UUID.randomUUID());
        InventoryBalance output = balance(item, location(UUID.randomUUID()), "LSX-1-TP", "12", "0", null);
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                orderId, ReservationType.PRODUCT_VARIANT, ReservationStatus.RESERVED)).thenReturn(List.of());

        service.reserveBackorderOutput(orderId, variantId, output, new BigDecimal("12"));

        assertEquals(0, new BigDecimal("12").compareTo(output.getQuantityReserved()));
        ArgumentCaptor<InventoryReservation> captor = ArgumentCaptor.forClass(InventoryReservation.class);
        verify(reservationRepository).save(captor.capture());
        InventoryReservation reservation = captor.getValue();
        assertEquals(orderId, reservation.getOrderId());
        assertEquals(ReservationType.PRODUCT_VARIANT, reservation.getReservationType());
        assertEquals(ReservationStatus.RESERVED, reservation.getStatus());
        assertEquals(Instant.parse("9999-12-31T00:00:00Z"), reservation.getExpiresAt());
        assertEquals(output.getInventoryBatch(), reservation.getBatchAllocations().getFirst().getInventoryBatch());
        assertEquals(0, new BigDecimal("12").compareTo(reservation.getBatchAllocations().getFirst().getQuantity()));
    }

    @Test
    void reserveBackorderOutput_skipsABatchAlreadyHeldForTheOrder() {
        UUID orderId = UUID.randomUUID();
        InventoryItem item = item(UUID.randomUUID());
        InventoryBalance output = balance(item, location(UUID.randomUUID()), "LSX-1-TP", "12", "12", null);
        InventoryReservation existing = new InventoryReservation();
        InventoryReservationBatchAllocation allocation = new InventoryReservationBatchAllocation();
        allocation.setInventoryBatch(output.getInventoryBatch());
        existing.addBatchAllocation(allocation);
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                orderId, ReservationType.PRODUCT_VARIANT, ReservationStatus.RESERVED)).thenReturn(List.of(existing));

        service.reserveBackorderOutput(orderId, UUID.randomUUID(), output, new BigDecimal("12"));

        assertEquals(0, new BigDecimal("12").compareTo(output.getQuantityReserved()));
        verify(reservationRepository, never()).save(any());
    }

    @Test
    void releaseOrder_releasesABatchHeldBackorderOnItsOwnBatch() {
        UUID orderId = UUID.randomUUID();
        UUID variantId = UUID.randomUUID();
        InventoryLocation location = location(UUID.randomUUID());
        InventoryItem product = item(UUID.randomUUID());
        product.setItemType(InventoryItemType.PRODUCT_VARIANT);
        product.setReferenceId(variantId);
        InventoryBalance output = balance(product, location, "LSX-1-TP", "12", "12", null);
        InventoryReservation held = new InventoryReservation();
        held.setOrderId(orderId);
        held.setProductVariantId(variantId);
        held.setInventoryItemProduct(product);
        held.setReservationType(ReservationType.PRODUCT_VARIANT);
        held.setStatus(ReservationStatus.RESERVED);
        held.setLocation(location);
        held.setQuantity(new BigDecimal("12"));
        InventoryReservationBatchAllocation allocation = new InventoryReservationBatchAllocation();
        allocation.setInventoryBatch(output.getInventoryBatch());
        allocation.setQuantity(new BigDecimal("12"));
        allocation.setStatus(ReservationStatus.RESERVED);
        held.addBatchAllocation(allocation);
        when(reservationRepository.findOrderClaimsForUpdate(orderId, ReservationStatus.RESERVED)).thenReturn(List.of(held));
        when(balanceRepository.findByInventoryItem_IdAndLocation_IdAndIsDeletedFalseOrderById(
                product.getId(), location.getId())).thenReturn(List.of(output));
        when(reservationRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        service.releaseOrder(new ReleaseInventoryReservationOrderRequest(orderId));

        assertEquals(0, BigDecimal.ZERO.compareTo(output.getQuantityReserved()));
        assertEquals(0, new BigDecimal("12").compareTo(output.getQuantityOnHand()));
        assertEquals(ReservationStatus.RELEASED, held.getStatus());
        assertEquals(ReservationStatus.RELEASED, allocation.getStatus());
    }

    @Test
    void releaseOrderPreventsRestoringFullyTransferredMaterials() {
        UUID orderId = UUID.randomUUID();
        InventoryReservation source = new InventoryReservation();
        source.setStatus(ReservationStatus.RELEASED);
        when(reservationRepository.findSaleMaterialsByOrderIdForUpdate(
                orderId, List.of(ReservationStatus.RESERVED, ReservationStatus.RELEASED))).thenReturn(List.of(source));

        service.releaseOrder(new ReleaseInventoryReservationOrderRequest(orderId));

        assertEquals(true, source.isReleasedByOrder());
    }

    @ParameterizedTest
    @EnumSource(value = ReservationReferenceType.class, names = {"SALE", "CUSTOM_BUNDLE"})
    void reserveMaterials_splitsAcrossBatchesInFefoOrder(ReservationReferenceType source) {
        UUID orderId = UUID.randomUUID();
        UUID variantId = UUID.randomUUID();
        UUID ingredientId = UUID.randomUUID();
        InventoryItem item = item(UUID.randomUUID());
        InventoryLocation location = location(UUID.randomUUID());
        InventoryBalance batchA = balance(item, location, "A", "600", "0", LocalDate.now().plusDays(3));
        InventoryBalance batchB = balance(item, location, "B", "1000", "0", LocalDate.now().plusDays(10));
        ReserveMaterialOrderRequest request = request(
                orderId,
                variantId,
                ingredientId,
                item.getId(),
                location.getId(),
                "1000");
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(any(), any(), any()))
                .thenReturn(List.of());
        when(itemRepository.findById(item.getId())).thenReturn(Optional.of(item));
        when(locationRepository.findById(location.getId())).thenReturn(Optional.of(location));
        when(balanceRepository.findFefoAvailableForUpdate(
                item.getId(),
                location.getId(),
                InventoryStatus.ACTIVE,
                LocalDate.now()))
                .thenReturn(List.of(batchA, batchB));
        when(reservationRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        TransactionSynchronizationManager.initSynchronization();
        try {
            if (source == ReservationReferenceType.CUSTOM_BUNDLE) {
                service.reserveCustomBundleMaterials(request);
            } else {
                service.reserveMaterials(request);
            }
            verifyNoInteractions(stockChangePublisher);
            TransactionSynchronizationUtils.triggerBeforeCommit(false);
            verify(stockChangePublisher).publishAll(List.of(new StockTarget(item.getId(), location.getId())));
        } finally {
            TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_COMMITTED);
            TransactionSynchronizationManager.clearSynchronization();
        }

        ArgumentCaptor<List<InventoryReservation>> captor = ArgumentCaptor.forClass(List.class);
        verify(reservationRepository).saveAll(captor.capture());
        InventoryReservation reservation = captor.getValue().getFirst();
        assertEquals(new BigDecimal("600"), reservation.getBatchAllocations().get(0).getQuantity());
        assertEquals(new BigDecimal("400"), reservation.getBatchAllocations().get(1).getQuantity());
        assertEquals(new BigDecimal("600"), batchA.getQuantityReserved());
        assertEquals(new BigDecimal("400"), batchB.getQuantityReserved());
        assertEquals(1, reservation.getProcessingAttempt());
        assertEquals(ReservationType.MATERIAL, reservation.getReservationType());
        assertEquals(source, reservation.getReferenceType());
        assertEquals(item, reservation.getInventoryItemIngredient());
    }

    @Test
    void reserveMaterials_rollsBackWhenAnyMaterialInsufficient() {
        UUID orderId = UUID.randomUUID();
        UUID variantId = UUID.randomUUID();
        UUID ingredientId = UUID.randomUUID();
        InventoryItem item = item(UUID.randomUUID());
        InventoryLocation location = location(UUID.randomUUID());
        InventoryBalance batch = balance(item, location, "A", "600", "0", LocalDate.now().plusDays(3));
        ReserveMaterialOrderRequest request = request(
                orderId,
                variantId,
                ingredientId,
                item.getId(),
                location.getId(),
                "1000");
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(any(), any(), any()))
                .thenReturn(List.of());
        when(itemRepository.findById(item.getId())).thenReturn(Optional.of(item));
        when(locationRepository.findById(location.getId())).thenReturn(Optional.of(location));
        when(balanceRepository.findFefoAvailableForUpdate(
                item.getId(),
                location.getId(),
                InventoryStatus.ACTIVE,
                LocalDate.now()))
                .thenReturn(List.of(batch));

        assertThrows(OutOfStockException.class, () -> service.reserveMaterials(request));

        assertEquals(BigDecimal.ZERO, batch.getQuantityReserved());
        verify(reservationRepository, never()).saveAll(any());
    }

    @Test
    void reserveMaterials_aggregatesDuplicateMaterialLinesBeforeAllocating() {
        UUID orderId = UUID.randomUUID();
        UUID variantId = UUID.randomUUID();
        UUID ingredientId = UUID.randomUUID();
        InventoryItem item = item(UUID.randomUUID());
        InventoryLocation location = location(UUID.randomUUID());
        InventoryBalance batch = balance(item, location, "A", "1000", "0", LocalDate.now().plusDays(3));
        ReserveMaterialLineRequest first = new ReserveMaterialLineRequest(null, variantId, ingredientId,
                item.getId(), location.getId(), new BigDecimal("600"));
        ReserveMaterialLineRequest second = new ReserveMaterialLineRequest(null, variantId, ingredientId,
                item.getId(), location.getId(), new BigDecimal("500"));
        ReserveMaterialOrderRequest request = new ReserveMaterialOrderRequest(orderId, null, 1, null,
                List.of(first, second));
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(any(), any(), any()))
                .thenReturn(List.of());
        when(itemRepository.findById(item.getId())).thenReturn(Optional.of(item));
        when(locationRepository.findById(location.getId())).thenReturn(Optional.of(location));
        when(balanceRepository.findFefoAvailableForUpdate(item.getId(), location.getId(),
                InventoryStatus.ACTIVE, LocalDate.now())).thenReturn(List.of(batch));

        assertThrows(OutOfStockException.class, () -> service.reserveMaterials(request));

        assertEquals(BigDecimal.ZERO, batch.getQuantityReserved());
        verify(reservationRepository, never()).saveAll(any());
    }

    @Test
    void reserveMaterials_rejectsLocationWithoutRequestedBranch() {
        UUID branchId = UUID.randomUUID();
        InventoryItem item = item(UUID.randomUUID());
        InventoryLocation location = location(UUID.randomUUID());
        ReserveMaterialLineRequest line = new ReserveMaterialLineRequest(null, UUID.randomUUID(),
                UUID.randomUUID(), item.getId(), location.getId(), BigDecimal.ONE);
        ReserveMaterialOrderRequest request = new ReserveMaterialOrderRequest(UUID.randomUUID(), branchId, 1,
                null, List.of(line));
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(any(), any(), any()))
                .thenReturn(List.of());
        when(itemRepository.findById(item.getId())).thenReturn(Optional.of(item));
        when(locationRepository.findById(location.getId())).thenReturn(Optional.of(location));

        assertThrows(BadRequestException.class, () -> service.reserveMaterials(request));

        verify(reservationRepository, never()).saveAll(any());
    }

    @Test
    void consumeOrder_decrementsOnHandAndReservedForSameBatchAllocations() {
        UUID orderId = UUID.randomUUID();
        InventoryItem item = item(UUID.randomUUID());
        InventoryLocation location = location(UUID.randomUUID());
        InventoryBalance balance = balance(item, location, "A", "1000", "600", LocalDate.now().plusDays(3));
        InventoryReservation reservation = materialReservation(orderId, item, location, balance, "600");
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(any(), any(), any()))
                .thenReturn(List.of(reservation));
        when(balanceRepository.findForUpdateByBatchId(balance.getInventoryBatch().getId(), location.getId()))
                .thenReturn(Optional.of(balance));
        when(reservationRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        service.consumeMaterials(new ReleaseInventoryReservationOrderRequest(orderId));

        assertEquals(new BigDecimal("400"), balance.getQuantityOnHand());
        assertEquals(BigDecimal.ZERO, balance.getQuantityReserved());
        assertEquals(ReservationStatus.CONFIRMED, reservation.getStatus());
        assertEquals(ReservationStatus.CONFIRMED, reservation.getBatchAllocations().getFirst().getStatus());
        ArgumentCaptor<InventoryTransaction> movement = ArgumentCaptor.forClass(InventoryTransaction.class);
        verify(transactionRepository).save(movement.capture());
        assertEquals("SALE_OUT", movement.getValue().getType().name());
        assertEquals(orderId.toString(), movement.getValue().getReferenceId());
        assertEquals(new BigDecimal("-600"), movement.getValue().getLines().getFirst().getQuantity());
    }

    @Test
    void consumptionReconcilesBothItemAndBatchStocktakeToZeroVariance() {
        UUID orderId = UUID.randomUUID();
        InventoryItem ingredient = item(UUID.randomUUID());
        InventoryLocation warehouse = location(UUID.randomUUID());
        InventoryBalance stock = balance(ingredient, warehouse, "LOCAL", "100", "20", LocalDate.now().plusDays(5));
        InventoryReservation claim = materialReservation(orderId, ingredient, warehouse, stock, "20");
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(any(), any(), any())).thenReturn(List.of(claim));
        when(balanceRepository.findForUpdateByBatchId(stock.getInventoryBatch().getId(), warehouse.getId())).thenReturn(Optional.of(stock));
        when(reservationRepository.saveAll(any())).thenAnswer(call -> call.getArgument(0));
        service.consumeMaterials(new ReleaseInventoryReservationOrderRequest(orderId));
        ArgumentCaptor<InventoryTransaction> movement = ArgumentCaptor.forClass(InventoryTransaction.class);
        verify(transactionRepository).save(movement.capture());
        var line = movement.getValue().getLines().getFirst();
        assertEquals(new BigDecimal("-20"), line.getQuantity());
        assertEquals(line.getAfterQuantity().subtract(line.getBeforeQuantity()), line.getQuantity());
        var batchMovement = line.getBatchAllocations().getFirst();
        assertEquals(new BigDecimal("-20"), batchMovement.getQuantity());
        assertEquals(batchMovement.getAfterBatchQuantity().subtract(batchMovement.getBeforeBatchQuantity()), batchMovement.getQuantity());
        // The repositories sum signed line/allocation quantities without a transaction-type transform.
        for (BigDecimal signedMovement : List.of(line.getQuantity(), batchMovement.getQuantity())) {
            InventoryCountLine count = new InventoryCountLine();
            count.takeSnapshot(new BigDecimal("100"));
            count.reconcileMovements(signedMovement);
            count.recordCount(new BigDecimal("80"), "LOCAL", "Fixture only");
            assertEquals(new BigDecimal("80"), count.getExpectedQuantity());
            assertEquals(0, count.getVarianceQuantity().signum());
        }
        assertEquals(new BigDecimal("80"), stock.getQuantityOnHand());
    }

    @Test
    void consumeOrder_isIdempotentWhenAlreadyConfirmed() {
        UUID orderId = UUID.randomUUID();
        InventoryItem item = item(UUID.randomUUID());
        InventoryLocation location = location(UUID.randomUUID());
        InventoryBalance balance = balance(item, location, "A", "400", "0", LocalDate.now().plusDays(3));
        InventoryReservation confirmed = materialReservation(orderId, item, location, balance, "600");
        confirmed.setStatus(ReservationStatus.CONFIRMED);
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(any(), any(), any()))
                .thenReturn(List.of(), List.of(confirmed));

        service.consumeMaterials(new ReleaseInventoryReservationOrderRequest(orderId));

        verifyNoInteractions(balanceRepository);
        verifyNoInteractions(transactionRepository);
        verify(reservationRepository, never()).saveAll(any());
    }

    @Test
    void confirmOrder_isNoOpForFulfilledCounterSaleWithoutReservations() {
        UUID orderId = UUID.randomUUID();
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(any(), any(), any()))
                .thenReturn(List.of());
        when(transactionRepository.existsByTransactionCode("SALE-" + orderId)).thenReturn(true);

        assertEquals(List.of(), service.confirmOrder(new ConfirmInventoryReservationOrderRequest(orderId)));
        verifyNoInteractions(balanceRepository);
    }

    @Test
    void confirmOrder_rejectsOrderWithoutReservationOrSale() {
        UUID orderId = UUID.randomUUID();
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(any(), any(), any()))
                .thenReturn(List.of());
        when(transactionRepository.existsByTransactionCode("SALE-" + orderId)).thenReturn(false);

        assertThrows(BadRequestException.class,
                () -> service.confirmOrder(new ConfirmInventoryReservationOrderRequest(orderId)));
    }

    @Test
    void releaseOrder_decrementsReservedOnly() {
        UUID orderId = UUID.randomUUID();
        InventoryItem item = item(UUID.randomUUID());
        InventoryLocation location = location(UUID.randomUUID());
        InventoryBalance balance = balance(item, location, "A", "1000", "600", LocalDate.now().plusDays(3));
        InventoryReservation reservation = materialReservation(orderId, item, location, balance, "600");
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(any(), any(), any()))
                .thenReturn(List.of(reservation));
        when(balanceRepository.findForUpdateByBatchId(balance.getInventoryBatch().getId(), location.getId()))
                .thenReturn(Optional.of(balance));
        when(reservationRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        service.releaseMaterials(new ReleaseInventoryReservationOrderRequest(orderId));

        verify(stockChangePublisher).publish(item.getId(), location.getId());
        assertEquals(new BigDecimal("1000"), balance.getQuantityOnHand());
        assertEquals(BigDecimal.ZERO, balance.getQuantityReserved());
        assertEquals(ReservationStatus.RELEASED, reservation.getStatus());
        assertEquals(ReservationStatus.RELEASED, reservation.getBatchAllocations().getFirst().getStatus());
    }

    @Test
    void releaseOrder_isIdempotentWhenAlreadyReleased() {
        UUID orderId = UUID.randomUUID();
        InventoryItem item = item(UUID.randomUUID());
        InventoryLocation location = location(UUID.randomUUID());
        InventoryBalance balance = balance(item, location, "A", "1000", "0", LocalDate.now().plusDays(3));
        InventoryReservation released = materialReservation(orderId, item, location, balance, "600");
        released.setStatus(ReservationStatus.RELEASED);
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(any(), any(), any()))
                .thenReturn(List.of(), List.of(released));

        service.releaseMaterials(new ReleaseInventoryReservationOrderRequest(orderId));

        verifyNoInteractions(balanceRepository);
        verify(reservationRepository, never()).saveAll(any());
    }

    @Test
    void releaseOrderReportsAlreadyConsumedReservation() {
        UUID orderId = UUID.randomUUID();
        InventoryItem item = item(UUID.randomUUID());
        InventoryLocation location = location(UUID.randomUUID());
        InventoryBalance balance = balance(item, location, "A", "400", "0", LocalDate.now().plusDays(3));
        InventoryReservation consumed = materialReservation(orderId, item, location, balance, "600");
        consumed.setStatus(ReservationStatus.CONFIRMED);
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(orderId,
                org.hvtra.iventoryservice.domain.enums.ReservationType.MATERIAL, ReservationStatus.RESERVED))
                .thenReturn(List.of());
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(orderId,
                org.hvtra.iventoryservice.domain.enums.ReservationType.MATERIAL, ReservationStatus.CONFIRMED))
                .thenReturn(List.of(consumed));

        var response = service.releaseMaterials(new ReleaseInventoryReservationOrderRequest(orderId));

        assertEquals(ReservationStatus.CONFIRMED, response.getFirst().status());
        verifyNoInteractions(balanceRepository);
    }

    private ReserveMaterialOrderRequest request(
            UUID orderId,
            UUID variantId,
            UUID ingredientId,
            UUID inventoryItemId,
            UUID locationId,
            String quantity) {
        return new ReserveMaterialOrderRequest(
                orderId,
                null,
                1,
                Instant.parse("2026-09-26T10:00:00Z"),
                List.of(new ReserveMaterialLineRequest(
                        UUID.randomUUID(),
                        variantId,
                        ingredientId,
                        inventoryItemId,
                        locationId,
                        new BigDecimal(quantity))));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void plannedReleaseSupportsCorrectAndLegacyMappingWithoutReleasingProductionClaims(boolean legacy) {
        InventoryItem material = item(UUID.randomUUID());
        InventoryLocation warehouse = location(UUID.randomUUID());
        InventoryBalance stock = balance(material, warehouse, "A", "150", "80", null);
        stock.setQuantityBlocked(new BigDecimal("10"));
        InventoryReservation claim = materialReservation(UUID.randomUUID(), material, warehouse, stock, "20");
        if (!legacy) {
            claim.setInventoryItemIngredient(material);
            claim.setInventoryItemProduct(null);
        }
        when(reservationRepository.findByProductVariantIdAndInventoryItem_IdAndReservationTypeAndStatusOrderByCreatedAtAsc(
                claim.getProductVariantId(), material.getId(), ReservationType.MATERIAL, ReservationStatus.RESERVED))
                .thenReturn(List.of(claim), List.of());
        when(balanceRepository.findForUpdateByBatchId(stock.getInventoryBatch().getId(), warehouse.getId()))
                .thenReturn(Optional.of(stock));

        BigDecimal released = service.releasePlannedMaterials(claim.getProductVariantId(), material.getId(), new BigDecimal("10"));
        BigDecimal retry = service.releasePlannedMaterials(claim.getProductVariantId(), material.getId(), new BigDecimal("10"));

        // Only the requested part is released; the rest of the claim stays held for later production (RISK-04).
        assertEquals(0, new BigDecimal("10").compareTo(released));
        assertEquals(BigDecimal.ZERO, retry);
        assertEquals(0, new BigDecimal("70").compareTo(stock.getQuantityReserved()));
        assertEquals(new BigDecimal("150"), stock.getQuantityOnHand());
        assertEquals(new BigDecimal("10"), stock.getQuantityBlocked());
        assertEquals(ReservationStatus.RESERVED, claim.getStatus());
        assertEquals(0, new BigDecimal("10").compareTo(claim.getQuantity()));
        assertEquals(ReservationStatus.RESERVED, claim.getBatchAllocations().getFirst().getStatus());
        assertEquals(0, new BigDecimal("10").compareTo(claim.getBatchAllocations().getFirst().getQuantity()));
        verify(reservationRepository).save(claim);
        verifyNoInteractions(transactionRepository);
    }

    @Test
    void plannedReleaseTakesOldestClaimsAndSplitsTheLastOne() {
        InventoryItem material = item(UUID.randomUUID());
        InventoryLocation warehouse = location(UUID.randomUUID());
        InventoryBalance stock = balance(material, warehouse, "A", "700", "70", null);
        UUID variantId = UUID.randomUUID();
        InventoryReservation first = materialReservation(UUID.randomUUID(), material, warehouse, stock, "10");
        InventoryReservation second = materialReservation(UUID.randomUUID(), material, warehouse, stock, "30");
        InventoryReservation third = materialReservation(UUID.randomUUID(), material, warehouse, stock, "30");
        List.of(first, second, third).forEach(claim -> {
            claim.setProductVariantId(variantId);
            claim.setInventoryItemIngredient(material);
            claim.setInventoryItemProduct(null);
        });
        when(reservationRepository.findByProductVariantIdAndInventoryItem_IdAndReservationTypeAndStatusOrderByCreatedAtAsc(
                variantId, material.getId(), ReservationType.MATERIAL, ReservationStatus.RESERVED))
                .thenReturn(List.of(first, second, third), List.of(second, third));
        when(balanceRepository.findForUpdateByBatchId(stock.getInventoryBatch().getId(), warehouse.getId()))
                .thenReturn(Optional.of(stock));

        BigDecimal released = service.releasePlannedMaterials(variantId, material.getId(), new BigDecimal("20"));

        assertEquals(0, new BigDecimal("20").compareTo(released));
        assertEquals(0, new BigDecimal("50").compareTo(stock.getQuantityReserved()));
        assertEquals(ReservationStatus.RELEASED, first.getStatus());
        assertEquals(ReservationStatus.RESERVED, second.getStatus());
        assertEquals(0, new BigDecimal("20").compareTo(second.getQuantity()));
        assertEquals(0, new BigDecimal("30").compareTo(third.getQuantity()));

        // A later release must still work on the claim that was split before.
        BigDecimal next = service.releasePlannedMaterials(variantId, material.getId(), new BigDecimal("25"));

        assertEquals(0, new BigDecimal("25").compareTo(next));
        assertEquals(0, new BigDecimal("25").compareTo(stock.getQuantityReserved()));
        assertEquals(ReservationStatus.RELEASED, second.getStatus());
        assertEquals(0, new BigDecimal("25").compareTo(third.getQuantity()));
    }

    @Test
    void releaseRejectsProductClaimsAndInconsistentAllocationsBeforeChangingBalances() {
        InventoryItem material = item(UUID.randomUUID());
        InventoryLocation warehouse = location(UUID.randomUUID());
        InventoryBalance stock = balance(material, warehouse, "A", "150", "80", null);
        InventoryReservation claim = materialReservation(UUID.randomUUID(), material, warehouse, stock, "20");
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(any(), any(), any()))
                .thenReturn(List.of(claim));

        claim.setReservationType(ReservationType.PRODUCT_VARIANT);
        assertThrows(BadRequestException.class,
                () -> service.releaseMaterials(new ReleaseInventoryReservationOrderRequest(claim.getOrderId())));
        claim.setReservationType(ReservationType.MATERIAL);
        claim.getBatchAllocations().getFirst().setQuantity(new BigDecimal("30"));
        assertThrows(BadRequestException.class,
                () -> service.releaseMaterials(new ReleaseInventoryReservationOrderRequest(claim.getOrderId())));
        assertEquals(new BigDecimal("80"), stock.getQuantityReserved());
        verifyNoInteractions(balanceRepository);
    }

    @Test
    void restockProratesOnlyThisSalesRemainingHoldsAcrossRepeatedReturns() {
        UUID order = UUID.randomUUID();
        InventoryLocation warehouse = location(UUID.randomUUID());
        InventoryItem a = item(UUID.randomUUID());
        InventoryItem b = item(UUID.randomUUID());
        InventoryBalance first = balance(a, warehouse, "A", "680", "30", null);
        InventoryBalance second = balance(b, warehouse, "B", "136", "6", null);
        InventoryReservation planA = materialReservation(order, a, warehouse, first, "30");
        InventoryReservation planB = materialReservation(order, b, warehouse, second, "6");
        UUID variant = planA.getProductVariantId();
        planB.setProductVariantId(variant);
        when(reservationRepository.findSalePlanBatchIds(order, variant))
                .thenReturn(List.of(first.getInventoryBatch().getId(), second.getInventoryBatch().getId()));
        when(transactionRepository.soldQuantity("SALE-" + order, order.toString(), variant))
                .thenReturn(new BigDecimal("3"));
        when(reservationRepository.findSalePlansForUpdate(order, variant)).thenReturn(List.of(planA, planB));
        when(balanceRepository.findForUpdateByBatchId(first.getInventoryBatch().getId(), warehouse.getId()))
                .thenReturn(Optional.of(first));
        when(balanceRepository.findForUpdateByBatchId(second.getInventoryBatch().getId(), warehouse.getId()))
                .thenReturn(Optional.of(second));

        service.releaseRestockedMaterials(order, variant, BigDecimal.ZERO, BigDecimal.ONE);
        assertEquals(0, new BigDecimal("20").compareTo(first.getQuantityReserved()));
        assertEquals(0, new BigDecimal("4").compareTo(second.getQuantityReserved()));
        assertEquals(0, new BigDecimal("660").compareTo(first.getAvailableQuantity()));
        assertEquals(0, new BigDecimal("132").compareTo(second.getAvailableQuantity()));
        assertEquals(ReservationStatus.RESERVED, planA.getStatus());
        service.releaseRestockedMaterials(order, variant, BigDecimal.ONE, BigDecimal.ONE);
        assertEquals(0, new BigDecimal("10").compareTo(planA.getBatchAllocations().getFirst().getQuantity()));
        service.releaseRestockedMaterials(order, variant, new BigDecimal("2"), BigDecimal.ONE);
        assertEquals(ReservationStatus.RELEASED, planA.getStatus());
        assertEquals(ReservationStatus.RELEASED, planB.getStatus());
        assertEquals(new BigDecimal("680"), first.getQuantityOnHand());
        assertEquals(new BigDecimal("136"), second.getQuantityOnHand());
    }

    @Test
    void partialHoldSpansBatchesAndPreservesOtherClaimsAndRoundingRemainder() {
        UUID order = UUID.randomUUID();
        InventoryLocation warehouse = location(UUID.randomUUID());
        InventoryItem material = item(UUID.randomUUID());
        InventoryBalance first = balance(material, warehouse, "A", "40", "12", null);
        InventoryBalance second = balance(material, warehouse, "B", "90", "8", null);
        first.getInventoryBatch().setId(new UUID(0, 1));
        second.getInventoryBatch().setId(new UUID(0, 2));
        InventoryReservation plan = materialReservation(order, material, warehouse, first, "2");
        plan.setQuantity(BigDecimal.TEN);
        var allocation = new InventoryReservationBatchAllocation();
        allocation.setInventoryBatch(second.getInventoryBatch());
        allocation.setQuantity(new BigDecimal("8"));
        plan.addBatchAllocation(allocation);
        UUID variant = plan.getProductVariantId();
        when(reservationRepository.findSalePlanBatchIds(order, variant))
                .thenReturn(List.of(first.getInventoryBatch().getId(), second.getInventoryBatch().getId()));
        when(transactionRepository.soldQuantity("SALE-" + order, order.toString(), variant))
                .thenReturn(new BigDecimal("3"));
        when(reservationRepository.findSalePlansForUpdate(order, variant)).thenReturn(List.of(plan));
        when(balanceRepository.findForUpdateByBatchId(first.getInventoryBatch().getId(), warehouse.getId()))
                .thenReturn(Optional.of(first));
        when(balanceRepository.findForUpdateByBatchId(second.getInventoryBatch().getId(), warehouse.getId()))
                .thenReturn(Optional.of(second));

        service.releaseRestockedMaterials(order, variant, BigDecimal.ZERO, BigDecimal.ONE);
        assertEquals(0, BigDecimal.TEN.compareTo(first.getQuantityReserved()));
        assertEquals(0, new BigDecimal("6.6667").compareTo(second.getQuantityReserved()));
        // Drained allocation stays RELEASED with quantity 0 so production_order_reservation_allocations FK remains safe.
        var activeAfterPartial = plan.getBatchAllocations().stream()
                .filter(a -> a.getStatus() == ReservationStatus.RESERVED)
                .toList();
        assertEquals(1, activeAfterPartial.size());
        assertEquals(0, plan.getQuantity().compareTo(allocation.getQuantity()));
        assertEquals(ReservationStatus.RELEASED, plan.getBatchAllocations().getFirst().getStatus());
        assertEquals(0, plan.getBatchAllocations().getFirst().getQuantity().signum());
        service.releaseRestockedMaterials(order, variant, BigDecimal.ONE, new BigDecimal("2"));
        assertEquals(0, BigDecimal.TEN.compareTo(first.getQuantityReserved()));
        assertEquals(0, second.getQuantityReserved().signum());
        assertEquals(ReservationStatus.RELEASED, plan.getStatus());
    }

    @Test
    void productionTakingOverWhileRestockWaitsLeavesNothingToRelease() {
        UUID order = UUID.randomUUID();
        UUID variant = UUID.randomUUID();
        List<UUID> batches = List.of(UUID.randomUUID());
        when(reservationRepository.findSalePlanBatchIds(order, variant)).thenReturn(batches);
        when(transactionRepository.soldQuantity("SALE-" + order, order.toString(), variant))
                .thenReturn(BigDecimal.ONE);
        when(reservationRepository.findSalePlansForUpdate(order, variant)).thenReturn(List.of());
        service.releaseRestockedMaterials(order, variant, BigDecimal.ZERO, BigDecimal.ONE);
        verify(balanceRepository).findForUpdateByBatchIdIn(batches);
        verify(balanceRepository, never()).findForUpdateByBatchId(any(), any());
    }

    @Test
    void restockPreservesSecondOrderReservationAndLeavesUntouchedSubsequentBatchUnchanged() {
        UUID orderOne = UUID.randomUUID();
        InventoryLocation warehouse = location(UUID.randomUUID());
        InventoryItem material = item(UUID.randomUUID());
        InventoryBalance first = balance(material, warehouse, "B1", "100", "25.00", null);
        InventoryBalance second = balance(material, warehouse, "B2", "100", "45.0", null);
        first.getInventoryBatch().setId(new UUID(0, 1));
        second.getInventoryBatch().setId(new UUID(0, 2));
        // Order 1 holds 10 on B1 + 20 on B2 (total 30); Order 2 separately holds 15 on B1 + 25 on B2.
        InventoryReservation planOne = materialReservation(orderOne, material, warehouse, first, "10.00");
        planOne.setQuantity(new BigDecimal("30.00"));
        var secondAlloc = new InventoryReservationBatchAllocation();
        secondAlloc.setInventoryBatch(second.getInventoryBatch());
        secondAlloc.setQuantity(new BigDecimal("20.00"));
        secondAlloc.setStatus(ReservationStatus.RESERVED);
        planOne.addBatchAllocation(secondAlloc);
        UUID variant = planOne.getProductVariantId();
        when(reservationRepository.findSalePlanBatchIds(orderOne, variant))
                .thenReturn(List.of(first.getInventoryBatch().getId(), second.getInventoryBatch().getId()));
        when(transactionRepository.soldQuantity("SALE-" + orderOne, orderOne.toString(), variant))
                .thenReturn(new BigDecimal("3"));
        when(reservationRepository.findSalePlansForUpdate(orderOne, variant)).thenReturn(List.of(planOne));
        when(balanceRepository.findForUpdateByBatchId(first.getInventoryBatch().getId(), warehouse.getId()))
                .thenReturn(Optional.of(first));

        service.releaseRestockedMaterials(orderOne, variant, BigDecimal.ZERO, BigDecimal.ONE);

        verify(balanceRepository, never())
                .findForUpdateByBatchId(second.getInventoryBatch().getId(), warehouse.getId());

        // Order 1 releases 10.0000 from B1 only; Order 2's 15.00 on B1 and 25.0 on B2 stay intact,
        // and untouched B2 keeps exact original BigDecimal scale (45.0, not rewritten to 45.0000).
        assertEquals(0, new BigDecimal("15").compareTo(first.getQuantityReserved()));
        assertEquals(new BigDecimal("45.0"), second.getQuantityReserved());
        var activePlanOne = planOne.getBatchAllocations().stream()
                .filter(a -> a.getStatus() == ReservationStatus.RESERVED)
                .toList();
        assertEquals(1, activePlanOne.size());
        assertEquals(0, new BigDecimal("20").compareTo(planOne.getQuantity()));
        assertEquals(0, new BigDecimal("20").compareTo(secondAlloc.getQuantity()));
        assertEquals(ReservationStatus.RELEASED, planOne.getBatchAllocations().getFirst().getStatus());
        assertEquals(0, planOne.getBatchAllocations().getFirst().getQuantity().signum());
    }

    @Test
    void underfundedSalePlanProratesActualHoldAndReconcilesRemainderOnFinalReturn() {
        UUID order = UUID.randomUUID();
        InventoryLocation warehouse = location(UUID.randomUUID());
        InventoryItem material = item(UUID.randomUUID());
        // Sold 3 units needing 30g, but only 15g was available and reserved at sale time.
        InventoryBalance bal = balance(material, warehouse, "A", "15", "15", null);
        InventoryReservation plan = materialReservation(order, material, warehouse, bal, "15");
        UUID variant = plan.getProductVariantId();
        when(reservationRepository.findSalePlanBatchIds(order, variant))
                .thenReturn(List.of(bal.getInventoryBatch().getId()));
        when(transactionRepository.soldQuantity("SALE-" + order, order.toString(), variant))
                .thenReturn(new BigDecimal("3"));
        when(reservationRepository.findSalePlansForUpdate(order, variant)).thenReturn(List.of(plan));
        when(balanceRepository.findForUpdateByBatchId(bal.getInventoryBatch().getId(), warehouse.getId()))
                .thenReturn(Optional.of(bal));

        service.releaseRestockedMaterials(order, variant, BigDecimal.ZERO, BigDecimal.ONE);
        assertEquals(0, new BigDecimal("10").compareTo(bal.getQuantityReserved()));
        assertEquals(0, new BigDecimal("10").compareTo(plan.getQuantity()));
        assertEquals(ReservationStatus.RESERVED, plan.getStatus());

        service.releaseRestockedMaterials(order, variant, BigDecimal.ONE, new BigDecimal("2"));
        assertEquals(0, bal.getQuantityReserved().signum());
        assertEquals(ReservationStatus.RELEASED, plan.getStatus());
        assertEquals(BigDecimal.ZERO, plan.getQuantity());
    }

    @Test
    void restockReducesPendingEvenWhenTheOriginalSaleHadNoStockToAllocate() {
        var plan = new InventoryReservation();
        plan.setQuantityPending(new BigDecimal("40"));
        UUID order = UUID.randomUUID();
        UUID variant = UUID.randomUUID();
        when(transactionRepository.soldQuantity("SALE-" + order, order.toString(), variant))
                .thenReturn(new BigDecimal("4"));
        when(reservationRepository.findSalePlansForUpdate(order, variant)).thenReturn(List.of(plan));

        service.releaseRestockedMaterials(order, variant, BigDecimal.ZERO, BigDecimal.ONE);
        assertEquals(0, plan.getQuantityPending().compareTo(new BigDecimal("30")));
        assertEquals(ReservationStatus.RESERVED, plan.getStatus());
        service.releaseRestockedMaterials(order, variant, BigDecimal.ONE, new BigDecimal("3"));
        assertEquals(0, plan.getQuantityPending().signum());
        assertEquals(ReservationStatus.RELEASED, plan.getStatus());
        verifyNoInteractions(balanceRepository);
    }

    @Test
    void releaseRestockedMaterialsIgnoresNonPositiveQuantityAndRejectsNegativeAllocation() {
        UUID order = UUID.randomUUID();
        UUID variant = UUID.randomUUID();
        service.releaseRestockedMaterials(order, variant, BigDecimal.ZERO, BigDecimal.ZERO);
        service.releaseRestockedMaterials(order, variant, BigDecimal.ZERO, new BigDecimal("-1"));
        verifyNoInteractions(reservationRepository, transactionRepository, balanceRepository);
    }

    private InventoryItem item(UUID id) {
        InventoryItem item = new InventoryItem();
        item.setId(id);
        item.setItemType(InventoryItemType.INGREDIENT);
        item.setStatus(InventoryStatus.ACTIVE);
        return item;
    }

    private InventoryLocation location(UUID id) {
        InventoryLocation location = new InventoryLocation();
        location.setId(id);
        location.setType(InventoryLocationType.WAREHOUSE);
        location.setStatus(InventoryStatus.ACTIVE);
        return location;
    }

    private InventoryBalance balance(
            InventoryItem item,
            InventoryLocation location,
            String batchCode,
            String onHand,
            String reserved,
            LocalDate expiryDate) {
        InventoryBatch batch = new InventoryBatch();
        batch.setId(UUID.randomUUID());
        batch.setInventoryItem(item);
        batch.setBatchCode(batchCode);
        batch.setStatus(InventoryBatchStatus.AVAILABLE);
        batch.setExpiryDate(expiryDate);
        batch.setReceivedAt(Instant.parse("2026-09-01T00:00:00Z"));
        InventoryBalance balance = new InventoryBalance();
        balance.setInventoryItem(item);
        balance.setInventoryBatch(batch);
        balance.setLocation(location);
        balance.setQuantityOnHand(new BigDecimal(onHand));
        balance.setQuantityReserved(new BigDecimal(reserved));
        balance.setQuantityBlocked(BigDecimal.ZERO);
        return balance;
    }

    @Test
    void confirmOrder_doesNotInferBundleOnlyFromPackingWhenProductReservationIsMissing() {
        UUID orderId = UUID.randomUUID();
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                orderId, ReservationType.PRODUCT_VARIANT, ReservationStatus.RESERVED)).thenReturn(List.of());
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                orderId, ReservationType.PRODUCT_VARIANT, ReservationStatus.CONFIRMED)).thenReturn(List.of());
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                orderId, ReservationType.MATERIAL, ReservationStatus.RESERVED)).thenReturn(List.of());
        when(transactionRepository.existsByTransactionCode("SALE-" + orderId)).thenReturn(false);
        when(customBundlePackingRepository.existsByOrderId(orderId)).thenReturn(true);

        assertThrows(MissingInventoryReservationException.class,
                () -> service.confirmOrder(new ConfirmInventoryReservationOrderRequest(orderId)));
        verify(customBundlePackingRepository).existsByOrderId(orderId);
        verify(reservationRepository, never()).save(any());
    }

    @Test
    void confirmOrder_stillThrowsMissingReservationWhenOrderHasNeitherReservationNorPacking() {
        UUID orderId = UUID.randomUUID();
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                orderId, ReservationType.PRODUCT_VARIANT, ReservationStatus.RESERVED)).thenReturn(List.of());
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                orderId, ReservationType.PRODUCT_VARIANT, ReservationStatus.CONFIRMED)).thenReturn(List.of());
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                orderId, ReservationType.MATERIAL, ReservationStatus.RESERVED)).thenReturn(List.of());
        when(transactionRepository.existsByTransactionCode("SALE-" + orderId)).thenReturn(false);
        when(customBundlePackingRepository.existsByOrderId(orderId)).thenReturn(false);

        assertThrows(MissingInventoryReservationException.class,
                () -> service.confirmOrder(new ConfirmInventoryReservationOrderRequest(orderId)));
    }

    @Test
    void reserveMaterials_rejectsQuantityExceedingFourDecimalPlaces() {
        UUID packingId = UUID.randomUUID();
        UUID ingredientId = UUID.randomUUID();
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                packingId, ReservationType.MATERIAL, ReservationStatus.RESERVED)).thenReturn(List.of());
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                packingId, ReservationType.MATERIAL, ReservationStatus.CONFIRMED)).thenReturn(List.of());

        ReserveMaterialOrderRequest request = new ReserveMaterialOrderRequest(
                packingId,
                UUID.randomUUID(),
                1,
                null,
                List.of(new ReserveMaterialLineRequest(null, null, ingredientId, null, null, new BigDecimal("0.00005"))));

        assertThrows(BadRequestException.class, () -> service.reserveMaterials(request));
        verifyNoInteractions(balanceRepository);
    }

    private InventoryReservation materialReservation(
            UUID orderId,
            InventoryItem item,
            InventoryLocation location,
            InventoryBalance balance,
            String quantity) {
        InventoryReservation reservation = new InventoryReservation();
        reservation.setOrderId(orderId);
        reservation.setProductVariantId(UUID.randomUUID());
        reservation.setIngredientId(item.getReferenceId());
        reservation.setReservationType(ReservationType.MATERIAL);
        reservation.setInventoryItemIngredient(item);
        reservation.setLocation(location);
        reservation.setQuantity(new BigDecimal(quantity));
        reservation.setStatus(ReservationStatus.RESERVED);
        InventoryReservationBatchAllocation allocation = new InventoryReservationBatchAllocation();
        allocation.setInventoryBatch(balance.getInventoryBatch());
        allocation.setQuantity(new BigDecimal(quantity));
        allocation.setStatus(ReservationStatus.RESERVED);
        reservation.addBatchAllocation(allocation);
        return reservation;
    }
}
