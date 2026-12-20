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
import org.hvtra.iventoryservice.domain.enums.ReservationType;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.transaction.repository.InventoryTransactionRepository;
import org.hvtra.iventoryservice.reservation.dto.request.HoldDraftStockRequest;
import org.hvtra.iventoryservice.reservation.dto.response.InventoryReservationResponse;
import org.hvtra.iventoryservice.reservation.repository.InventoryReservationRepository;
import org.hvtra.iventoryservice.reservation.service.DraftStockHoldService;
import org.hvtra.iventoryservice.reservation.service.InventoryReservationServiceImpl;
import org.hvtra.iventoryservice.shared.exception.OutOfStockException;
import org.hvtra.iventoryservice.stock.dto.response.StockVariantBatchResponse;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.hvtra.iventoryservice.stock.service.InventoryStockService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** POS draft invoices hold shelf stock (ST-POS-21, ST-POS-31). */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DraftStockHoldServiceTest {

    private static final Instant EXPIRES = Instant.parse("2026-12-11T10:00:00Z");

    @Mock private InventoryReservationRepository reservationRepository;
    @Mock private InventoryItemRepository itemRepository;
    @Mock private InventoryLocationRepository locationRepository;
    @Mock private InventoryBalanceRepository balanceRepository;
    @Mock private InventoryTransactionRepository transactionRepository;
    @Mock private InventoryStockService stockService;

    private DraftStockHoldService service;
    private final UUID orderId = UUID.randomUUID();
    private final UUID variantId = UUID.randomUUID();
    private final UUID branchId = UUID.randomUUID();
    private InventoryItem product;
    private InventoryLocation shelf;

    @BeforeEach
    void setUp() {
        InventoryReservationServiceImpl reservations = new InventoryReservationServiceImpl(
                reservationRepository, itemRepository, locationRepository, balanceRepository, transactionRepository);
        service = new DraftStockHoldService(reservations, reservationRepository, itemRepository,
                locationRepository, balanceRepository, stockService);

        product = new InventoryItem();
        product.setId(UUID.randomUUID());
        product.setReferenceId(variantId);
        product.setItemType(InventoryItemType.PRODUCT_VARIANT);
        product.setStatus(InventoryStatus.ACTIVE);
        InventoryLocation warehouse = location(InventoryLocationType.WAREHOUSE);
        shelf = location(InventoryLocationType.SHELF);
        shelf.setParentLocation(warehouse);

        when(itemRepository.findByReferenceIdAndItemTypeForUpdate(variantId, InventoryItemType.PRODUCT_VARIANT))
                .thenReturn(Optional.of(product));
        when(locationRepository.findFirstByBranchIdAndTypeAndStatus(
                branchId, InventoryLocationType.WAREHOUSE, InventoryStatus.ACTIVE)).thenReturn(Optional.of(warehouse));
        when(locationRepository.findByParentLocation_IdAndTypeAndStatusAndIsDeletedFalseOrderByCreatedAtAsc(
                warehouse.getId(), InventoryLocationType.SHELF, InventoryStatus.ACTIVE)).thenReturn(List.of(shelf));
        when(reservationRepository.findByOrderIdAndStatus(orderId, ReservationStatus.RESERVED)).thenReturn(List.of());
        when(reservationRepository.findProductScopeForUpdate(orderId, variantId, shelf.getId())).thenReturn(List.of());
        when(reservationRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void addingToADraftHoldsTheUnitsOnTheShelf() {
        InventoryBalance onShelf = shelfBalance("5", "0");
        stubShelf(onShelf);
        stubAvailableToSell("5");

        InventoryReservationResponse response = service.hold(request("3", true));

        assertThat(response.reservedQuantity()).isEqualByComparingTo("3");
        assertThat(response.status()).isEqualTo(ReservationStatus.RESERVED);
        assertThat(onShelf.getQuantityReserved()).isEqualByComparingTo("3");
        assertThat(onShelf.getAvailableQuantity()).isEqualByComparingTo("2");
    }

    @Test
    void anotherCounterCannotTakeAUnitAlreadyHeldForADraft() {
        // The last unit is held by another draft, so nothing is available to sell any more.
        stubShelf(shelfBalance("1", "1"));
        stubAvailableToSell("0");

        assertThatThrownBy(() -> service.hold(request("1", true))).isInstanceOf(OutOfStockException.class);
        verify(reservationRepository, never()).save(any());
    }

    @Test
    void theDraftsOwnHoldCountsAsAvailableWhenItsQuantityGrows() {
        InventoryBalance onShelf = shelfBalance("3", "2");
        stubShelf(onShelf);
        InventoryReservation held = heldReservation(onShelf, "2");
        when(reservationRepository.findByOrderIdAndStatus(orderId, ReservationStatus.RESERVED)).thenReturn(List.of(held));
        when(reservationRepository.findProductScopeForUpdate(orderId, variantId, shelf.getId())).thenReturn(List.of(held));
        stubAvailableToSell("1");

        InventoryReservationResponse response = service.hold(request("3", true));

        assertThat(response.reservedQuantity()).isEqualByComparingTo("3");
        assertThat(onShelf.getQuantityReserved()).isEqualByComparingTo("3");
    }

    @Test
    void loweringTheQuantityReleasesPartOfTheHold() {
        InventoryBalance onShelf = shelfBalance("5", "3");
        stubShelf(onShelf);
        InventoryReservation held = heldReservation(onShelf, "3");
        when(reservationRepository.findByOrderIdAndStatus(orderId, ReservationStatus.RESERVED)).thenReturn(List.of(held));
        when(reservationRepository.findProductScopeForUpdate(orderId, variantId, shelf.getId())).thenReturn(List.of(held));
        stubAvailableToSell("2");

        service.hold(request("1", true));

        assertThat(held.getQuantity()).isEqualByComparingTo("1");
        assertThat(onShelf.getQuantityReserved()).isEqualByComparingTo("1");
    }

    @Test
    void whenTheCustomerAgreesToWaitOnlyTheShelfStockIsHeld() {
        InventoryBalance onShelf = shelfBalance("2", "0");
        stubShelf(onShelf);
        stubAvailableToSell("2");

        InventoryReservationResponse response = service.hold(request("5", false));

        assertThat(response.reservedQuantity()).isEqualByComparingTo("2");
        assertThat(onShelf.getAvailableQuantity()).isEqualByComparingTo("0");
    }

    @Test
    void anEmptyShelfHoldsNothingAndCreatesNoReservation() {
        stubShelf(shelfBalance("0", "0"));
        stubAvailableToSell("4");

        InventoryReservationResponse response = service.hold(request("2", true));

        assertThat(response.reservedQuantity()).isEqualByComparingTo("0");
        verify(reservationRepository, never()).save(any());
    }

    private HoldDraftStockRequest request(String quantity, boolean requireAvailable) {
        return new HoldDraftStockRequest(orderId, branchId, variantId, new BigDecimal(quantity), EXPIRES, requireAvailable);
    }

    @Test
    void shelfStockForADraftCountsWhatThatDraftAlreadyHolds() {
        // SHELF-01: kệ có 10, hóa đơn đã giữ 10 → số còn trống 0; hóa đơn đặt 12 thì chỉ thiếu 2, không phải 12.
        InventoryReservation hold = heldReservation(shelfBalance("10", "10"), "10");
        InventoryReservation warehouseClaim = heldReservation(shelfBalance("5", "5"), "3");
        warehouseClaim.setLocation(location(InventoryLocationType.WAREHOUSE));
        when(reservationRepository.findByOrderIdAndStatus(orderId, ReservationStatus.RESERVED))
                .thenReturn(List.of(hold, warehouseClaim));
        UUID otherVariant = UUID.randomUUID();
        List<StockVariantBatchResponse> stocks = List.of(
                stock(variantId, "0", "40"), stock(otherVariant, "6", "0"));

        List<StockVariantBatchResponse> forDraft = service.includeOrderShelfHold(stocks, orderId);

        assertThat(forDraft.get(0).shelfQuantity()).isEqualByComparingTo("10");
        assertThat(forDraft.get(0).warehouseQuantity()).isEqualByComparingTo("40");
        assertThat(forDraft.get(1).shelfQuantity()).isEqualByComparingTo("6");
    }

    @Test
    void shelfStockWithoutADraftIsUnchanged() {
        List<StockVariantBatchResponse> stocks = List.of(stock(variantId, "4", "0"));

        assertThat(service.includeOrderShelfHold(stocks, null)).isSameAs(stocks);
        verify(reservationRepository, never()).findByOrderIdAndStatus(any(), any());
    }

    private StockVariantBatchResponse stock(UUID variant, String shelfQuantity, String warehouseQuantity) {
        return new StockVariantBatchResponse(variant, shelf.getId(), BigDecimal.ZERO, BigDecimal.ZERO, "IN_STOCK",
                new BigDecimal(shelfQuantity), new BigDecimal(warehouseQuantity), shelf.getId(), null);
    }

    private void stubShelf(InventoryBalance balance) {
        when(balanceRepository.findFefoAvailableForUpdate(eq(product.getId()), eq(shelf.getId()), any(), any()))
                .thenReturn(List.of(balance));
        when(balanceRepository.findByInventoryItem_IdAndLocation_IdAndIsDeletedFalseOrderById(
                product.getId(), shelf.getId())).thenReturn(List.of(balance));
    }

    private void stubAvailableToSell(String available) {
        when(stockService.getStocksByVariantIds(any())).thenReturn(List.of(new StockVariantBatchResponse(
                variantId, shelf.getId(), new BigDecimal(available), BigDecimal.ZERO, "IN_STOCK",
                new BigDecimal(available), BigDecimal.ZERO, shelf.getId(), null)));
    }

    private InventoryBalance shelfBalance(String onHand, String reserved) {
        InventoryBatch batch = new InventoryBatch();
        batch.setId(UUID.randomUUID());
        batch.setInventoryItem(product);
        batch.setBatchCode("LOT-1");
        batch.setStatus(InventoryBatchStatus.AVAILABLE);
        batch.setReceivedAt(Instant.parse("2026-11-01T00:00:00Z"));
        InventoryBalance balance = new InventoryBalance();
        balance.setInventoryItem(product);
        balance.setInventoryBatch(batch);
        balance.setLocation(shelf);
        balance.setQuantityOnHand(new BigDecimal(onHand));
        balance.setQuantityReserved(new BigDecimal(reserved));
        balance.setQuantityBlocked(BigDecimal.ZERO);
        return balance;
    }

    private InventoryReservation heldReservation(InventoryBalance balance, String quantity) {
        InventoryReservation reservation = new InventoryReservation();
        reservation.setOrderId(orderId);
        reservation.setProductVariantId(variantId);
        reservation.setInventoryItemProduct(product);
        reservation.setReservationType(ReservationType.PRODUCT_VARIANT);
        reservation.setLocation(shelf);
        reservation.setQuantity(new BigDecimal(quantity));
        reservation.setStatus(ReservationStatus.RESERVED);
        InventoryReservationBatchAllocation allocation = new InventoryReservationBatchAllocation();
        allocation.setInventoryBatch(balance.getInventoryBatch());
        allocation.setQuantity(new BigDecimal(quantity));
        allocation.setStatus(ReservationStatus.RESERVED);
        reservation.addBatchAllocation(allocation);
        return reservation;
    }

    private static InventoryLocation location(InventoryLocationType type) {
        InventoryLocation location = new InventoryLocation();
        location.setId(UUID.randomUUID());
        location.setType(type);
        location.setStatus(InventoryStatus.ACTIVE);
        return location;
    }
}
