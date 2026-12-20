package org.hvtra.iventoryservice.replenishment;

import org.hvtra.iventoryservice.domain.entity.document.InventoryDocumentBatchAllocation;
import org.hvtra.iventoryservice.replenishment.dto.RejectShelfReplenishmentRequest;
import org.hvtra.iventoryservice.replenishment.repository.ShelfReplenishmentRepository;
import org.hvtra.iventoryservice.domain.entity.InventoryBalance;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.batch.InventoryBatch;
import org.hvtra.iventoryservice.domain.entity.document.InventoryDocument;
import org.hvtra.iventoryservice.domain.entity.document.InventoryDocumentLine;
import org.hvtra.iventoryservice.domain.entity.document.ShelfReplenishment;
import org.hvtra.iventoryservice.domain.entity.transaction.InventoryTransaction;
import org.hvtra.iventoryservice.domain.enums.InventoryDocumentStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryLocationType;
import org.hvtra.iventoryservice.domain.enums.InventoryStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryTransactionType;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.transaction.repository.InventoryTransactionRepository;
import org.hvtra.iventoryservice.replenishment.dto.CreateShelfReplenishmentRequest;
import org.hvtra.iventoryservice.replenishment.dto.ShelfStockCheckResponse;
import org.hvtra.iventoryservice.replenishment.dto.ShelfStockCheckRequest;
import org.hvtra.iventoryservice.domain.enums.ProductionOrderStatus;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrder;
import org.hvtra.iventoryservice.production.repository.ProductionOrderRepository;
import org.hvtra.iventoryservice.replenishment.dto.ShelfReplenishmentLineRequest;
import org.hvtra.iventoryservice.replenishment.dto.ShelfReplenishmentResponse;
import org.hvtra.iventoryservice.replenishment.service.ShelfReplenishmentServiceImpl;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.hvtra.commonservice.common_core.exception.AppException;
import org.hvtra.commonservice.common_core.service.BusinessSequenceService;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ShelfReplenishmentServiceImplTest {
    @Mock
    private ShelfReplenishmentRepository replenishmentRepository;
    @Mock
    private InventoryLocationRepository locationRepository;
    @Mock
    private InventoryItemRepository itemRepository;
    @Mock
    private InventoryBalanceRepository balanceRepository;
    @Mock
    private InventoryTransactionRepository transactionRepository;
    @Mock
    private BusinessSequenceService sequenceService;
    @Mock
    private ProductionOrderRepository productionOrderRepository;

    @InjectMocks
    private ShelfReplenishmentServiceImpl service;

    private UUID variantId;
    private InventoryItem item;
    private InventoryLocation warehouse;
    private InventoryLocation shelf;
    private InventoryBalance defaultWarehouseBalance;

    @BeforeEach
    void setUp() {
        variantId = UUID.randomUUID();
        item = new InventoryItem();
        item.setId(UUID.randomUUID());
        item.setReferenceId(variantId);
        item.setReferenceCode("SKU-TEA");
        item.setName("Trà sen 100g");
        item.setItemType(InventoryItemType.PRODUCT_VARIANT);
        item.setStatus(InventoryStatus.ACTIVE);

        warehouse = location(InventoryLocationType.WAREHOUSE, null);
        shelf = location(InventoryLocationType.SHELF, warehouse);
        defaultWarehouseBalance = balance(warehouse, "100");

        when(itemRepository.findByReferenceIdInAndItemType(any(), eq(InventoryItemType.PRODUCT_VARIANT)))
                .thenReturn(List.of(item));
        when(locationRepository.findById(shelf.getId())).thenReturn(Optional.of(shelf));
        when(locationRepository.findById(warehouse.getId())).thenReturn(Optional.of(warehouse));
        when(sequenceService.nextCode(any(), anyInt())).thenReturn("NKE-00001");
        when(replenishmentRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(balanceRepository.sumAvailableByItemsAndLocations(any(), any())).thenReturn(List.of());
        when(balanceRepository.findFefoAvailableForUpdate(any(), eq(warehouse.getId()), any(), any()))
                .thenAnswer(inv -> List.of(defaultWarehouseBalance));
        when(balanceRepository.findForUpdateByBatchId(any(), eq(warehouse.getId())))
                .thenAnswer(inv -> Optional.of(defaultWarehouseBalance));
        authenticateWith("ROLE_INVENTORY_STAFF");
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void deleteAllowsManagerToDeleteAnotherCreatorsDraft() {
        authenticateWith("ROLE_MANAGER");
        ShelfReplenishment slip = document(InventoryDocumentStatus.DRAFT, "1");
        slip.setCreatedBy(UUID.randomUUID());
        when(replenishmentRepository.findByIdAndIsDeletedFalse(slip.getId())).thenReturn(Optional.of(slip));

        service.delete(slip.getId());

        assertThat(slip.getIsDeleted()).isTrue();
    }

    @Test
    void create_withSubmitFalse_savesDraftWithWarehouseAsSourceAndShelfAsDestination() {
        ShelfReplenishmentResponse response = service.create(request(false, null, "1.00"));

        assertThat(response.status()).isEqualTo(InventoryDocumentStatus.DRAFT);
        assertThat(response.documentCode()).isEqualTo("NKE-00001");
        assertThat(response.warehouseId()).isEqualTo(warehouse.getId());
        assertThat(response.shelfId()).isEqualTo(shelf.getId());
        assertThat(response.lines()).hasSize(1);
        assertThat(response.lines().getFirst().quantity()).isEqualByComparingTo("1");
        assertThat(response.lines().getFirst().productVariantId()).isEqualTo(variantId);
    }

    @Test
    void create_withSubmitTrue_sendsSlipToWarehouse() {
        ShelfReplenishmentResponse response = service.create(request(true, null, "20"));

        assertThat(response.status()).isEqualTo(InventoryDocumentStatus.PENDING_APPROVAL);
    }

    @Test
    void create_allowsPosStaff() {
        authenticateWith("ROLE_pos_staff");
        assertThat(service.create(request(true, null, "1")).status())
                .isEqualTo(InventoryDocumentStatus.PENDING_APPROVAL);
    }

    @Test
    void create_withSameReference_updatesTheOpenSlipInsteadOfCreatingAnother() {
        ShelfReplenishment open = document(InventoryDocumentStatus.DRAFT, "1");
        when(replenishmentRepository.findFirstByReferenceIdAndStatusInAndIsDeletedFalseOrderByCreatedAtDesc(
                eq("order-1"), any()))
                .thenReturn(Optional.of(open));

        ShelfReplenishmentResponse response = service.create(request(true, "order-1", "20"));

        assertThat(response.id()).isEqualTo(open.getId());
        assertThat(response.status()).isEqualTo(InventoryDocumentStatus.PENDING_APPROVAL);
        assertThat(response.lines()).hasSize(1);
        assertThat(response.lines().getFirst().quantity()).isEqualByComparingTo("20");
        verify(sequenceService, never()).nextCode(any(), anyInt());
    }

    @Test
    void create_withIssueNow_movesChosenQuantityToShelfAndLeavesSlipPendingReview() {
        when(replenishmentRepository.save(any())).thenAnswer(invocation -> {
            InventoryDocument saved = invocation.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(UUID.randomUUID());
            }
            return saved;
        });
        InventoryBalance source = balance(warehouse, "60");
        when(balanceRepository.findFefoAvailableForUpdate(any(), eq(warehouse.getId()), any(), any()))
                .thenReturn(List.of(source));
        when(balanceRepository.findForUpdateByBatchId(any(), eq(shelf.getId()))).thenReturn(Optional.empty());
        authenticateWith("ROLE_POS_STAFF");

        ShelfReplenishmentResponse response = service.create(new CreateShelfReplenishmentRequest(
                shelf.getId(), null, null, "order-1", null, false, true,
                List.of(new ShelfReplenishmentLineRequest(variantId, new BigDecimal("24"), null))));

        assertThat(response.status()).isEqualTo(InventoryDocumentStatus.POSTED);
        assertThat(response.autoIssued()).isTrue();
        assertThat(response.pendingReview()).isTrue();
        assertThat(source.getQuantityOnHand()).isEqualByComparingTo("36");
        verify(replenishmentRepository, never())
                .findFirstByReferenceIdAndStatusInAndIsDeletedFalseOrderByCreatedAtDesc(any(), any());
    }

    @Test
    void approve_movesStockFefoFromWarehouseToShelfKeepingBatches() {
        ShelfReplenishment document = document(InventoryDocumentStatus.PENDING_APPROVAL, "8");
        when(replenishmentRepository.findByIdAndIsDeletedFalse(document.getId())).thenReturn(Optional.of(document));
        InventoryBalance firstBatch = balance(warehouse, "5");
        InventoryBalance secondBatch = balance(warehouse, "10");
        InventoryBalance shelfBalance = balance(shelf, "2");
        shelfBalance.setInventoryBatch(firstBatch.getInventoryBatch());
        when(balanceRepository.findFefoAvailableForUpdate(eq(item.getId()), eq(warehouse.getId()), any(), any()))
                .thenReturn(List.of(firstBatch, secondBatch));
        when(balanceRepository.findForUpdateByBatchId(firstBatch.getInventoryBatch().getId(), shelf.getId()))
                .thenReturn(Optional.of(shelfBalance));
        when(balanceRepository.findForUpdateByBatchId(secondBatch.getInventoryBatch().getId(), shelf.getId()))
                .thenReturn(Optional.empty());

        ShelfReplenishmentResponse response = service.approve(document.getId());

        assertThat(response.status()).isEqualTo(InventoryDocumentStatus.POSTED);
        assertThat(firstBatch.getQuantityOnHand()).isEqualByComparingTo("0");
        assertThat(secondBatch.getQuantityOnHand()).isEqualByComparingTo("7");
        assertThat(shelfBalance.getQuantityOnHand()).isEqualByComparingTo("7");

        ArgumentCaptor<InventoryBalance> saved = ArgumentCaptor.forClass(InventoryBalance.class);
        verify(balanceRepository, org.mockito.Mockito.atLeastOnce()).save(saved.capture());
        InventoryBalance newShelfBalance = saved.getAllValues().stream()
                .filter(balance -> balance.getLocation() == shelf && balance != shelfBalance)
                .findFirst()
                .orElseThrow();
        assertThat(newShelfBalance.getQuantityOnHand()).isEqualByComparingTo("3");
        assertThat(newShelfBalance.getInventoryItem()).isEqualTo(item);
        assertThat(newShelfBalance.getInventoryBatch()).isEqualTo(secondBatch.getInventoryBatch());

        ArgumentCaptor<InventoryTransaction> transaction = ArgumentCaptor.forClass(InventoryTransaction.class);
        verify(transactionRepository).save(transaction.capture());
        assertThat(transaction.getValue().getType()).isEqualTo(InventoryTransactionType.TRANSFER);
        assertThat(transaction.getValue().getLines()).hasSize(4);
        assertThat(transaction.getValue().getLines().stream()
                .map(line -> line.getQuantity())
                .reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("0");
    }

    @Test
    void approve_rejectsWhenWarehouseIsShortAndMovesNothing() {
        ShelfReplenishment document = document(InventoryDocumentStatus.PENDING_APPROVAL, "8");
        when(replenishmentRepository.findByIdAndIsDeletedFalse(document.getId())).thenReturn(Optional.of(document));
        InventoryBalance onlyBatch = balance(warehouse, "5");
        when(balanceRepository.findFefoAvailableForUpdate(eq(item.getId()), eq(warehouse.getId()), any(), any()))
                .thenReturn(List.of(onlyBatch));

        assertThatThrownBy(() -> service.approve(document.getId()))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("không đủ hàng");

        assertThat(onlyBatch.getQuantityOnHand()).isEqualByComparingTo("5");
        verify(transactionRepository, never()).save(any());
        assertThat(document.getStatus()).isEqualTo(InventoryDocumentStatus.PENDING_APPROVAL);
    }

    @Test
    void approve_rejectsSlipThatIsNoLongerPending() {
        ShelfReplenishment posted = document(InventoryDocumentStatus.POSTED, "8");
        when(replenishmentRepository.findByIdAndIsDeletedFalse(posted.getId())).thenReturn(Optional.of(posted));

        assertThatThrownBy(() -> service.approve(posted.getId())).isInstanceOf(AppException.class);
        verify(transactionRepository, never()).save(any());
    }

    @Test
    void cancel_rejectsPostedSlip() {
        ShelfReplenishment posted = document(InventoryDocumentStatus.POSTED, "8");
        when(replenishmentRepository.findByIdAndIsDeletedFalse(posted.getId())).thenReturn(Optional.of(posted));

        assertThatThrownBy(() -> service.cancel(posted.getId(), "nhầm"))
                .isInstanceOf(AppException.class);
    }

    @Test
    void approve_countsAsReviewed() {
        ShelfReplenishment document = document(InventoryDocumentStatus.PENDING_APPROVAL, "5");
        when(replenishmentRepository.findByIdAndIsDeletedFalse(document.getId())).thenReturn(Optional.of(document));
        when(balanceRepository.findFefoAvailableForUpdate(any(), any(), any(), any()))
                .thenReturn(List.of(balance(warehouse, "10")));
        when(balanceRepository.findForUpdateByBatchId(any(), any())).thenReturn(Optional.empty());

        ShelfReplenishmentResponse response = service.approve(document.getId());

        assertThat(response.status()).isEqualTo(InventoryDocumentStatus.POSTED);
        assertThat(response.pendingReview()).isFalse();
        assertThat(response.autoIssued()).isFalse();
    }

    @Test
    void autoIssueForOrder_movesStockImmediatelyAndLeavesSlipPendingReview() {
        UUID orderId = UUID.randomUUID();
        when(replenishmentRepository.findFirstByReferenceIdAndStatusInAndIsDeletedFalseOrderByCreatedAtDesc(
                eq(orderId.toString()), any())).thenReturn(Optional.empty());
        when(locationRepository.findFirstByTypeAndStatusOrderByCreatedAtAsc(
                InventoryLocationType.WAREHOUSE, InventoryStatus.ACTIVE)).thenReturn(Optional.of(warehouse));
        when(locationRepository.findByParentLocation_IdAndTypeAndStatusAndIsDeletedFalseOrderByCreatedAtAsc(
                warehouse.getId(), InventoryLocationType.SHELF, InventoryStatus.ACTIVE)).thenReturn(List.of(shelf));
        when(replenishmentRepository.save(any())).thenAnswer(invocation -> {
            InventoryDocument saved = invocation.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(UUID.randomUUID());
            }
            return saved;
        });
        InventoryBalance source = balance(warehouse, "60");
        when(balanceRepository.findFefoAvailableForUpdate(any(), eq(warehouse.getId()), any(), any()))
                .thenReturn(List.of(source));
        when(balanceRepository.findForUpdateByBatchId(any(), eq(shelf.getId()))).thenReturn(Optional.empty());
        // Không cần role kho: đây là luồng nội bộ khi POS bán hàng.
        authenticateWith("ROLE_POS_STAFF");

        ShelfReplenishmentResponse response = service.autoIssueForOrder(
                orderId, null, java.util.Map.of(variantId, new BigDecimal("20")));

        assertThat(response.status()).isEqualTo(InventoryDocumentStatus.POSTED);
        assertThat(response.autoIssued()).isTrue();
        assertThat(response.pendingReview()).isTrue();
        assertThat(response.referenceId()).isEqualTo(orderId.toString());
        assertThat(response.lines().getFirst().quantity()).isEqualByComparingTo("20");
        assertThat(source.getQuantityOnHand()).isEqualByComparingTo("40");
    }

    @Test
    void autoIssueForOrder_withNoShortageCancelsTheOpenSlipOfTheOrder() {
        UUID orderId = UUID.randomUUID();
        ShelfReplenishment open = document(InventoryDocumentStatus.PENDING_APPROVAL, "3");
        when(replenishmentRepository.findFirstByReferenceIdAndStatusInAndIsDeletedFalseOrderByCreatedAtDesc(
                eq(orderId.toString()), any())).thenReturn(Optional.of(open));

        ShelfReplenishmentResponse response = service.autoIssueForOrder(orderId, null, java.util.Map.of());

        assertThat(response).isNull();
        assertThat(open.getStatus()).isEqualTo(InventoryDocumentStatus.CANCELLED);
        verify(transactionRepository, never()).save(any());
    }

    @Test
    void review_marksAutoIssuedSlipAsReviewed() {
        ShelfReplenishment document = document(InventoryDocumentStatus.POSTED, "5");
        document.setReasonCode("POS_AUTO_ISSUE");
        when(replenishmentRepository.findByIdAndIsDeletedFalse(document.getId())).thenReturn(Optional.of(document));

        authenticateWith("ROLE_INVENTORY_MANAGER");
        ShelfReplenishmentResponse response = service.review(document.getId());

        assertThat(response.pendingReview()).isFalse();
        assertThat(response.reviewedAt()).isNotNull();
        assertThat(response.autoIssued()).isTrue();
    }

    @Test
    void create_reservesQuantityOnSourceWarehouseBalance() {
        InventoryBalance source = balance(warehouse, "50");
        when(balanceRepository.findFefoAvailableForUpdate(eq(item.getId()), eq(warehouse.getId()), any(), any()))
                .thenReturn(List.of(source));

        ShelfReplenishmentResponse response = service.create(request(false, null, "15"));

        assertThat(response.status()).isEqualTo(InventoryDocumentStatus.DRAFT);
        assertThat(source.getQuantityReserved()).isEqualByComparingTo("15");
        assertThat(source.getAvailableQuantity()).isEqualByComparingTo("35");
        verify(balanceRepository).save(source);
    }

    @Test
    void create_failsWhenWarehouseHasInsufficientStock() {
        InventoryBalance source = balance(warehouse, "5");
        when(balanceRepository.findFefoAvailableForUpdate(eq(item.getId()), eq(warehouse.getId()), any(), any()))
                .thenReturn(List.of(source));

        assertThatThrownBy(() -> service.create(request(false, null, "10")))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("không đủ hàng");
        assertThat(source.getQuantityReserved()).isEqualByComparingTo("0");
    }

    @Test
    void approve_withPreReservedAllocations_decreasesReservedAndOnHand() {
        ShelfReplenishment document = document(InventoryDocumentStatus.PENDING_APPROVAL, "10");
        InventoryBalance source = balance(warehouse, "50");
        source.setQuantityReserved(new BigDecimal("10"));
        InventoryDocumentBatchAllocation alloc = new InventoryDocumentBatchAllocation();
        alloc.setInventoryBatch(source.getInventoryBatch());
        alloc.setQuantity(new BigDecimal("10"));
        document.getLines().getFirst().addBatchAllocation(alloc);

        when(replenishmentRepository.findByIdAndIsDeletedFalse(document.getId())).thenReturn(Optional.of(document));
        when(balanceRepository.findForUpdateByBatchId(source.getInventoryBatch().getId(), warehouse.getId()))
                .thenReturn(Optional.of(source));
        when(balanceRepository.findForUpdateByBatchId(source.getInventoryBatch().getId(), shelf.getId()))
                .thenReturn(Optional.empty());

        ShelfReplenishmentResponse response = service.approve(document.getId());

        assertThat(response.status()).isEqualTo(InventoryDocumentStatus.POSTED);
        assertThat(source.getQuantityOnHand()).isEqualByComparingTo("40");
        assertThat(source.getQuantityReserved()).isEqualByComparingTo("0");
    }

    @Test
    void cancel_releasesReservedQuantityOnWarehouse() {
        authenticateWith("ROLE_SUPER_ADMIN");
        ShelfReplenishment document = document(InventoryDocumentStatus.PENDING_APPROVAL, "12");
        InventoryBalance source = balance(warehouse, "50");
        source.setQuantityReserved(new BigDecimal("12"));
        InventoryDocumentBatchAllocation alloc = new InventoryDocumentBatchAllocation();
        alloc.setInventoryBatch(source.getInventoryBatch());
        alloc.setQuantity(new BigDecimal("12"));
        document.getLines().getFirst().addBatchAllocation(alloc);

        when(replenishmentRepository.findByIdAndIsDeletedFalse(document.getId())).thenReturn(Optional.of(document));
        when(balanceRepository.findForUpdateByBatchId(source.getInventoryBatch().getId(), warehouse.getId()))
                .thenReturn(Optional.of(source));

        ShelfReplenishmentResponse response = service.cancel(document.getId(), "Hủy yêu cầu");

        assertThat(response.status()).isEqualTo(InventoryDocumentStatus.CANCELLED);
        assertThat(source.getQuantityReserved()).isEqualByComparingTo("0");
        assertThat(document.getLines().getFirst().getBatchAllocations()).isEmpty();
    }

    @Test
    void reject_releasesReservedQuantityOnWarehouse() {
        ShelfReplenishment document = document(InventoryDocumentStatus.PENDING_APPROVAL, "8");
        InventoryBalance source = balance(warehouse, "30");
        source.setQuantityReserved(new BigDecimal("8"));
        InventoryDocumentBatchAllocation alloc = new InventoryDocumentBatchAllocation();
        alloc.setInventoryBatch(source.getInventoryBatch());
        alloc.setQuantity(new BigDecimal("8"));
        document.getLines().getFirst().addBatchAllocation(alloc);

        when(replenishmentRepository.findByIdAndIsDeletedFalse(document.getId())).thenReturn(Optional.of(document));
        when(balanceRepository.findForUpdateByBatchId(source.getInventoryBatch().getId(), warehouse.getId()))
                .thenReturn(Optional.of(source));

        ShelfReplenishmentResponse response = service.reject(document.getId(), new RejectShelfReplenishmentRequest("Không cần"));

        assertThat(response.status()).isEqualTo(InventoryDocumentStatus.REJECTED);
        assertThat(source.getQuantityReserved()).isEqualByComparingTo("0");
        assertThat(document.getLines().getFirst().getBatchAllocations()).isEmpty();
    }

    @Test
    void checkStock_reportsShortageAndPendingProductionOrders() {
        when(balanceRepository.sumFefoAvailableByItemsAtLocation(any(), eq(warehouse.getId()), any(), any()))
                .thenReturn(List.<Object[]>of(new Object[]{item.getId(), new BigDecimal("30")}));
        ProductionOrder pending = new ProductionOrder();
        pending.setOrderCode("LSX-0001");
        pending.setProductVariant(item);
        pending.setPlannedQuantity(new BigDecimal("50"));
        when(productionOrderRepository.findByProductVariantIdInAndStatusIn(
                List.of(item.getId()), List.of(ProductionOrderStatus.PENDING_APPROVAL)))
                .thenReturn(List.of(pending));

        List<ShelfStockCheckResponse> result = service.checkStock(new ShelfStockCheckRequest(
                null, shelf.getId(), null, null,
                List.of(new ShelfReplenishmentLineRequest(variantId, new BigDecimal("100"), null))));

        assertThat(result).hasSize(1);
        assertThat(result.getFirst().availableQuantity()).isEqualByComparingTo("30");
        assertThat(result.getFirst().shortageQuantity()).isEqualByComparingTo("70");
        assertThat(result.getFirst().pendingProductionQuantity()).isEqualByComparingTo("50");
        assertThat(result.getFirst().pendingProductionCodes()).containsExactly("LSX-0001");
    }

    @Test
    void checkStock_withEnoughStockHasNoShortage() {
        when(balanceRepository.sumFefoAvailableByItemsAtLocation(any(), eq(warehouse.getId()), any(), any()))
                .thenReturn(List.<Object[]>of(new Object[]{item.getId(), new BigDecimal("120")}));
        when(productionOrderRepository.findByProductVariantIdInAndStatusIn(any(), any())).thenReturn(List.of());

        List<ShelfStockCheckResponse> result = service.checkStock(new ShelfStockCheckRequest(
                null, shelf.getId(), null, null,
                List.of(new ShelfReplenishmentLineRequest(variantId, new BigDecimal("100"), null))));

        assertThat(result.getFirst().shortageQuantity()).isEqualByComparingTo("0");
        assertThat(result.getFirst().pendingProductionCodes()).isEmpty();
    }

    private CreateShelfReplenishmentRequest request(boolean submit, String referenceId, String quantity) {
        return new CreateShelfReplenishmentRequest(
                shelf.getId(), null, null, referenceId, null, submit, false,
                List.of(new ShelfReplenishmentLineRequest(variantId, new BigDecimal(quantity), null)));
    }

    private ShelfReplenishment document(InventoryDocumentStatus status, String quantity) {
        ShelfReplenishment document = new ShelfReplenishment();
        document.setId(UUID.randomUUID());
        document.setDocumentCode("NKE-00009");
        document.setStatus(status);
        document.setLocationId(shelf.getId());
        document.setSourceLocation(warehouse);
        document.setDestinationLocation(shelf);
        InventoryDocumentLine line = new InventoryDocumentLine();
        line.setId(UUID.randomUUID());
        line.setLineNo(1);
        line.setInventoryItem(item);
        line.setOrderedQuantity(new BigDecimal(quantity));
        document.addLine(line);
        return document;
    }

    private InventoryBalance balance(InventoryLocation location, String onHand) {
        InventoryBatch batch = new InventoryBatch();
        batch.setId(UUID.randomUUID());
        batch.setInventoryItem(item);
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

    private InventoryLocation location(InventoryLocationType type, InventoryLocation parent) {
        InventoryLocation location = new InventoryLocation();
        location.setId(UUID.randomUUID());
        location.setBranchId(UUID.randomUUID());
        location.setType(type);
        location.setStatus(InventoryStatus.ACTIVE);
        location.setParentLocation(parent);
        location.setName(type.name());
        location.setCode(type.name());
        return location;
    }

    private void authenticateWith(String authority) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "user-1", null, List.of(new SimpleGrantedAuthority(authority))));
    }
}
