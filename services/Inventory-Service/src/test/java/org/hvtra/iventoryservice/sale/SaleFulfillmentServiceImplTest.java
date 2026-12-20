package org.hvtra.iventoryservice.sale;

import static org.mockito.Mockito.mock;
import org.springframework.transaction.PlatformTransactionManager;
import org.hvtra.iventoryservice.replenishmentAlert.service.ReplenishmentAlertWriter;
import org.hvtra.iventoryservice.replenishmentAlert.repository.InventoryReplenishmentAlertRepository;
import org.hvtra.iventoryservice.domain.entity.InventoryBalance;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.InventoryReplenishmentAlert;
import org.hvtra.iventoryservice.domain.entity.InventoryReservation;
import org.hvtra.iventoryservice.domain.entity.InventoryReservationBatchAllocation;
import org.hvtra.iventoryservice.domain.entity.batch.InventoryBatch;
import org.hvtra.iventoryservice.domain.entity.transaction.InventoryTransaction;
import org.hvtra.iventoryservice.domain.enums.InventoryDocumentStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryLocationType;
import org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertType;
import org.hvtra.iventoryservice.domain.enums.InventoryStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryTransactionType;
import org.hvtra.iventoryservice.domain.enums.ReservationStatus;
import org.hvtra.iventoryservice.domain.enums.ReservationReferenceType;
import org.hvtra.iventoryservice.domain.enums.ReservationType;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.transaction.repository.InventoryTransactionRepository;
import org.hvtra.iventoryservice.replenishment.dto.ShelfReplenishmentResponse;
import org.hvtra.iventoryservice.replenishment.service.ShelfReplenishmentService;
import org.hvtra.iventoryservice.replenishmentAlert.repository.InventoryReplenishmentPolicyRepository;
import org.hvtra.iventoryservice.replenishmentAlert.service.ReplenishmentPolicyService;
import org.hvtra.iventoryservice.production.repository.ProductionOrderRepository;
import org.hvtra.iventoryservice.reservation.repository.InventoryReservationRepository;
import org.hvtra.iventoryservice.sale.dto.FulfillSaleRequest;
import org.hvtra.iventoryservice.sale.dto.FulfillSaleResponse;
import org.hvtra.iventoryservice.sale.service.SaleFulfillmentServiceImpl;
import org.hvtra.iventoryservice.shared.exception.OutOfStockException;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SaleFulfillmentServiceImplTest {
    @Mock
    private InventoryItemRepository itemRepository;
    @Mock
    private InventoryLocationRepository locationRepository;
    @Mock
    private InventoryBalanceRepository balanceRepository;
    @Mock
    private InventoryTransactionRepository transactionRepository;
    @Mock
    private InventoryReservationRepository reservationRepository;
    @Mock
    private ProductionOrderRepository productionOrderRepository;
    @Mock
    private InventoryReplenishmentAlertRepository alertRepository;
    @Mock
    private ShelfReplenishmentService replenishmentService;
    @Mock
    private ReplenishmentPolicyService replenishmentPolicyService;
    @Mock
    private InventoryReplenishmentPolicyRepository policyRepository;

    private SaleFulfillmentServiceImpl service;

    private UUID orderId;
    private UUID variantId;
    private UUID ingredientId;
    private InventoryItem product;
    private InventoryItem material;
    private InventoryLocation warehouse;
    private InventoryLocation shelf;

    @BeforeEach
    void setUp() {
        service = new SaleFulfillmentServiceImpl(itemRepository, locationRepository, balanceRepository,
                transactionRepository, reservationRepository, productionOrderRepository, replenishmentService,
                replenishmentPolicyService, policyRepository,
                new ReplenishmentAlertWriter(alertRepository, mock(PlatformTransactionManager.class)));
        orderId = UUID.randomUUID();
        variantId = UUID.randomUUID();
        ingredientId = UUID.randomUUID();
        product = item(variantId, InventoryItemType.PRODUCT_VARIANT, "Trà sen 100g");
        material = item(ingredientId, InventoryItemType.INGREDIENT, "Trà xanh");
        when(replenishmentPolicyService.resolveEffectiveMinimumStock(material.getId(), InventoryLocationType.WAREHOUSE))
                .thenReturn(new BigDecimal("10"));
        warehouse = location(InventoryLocationType.WAREHOUSE);
        shelf = location(InventoryLocationType.SHELF);

        when(transactionRepository.existsByTransactionCode(any())).thenReturn(false);
        when(itemRepository.findByReferenceIdInAndItemType(any(), eq(InventoryItemType.PRODUCT_VARIANT)))
                .thenReturn(List.of(product));
        when(itemRepository.findByReferenceIdAndItemType(ingredientId, InventoryItemType.INGREDIENT))
                .thenReturn(Optional.of(material));
        when(locationRepository.findFirstByTypeAndStatusOrderByCreatedAtAsc(
                InventoryLocationType.WAREHOUSE, InventoryStatus.ACTIVE)).thenReturn(Optional.of(warehouse));
        when(locationRepository.findByParentLocation_IdAndTypeAndStatusAndIsDeletedFalseOrderByCreatedAtAsc(
                warehouse.getId(), InventoryLocationType.SHELF, InventoryStatus.ACTIVE)).thenReturn(List.of(shelf));
        when(balanceRepository.sumAvailableByItemsAndLocations(any(), any())).thenReturn(List.of());
        when(alertRepository.existsOpenAlert(any(), any(), any())).thenReturn(false);
    }

    @Test
    void fulfill_deductsShelfFefoWithoutTouchingWarehouseWhenShelfHasEnough() {
        InventoryBalance early = balance(product, shelf, "20");
        InventoryBalance late = balance(product, shelf, "30");
        stubShelf(product, early, late);

        FulfillSaleResponse response = service.fulfill(request("30", null));

        assertThat(early.getQuantityOnHand()).isEqualByComparingTo("0");
        assertThat(late.getQuantityOnHand()).isEqualByComparingTo("20");
        assertThat(response.replenishmentCode()).isNull();
        assertThat(response.lines().getFirst().movedFromWarehouse()).isEqualByComparingTo("0");
        // Không thiếu thì vẫn gọi để hủy phiếu còn mở của đơn, với danh sách thiếu rỗng.
        verify(replenishmentService).autoIssueForOrder(orderId, null, Map.of());

        ArgumentCaptor<InventoryTransaction> saved = ArgumentCaptor.forClass(InventoryTransaction.class);
        verify(transactionRepository).save(saved.capture());
        assertThat(saved.getValue().getType()).isEqualTo(InventoryTransactionType.SALE_OUT);
        assertThat(saved.getValue().getTransactionCode()).isEqualTo("SALE-" + orderId);
        assertThat(saved.getValue().getLines()).hasSize(2);
    }

    @Test
    void fulfill_issuesWarehouseStockToShelfForTheShortageThenDeducts() {
        InventoryBalance onShelf = balance(product, shelf, "30.25");
        InventoryBalance inWarehouse = balance(product, warehouse, "60");
        when(balanceRepository.findFefoAvailableForUpdate(eq(product.getId()), eq(warehouse.getId()), any(), any()))
                .thenReturn(List.of(inWarehouse));
        InventoryBalance moved = balance(product, shelf, "20");
        when(balanceRepository.findFefoAvailableForUpdateInLocations(eq(product.getId()), any(), any(), any()))
                .thenReturn(List.of(onShelf))
                .thenReturn(List.of(onShelf, moved));
        when(replenishmentService.autoIssueForOrder(eq(orderId), any(), any()))
                .thenReturn(slip("NKE-00007", shelf.getId()));

        FulfillSaleResponse response = service.fulfill(request("50", null));

        verify(replenishmentService).autoIssueForOrder(orderId, null, Map.of(variantId, new BigDecimal("20")));
        assertThat(response.replenishmentCode()).isEqualTo("NKE-00007");
        assertThat(response.lines().getFirst().movedFromWarehouse()).isEqualByComparingTo("20");
        assertThat(onShelf.getQuantityOnHand()).isEqualByComparingTo("0");
        assertThat(moved.getQuantityOnHand()).isEqualByComparingTo("0.25");
    }

    @Test
    void fulfill_usesFinishedGoodsHeldForTheBackorderAndMarksTheHoldConfirmed() {
        // Thành phẩm sản xuất cho đơn: 10 trong kho, đang giữ trọn cho đơn nên khả dụng = 0 trước khi giao.
        InventoryBalance held = balance(product, warehouse, "10");
        held.setQuantityReserved(new BigDecimal("10"));
        InventoryReservation reservation = new InventoryReservation();
        reservation.setOrderId(orderId);
        reservation.setProductVariantId(variantId);
        reservation.setLocation(warehouse);
        reservation.setQuantity(new BigDecimal("10"));
        InventoryReservationBatchAllocation allocation = new InventoryReservationBatchAllocation();
        allocation.setInventoryBatch(held.getInventoryBatch());
        allocation.setQuantity(new BigDecimal("10"));
        reservation.addBatchAllocation(allocation);
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                orderId, ReservationType.PRODUCT_VARIANT, ReservationStatus.RESERVED)).thenReturn(List.of(reservation));
        when(balanceRepository.findForUpdateByBatchId(held.getInventoryBatch().getId(), warehouse.getId()))
                .thenReturn(Optional.of(held));
        when(balanceRepository.findFefoAvailableForUpdate(eq(product.getId()), eq(warehouse.getId()), any(), any()))
                .thenReturn(List.of(held));
        InventoryBalance moved = balance(product, shelf, "10");
        when(balanceRepository.findFefoAvailableForUpdateInLocations(eq(product.getId()), any(), any(), any()))
                .thenReturn(List.of())
                .thenReturn(List.of(moved));
        when(replenishmentService.autoIssueForOrder(eq(orderId), any(), any()))
                .thenReturn(slip("NKE-00008", shelf.getId()));

        service.fulfill(request("10", null));

        assertThat(held.getQuantityReserved()).isEqualByComparingTo("0");
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(allocation.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
        verify(replenishmentService).autoIssueForOrder(orderId, null, Map.of(variantId, new BigDecimal("10")));
        assertThat(moved.getQuantityOnHand()).isEqualByComparingTo("0");
    }

    @Test
    void fulfill_sellsTheShelfUnitsHeldByThePosDraftWithoutDeductingTwice() {
        // POS draft held all 3 units on the shelf, so nothing on the shelf is available to anyone else.
        InventoryBalance onShelf = balance(product, shelf, "3");
        onShelf.setQuantityReserved(new BigDecimal("3"));
        InventoryReservation draftHold = new InventoryReservation();
        draftHold.setOrderId(orderId);
        draftHold.setProductVariantId(variantId);
        draftHold.setLocation(shelf);
        draftHold.setQuantity(new BigDecimal("3"));
        InventoryReservationBatchAllocation allocation = new InventoryReservationBatchAllocation();
        allocation.setInventoryBatch(onShelf.getInventoryBatch());
        allocation.setQuantity(new BigDecimal("3"));
        draftHold.addBatchAllocation(allocation);
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                orderId, ReservationType.PRODUCT_VARIANT, ReservationStatus.RESERVED)).thenReturn(List.of(draftHold));
        when(balanceRepository.findForUpdateByBatchId(onShelf.getInventoryBatch().getId(), shelf.getId()))
                .thenReturn(Optional.of(onShelf));
        stubShelf(product, onShelf);

        service.fulfill(request("3", null));

        assertThat(onShelf.getQuantityOnHand()).isEqualByComparingTo("0");
        assertThat(onShelf.getQuantityReserved()).isEqualByComparingTo("0");
        assertThat(draftHold.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
        // The held shelf units cover the sale: nothing has to be issued from the warehouse.
        verify(replenishmentService).autoIssueForOrder(orderId, null, Map.of());
    }

    @Test
    void fulfill_backorderLockedFromStockAndFromProduction_deductsEachUnitOnce() {
        // Đơn chờ hàng 5: prepare đã khóa 2 có sẵn trên kệ, sản xuất cho đơn 3 (giữ trong kho khi duyệt lệnh).
        InventoryBalance lockedOnShelf = balance(product, shelf, "2");
        lockedOnShelf.setQuantityReserved(new BigDecimal("2"));
        InventoryBalance producedInWarehouse = balance(product, warehouse, "3");
        producedInWarehouse.setQuantityReserved(new BigDecimal("3"));
        InventoryReservation stockLock = heldFor(lockedOnShelf, "2");
        InventoryReservation outputLock = heldFor(producedInWarehouse, "3");
        when(reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                orderId, ReservationType.PRODUCT_VARIANT, ReservationStatus.RESERVED))
                .thenReturn(List.of(stockLock, outputLock));
        when(balanceRepository.findForUpdateByBatchId(lockedOnShelf.getInventoryBatch().getId(), shelf.getId()))
                .thenReturn(Optional.of(lockedOnShelf));
        when(balanceRepository.findForUpdateByBatchId(producedInWarehouse.getInventoryBatch().getId(),
                warehouse.getId())).thenReturn(Optional.of(producedInWarehouse));
        when(balanceRepository.findFefoAvailableForUpdate(eq(product.getId()), eq(warehouse.getId()), any(), any()))
                .thenReturn(List.of(producedInWarehouse));
        // Phiếu xuất kho lên kệ chuyển 3 hộp sản xuất từ kho lên kệ.
        InventoryBalance movedToShelf = balance(product, shelf, "0");
        when(replenishmentService.autoIssueForOrder(eq(orderId), any(), any())).thenAnswer(invocation -> {
            producedInWarehouse.setQuantityOnHand(producedInWarehouse.getQuantityOnHand().subtract(new BigDecimal("3")));
            movedToShelf.setQuantityOnHand(new BigDecimal("3"));
            return slip("NKE-00009", shelf.getId());
        });
        when(balanceRepository.findFefoAvailableForUpdateInLocations(eq(product.getId()), any(), any(), any()))
                .thenReturn(List.of(lockedOnShelf))
                .thenReturn(List.of(lockedOnShelf, movedToShelf));
        List<InventoryBalance> all = List.of(lockedOnShelf, producedInWarehouse, movedToShelf);
        BigDecimal onHandBefore = sum(all, InventoryBalance::getQuantityOnHand);

        service.fulfill(request("5", null));

        verify(replenishmentService).autoIssueForOrder(orderId, null, Map.of(variantId, new BigDecimal("3")));
        assertThat(onHandBefore.subtract(sum(all, InventoryBalance::getQuantityOnHand))).isEqualByComparingTo("5");
        assertThat(sum(all, InventoryBalance::getQuantityReserved)).isEqualByComparingTo("0");
        assertThat(stockLock.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(outputLock.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
    }

    @Test
    void fulfill_rejectsWhenShelfPlusWarehouseIsNotEnoughAndWritesNothing() {
        stubShelf(product, balance(product, shelf, "30"));
        when(balanceRepository.findFefoAvailableForUpdate(eq(product.getId()), eq(warehouse.getId()), any(), any()))
                .thenReturn(List.of(balance(product, warehouse, "10")));

        assertThatThrownBy(() -> service.fulfill(request("50", null)))
                .isInstanceOf(OutOfStockException.class)
                .hasMessageContaining("trên kệ 30")
                .hasMessageContaining("trong kho 10");

        verify(replenishmentService, never()).autoIssueForOrder(any(), any(), any());
        verify(transactionRepository, never()).save(any());
    }

    @Test
    void fulfill_isIdempotentForTheSameOrder() {
        when(transactionRepository.existsByTransactionCode("SALE-" + orderId)).thenReturn(true);

        FulfillSaleResponse response = service.fulfill(request("5", null));

        assertThat(response.alreadyProcessed()).isTrue();
        verify(balanceRepository, never()).save(any());
        verify(transactionRepository, never()).save(any());
    }

    @Test
    void fulfill_onlyPlansRestockForFiveOfFifteenUnitsWhenTenWereProducedForThisOrder() {
        stubShelf(product, balance(product, shelf, "15"));
        when(productionOrderRepository.findApprovedOutputBySourceOrderId(orderId))
                .thenReturn(List.<Object[]>of(new Object[]{variantId, BigDecimal.TEN}));
        InventoryBalance tea = balance(material, warehouse, "100");
        when(balanceRepository.findFefoAvailableForUpdate(eq(material.getId()), eq(warehouse.getId()), any(), any()))
                .thenReturn(List.of(tea));

        service.fulfill(request("15", "150"));

        assertThat(tea.getQuantityReserved()).isEqualByComparingTo("50");
    }

    @Test
    void fulfill_skipsRestockWhenAllUnitsWereProducedForThisOrder() {
        stubShelf(product, balance(product, shelf, "10"));
        when(productionOrderRepository.findApprovedOutputBySourceOrderId(orderId))
                .thenReturn(List.<Object[]>of(new Object[]{variantId, BigDecimal.TEN}));

        assertThat(service.fulfill(request("10", "100")).materials()).isEmpty();
        verify(reservationRepository, never()).save(any());
    }

    @Test
    void fulfill_reservesBomMaterialsForRestockWithoutConsumingThem() {
        stubShelf(product, balance(product, shelf, "30"));
        InventoryBalance tea = balance(material, warehouse, "100");
        when(balanceRepository.findFefoAvailableForUpdate(eq(material.getId()), eq(warehouse.getId()), any(), any()))
                .thenReturn(List.of(tea));

        FulfillSaleResponse response = service.fulfill(request("30", "3"));

        assertThat(tea.getQuantityReserved()).isEqualByComparingTo("3");
        assertThat(tea.getQuantityOnHand()).isEqualByComparingTo("100");
        ArgumentCaptor<InventoryReservation> saved = ArgumentCaptor.forClass(InventoryReservation.class);
        verify(reservationRepository).save(saved.capture());
        assertThat(saved.getValue().getReservationType()).isEqualTo(ReservationType.MATERIAL);
        assertThat(saved.getValue().getReferenceType()).isEqualTo(ReservationReferenceType.SALE);
        assertThat(saved.getValue().getInventoryItemIngredient()).isSameAs(material);
        assertThat(saved.getValue().getInventoryItemProduct()).isNull();
        assertThat(saved.getValue().getExpiresAt()).isEqualTo(Instant.parse("9999-12-31T00:00:00Z"));
        assertThat(saved.getValue().getStatus()).isEqualTo(ReservationStatus.RESERVED);
        assertThat(saved.getValue().getProductVariantId()).isEqualTo(variantId);
        assertThat(saved.getValue().getOrderId()).isEqualTo(orderId);
        assertThat(response.materials().getFirst().shortageQuantity()).isEqualByComparingTo("0");
        assertThat(response.materials().getFirst().alertRaised()).isFalse();
        verify(alertRepository, never()).saveAndFlush(any());
    }

    @Test
    void fulfill_stillSellsWhenMaterialIsShortAndRaisesReorderAlert() {
        InventoryBalance onShelf = balance(product, shelf, "30");
        stubShelf(product, onShelf);
        InventoryBalance tea = balance(material, warehouse, "2");
        when(balanceRepository.findFefoAvailableForUpdate(eq(material.getId()), eq(warehouse.getId()), any(), any()))
                .thenReturn(List.of(tea));

        FulfillSaleResponse response = service.fulfill(request("30", "5"));

        assertThat(onShelf.getQuantityOnHand()).isEqualByComparingTo("0");
        assertThat(tea.getQuantityReserved()).isEqualByComparingTo("2");
        assertThat(response.materials().getFirst().shortageQuantity()).isEqualByComparingTo("3");
        ArgumentCaptor<InventoryReplenishmentAlert> alert = ArgumentCaptor.forClass(InventoryReplenishmentAlert.class);
        verify(alertRepository).saveAndFlush(alert.capture());
        assertThat(alert.getValue().getAlertType()).isEqualTo(InventoryReplenishmentAlertType.REORDER_REQUIRED);
        assertThat(alert.getValue().getSuggestedQuantity()).isEqualByComparingTo("3");
    }

    @Test
    void fulfill_keepsMaterialShortageAsPendingOnTheReservation() {
        stubShelf(product, balance(product, shelf, "30"));
        when(balanceRepository.findFefoAvailableForUpdate(eq(material.getId()), eq(warehouse.getId()), any(), any()))
                .thenReturn(List.of(balance(material, warehouse, "2")));

        service.fulfill(request("30", "5"));

        ArgumentCaptor<InventoryReservation> saved = ArgumentCaptor.forClass(InventoryReservation.class);
        verify(reservationRepository).save(saved.capture());
        assertThat(saved.getValue().getQuantity()).isEqualByComparingTo("2");
        assertThat(saved.getValue().getQuantityPending()).isEqualByComparingTo("3");
    }

    @Test
    void fulfill_createsPendingOnlyReservationWhenMaterialIsOutOfStock() {
        stubShelf(product, balance(product, shelf, "30"));
        when(balanceRepository.findFefoAvailableForUpdate(eq(material.getId()), eq(warehouse.getId()), any(), any()))
                .thenReturn(List.of());

        service.fulfill(request("30", "5"));

        ArgumentCaptor<InventoryReservation> saved = ArgumentCaptor.forClass(InventoryReservation.class);
        verify(reservationRepository).save(saved.capture());
        assertThat(saved.getValue().getQuantity()).isEqualByComparingTo("0");
        assertThat(saved.getValue().getQuantityPending()).isEqualByComparingTo("5");
        assertThat(saved.getValue().getStatus()).isEqualTo(ReservationStatus.RESERVED);
        assertThat(saved.getValue().getBatchAllocations()).isEmpty();
    }

    @Test
    void fulfill_addsShortageToTheOpenMaterialAlertInsteadOfDuplicating() {
        stubShelf(product, balance(product, shelf, "30"));
        when(balanceRepository.findFefoAvailableForUpdate(eq(material.getId()), eq(warehouse.getId()), any(), any()))
                .thenReturn(List.of(balance(material, warehouse, "2")));
        InventoryReplenishmentAlert open = new InventoryReplenishmentAlert();
        open.setInventoryItem(material);
        open.setLocation(warehouse);
        open.setAlertType(InventoryReplenishmentAlertType.REORDER_REQUIRED);
        open.setSuggestedQuantity(new BigDecimal("10"));
        when(alertRepository.findByItemAndLocationAndStatusInForUpdate(eq(material.getId()), eq(warehouse.getId()), any()))
                .thenReturn(List.of(open));

        FulfillSaleResponse response = service.fulfill(request("30", "5"));

        assertThat(response.materials().getFirst().alertRaised()).isTrue();
        assertThat(open.getSuggestedQuantity()).isEqualByComparingTo("13");
        verify(alertRepository).save(open);
        verify(alertRepository, never()).saveAndFlush(any());
    }

    // ---------------------------------------------------------------- fixtures

    private InventoryReservation heldFor(InventoryBalance balance, String quantity) {
        InventoryReservation reservation = new InventoryReservation();
        reservation.setOrderId(orderId);
        reservation.setProductVariantId(variantId);
        reservation.setLocation(balance.getLocation());
        reservation.setQuantity(new BigDecimal(quantity));
        InventoryReservationBatchAllocation allocation = new InventoryReservationBatchAllocation();
        allocation.setInventoryBatch(balance.getInventoryBatch());
        allocation.setQuantity(new BigDecimal(quantity));
        reservation.addBatchAllocation(allocation);
        return reservation;
    }

    private BigDecimal sum(List<InventoryBalance> balances, Function<InventoryBalance, BigDecimal> quantity) {
        return balances.stream().map(quantity).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private void stubShelf(InventoryItem item, InventoryBalance... balances) {
        when(balanceRepository.findFefoAvailableForUpdateInLocations(eq(item.getId()), any(), any(), any()))
                .thenReturn(List.of(balances));
    }

    private FulfillSaleRequest request(String quantity, String materialQuantity) {
        return new FulfillSaleRequest(
                orderId, null, 1,
                List.of(new FulfillSaleRequest.Line(variantId, new BigDecimal(quantity))),
                materialQuantity == null ? List.of() : List.of(
                        new FulfillSaleRequest.MaterialLine(variantId, ingredientId, new BigDecimal(materialQuantity))));
    }

    private ShelfReplenishmentResponse slip(String code, UUID shelfId) {
        return new ShelfReplenishmentResponse(UUID.randomUUID(), code, InventoryDocumentStatus.POSTED, null,
                warehouse.getId(), "Kho", shelfId, "Kệ", orderId.toString(), null, BigDecimal.ONE, 1,
                null, null, null, null, null, true, true, null, null, List.of(), null, null, null);
    }

    private InventoryItem item(UUID referenceId, InventoryItemType type, String name) {
        InventoryItem item = new InventoryItem();
        item.setId(UUID.randomUUID());
        item.setReferenceId(referenceId);
        item.setItemType(type);
        item.setName(name);
        item.setStatus(InventoryStatus.ACTIVE);
        return item;
    }

    private InventoryBalance balance(InventoryItem item, InventoryLocation location, String onHand) {
        InventoryBatch batch = new InventoryBatch();
        batch.setId(UUID.randomUUID());
        batch.setInventoryItem(item);
        batch.setExpiryDate(LocalDate.now().plusDays(30));
        InventoryBalance balance = new InventoryBalance();
        balance.setId(UUID.randomUUID());
        balance.setInventoryItem(item);
        balance.setInventoryBatch(batch);
        balance.setLocation(location);
        balance.setQuantityOnHand(new BigDecimal(onHand));
        balance.setQuantityReserved(BigDecimal.ZERO);
        balance.setQuantityBlocked(BigDecimal.ZERO);
        return balance;
    }

    private InventoryLocation location(InventoryLocationType type) {
        InventoryLocation location = new InventoryLocation();
        location.setId(UUID.randomUUID());
        location.setBranchId(UUID.randomUUID());
        location.setType(type);
        location.setStatus(InventoryStatus.ACTIVE);
        location.setName(type.name());
        location.setCode(type.name());
        return location;
    }
}
