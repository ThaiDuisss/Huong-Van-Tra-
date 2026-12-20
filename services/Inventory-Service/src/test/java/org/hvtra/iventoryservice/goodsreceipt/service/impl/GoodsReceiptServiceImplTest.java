package org.hvtra.iventoryservice.goodsreceipt.service.impl;

import org.hvtra.commonservice.common_core.domain.constants.Role;
import org.hvtra.commonservice.common_core.config.KeycloakJwtPrincipalMapper;
import org.hvtra.commonservice.common_core.domain.entity.InternalUserPrincipal;
import org.hvtra.iventoryservice.availability.service.SupplyLeadTimeService;
import org.hvtra.iventoryservice.batch.repository.InventoryBatchRepository;
import org.hvtra.iventoryservice.document.repository.InventoryDocumentBatchAllocationRepository;
import org.hvtra.iventoryservice.document.repository.InventoryDocumentLineRepository;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.document.GoodsReceipt;
import org.hvtra.iventoryservice.domain.entity.document.InventoryDocumentLine;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.reservation.service.PendingMaterialService;
import org.hvtra.iventoryservice.domain.enums.InventoryStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryDocumentStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.goodsreceipt.event.MaterialReceiptPostedEvent;
import org.hvtra.iventoryservice.goodsreceipt.dto.request.ApproveReceiptRequest;
import org.hvtra.iventoryservice.goodsreceipt.dto.request.CreateGoodsReceiptRequest;
import org.hvtra.iventoryservice.goodsreceipt.dto.request.RejectReceiptRequest;
import org.hvtra.iventoryservice.goodsreceipt.dto.response.GoodsReceiptResponse;
import org.hvtra.iventoryservice.goodsreceipt.dto.response.GoodsReceiptSummaryCountResponse;
import org.hvtra.iventoryservice.goodsreceipt.mapper.GoodsReceiptMapper;
import org.hvtra.iventoryservice.goodsreceipt.repository.GoodsReceiptRepository;
import org.hvtra.iventoryservice.goodsreceipt.repository.projection.GoodsReceiptRow;
import org.hvtra.iventoryservice.integration.catalog.client.ActiveCatalog;
import org.hvtra.iventoryservice.integration.catalog.client.CatalogClient;
import org.hvtra.iventoryservice.integration.identity.client.IdentityClient;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.transaction.repository.InventoryTransactionRepository;
import org.hvtra.iventoryservice.reservation.repository.InventoryReservationRepository;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.hvtra.iventoryservice.shared.exception.ResourceNotFoundException;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GoodsReceiptServiceImplTest {

    @Mock
    private GoodsReceiptRepository goodsReceiptRepository;

    @Mock
    private InventoryLocationRepository locationRepository;

    @Mock
    private InventoryItemRepository itemRepository;

    @Mock
    private InventoryBatchRepository batchRepository;

    @Mock
    private InventoryBalanceRepository balanceRepository;

    @Mock
    private InventoryTransactionRepository transactionRepository;

    @Mock
    private InventoryDocumentLineRepository lineRepository;

    @Mock
    private InventoryDocumentBatchAllocationRepository allocationRepository;

    @Mock
    private CatalogClient catalogClient;

    @Mock
    private IdentityClient identityClient;

    @Spy
    private GoodsReceiptMapper mapper = new GoodsReceiptMapper();

    @Mock
    private SupplyLeadTimeService supplyLeadTimeService;

    @Mock
    private InventoryReservationRepository reservationRepository;

    @Mock
    private PendingMaterialService pendingMaterialService;

    @InjectMocks
    private GoodsReceiptServiceImpl service;

    private UUID receiptId;
    private GoodsReceipt receipt;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private void withIngredient(String status) {
        InventoryItem item = new InventoryItem();
        item.setId(UUID.randomUUID());
        item.setItemType(InventoryItemType.INGREDIENT);
        item.setReferenceId(UUID.randomUUID());
        receipt.getLines().getFirst().setInventoryItem(item);
        when(catalogClient.getIngredientsBatch(List.of(item.getReferenceId()))).thenReturn(List.of(
                new CatalogClient.IngredientResponse(item.getReferenceId(), "NL", "Trà", null, null, null, null, status)));
    }

    @Test
    void deleteAllowsManagerToDeleteAnotherCreatorsDraft() {
        authenticateWith(Role.MANAGER, UUID.randomUUID());
        receipt.setCreatedBy(UUID.randomUUID());
        when(goodsReceiptRepository.findByIdAndIsDeletedFalse(receiptId)).thenReturn(Optional.of(receipt));

        service.delete(receiptId);

        assertThat(receipt.getIsDeleted()).isTrue();
    }

    @Test
    void retainedIngredientCanBeSubmittedButCannotBeAddedElsewhere() {
        withIngredient("INACTIVE");
        when(goodsReceiptRepository.findByIdWithDetails(receiptId)).thenReturn(Optional.of(receipt));
        when(goodsReceiptRepository.save(any(GoodsReceipt.class))).thenReturn(receipt);
        service.submit(receiptId);
        assertThat(receipt.getStatus()).isEqualTo(InventoryDocumentStatus.PENDING_APPROVAL);
        ActiveCatalog newReceipt = new ActiveCatalog();
        newReceipt.ingredient(receipt.getLines().getFirst().getInventoryItem().getReferenceId(), false);
        assertThatThrownBy(() -> newReceipt.validate(catalogClient, null, null))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("Nguyên liệu");
    }

    @BeforeEach
    void setUp() {
        receiptId = UUID.fromString("550e8400-e29b-41d4-a716-446655440080");

        receipt = new GoodsReceipt();
        receipt.setId(receiptId);
        receipt.setDocumentCode("NK-202611-0001");
        receipt.setStatus(InventoryDocumentStatus.DRAFT);
        receipt.setCreatedAt(Instant.now());

        InventoryDocumentLine line = new InventoryDocumentLine();
        line.setId(UUID.randomUUID());
        line.setLineNo(1);
        line.setOrderedQuantity(new BigDecimal("100.00"));
        receipt.setLines(new ArrayList<>(List.of(line)));
    }

    @Test
    @DisplayName("create - Đồng ý gợi ý vẫn giữ nguyên nhu cầu")
    void create_PreservesAcceptedPendingMaterials() {
        InventoryLocation location = new InventoryLocation();
        location.setId(UUID.randomUUID());
        InventoryItem item = new InventoryItem();
        item.setId(UUID.randomUUID());
        item.setItemType(InventoryItemType.INGREDIENT);
        item.setReferenceId(UUID.randomUUID());
        item.setStatus(InventoryStatus.ACTIVE);
        when(locationRepository.findById(location.getId())).thenReturn(Optional.of(location));
        when(itemRepository.findAllById(any())).thenReturn(List.of(item));
        when(catalogClient.getIngredientsBatch(List.of(item.getReferenceId()))).thenReturn(List.of(
                new CatalogClient.IngredientResponse(item.getReferenceId(), "NL", "Trà", null, null, null, null, "ACTIVE")));
        when(goodsReceiptRepository.save(any(GoodsReceipt.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.create(new CreateGoodsReceiptRequest(null, location.getId(), null, null, null, null, null,
                List.of(new CreateGoodsReceiptRequest.LineItemRequest(
                        item.getId(), null, new BigDecimal("140"), null, new BigDecimal("40")))));

        verify(reservationRepository, never()).findPendingSaleMaterialsForUpdate(any(), any());
        verify(reservationRepository, never()).saveAll(any());
    }

    @Test
    void findPendingMaterialsSubtractsWarehouseMinimumOnce() {
        UUID warehouse = UUID.randomUUID();
        UUID item = UUID.randomUUID();
        when(reservationRepository.sumPendingSaleMaterialsByLocation(warehouse))
                .thenReturn(List.<Object[]>of(new Object[]{item, new BigDecimal("500")}));
        when(goodsReceiptRepository.findIncomingMaterialsByLocation(warehouse, Set.of(item), receiptId))
                .thenReturn(List.of(new Object[]{item, null, null, new BigDecimal("300")},
                        new Object[]{item, null, null, new BigDecimal("500")}));
        when(pendingMaterialService.findWarehouseMinimums(Set.of(item)))
                .thenReturn(Map.of(item, new BigDecimal("400")));

        var result = service.findPendingMaterials(warehouse, receiptId).getFirst();
        assertThat(result.pendingQuantity()).isEqualByComparingTo("500");
        assertThat(result.incomingQuantity()).isEqualByComparingTo("800");
        assertThat(result.suggestedQuantity()).isEqualByComparingTo("100");
    }

    @Test
    void findPendingMaterialsConvertsIncomingAndAccountsForAvailableStock() {
        UUID warehouse = UUID.randomUUID();
        UUID item = UUID.randomUUID();
        UUID grams = UUID.randomUUID();
        UUID kilograms = UUID.randomUUID();
        when(reservationRepository.sumPendingSaleMaterialsByLocation(warehouse))
                .thenReturn(List.<Object[]>of(new Object[]{item, new BigDecimal("500")}));
        when(goodsReceiptRepository.findIncomingMaterialsByLocation(warehouse, Set.of(item), null))
                .thenReturn(List.<Object[]>of(new Object[]{item, kilograms, grams, new BigDecimal("0.7")}));
        when(catalogClient.getAllUnits()).thenReturn(List.of(
                new CatalogClient.UnitResponse(grams, "Gam", "g", 2, "MASS", null, BigDecimal.ONE, "ACTIVE"),
                new CatalogClient.UnitResponse(kilograms, "Kilôgam", "kg", 2, "MASS", grams, new BigDecimal("1000"), "ACTIVE")));
        when(pendingMaterialService.findWarehouseMinimums(Set.of(item))).thenReturn(Map.of(item, new BigDecimal("400")));
        when(balanceRepository.sumFefoAvailableByItemsAtLocation(any(), any(), any(), any()))
                .thenReturn(List.<Object[]>of(new Object[]{item, new BigDecimal("100")}))
                .thenReturn(List.<Object[]>of(new Object[]{item, new BigDecimal("250")}));

        var result = service.findPendingMaterials(warehouse, null).getFirst();
        assertThat(result.incomingQuantity()).isEqualByComparingTo("700");
        assertThat(result.suggestedQuantity()).isEqualByComparingTo("100");
        assertThat(service.findPendingMaterials(warehouse, null).getFirst().suggestedQuantity()).isZero();
    }

    @Test
    @DisplayName("create - Không đồng ý gợi ý thì không đụng tới số còn thiếu")
    void create_WithoutAcceptedPending_DoesNotTouchReservations() {
        InventoryLocation location = new InventoryLocation();
        location.setId(UUID.randomUUID());
        InventoryItem item = new InventoryItem();
        item.setId(UUID.randomUUID());
        item.setItemType(InventoryItemType.INGREDIENT);
        item.setReferenceId(UUID.randomUUID());
        item.setStatus(InventoryStatus.ACTIVE);
        when(locationRepository.findById(location.getId())).thenReturn(Optional.of(location));
        when(itemRepository.findAllById(any())).thenReturn(List.of(item));
        when(catalogClient.getIngredientsBatch(List.of(item.getReferenceId()))).thenReturn(List.of(
                new CatalogClient.IngredientResponse(item.getReferenceId(), "NL", "Trà", null, null, null, null, "ACTIVE")));
        when(goodsReceiptRepository.save(any(GoodsReceipt.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.create(new CreateGoodsReceiptRequest(null, location.getId(), null, null, null, null, null,
                List.of(new CreateGoodsReceiptRequest.LineItemRequest(
                        item.getId(), null, new BigDecimal("100"), null, null))));

        verify(reservationRepository, never()).findPendingSaleMaterialsForUpdate(any(), any());
    }

    @Test
    @DisplayName("getSummaryCounts - Success aggregating status counts")
    void getSummaryCounts_Success() {
        List<Object[]> rawCounts = new ArrayList<>();
        rawCounts.add(new Object[]{InventoryDocumentStatus.DRAFT, 5L});
        rawCounts.add(new Object[]{InventoryDocumentStatus.APPROVED, 3L});
        rawCounts.add(new Object[]{InventoryDocumentStatus.POSTED, 10L});
        authenticateWith(Role.MANAGER, UUID.randomUUID());
        when(goodsReceiptRepository.countGroupByStatus(true, false, false, null)).thenReturn(rawCounts);

        GoodsReceiptSummaryCountResponse response = service.getSummaryCounts();

        assertThat(response).isNotNull();
        assertThat(response.draft()).isEqualTo(5L);
        assertThat(response.approved()).isEqualTo(3L);
        assertThat(response.posted()).isEqualTo(10L);
        assertThat(response.total()).isEqualTo(18L);
    }

    @Test
    @DisplayName("getSummaryCounts - QC chỉ đếm phiếu đang tiếp nhận hoặc do mình QC")
    void getSummaryCounts_QcScope() {
        UUID qcId = UUID.randomUUID();
        authenticateWith(Role.QC, qcId);
        when(goodsReceiptRepository.countGroupByStatus(false, false, true, qcId)).thenReturn(List.of());

        service.getSummaryCounts();

        verify(goodsReceiptRepository).countGroupByStatus(false, false, true, qcId);
    }

    @Test
    @DisplayName("findAll - Nhân viên kho chỉ thấy phiếu do mình tạo")
    void findAll_InventoryStaffScope() {
        UUID staffId = UUID.randomUUID();
        authenticateWith(Role.INVENTORY_STAFF, staffId);

        service.findAll(null, null, null, null, null, null, PageRequest.of(0, 20));

        verify(goodsReceiptRepository).countMatching(null, null, null, null, null, null, false, true, false, staffId);
    }

    @Test
    @DisplayName("findAll - integration application with inventory:view sees every goods receipt")
    void findAll_WhenApplicationHasInventoryView_ShouldSeeAll() {
        authenticateApplication(Set.of("inventory:view"));

        service.findAll(null, null, null, null, null, null, PageRequest.of(0, 20));

        verify(goodsReceiptRepository).countMatching(null, null, null, null, null, null, true, false, false, null);
    }

    @Test
    @DisplayName("findAll - integration application without inventory:view sees no goods receipt")
    void findAll_WhenApplicationLacksInventoryView_ShouldSeeNothing() {
        authenticateApplication(Set.of("order:view"));

        service.findAll(null, null, null, null, null, null, PageRequest.of(0, 20));

        verify(goodsReceiptRepository).countMatching(null, null, null, null, null, null, false, false, false, null);
    }

    private void authenticateApplication(Set<String> permissions) {
        InternalUserPrincipal principal = new InternalUserPrincipal(
                "550e8400-e29b-41d4-a716-446655440010", "service-account-ke-toan", "test-issuer",
                Set.of(KeycloakJwtPrincipalMapper.APPLICATION_ROLE), "corr-123", permissions);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, null, new KeycloakJwtPrincipalMapper("hvtra-pos").authorities(principal)));
    }

    @Test
    @DisplayName("post - Dòng giao đủ nhưng có hàng hỏng bắt buộc chọn cách xử lý")
    void post_DamagedLineRequiresResolution() {
        InventoryDocumentLine line = receipt.getLines().getFirst();
        InventoryItem item = new InventoryItem();
        item.setName("Trà xanh");
        line.setInventoryItem(item);
        line.setReceivedQuantity(new BigDecimal("100.00"));
        line.setAcceptedQuantity(new BigDecimal("90.00"));
        line.setRejectedQuantity(new BigDecimal("10.00"));
        receipt.setStatus(InventoryDocumentStatus.PENDING_EXCEPTION_APPROVAL);
        when(goodsReceiptRepository.findByIdWithDetails(receiptId)).thenReturn(Optional.of(receipt));

        assertThatThrownBy(() -> service.post(receiptId, null))
                .hasMessageContaining("hàng hỏng");
    }

    @Test
    @DisplayName("post - Ghi sổ nguyên liệu phát sự kiện để khóa nguyên liệu cho đơn chờ hàng")
    void post_PublishesMaterialReceiptEventForIngredients() {
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        ReflectionTestUtils.setField(service, "eventPublisher", eventPublisher);
        InventoryLocation warehouse = new InventoryLocation();
        warehouse.setId(UUID.randomUUID());
        receipt.setLocationId(warehouse.getId());
        receipt.setStatus(InventoryDocumentStatus.PENDING_EXCEPTION_APPROVAL);
        InventoryItem tea = new InventoryItem();
        tea.setId(UUID.randomUUID());
        tea.setName("Trà xanh");
        tea.setItemType(InventoryItemType.INGREDIENT);
        InventoryDocumentLine line = receipt.getLines().getFirst();
        line.setInventoryItem(tea);
        line.setReceivedQuantity(new BigDecimal("100.00"));
        line.setAcceptedQuantity(new BigDecimal("100.00"));
        when(goodsReceiptRepository.findByIdWithDetails(receiptId)).thenReturn(Optional.of(receipt));
        when(locationRepository.findById(warehouse.getId())).thenReturn(Optional.of(warehouse));
        when(goodsReceiptRepository.save(any(GoodsReceipt.class))).thenReturn(receipt);

        service.post(receiptId, null);

        ArgumentCaptor<MaterialReceiptPostedEvent> event = ArgumentCaptor.forClass(MaterialReceiptPostedEvent.class);
        verify(eventPublisher).publishEvent(event.capture());
        assertThat(event.getValue().goodsReceiptId()).isEqualTo(receiptId);
        assertThat(event.getValue().locationId()).isEqualTo(warehouse.getId());
        assertThat(event.getValue().materialItemIds()).containsExactly(tea.getId());
    }

    @Test
    @DisplayName("findById - Success returning receipt projection")
    void findById_Success() {
        GoodsReceiptRow row = mock(GoodsReceiptRow.class);
        when(row.getId()).thenReturn(receiptId.toString());
        when(row.getDocumentCode()).thenReturn("NK-202611-0001");
        when(row.getDocumentType()).thenReturn("GOODS_RECEIPT");
        when(row.getStatus()).thenReturn("DRAFT");
        when(goodsReceiptRepository.findRowById(receiptId)).thenReturn(Optional.of(row));

        GoodsReceiptResponse response = service.findById(receiptId);

        assertThat(response).isNotNull();
        assertThat(response.id()).isEqualTo(receiptId);
        assertThat(response.documentCode()).isEqualTo("NK-202611-0001");
        assertThat(response.status()).isEqualTo(InventoryDocumentStatus.DRAFT);
    }

    @Test
    @DisplayName("findById - Throws ResourceNotFoundException when receipt not found")
    void findById_NotFound_ThrowsException() {
        UUID nonExistentId = UUID.fromString("00000000-0000-0000-0000-000000000000");
        when(goodsReceiptRepository.findRowById(nonExistentId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.findById(nonExistentId))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("GoodsReceipt");
    }

    @Test
    @DisplayName("submit - Success transitioning DRAFT to PENDING_APPROVAL")
    void submit_Success() {
        withIngredient("ACTIVE");
        when(goodsReceiptRepository.findByIdWithDetails(receiptId)).thenReturn(Optional.of(receipt));
        when(goodsReceiptRepository.save(any(GoodsReceipt.class))).thenReturn(receipt);

        GoodsReceiptResponse response = service.submit(receiptId);

        assertThat(response).isNotNull();
        assertThat(receipt.getStatus()).isEqualTo(InventoryDocumentStatus.PENDING_APPROVAL);
        verify(goodsReceiptRepository).save(receipt);
    }

    @Test
    @DisplayName("submit - Throws BadRequestException when not DRAFT")
    void submit_NotDraft_ThrowsException() {
        receipt.setStatus(InventoryDocumentStatus.APPROVED);
        when(goodsReceiptRepository.findByIdWithDetails(receiptId)).thenReturn(Optional.of(receipt));

        assertThatThrownBy(() -> service.submit(receiptId))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Only DRAFT documents can be submitted");
    }

    @Test
    @DisplayName("submit - Throws BadRequestException when receipt has no lines")
    void submit_EmptyLines_ThrowsException() {
        receipt.setLines(new ArrayList<>());
        when(goodsReceiptRepository.findByIdWithDetails(receiptId)).thenReturn(Optional.of(receipt));

        assertThatThrownBy(() -> service.submit(receiptId))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Cannot submit a document with no line items");
    }

    @Test
    @DisplayName("approve - Success approving receipt in PENDING_APPROVAL status")
    void approve_Success() {
        withIngredient("ACTIVE");
        receipt.setStatus(InventoryDocumentStatus.PENDING_APPROVAL);
        when(goodsReceiptRepository.findByIdWithDetails(receiptId)).thenReturn(Optional.of(receipt));
        when(goodsReceiptRepository.save(any(GoodsReceipt.class))).thenReturn(receipt);

        ApproveReceiptRequest request = new ApproveReceiptRequest("Đồng ý nhập lô hàng");
        GoodsReceiptResponse response = service.approve(receiptId, request);

        assertThat(response).isNotNull();
        assertThat(receipt.getStatus()).isEqualTo(InventoryDocumentStatus.APPROVED);
        assertThat(receipt.getApprovalNote()).isEqualTo("Đồng ý nhập lô hàng");
        verify(goodsReceiptRepository).save(receipt);
    }

    @Test
    @DisplayName("approve - Throws BadRequestException when not PENDING_APPROVAL")
    void approve_NotPendingApproval_ThrowsException() {
        receipt.setStatus(InventoryDocumentStatus.DRAFT);
        when(goodsReceiptRepository.findByIdWithDetails(receiptId)).thenReturn(Optional.of(receipt));

        assertThatThrownBy(() -> service.approve(receiptId, new ApproveReceiptRequest(null)))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Only PENDING_APPROVAL documents can be approved");
    }

    @Test
    @DisplayName("reject - Success rejecting receipt in PENDING_APPROVAL status")
    void reject_Success() {
        receipt.setStatus(InventoryDocumentStatus.PENDING_APPROVAL);
        when(goodsReceiptRepository.findByIdWithDetails(receiptId)).thenReturn(Optional.of(receipt));
        when(goodsReceiptRepository.save(any(GoodsReceipt.class))).thenReturn(receipt);

        RejectReceiptRequest request = new RejectReceiptRequest("Sai thông tin hợp đồng nhà cung cấp");
        GoodsReceiptResponse response = service.reject(receiptId, request);

        assertThat(response).isNotNull();
        assertThat(receipt.getStatus()).isEqualTo(InventoryDocumentStatus.REJECTED);
        assertThat(receipt.getRejectionReason()).isEqualTo("Sai thông tin hợp đồng nhà cung cấp");
        verify(goodsReceiptRepository).save(receipt);
    }

    @Test
    @DisplayName("startReceiving - Success transitioning APPROVED to RECEIVING")
    void startReceiving_Success() {
        receipt.setStatus(InventoryDocumentStatus.APPROVED);
        when(goodsReceiptRepository.findByIdWithDetails(receiptId)).thenReturn(Optional.of(receipt));
        when(goodsReceiptRepository.save(any(GoodsReceipt.class))).thenReturn(receipt);

        GoodsReceiptResponse response = service.startReceiving(receiptId);

        assertThat(response).isNotNull();
        assertThat(receipt.getStatus()).isEqualTo(InventoryDocumentStatus.RECEIVING);
        verify(goodsReceiptRepository).save(receipt);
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
    @DisplayName("cancel - Success cancelling document by creator")
    void cancel_Success() {
        UUID creatorId = UUID.randomUUID();
        receipt.setCreatedBy(creatorId);
        receipt.setStatus(InventoryDocumentStatus.DRAFT);
        authenticateWith(Role.INVENTORY_STAFF, creatorId);

        when(goodsReceiptRepository.findByIdWithDetails(receiptId)).thenReturn(Optional.of(receipt));
        when(goodsReceiptRepository.save(any(GoodsReceipt.class))).thenReturn(receipt);

        GoodsReceiptResponse response = service.cancel(receiptId, "Nhà cung cấp hết hàng");

        assertThat(response).isNotNull();
        assertThat(receipt.getStatus()).isEqualTo(InventoryDocumentStatus.CANCELLED);
        verify(goodsReceiptRepository).save(receipt);
    }

    @Test
    @DisplayName("cancel - Throws BadRequestException when caller is not the creator")
    void cancel_ThrowsBadRequest_WhenNotCreator() {
        UUID creatorId = UUID.randomUUID();
        UUID otherUserId = UUID.randomUUID();
        receipt.setCreatedBy(creatorId);
        receipt.setStatus(InventoryDocumentStatus.DRAFT);
        authenticateWith(Role.INVENTORY_STAFF, otherUserId);

        when(goodsReceiptRepository.findByIdWithDetails(receiptId)).thenReturn(Optional.of(receipt));

        assertThatThrownBy(() -> service.cancel(receiptId, "Hủy bởi người khác"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Chỉ người tạo mới có quyền hủy phiếu nhập kho");
    }

    @Test
    @DisplayName("cancel - Throws BadRequestException when cancelling POSTED document")
    void cancel_Posted_ThrowsException() {
        UUID creatorId = UUID.randomUUID();
        receipt.setCreatedBy(creatorId);
        receipt.setStatus(InventoryDocumentStatus.POSTED);
        authenticateWith(Role.INVENTORY_STAFF, creatorId);

        when(goodsReceiptRepository.findByIdWithDetails(receiptId)).thenReturn(Optional.of(receipt));

        assertThatThrownBy(() -> service.cancel(receiptId, "Thử hủy phiếu đã post"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Cannot cancel an already POSTED document");
    }
}
