package org.hvtra.iventoryservice.production.service.impl;

import org.hvtra.commonservice.common_core.service.BusinessSequenceService;
import org.hvtra.iventoryservice.availability.service.SupplyLeadTimeService;
import org.hvtra.iventoryservice.batch.repository.InventoryBatchRepository;
import org.hvtra.iventoryservice.availability.repository.AvailabilityQueryRepository;
import org.hvtra.iventoryservice.domain.entity.document.GoodsReceipt;
import org.hvtra.iventoryservice.domain.entity.document.InventoryDocumentLine;
import org.hvtra.iventoryservice.domain.enums.InventoryDocumentStatus;
import org.hvtra.iventoryservice.domain.entity.InventoryBalance;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.batch.InventoryBatch;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrder;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrderLine;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrderBatchAllocation;
import org.hvtra.iventoryservice.domain.entity.transaction.InventoryTransaction;
import org.hvtra.iventoryservice.domain.enums.ReservationStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryStatus;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.hvtra.iventoryservice.domain.enums.InventoryBatchStatus;
import org.hvtra.iventoryservice.domain.enums.ProductionOrderStatus;
import org.hvtra.iventoryservice.integration.catalog.client.CatalogClient;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.transaction.repository.InventoryTransactionRepository;
import org.hvtra.iventoryservice.production.dto.request.CancelProductionOrderRequest;
import org.hvtra.iventoryservice.production.dto.response.ProductionOrderResponse;
import org.hvtra.iventoryservice.production.mapper.ProductionOrderMapper;
import org.hvtra.iventoryservice.production.repository.ProductionOrderRepository;
import org.hvtra.iventoryservice.reservation.service.InventoryReservationService;
import org.hvtra.iventoryservice.domain.entity.InventoryReservationBatchAllocation;
import org.hvtra.iventoryservice.domain.entity.InventoryReservation;
import org.hvtra.iventoryservice.domain.enums.ReservationType;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.hvtra.iventoryservice.shared.exception.OutOfStockException;
import org.hvtra.iventoryservice.shared.exception.ResourceNotFoundException;
import org.hvtra.commonservice.common_core.domain.constants.Role;
import org.hvtra.commonservice.common_core.domain.entity.InternalUserPrincipal;
import org.hvtra.iventoryservice.shared.pagination.PageResponse;
import org.hvtra.iventoryservice.replenishmentAlert.event.StockChangePublisher;
import org.hvtra.iventoryservice.replenishmentAlert.event.InventoryStockChangedEvent.StockTarget;
import org.hvtra.iventoryservice.stock.service.InventoryStockMutationService;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.never;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProductionOrderServiceImplTest {

    @Mock
    private ProductionOrderRepository productionOrderRepository;

    @Mock
    private BusinessSequenceService sequenceService;

    @Mock
    private InventoryItemRepository itemRepository;

    @Mock
    private InventoryLocationRepository locationRepository;

    @Mock
    private InventoryBatchRepository batchRepository;

    @Mock
    private StockChangePublisher stockChangePublisher;

    @Mock
    private InventoryBalanceRepository balanceRepository;

    @Mock
    private InventoryTransactionRepository transactionRepository;

    @Mock
    private CatalogClient catalogClient;

    @Spy
    private ProductionOrderMapper mapper = new ProductionOrderMapper();

    @Mock
    private InventoryReservationService reservationService;


    @Mock
    private SupplyLeadTimeService supplyLeadTimeService;

    @Mock
    private AvailabilityQueryRepository availabilityQueries;

    @InjectMocks
    private ProductionOrderServiceImpl service;

    private UUID orderId;
    private ProductionOrder order;
    private InventoryItem productVariant;
    private InventoryItem ingredient;

    @BeforeEach
    void setUp() {
        orderId = UUID.fromString("550e8400-e29b-41d4-a716-446655440099");

        productVariant = new InventoryItem();
        productVariant.setId(UUID.randomUUID());
        productVariant.setReferenceId(UUID.randomUUID());
        productVariant.setReferenceCode("TRA-HOP-001");
        productVariant.setName("Trà Hộp 100g");

        ingredient = new InventoryItem();
        ingredient.setId(UUID.randomUUID());
        ingredient.setReferenceId(UUID.randomUUID());
        ingredient.setReferenceCode("NL-0001");
        ingredient.setName("Búp Trà Xanh");

        order = new ProductionOrder();
        order.setId(orderId);
        order.setOrderCode("LSX-202611-0001");
        order.setStatus(ProductionOrderStatus.DRAFT);
        order.setProductVariant(productVariant);
        order.setPlannedQuantity(new BigDecimal("50.00"));
        order.setLocationId(UUID.randomUUID());
        order.setCreatedAt(Instant.now());

        ProductionOrderLine line = new ProductionOrderLine();
        line.setId(UUID.randomUUID());
        line.setIngredient(ingredient);
        line.setRequiredQuantity(new BigDecimal("10.00"));
        order.setLines(new ArrayList<>(List.of(line)));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void approveWritesSignedIssueAndPositiveReceiptWithOrWithoutExistingAllocations(boolean preReserved) {
        authenticateWith(Role.MANAGER);
        ingredient.setItemType(InventoryItemType.INGREDIENT);
        productVariant.setItemType(InventoryItemType.PRODUCT_VARIANT);
        InventoryLocation location = new InventoryLocation();
        location.setId(order.getLocationId()); location.setBranchId(UUID.randomUUID());
        location.setStatus(InventoryStatus.ACTIVE);
        InventoryBatch inputBatch = new InventoryBatch(); inputBatch.setId(UUID.randomUUID());
        inputBatch.setInventoryItem(ingredient); inputBatch.setStatus(InventoryBatchStatus.AVAILABLE);
        InventoryBalance input = new InventoryBalance(); input.setInventoryItem(ingredient);
        input.setInventoryBatch(inputBatch); input.setLocation(location); input.setQuantityOnHand(new BigDecimal("100"));
        if (preReserved) {
            input.setQuantityReserved(BigDecimal.TEN);
            ProductionOrderBatchAllocation allocation = new ProductionOrderBatchAllocation();
            allocation.setInventoryBatch(inputBatch); allocation.setLocationId(location.getId());
            allocation.setReservedQuantity(BigDecimal.TEN); allocation.setStatus(ReservationStatus.RESERVED);
            order.getLines().getFirst().addAllocation(allocation);
        }
        if (!preReserved) {
            input.setQuantityReserved(new BigDecimal("4"));
            salesHold(input, "4");
        }
        InventoryBatch finished = new InventoryBatch(); finished.setId(UUID.randomUUID()); finished.setInventoryItem(productVariant);
        when(productionOrderRepository.findByIdWithLines(orderId)).thenReturn(Optional.of(order));
        when(productionOrderRepository.save(any())).thenAnswer(call -> call.getArgument(0));
        when(locationRepository.findById(location.getId())).thenReturn(Optional.of(location));
        when(batchRepository.findFefoCandidatesByItemIds(any(), any())).thenReturn(List.of(inputBatch));
        when(balanceRepository.findForUpdateByBatchIdIn(any())).thenReturn(List.of(input));
        when(itemRepository.findByReferenceIdAndItemType(productVariant.getReferenceId(), InventoryItemType.PRODUCT_VARIANT))
                .thenReturn(Optional.of(productVariant));
        when(batchRepository.findByInventoryItemIdAndBatchCode(productVariant.getId(), order.getOrderCode() + "-TP"))
                .thenReturn(Optional.of(finished));
        service.approve(orderId);
        ArgumentCaptor<InventoryTransaction> movements = ArgumentCaptor.forClass(InventoryTransaction.class);
        verify(transactionRepository, times(2)).save(movements.capture());
        var issue = movements.getAllValues().getFirst().getLines().getFirst();
        var receipt = movements.getAllValues().getLast().getLines().getFirst();
        assertThat(issue.getQuantity()).isEqualByComparingTo("-10");
        assertThat(receipt.getQuantity()).isEqualByComparingTo("50");
        for (var line : List.of(issue, receipt)) {
            assertThat(line.getQuantity()).isEqualByComparingTo(line.getAfterQuantity().subtract(line.getBeforeQuantity()));
            var allocation = line.getBatchAllocations().getFirst();
            assertThat(allocation.getQuantity()).isEqualByComparingTo(allocation.getAfterBatchQuantity().subtract(allocation.getBeforeBatchQuantity()));
        }
        assertThat(input.getQuantityOnHand()).isEqualByComparingTo("90");
        assertThat(input.getQuantityReserved()).isEqualByComparingTo("0");
    }

    @Test
    void deleteAllowsManagerToDeleteAnotherCreatorsDraft() {
        authenticateWith(Role.MANAGER);
        order.setCreatedBy(UUID.randomUUID());
        when(productionOrderRepository.findByIdAndIsDeletedFalse(orderId)).thenReturn(Optional.of(order));

        service.delete(orderId);

        assertThat(order.getIsDeleted()).isTrue();
    }

    @Test
    @DisplayName("findAll - Success returning paged production orders")
    void findAll_Success() {
        authenticateWith(Role.MANAGER);
        Pageable pageable = PageRequest.of(0, 10);
        Page<ProductionOrder> page = new PageImpl<>(List.of(order), pageable, 1);
        when(productionOrderRepository.findAll(any(Specification.class), eq(pageable))).thenReturn(page);

        PageResponse<ProductionOrderResponse> response = service.findAll(
                ProductionOrderStatus.DRAFT, null, "LSX", pageable);

        assertThat(response).isNotNull();
        assertThat(response.content()).hasSize(1);
        assertThat(response.content().getFirst().orderCode()).isEqualTo("LSX-202611-0001");
    }

    @Test
    void checkOrderMaterialsUsesSavedRequirementsAndSkipsReservedLines() {
        authenticateWith(Role.MANAGER);
        when(productionOrderRepository.findByIdWithLines(orderId)).thenReturn(Optional.of(order));
        GoodsReceipt receipt = new GoodsReceipt();
        receipt.setDocumentCode("PN-01");
        receipt.setStatus(InventoryDocumentStatus.RECEIVING);
        InventoryDocumentLine incoming = new InventoryDocumentLine();
        incoming.setInventoryItem(ingredient);
        incoming.setOrderedQuantity(BigDecimal.valueOf(6));
        receipt.addLine(incoming);
        when(availabilityQueries.findOpenReceiptLines(any(), any())).thenReturn(List.of(incoming));
        var checks = service.checkOrderMaterials(orderId);
        assertThat(checks).hasSize(1);
        assertThat(checks.getFirst().shortageQuantity()).isEqualByComparingTo(BigDecimal.TEN);
        assertThat(checks.getFirst().pendingReceiptQuantity()).isEqualByComparingTo("6");
        assertThat(checks.getFirst().pendingReceiptCodes()).containsExactly("PN-01");
        ProductionOrderBatchAllocation allocation = new ProductionOrderBatchAllocation();
        allocation.setStatus(ReservationStatus.RESERVED);
        allocation.setReservedQuantity(BigDecimal.valueOf(4));
        order.getLines().getFirst().addAllocation(allocation);
        assertThat(service.checkOrderMaterials(orderId).getFirst().shortageQuantity()).isEqualByComparingTo("6");
        allocation.setReservedQuantity(BigDecimal.TEN);
        assertThat(service.checkOrderMaterials(orderId)).isEmpty();
    }

    @Test
    @DisplayName("findById - Success when order exists")
    void findById_Success() {
        when(productionOrderRepository.findByIdWithLines(orderId)).thenReturn(Optional.of(order));

        ProductionOrderResponse response = service.findById(orderId);

        assertThat(response).isNotNull();
        assertThat(response.id()).isEqualTo(orderId);
        assertThat(response.orderCode()).isEqualTo("LSX-202611-0001");
        assertThat(response.status()).isEqualTo(ProductionOrderStatus.DRAFT);
        assertThat(response.productVariantName()).isEqualTo("Trà Hộp 100g");
        assertThat(response.lines()).hasSize(1);
        assertThat(response.lines().get(0).ingredientName()).isEqualTo("Búp Trà Xanh");
    }

    @Test
    @DisplayName("findById - Throws ResourceNotFoundException when id not found")
    void findById_NotFound_ThrowsException() {
        UUID nonExistentId = UUID.fromString("00000000-0000-0000-0000-000000000000");
        when(productionOrderRepository.findByIdWithLines(nonExistentId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.findById(nonExistentId))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("ProductionOrder");
    }

    @Test
    void submittingProductionOrderPublishesStockChangeWhenOnlyReservedIncreases() {
        authenticateWith(Role.INVENTORY_STAFF);
        InventoryBalance balance = stockOf(ingredient, "10");
        stubOrderAndStock(balance);
        when(balanceRepository.save(balance)).thenReturn(balance);
        ReflectionTestUtils.setField(service, "stockMutationService",
                new InventoryStockMutationService(balanceRepository, stockChangePublisher));

        TransactionSynchronizationManager.initSynchronization();
        try {
            service.submit(orderId);
            assertThat(balance.getQuantityOnHand()).isEqualByComparingTo("10");
            assertThat(balance.getQuantityReserved()).isEqualByComparingTo("10");
            assertThat(balance.getAvailableQuantity()).isZero();
            TransactionSynchronizationUtils.triggerBeforeCommit(false);
            verify(stockChangePublisher).publishAll(List.of(new StockTarget(ingredient.getId(), balance.getLocation().getId())));
        } finally {
            TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_COMMITTED);
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("submit - Success transitioning DRAFT to PENDING_APPROVAL and reserving materials")
    void submit_Success() {
        InventoryBatch batch = new InventoryBatch();
        batch.setId(UUID.randomUUID());
        batch.setInventoryItem(ingredient);

        InventoryLocation loc = new InventoryLocation();
        loc.setId(UUID.randomUUID());

        InventoryBalance balance = new InventoryBalance();
        balance.setInventoryBatch(batch);
        balance.setLocation(loc);
        balance.setQuantityOnHand(new BigDecimal("20.00"));
        balance.setQuantityReserved(BigDecimal.ZERO);
        balance.setQuantityBlocked(BigDecimal.ZERO);

        when(batchRepository.findFefoCandidatesByItemIds(eq(List.of(ingredient.getId())), eq(InventoryBatchStatus.AVAILABLE)))
                .thenReturn(List.of(batch));
        when(balanceRepository.findForUpdateByBatchIdIn(List.of(batch.getId()))).thenReturn(List.of(balance));
        when(productionOrderRepository.findByIdWithLines(orderId)).thenReturn(Optional.of(order));
        when(productionOrderRepository.save(any(ProductionOrder.class))).thenReturn(order);

        ProductionOrderResponse response = service.submit(orderId);

        assertThat(response).isNotNull();
        assertThat(order.getStatus()).isEqualTo(ProductionOrderStatus.PENDING_APPROVAL);
        assertThat(order.getLines().getFirst().getReservedQuantity()).isEqualByComparingTo("10.00");
        assertThat(balance.getQuantityReserved()).isEqualByComparingTo("10.00");
        verify(productionOrderRepository).save(order);
    }

    @Test
    @DisplayName("submit - Throws BadRequestException when not DRAFT")
    void submit_NotDraft_ThrowsException() {
        order.setStatus(ProductionOrderStatus.APPROVED);
        when(productionOrderRepository.findByIdWithLines(orderId)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.submit(orderId))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Lệnh sản xuất phải ở trạng thái");
    }

    @Test
    @DisplayName("submit - Throws BadRequestException when lines is empty")
    void submit_EmptyLines_ThrowsException() {
        order.setLines(new ArrayList<>());
        when(productionOrderRepository.findByIdWithLines(orderId)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.submit(orderId))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Lệnh sản xuất chưa có dòng nguyên liệu nào");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateWith(Role role) {
        authenticateWith(role, UUID.randomUUID());
    }

    private void authenticateWith(Role role, UUID userId) {
        InternalUserPrincipal principal = new InternalUserPrincipal(
                userId.toString(),
                "test-user",
                "test-issuer",
                Set.of(role.name()),
                "corr-123"
        );
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority(role.authority()))));
    }

    @Test
    @DisplayName("reject - Success rejecting order in PENDING_APPROVAL status by Manager")
    void reject_Success() {
        authenticateWith(Role.MANAGER);
        order.setStatus(ProductionOrderStatus.PENDING_APPROVAL);
        when(productionOrderRepository.findByIdWithLines(orderId)).thenReturn(Optional.of(order));
        when(productionOrderRepository.save(any(ProductionOrder.class))).thenReturn(order);

        ProductionOrderResponse response = service.reject(orderId);

        assertThat(response).isNotNull();
        assertThat(order.getStatus()).isEqualTo(ProductionOrderStatus.REJECTED);
        verify(productionOrderRepository).save(order);
    }

    @Test
    @DisplayName("reject - Throws BadRequestException when not PENDING_APPROVAL by Manager")
    void reject_NotPendingApproval_ThrowsException() {
        authenticateWith(Role.MANAGER);
        order.setStatus(ProductionOrderStatus.DRAFT);
        when(productionOrderRepository.findByIdWithLines(orderId)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.reject(orderId))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Lệnh sản xuất phải ở trạng thái");
    }

    @Test
    @DisplayName("reject - Throws AccessDeniedException when caller is Inventory Staff")
    void reject_ThrowsAccessDenied_WhenInventoryStaff() {
        authenticateWith(Role.INVENTORY_STAFF);
        order.setStatus(ProductionOrderStatus.PENDING_APPROVAL);

        assertThatThrownBy(() -> service.reject(orderId))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("Chỉ Quản lý hoặc Admin mới có quyền");
    }

    @Test
    @DisplayName("approve - Throws AccessDeniedException when caller is Inventory Staff")
    void approve_ThrowsAccessDenied_WhenInventoryStaff() {
        authenticateWith(Role.INVENTORY_STAFF);
        order.setStatus(ProductionOrderStatus.PENDING_APPROVAL);

        assertThatThrownBy(() -> service.approve(orderId))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("Chỉ Quản lý hoặc Admin mới có quyền");
    }

    @Test
    @DisplayName("cancel - Success cancelling PENDING_APPROVAL order by creator")
    void cancel_Success_WhenPendingApproval_ByCreator() {
        UUID creatorId = UUID.randomUUID();
        order.setCreatedBy(creatorId);
        order.setStatus(ProductionOrderStatus.PENDING_APPROVAL);
        authenticateWith(Role.INVENTORY_STAFF, creatorId);

        when(productionOrderRepository.findByIdWithLines(orderId)).thenReturn(Optional.of(order));
        when(productionOrderRepository.save(any(ProductionOrder.class))).thenReturn(order);

        ProductionOrderResponse response = service.cancel(orderId, new CancelProductionOrderRequest("Thay đổi kế hoạch sản xuất"));

        assertThat(response).isNotNull();
        assertThat(order.getStatus()).isEqualTo(ProductionOrderStatus.CANCELLED);
        assertThat(order.getCancelledBy()).isEqualTo(creatorId);
        assertThat(order.getCancelReason()).isEqualTo("Thay đổi kế hoạch sản xuất");
        verify(productionOrderRepository).save(order);
    }

    @Test
    @DisplayName("cancel - Throws BadRequestException when caller is not the creator")
    void cancel_ThrowsBadRequest_WhenNotCreator() {
        UUID creatorId = UUID.randomUUID();
        UUID otherUserId = UUID.randomUUID();
        order.setCreatedBy(creatorId);
        order.setStatus(ProductionOrderStatus.PENDING_APPROVAL);
        authenticateWith(Role.INVENTORY_STAFF, otherUserId);

        when(productionOrderRepository.findByIdWithLines(orderId)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.cancel(orderId, new CancelProductionOrderRequest("Lý do khác")))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Chỉ người tạo mới có quyền hủy lệnh sản xuất");
    }

    @Test
    @DisplayName("cancel - Success cancelling PENDING_APPROVAL order by creator who is Manager")
    void cancel_Success_WhenPendingApproval_ByCreatorManager() {
        UUID managerId = UUID.randomUUID();
        order.setCreatedBy(managerId);
        order.setStatus(ProductionOrderStatus.PENDING_APPROVAL);
        authenticateWith(Role.MANAGER, managerId);

        when(productionOrderRepository.findByIdWithLines(orderId)).thenReturn(Optional.of(order));
        when(productionOrderRepository.save(any(ProductionOrder.class))).thenReturn(order);

        ProductionOrderResponse response = service.cancel(orderId, new CancelProductionOrderRequest("Hủy bởi Quản lý"));

        assertThat(response).isNotNull();
        assertThat(order.getStatus()).isEqualTo(ProductionOrderStatus.CANCELLED);
        assertThat(order.getCancelledBy()).isEqualTo(managerId);
        verify(productionOrderRepository).save(order);
    }

    // =========================================================================
    // Khóa nguyên liệu cho lệnh sản xuất của đơn chờ hàng (mua trước trừ sau)
    // =========================================================================

    @Test
    void reserveForSourceOrder_ReservesExactlyRequiredAndAwaitsApproval() {
        order.setSourceOrderId(UUID.randomUUID());
        InventoryBalance balance = stockOf(ingredient, "25.00");
        stubOrderAndStock(balance);

        boolean reserved = service.reserveMaterialsForSourceOrder(orderId);

        assertThat(reserved).isTrue();
        assertThat(order.getStatus()).isEqualTo(ProductionOrderStatus.PENDING_APPROVAL);
        assertThat(order.getSubmittedAt()).isNotNull();
        verify(reservationService).syncProductionMaterialPending(order);
        ProductionOrderLine line = order.getLines().getFirst();
        assertThat(line.getReservedQuantity()).isEqualByComparingTo("10.00");
        assertThat(line.getAllocations()).singleElement()
                .satisfies(a -> assertThat(a.getStatus()).isEqualTo(ReservationStatus.RESERVED));
        // Khả dụng giảm đúng bằng lượng khóa, tồn thực không đổi: khả dụng + giữ chỗ = tồn thực.
        assertThat(balance.getQuantityOnHand()).isEqualByComparingTo("25.00");
        assertThat(balance.getQuantityReserved()).isEqualByComparingTo("10.00");
        assertThat(balance.getAvailableQuantity()).isEqualByComparingTo("15.00");
        assertThat(balance.getAvailableQuantity().add(balance.getQuantityReserved()))
                .isEqualByComparingTo(balance.getQuantityOnHand());
        verify(productionOrderRepository).findByIdForUpdate(orderId);
        verify(balanceRepository).findForUpdateByBatchIdIn(List.of(balance.getInventoryBatch().getId()));
        verify(productionOrderRepository).save(order);
    }

    @Test
    @DisplayName("reserveMaterialsForSourceOrder - gọi lại không giữ chỗ lần hai")
    void reserveForSourceOrder_IsIdempotent() {
        order.setSourceOrderId(UUID.randomUUID());
        InventoryBalance balance = stockOf(ingredient, "25.00");
        stubOrderAndStock(balance);

        assertThat(service.reserveMaterialsForSourceOrder(orderId)).isTrue();
        assertThat(service.reserveMaterialsForSourceOrder(orderId)).isTrue();

        assertThat(balance.getQuantityReserved()).isEqualByComparingTo("10.00");
        assertThat(order.getLines().getFirst().getAllocations()).hasSize(1);
        verify(balanceRepository, times(1)).save(balance);
    }

    @Test
    void reserveForSourceOrder_KeepsPartialAllocationsAcrossIngredients() {
        order.setSourceOrderId(UUID.randomUUID());
        InventoryItem sugar = new InventoryItem();
        sugar.setId(UUID.randomUUID());
        sugar.setName("Đường");
        ProductionOrderLine sugarLine = new ProductionOrderLine();
        sugarLine.setIngredient(sugar);
        sugarLine.setRequiredQuantity(new BigDecimal("5.00"));
        order.getLines().add(sugarLine);
        InventoryBalance tea = stockOf(ingredient, "25.00");
        InventoryBalance sugarStock = stockOf(sugar, "4.00");
        stubOrderAndStock(tea, sugarStock);

        boolean reserved = service.reserveMaterialsForSourceOrder(orderId);

        assertThat(reserved).isFalse();
        assertThat(order.getStatus()).isEqualTo(ProductionOrderStatus.DRAFT);
        assertThat(tea.getQuantityReserved()).isEqualByComparingTo("10");
        assertThat(sugarStock.getQuantityReserved()).isEqualByComparingTo("4");
        assertThat(order.getLines()).allSatisfy(line -> assertThat(line.getAllocations()).hasSize(1));
        verify(reservationService).syncProductionMaterialPending(order);
        verify(productionOrderRepository).save(order);

        sugarStock.setQuantityOnHand(new BigDecimal("5"));
        assertThat(service.reserveMaterialsForSourceOrder(orderId)).isTrue();
        assertThat(sugarLine.getAllocations()).hasSize(1);
        assertThat(sugarLine.getReservedQuantity()).isEqualByComparingTo("5");
        assertThat(tea.getQuantityReserved()).isEqualByComparingTo("10");
        assertThat(order.getStatus()).isEqualTo(ProductionOrderStatus.PENDING_APPROVAL);
    }

    @Test
    void reserveForSourceOrder_ignoresAnotherWarehouseAndClosesPendingEvenWithoutAllocations() {
        UUID creator = UUID.randomUUID();
        order.setCreatedBy(creator);
        order.setSourceOrderId(UUID.randomUUID());
        InventoryBalance elsewhere = stockOf(ingredient, "20");
        elsewhere.getLocation().setId(UUID.randomUUID());
        stubOrderAndStock(elsewhere);

        assertThat(service.reserveMaterialsForSourceOrder(orderId)).isFalse();
        assertThat(elsewhere.getQuantityReserved()).isZero();
        verify(reservationService).syncProductionMaterialPending(order);
        authenticateWith(Role.INVENTORY_STAFF, creator);
        service.cancel(orderId, new CancelProductionOrderRequest("Cancel"));
        verify(reservationService).releaseProductionMaterialPending(order);
    }

    @Test
    void reserveForSourceOrder_prefersMatchingSaleThenFreeStockAcrossBatchesThenOtherSales() {
        order.setSourceOrderId(UUID.randomUUID());
        InventoryBalance held = stockOf(ingredient, "10");
        held.setQuantityReserved(BigDecimal.TEN);
        InventoryBalance free = stockOf(ingredient, "5");
        stubOrderAndStock(held, free);
        var other = salesHold(held, "6");
        var matching = salesHold(held, "4");
        matching.setProductVariantId(productVariant.getReferenceId());
        when(productionOrderRepository.findReservedSalesMaterialsByBatchIdsForUpdate(any()))
                .thenReturn(List.of(other.getBatchAllocations().getFirst(), matching.getBatchAllocations().getFirst()));

        assertThat(service.reserveMaterialsForSourceOrder(orderId)).isTrue();
        assertThat(matching.getQuantity()).isZero();
        assertThat(matching.getQuantityPending()).isEqualByComparingTo("4");
        assertThat(other.getQuantity()).isEqualByComparingTo("5");
        assertThat(other.getQuantityPending()).isEqualByComparingTo("1");
        assertThat(free.getQuantityReserved()).isEqualByComparingTo("5");
        assertThat(held.getQuantityReserved()).isEqualByComparingTo("10");
    }

    @Test
    void repeatedTransfersMergeLinksAndCancellationRestoresOnlyOutstandingDemand() {
        UUID creator = UUID.randomUUID();
        order.setCreatedBy(creator);
        order.setSourceOrderId(UUID.randomUUID());
        InventoryBalance stock = stockOf(ingredient, "4");
        stock.setQuantityReserved(new BigDecimal("4"));
        stubOrderAndStock(stock);
        var sale = salesHold(stock, "4");
        var source = sale.getBatchAllocations().getFirst();
        source.setId(UUID.randomUUID());
        assertThat(service.reserveMaterialsForSourceOrder(orderId)).isFalse();

        // Two grams refill the same sale allocation and are borrowed again.
        stock.setQuantityOnHand(new BigDecimal("6"));
        stock.setQuantityReserved(new BigDecimal("6"));
        sale.setQuantity(new BigDecimal("2"));
        sale.setQuantityPending(new BigDecimal("2"));
        source.setQuantity(new BigDecimal("2"));
        source.setStatus(ReservationStatus.RESERVED);
        assertThat(service.reserveMaterialsForSourceOrder(orderId)).isFalse();
        var target = order.getLines().getFirst().getAllocations().getFirst();
        target.setId(UUID.randomUUID());
        assertThat(target.getReservationAllocations()).singleElement()
                .satisfies(link -> assertThat(link.getQuantity()).isEqualByComparingTo("6"));
        assertThat(sale.getQuantityPending()).isEqualByComparingTo("4");
        when(productionOrderRepository.findRestorableAllocationsByProductionAllocationIdsForUpdate(List.of(target.getId())))
                .thenReturn(target.getReservationAllocations());
        when(balanceRepository.findForUpdateByBatchId(stock.getInventoryBatch().getId(), order.getLocationId()))
                .thenReturn(Optional.of(stock));
        authenticateWith(Role.INVENTORY_STAFF, creator);

        service.cancel(orderId, new CancelProductionOrderRequest("Cancel"));

        assertThat(sale.getQuantityPending()).isZero();
        assertThat(sale.getQuantity()).isEqualByComparingTo("4");
        assertThat(stock.getQuantityReserved()).isEqualByComparingTo("4");
        assertThat(stock.getAvailableQuantity()).isEqualByComparingTo("2");
    }

    @Test
    @DisplayName("reserveMaterialsForSourceOrder - dùng cả nguyên liệu giữ từ mặt hàng khác")
    void reserveForSourceOrder_CountsSharedSalesMaterials() {
        order.setSourceOrderId(UUID.randomUUID());
        InventoryBalance balance = stockOf(ingredient, "10.00");
        balance.setQuantityReserved(new BigDecimal("4.00")); // giữ kế hoạch lúc bán
        stubOrderAndStock(balance);
        InventoryReservation planned = salesHold(balance, "4.00");

        assertThat(service.reserveMaterialsForSourceOrder(orderId)).isTrue();
        assertThat(planned.getStatus()).isEqualTo(ReservationStatus.RESERVED);
        assertThat(planned.getQuantityPending()).isEqualByComparingTo("4");

        assertThat(balance.getQuantityReserved()).isEqualByComparingTo("10.00");
    }

    @Test
    void transferOfLastHeldBatchKeepsOutstandingPendingVisible() {
        order.setSourceOrderId(UUID.randomUUID());
        InventoryBalance balance = stockOf(ingredient, "10");
        balance.setQuantityReserved(new BigDecimal("4"));
        stubOrderAndStock(balance);
        InventoryReservation planned = salesHold(balance, "4");
        planned.setQuantityPending(new BigDecimal("100"));

        assertThat(service.reserveMaterialsForSourceOrder(orderId)).isTrue();
        assertThat(planned.getStatus()).isEqualTo(ReservationStatus.RESERVED);
        assertThat(planned.getQuantity()).isZero();
        assertThat(planned.getQuantityPending()).isEqualByComparingTo("104");
    }

    @Test
    @DisplayName("reserveMaterialsForSourceOrder - bỏ qua lệnh không thuộc đơn chờ hàng hoặc đã duyệt")
    void reserveForSourceOrder_SkipsNonSourceOrApprovedOrders() {
        InventoryBalance balance = stockOf(ingredient, "25.00");
        stubOrderAndStock(balance);

        assertThat(service.reserveMaterialsForSourceOrder(orderId)).isFalse();
        order.setSourceOrderId(UUID.randomUUID());
        order.setStatus(ProductionOrderStatus.APPROVED);
        assertThat(service.reserveMaterialsForSourceOrder(orderId)).isFalse();

        assertThat(balance.getQuantityReserved()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("submit - dòng đã khóa trước cho đơn chờ hàng không bị giữ chỗ lần hai")
    void submit_DoesNotDoubleReserveLockedLines() {
        order.setSourceOrderId(UUID.randomUUID());
        InventoryBalance balance = stockOf(ingredient, "6");
        stubOrderAndStock(balance);
        assertThat(service.reserveMaterialsForSourceOrder(orderId)).isFalse();
        balance.setQuantityOnHand(new BigDecimal("25"));
        service.submit(orderId);

        assertThat(order.getStatus()).isEqualTo(ProductionOrderStatus.PENDING_APPROVAL);
        assertThat(balance.getQuantityReserved()).isEqualByComparingTo("10.00");
        assertThat(order.getLines().getFirst().getAllocations()).hasSize(1);
        assertThat(order.getLines().getFirst().getReservedQuantity()).isEqualByComparingTo("10.00");
    }

    @Test
    @DisplayName("submit - thiếu nguyên liệu vẫn báo lỗi như trước")
    void submit_ThrowsWhenMaterialsShort() {
        InventoryBalance balance = stockOf(ingredient, "3.00");
        stubOrderAndStock(balance);

        assertThatThrownBy(() -> service.submit(orderId))
                .hasMessageContaining("Không đủ tồn kho nguyên liệu");
        assertThat(balance.getQuantityReserved()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("cancel - lệnh nháp đã khóa nguyên liệu: hủy trả lại phần giữ chỗ")
    void cancel_ReleasesLockedMaterialsOfDraft() {
        UUID creatorId = UUID.randomUUID();
        order.setCreatedBy(creatorId);
        order.setSourceOrderId(UUID.randomUUID());
        InventoryBalance balance = stockOf(ingredient, "25.00");
        stubOrderAndStock(balance);
        service.reserveMaterialsForSourceOrder(orderId);
        when(balanceRepository.findForUpdateByBatchId(balance.getInventoryBatch().getId(), balance.getLocation().getId()))
                .thenReturn(Optional.of(balance));
        authenticateWith(Role.INVENTORY_STAFF, creatorId);

        service.cancel(orderId, new CancelProductionOrderRequest("Khách hủy đơn"));

        assertThat(order.getStatus()).isEqualTo(ProductionOrderStatus.CANCELLED);
        assertThat(balance.getQuantityReserved()).isEqualByComparingTo("0");
        assertThat(balance.getAvailableQuantity()).isEqualByComparingTo("25.00");
        assertThat(order.getLines().getFirst().getAllocations())
                .allSatisfy(a -> assertThat(a.getStatus()).isEqualTo(ReservationStatus.RELEASED));
    }

    @Test
    @DisplayName("delete - xóa lệnh nháp đã khóa nguyên liệu thì trả lại phần giữ chỗ")
    void delete_ReleasesLockedMaterialsOfDraft() {
        UUID creatorId = UUID.randomUUID();
        order.setCreatedBy(creatorId);
        order.setSourceOrderId(UUID.randomUUID());
        InventoryBalance balance = stockOf(ingredient, "6.00");
        stubOrderAndStock(balance);
        service.reserveMaterialsForSourceOrder(orderId);
        when(productionOrderRepository.findByIdAndIsDeletedFalse(orderId)).thenReturn(Optional.of(order));
        when(balanceRepository.findForUpdateByBatchId(balance.getInventoryBatch().getId(), balance.getLocation().getId()))
                .thenReturn(Optional.of(balance));
        authenticateWith(Role.INVENTORY_STAFF, creatorId);

        service.delete(orderId);

        assertThat(order.getIsDeleted()).isTrue();
        assertThat(balance.getQuantityReserved()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("approve - tiêu thụ đúng một lần phần nguyên liệu đã khóa")
    void approve_ConsumesLockedMaterialsExactlyOnce() {
        order.setSourceOrderId(UUID.randomUUID());
        ingredient.setItemType(InventoryItemType.INGREDIENT);
        productVariant.setItemType(InventoryItemType.PRODUCT_VARIANT);
        InventoryBalance balance = stockOf(ingredient, "25.00");
        balance.getLocation().setId(order.getLocationId());
        balance.getLocation().setBranchId(UUID.randomUUID());
        stubOrderAndStock(balance);
        service.reserveMaterialsForSourceOrder(orderId);
        when(locationRepository.findById(order.getLocationId())).thenReturn(Optional.of(balance.getLocation()));
        when(itemRepository.findByReferenceIdAndItemType(productVariant.getReferenceId(), InventoryItemType.PRODUCT_VARIANT))
                .thenReturn(Optional.of(productVariant));
        InventoryBatch finished = new InventoryBatch();
        finished.setId(UUID.randomUUID());
        finished.setInventoryItem(productVariant);
        when(batchRepository.findByInventoryItemIdAndBatchCode(productVariant.getId(), order.getOrderCode() + "-TP"))
                .thenReturn(Optional.of(finished));
        when(balanceRepository.save(any())).thenAnswer(call -> call.getArgument(0));
        authenticateWith(Role.MANAGER);

        service.approve(orderId);

        assertThat(order.getStatus()).isEqualTo(ProductionOrderStatus.APPROVED);
        assertThat(balance.getQuantityOnHand()).isEqualByComparingTo("15.00");
        assertThat(balance.getQuantityReserved()).isEqualByComparingTo("0");
        ProductionOrderLine line = order.getLines().getFirst();
        assertThat(line.getConsumedQuantity()).isEqualByComparingTo("10.00");
        assertThat(line.getAllocations()).singleElement()
                .satisfies(a -> assertThat(a.getStatus()).isEqualTo(ReservationStatus.CONFIRMED));
        // Phần giữ kế hoạch lúc bán đã trả khi khóa, lúc duyệt không trả thêm lần nữa.
        verify(reservationService, never()).releasePlannedMaterials(any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void rejectOrCancelRestoresEachSaleAndReleasesOnlyExtraStock(boolean reject) {
        UUID creator = UUID.randomUUID();
        order.setCreatedBy(creator);
        authenticateWith(Role.INVENTORY_STAFF, creator);
        InventoryBalance stock = stockOf(ingredient, "25");
        stock.setQuantityReserved(new BigDecimal("7"));
        stubOrderAndStock(stock);
        InventoryReservation first = salesHold(stock, "3");
        InventoryReservation second = salesHold(stock, "4");
        when(productionOrderRepository.findReservedSalesMaterialsByBatchIdsForUpdate(any()))
                .thenReturn(List.of(first.getBatchAllocations().getFirst(), second.getBatchAllocations().getFirst()));
        service.submit(orderId);
        var allocation = order.getLines().getFirst().getAllocations().getFirst();
        allocation.setId(UUID.randomUUID());
        assertThat(allocation.getReservationAllocations()).hasSize(2);
        assertThat(stock.getQuantityReserved()).isEqualByComparingTo("10");
        assertThat(first.getQuantity()).isZero();
        assertThat(second.getQuantity()).isZero();
        when(productionOrderRepository.findRestorableAllocationsByProductionAllocationIdsForUpdate(List.of(allocation.getId())))
                .thenReturn(allocation.getReservationAllocations());
        when(balanceRepository.findForUpdateByBatchId(stock.getInventoryBatch().getId(), stock.getLocation().getId()))
                .thenReturn(Optional.of(stock));

        if (reject) {
            authenticateWith(Role.MANAGER);
            service.reject(orderId);
        } else {
            service.cancel(orderId, new CancelProductionOrderRequest("Hủy"));
        }

        assertThat(first.getQuantity()).isEqualByComparingTo("3");
        assertThat(second.getQuantity()).isEqualByComparingTo("4");
        for (var claim : List.of(first, second)) {
            assertThat(claim.getStatus()).isEqualTo(ReservationStatus.RESERVED);
            assertThat(claim.getBatchAllocations().getFirst().getQuantity()).isEqualByComparingTo(claim.getQuantity());
            assertThat(claim.getBatchAllocations().getFirst().getStatus()).isEqualTo(ReservationStatus.RESERVED);
        }
        assertThat(stock.getQuantityReserved()).isEqualByComparingTo("7");
        assertThat(stock.getQuantityOnHand()).isEqualByComparingTo("25");
        assertThat(allocation.getStatus()).isEqualTo(ReservationStatus.RELEASED);
    }

    private InventoryReservation salesHold(InventoryBalance balance, String quantity) {
        InventoryReservation claim = new InventoryReservation();
        claim.setProductVariantId(UUID.randomUUID());
        claim.setReservationType(ReservationType.MATERIAL);
        claim.setInventoryItemIngredient(balance.getInventoryItem());
        claim.setLocation(balance.getLocation());
        claim.setQuantity(new BigDecimal(quantity));
        claim.setStatus(ReservationStatus.RESERVED);
        InventoryReservationBatchAllocation allocation = new InventoryReservationBatchAllocation();
        allocation.setInventoryBatch(balance.getInventoryBatch());
        allocation.setQuantity(claim.getQuantity());
        allocation.setStatus(ReservationStatus.RESERVED);
        claim.addBatchAllocation(allocation);
        when(productionOrderRepository.findReservedSalesMaterialsByBatchIdsForUpdate(any())).thenReturn(List.of(allocation));
        return claim;
    }

    @Test
    void submitUsesSalesHoldBeforeFreeStockAndProtectsPendingOrders() {
        authenticateWith(Role.INVENTORY_STAFF);
        InventoryBalance free = stockOf(ingredient, "20");
        InventoryBalance held = stockOf(ingredient, "18");
        held.setQuantityReserved(new BigDecimal("18"));
        stubOrderAndStock(free, held);
        InventoryReservation claim = salesHold(held, "12");

        service.submit(orderId);

        assertThat(claim.getQuantity()).isEqualByComparingTo("2");
        assertThat(claim.getBatchAllocations().getFirst().getQuantity()).isEqualByComparingTo("2");
        assertThat(held.getQuantityReserved()).isEqualByComparingTo("18");
        assertThat(free.getQuantityReserved()).isZero();
        assertThat(order.getLines().getFirst().getAllocations().getFirst().getInventoryBatch())
                .isSameAs(held.getInventoryBatch());
    }

    @Test
    void managerSubmitUsesOnlySalesRemainderAndFreeStock() {
        authenticateWith(Role.MANAGER);
        InventoryBalance balance = stockOf(ingredient, "16");
        balance.setQuantityReserved(new BigDecimal("10"));
        stubOrderAndStock(balance);
        InventoryReservation claim = salesHold(balance, "4");
        InventoryLocation location = balance.getLocation();
        when(locationRepository.findById(order.getLocationId())).thenReturn(Optional.of(location));
        when(itemRepository.findByReferenceIdAndItemType(productVariant.getReferenceId(), InventoryItemType.PRODUCT_VARIANT))
                .thenReturn(Optional.of(productVariant));
        InventoryBatch finished = new InventoryBatch();
        finished.setId(UUID.randomUUID());
        finished.setInventoryItem(productVariant);
        when(batchRepository.findByInventoryItemIdAndBatchCode(productVariant.getId(), order.getOrderCode() + "-TP"))
                .thenReturn(Optional.of(finished));

        service.submit(orderId);

        assertThat(order.getStatus()).isEqualTo(ProductionOrderStatus.APPROVED);
        assertThat(claim.getStatus()).isEqualTo(ReservationStatus.RELEASED);
        assertThat(balance.getQuantityReserved()).isEqualByComparingTo("6");
        assertThat(balance.getQuantityOnHand()).isEqualByComparingTo("6");
    }

    @Test
    void submitExcludesBlockedStockAndNonSaleHolds() {
        authenticateWith(Role.INVENTORY_STAFF);
        InventoryBalance stock = stockOf(ingredient, "15");
        stock.setQuantityBlocked(new BigDecimal("4"));
        stock.setQuantityReserved(BigDecimal.TEN);
        stubOrderAndStock(stock);
        InventoryReservation claim = salesHold(stock, "8");

        assertThatThrownBy(() -> service.submit(orderId)).isInstanceOf(OutOfStockException.class);

        assertThat(stock.getQuantityReserved()).isEqualByComparingTo("10");
        assertThat(claim.getQuantity()).isEqualByComparingTo("8");
        verify(balanceRepository, never()).save(any());
    }

    @Test
    void submitRejectsSalesHoldsAboveTotalReserved() {
        authenticateWith(Role.INVENTORY_STAFF);
        InventoryBalance stock = stockOf(ingredient, "20");
        stock.setQuantityReserved(new BigDecimal("5"));
        stubOrderAndStock(stock);
        InventoryReservation claim = salesHold(stock, "6");

        assertThatThrownBy(() -> service.submit(orderId)).isInstanceOf(BadRequestException.class);

        assertThat(claim.getQuantity()).isEqualByComparingTo("6");
        verify(balanceRepository, never()).save(any());
    }

    private InventoryBalance stockOf(InventoryItem item, String onHand) {
        InventoryBatch batch = new InventoryBatch();
        batch.setId(UUID.randomUUID());
        batch.setInventoryItem(item);
        batch.setStatus(InventoryBatchStatus.AVAILABLE);
        InventoryLocation location = new InventoryLocation();
        location.setId(order.getLocationId());
        location.setStatus(InventoryStatus.ACTIVE);
        InventoryBalance balance = new InventoryBalance();
        balance.setInventoryItem(item);
        balance.setInventoryBatch(batch);
        balance.setLocation(location);
        balance.setQuantityOnHand(new BigDecimal(onHand));
        balance.setQuantityReserved(BigDecimal.ZERO);
        balance.setQuantityBlocked(BigDecimal.ZERO);
        return balance;
    }

    private void stubOrderAndStock(InventoryBalance... balances) {
        when(productionOrderRepository.findByIdWithLines(orderId)).thenReturn(Optional.of(order));
        when(productionOrderRepository.save(any(ProductionOrder.class))).thenAnswer(call -> call.getArgument(0));
        List<InventoryBatch> batches = Arrays.stream(balances).map(InventoryBalance::getInventoryBatch).toList();
        when(batchRepository.findFefoCandidatesByItemIds(any(), eq(InventoryBatchStatus.AVAILABLE))).thenReturn(batches);
        when(balanceRepository.findForUpdateByBatchIdIn(any())).thenReturn(List.of(balances));
    }
}
