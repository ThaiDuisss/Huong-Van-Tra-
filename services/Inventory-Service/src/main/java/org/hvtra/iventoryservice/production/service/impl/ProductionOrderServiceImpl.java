package org.hvtra.iventoryservice.production.service.impl;

import org.hvtra.iventoryservice.domain.entity.production.ProductionOrderReservationAllocation;
import org.hvtra.iventoryservice.shared.security.DocumentVisibility;
import jakarta.persistence.criteria.Predicate;
import lombok.extern.slf4j.Slf4j;
import org.hvtra.commonservice.common_core.domain.constants.Role;
import org.hvtra.commonservice.common_core.domain.entity.InternalUserPrincipal;
import org.hvtra.commonservice.common_core.utils.SecurityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.hvtra.iventoryservice.stock.service.InventoryStockMutationService;
import org.hvtra.iventoryservice.availability.service.SupplyLeadTimeService;
import org.springframework.beans.factory.annotation.Autowired;
import org.hvtra.iventoryservice.batch.repository.InventoryBatchRepository;
import org.hvtra.iventoryservice.availability.repository.AvailabilityQueryRepository;
import org.hvtra.iventoryservice.domain.entity.InventoryBalance;
import org.hvtra.iventoryservice.domain.entity.document.InventoryDocumentLine;
import org.hvtra.iventoryservice.domain.entity.InventoryReservationBatchAllocation;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.batch.InventoryBatch;
import org.hvtra.iventoryservice.domain.entity.transaction.InventoryTransaction;
import org.hvtra.iventoryservice.domain.entity.transaction.InventoryTransactionBatchAllocation;
import org.hvtra.iventoryservice.domain.entity.transaction.InventoryTransactionLine;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrder;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrderLine;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrderBatchAllocation;
import org.hvtra.iventoryservice.domain.enums.InventoryBatchStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryDocumentStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryReferenceType;
import org.hvtra.iventoryservice.domain.enums.InventoryTransactionType;
import org.hvtra.iventoryservice.domain.enums.ProductionOrderStatus;
import org.hvtra.iventoryservice.domain.enums.ReservationStatus;
import org.hvtra.commonservice.common_core.util.UnitConversionUtils;
import org.hvtra.iventoryservice.integration.catalog.client.ActiveCatalog;
import org.hvtra.iventoryservice.integration.catalog.client.CatalogClient;
import org.hvtra.iventoryservice.integration.identity.client.IdentityClient;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.transaction.repository.InventoryTransactionRepository;
import org.hvtra.iventoryservice.reservation.service.InventoryReservationService;
import org.hvtra.iventoryservice.production.dto.request.CancelProductionOrderRequest;
import org.hvtra.iventoryservice.production.dto.request.CreateProductionOrderRequest;
import org.hvtra.iventoryservice.production.dto.response.ProductionMaterialCheckResponse;
import org.hvtra.iventoryservice.production.dto.response.ProductionOrderResponse;
import org.hvtra.iventoryservice.production.mapper.ProductionOrderMapper;
import org.hvtra.iventoryservice.production.repository.ProductionOrderRepository;
import org.hvtra.iventoryservice.production.service.ProductionOrderService;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.hvtra.iventoryservice.shared.exception.ErrorCode;
import org.hvtra.iventoryservice.shared.exception.OutOfStockException;
import org.hvtra.iventoryservice.shared.exception.ResourceNotFoundException;
import org.hvtra.commonservice.common_core.service.BusinessSequenceService;
import org.hvtra.iventoryservice.shared.pagination.PageResponse;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.hvtra.iventoryservice.shared.QuantityFormatter.formatQuantity;

@Slf4j
@Service
@Transactional(readOnly = true)
public class ProductionOrderServiceImpl implements ProductionOrderService {
    @Autowired(required = false)
    private InventoryStockMutationService stockMutationService;

    private static final String SEQUENCE_KEY = "LSX";
    /** Trạng thái lệnh còn chờ sản xuất, được phép giữ chỗ nguyên liệu trước. */
    private static final Set<ProductionOrderStatus> RESERVABLE_STATUSES =
            EnumSet.of(ProductionOrderStatus.DRAFT, ProductionOrderStatus.PENDING_APPROVAL);
    private static final List<InventoryDocumentStatus> OPEN_RECEIPT_STATUSES = List.of(
            InventoryDocumentStatus.PENDING_APPROVAL, InventoryDocumentStatus.APPROVED,
            InventoryDocumentStatus.RECEIVING, InventoryDocumentStatus.PENDING_EXCEPTION_APPROVAL);

    private final ProductionOrderRepository productionOrderRepository;
    private final BusinessSequenceService sequenceService;
    private final InventoryItemRepository itemRepository;
    private final InventoryLocationRepository locationRepository;
    private final InventoryBatchRepository batchRepository;
    private final InventoryBalanceRepository balanceRepository;
    private final InventoryTransactionRepository transactionRepository;
    private final CatalogClient catalogClient;
    private final ProductionOrderMapper mapper;
    private final InventoryReservationService reservationService;
    private final SupplyLeadTimeService supplyLeadTimeService;
    private final IdentityClient identityClient;
    private final AvailabilityQueryRepository availabilityQueries;

    public ProductionOrderServiceImpl(
            ProductionOrderRepository productionOrderRepository,
            BusinessSequenceService sequenceService,
            InventoryItemRepository itemRepository,
            InventoryLocationRepository locationRepository,
            InventoryBatchRepository batchRepository,
            InventoryBalanceRepository balanceRepository,
            InventoryTransactionRepository transactionRepository,
            CatalogClient catalogClient,
            ProductionOrderMapper mapper,
            InventoryReservationService reservationService,
            SupplyLeadTimeService supplyLeadTimeService,
            @Autowired(required = false) IdentityClient identityClient,
            AvailabilityQueryRepository availabilityQueries
    ) {
        this.productionOrderRepository = productionOrderRepository;
        this.sequenceService = sequenceService;
        this.itemRepository = itemRepository;
        this.locationRepository = locationRepository;
        this.batchRepository = batchRepository;
        this.balanceRepository = balanceRepository;
        this.transactionRepository = transactionRepository;
        this.catalogClient = catalogClient;
        this.reservationService = reservationService;
        this.supplyLeadTimeService = supplyLeadTimeService;
        this.mapper = mapper;
        this.identityClient = identityClient;
        this.availabilityQueries = availabilityQueries;
    }


    // =========================================================================
    // 1. QUERY / READ
    // =========================================================================

    @Override
    public Map<ProductionOrderStatus, Long> getStatusCounts() {
        DocumentVisibility scope = DocumentVisibility.current("production:view");
        Map<ProductionOrderStatus, Long> counts = new LinkedHashMap<>();
        for (ProductionOrderStatus status : ProductionOrderStatus.values()) {
            counts.put(status, 0L);
        }
        if (scope.seeAll() || (scope.ownScope() && scope.userId() != null)) {
            productionOrderRepository.findStatusCounts(scope.seeAll(), scope.userId())
                    .forEach(row -> counts.put(row.getStatus(), row.getTotal()));
        }
        return counts;
    }

    public PageResponse<ProductionOrderResponse> findAll(
            ProductionOrderStatus status, UUID productVariantId, String search, Pageable pageable) {
        // Lệnh sản xuất không có bước tiếp nhận/QC nên QC không thuộc phạm vi xem (xem DocumentVisibility)
        DocumentVisibility scope = DocumentVisibility.current("production:view");
        Specification<ProductionOrder> spec = (root, query, cb) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(cb.equal(root.get("isDeleted"), false));
            predicates.add(scope.toPredicate(cb, root.get("createdBy"), null));
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (productVariantId != null) {
                predicates.add(cb.equal(root.get("productVariant").get("referenceId"), productVariantId));
            }
            if (search != null && !search.isBlank()) {
                predicates.add(cb.like(cb.lower(root.get("orderCode")), "%" + search.toLowerCase() + "%"));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        Page<ProductionOrder> page = productionOrderRepository.findAll(spec, pageable);
        Set<UUID> userIds = page.getContent().stream()
                .map(ProductionOrder::getCreatedBy)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<UUID, String> userNames = fetchUserNames(userIds);
        return PageResponse.from(page.map(o -> mapper.toSummaryResponse(o, userNames.get(o.getCreatedBy()))));
    }

    @Override
    public ProductionOrderResponse findById(UUID id) {
        ProductionOrder order = getDocument(id);
        String createByName = fetchUserName(order.getCreatedBy());
        return mapper.toResponse(order, createByName);
    }

    @Override
    @Transactional

    // =========================================================================
    // 2. COMMAND / LIFECYCLE
    // =========================================================================

    public ProductionOrderResponse create(CreateProductionOrderRequest request) {
        return create(request, true);
    }

    @Override
    @Transactional
    public ProductionOrderResponse createDraft(CreateProductionOrderRequest request) {
        return create(request, false);
    }

    //Kiểm tra trước nhu cầu nguyên liệu từ request tạo mới (dựa trên BOM), trả về số cần, số khả dụng, số thiếu và số đang chờ nhập kho
    @Override
    @Transactional(readOnly = true)
    public List<ProductionMaterialCheckResponse> checkMaterials(CreateProductionOrderRequest request) {
        MaterialPlan plan = prepareMaterialPlan(request);
        Map<UUID, InventoryItem> ingredientItemById = new LinkedHashMap<>();
        Map<UUID, BigDecimal> requiredByItem = new LinkedHashMap<>();
        for (CatalogClient.BomItemResponse bomItem : plan.bomItems()) {
            if (bomItem.ingredient() == null) {
                continue;
            }
            InventoryItem ingredientItem = plan.inventoryItemByIngredientId().get(bomItem.ingredient().id());
            if (ingredientItem == null) {
                throw new ResourceNotFoundException("InventoryItem for ingredient", bomItem.ingredient().id());
            }
            ingredientItemById.put(ingredientItem.getId(), ingredientItem);
            requiredByItem.merge(ingredientItem.getId(), computeRequiredQuantityInStockUnit(
                    bomItem, request.plannedQuantity(), ingredientItem, plan.unitById()), BigDecimal::add);
        }
        return buildMaterialChecks(ingredientItemById, requiredByItem);
    }

    // Tương tự checkMaterials, nhưng kiểm tra trên một lệnh sản xuất đã tồn tại (chỉ áp dụng khi lệnh đang ở trạng thái DRAFT hoặc PENDING_APPROVAL).
    @Override
    public List<ProductionMaterialCheckResponse> checkOrderMaterials(UUID id) {
        ProductionOrder order = getDocument(id);
        DocumentVisibility scope = DocumentVisibility.current("production:view");
        if (!scope.seeAll() && !(scope.ownScope() && scope.userId() != null && scope.userId().equals(order.getCreatedBy()))) {
            throw new AccessDeniedException("Không có quyền xem lệnh sản xuất này");
        }
        if (!RESERVABLE_STATUSES.contains(order.getStatus())) {
            return List.of();
        }
        Map<UUID, InventoryItem> ingredientItemById = new LinkedHashMap<>();
        Map<UUID, BigDecimal> requiredByItem = new LinkedHashMap<>();
        for (ProductionOrderLine line : order.getLines()) {
            BigDecimal remaining = calculateRemainingQuantity(line);
            if (remaining.signum() <= 0) {
                continue;
            }
            InventoryItem ingredient = line.getIngredient();
            ingredientItemById.put(ingredient.getId(), ingredient);
            requiredByItem.merge(ingredient.getId(), remaining, BigDecimal::add);
        }
        return buildMaterialChecks(ingredientItemById, requiredByItem);
    }

    //Helper chung cho 2 hàm check... ở trên để tổng hợp tồn khả dụng, các phiếu nhập đang mở và đơn vị tính.
    private List<ProductionMaterialCheckResponse> buildMaterialChecks(
            Map<UUID, InventoryItem> ingredientItemById, Map<UUID, BigDecimal> requiredByItem) {
        if (requiredByItem.isEmpty()) {
            return List.of();
        }

        Map<UUID, BigDecimal> availableByItem = availableForProductionByItem(ingredientItemById.values());
        Map<UUID, List<InventoryDocumentLine>> receiptLinesByItem = availabilityQueries
                .findOpenReceiptLines(requiredByItem.keySet(), OPEN_RECEIPT_STATUSES).stream()
                .collect(Collectors.groupingBy(line -> line.getInventoryItem().getId()));
        List<UUID> unitIds = ingredientItemById.values().stream()
                .map(InventoryItem::getUnitId).filter(Objects::nonNull).distinct().toList();
        Map<UUID, String> unitSymbolById = unitIds.isEmpty() ? Map.of() : catalogClient.getUnitsBatch(unitIds).stream()
                .filter(unit -> unit.id() != null)
                .collect(Collectors.toMap(CatalogClient.UnitResponse::id,
                        unit -> unit.symbol() != null ? unit.symbol() : unit.name(), (a, b) -> a));

        List<ProductionMaterialCheckResponse> result = new ArrayList<>();
        requiredByItem.forEach((itemId, required) -> {
            InventoryItem ingredientItem = ingredientItemById.get(itemId);
            BigDecimal available = availableByItem.getOrDefault(itemId, BigDecimal.ZERO);
            List<InventoryDocumentLine> receiptLines = receiptLinesByItem.getOrDefault(itemId, List.of());
            BigDecimal pendingReceiptQuantity = receiptLines.stream()
                    .map(line -> line.getDocument().getStatus() == InventoryDocumentStatus.PENDING_EXCEPTION_APPROVAL
                            ? line.getAcceptedQuantity()
                            : line.getOrderedQuantity())
                    .filter(Objects::nonNull)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            List<String> pendingReceiptCodes = receiptLines.stream()
                    .map(line -> line.getDocument().getDocumentCode())
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            result.add(new ProductionMaterialCheckResponse(
                    itemId,
                    ingredientItem.getReferenceId(),
                    ingredientItem.getName(),
                    ingredientItem.getUnitId() == null ? null : unitSymbolById.get(ingredientItem.getUnitId()),
                    required,
                    available,
                    required.subtract(available).max(BigDecimal.ZERO),
                    pendingReceiptQuantity,
                    pendingReceiptCodes));
        });
        return result;
    }

    private ProductionOrderResponse create(CreateProductionOrderRequest request, boolean requireMaterialStock) {
        MaterialPlan plan = prepareMaterialPlan(request);
        BigDecimal plannedQuantity = request.plannedQuantity();
        CatalogClient.VariantResponse variant = plan.variant();
        List<CatalogClient.BomItemResponse> bomItems = plan.bomItems();
        InventoryLocation location = plan.location();
        InventoryItem variantItem = plan.variantItem();
        Map<UUID, InventoryItem> inventoryItemByIngredientId = plan.inventoryItemByIngredientId();
        Map<UUID, UnitConversionUtils.UnitNode> unitById = plan.unitById();

        Map<UUID, BigDecimal> availableByItem = requireMaterialStock
                ? availableForProductionByItem(inventoryItemByIngredientId.values())
                : new HashMap<>();
        for (CatalogClient.BomItemResponse bomItem : bomItems) {
            if (!requireMaterialStock || bomItem.ingredient() == null) {
                continue;
            }
            InventoryItem ingredientItem = inventoryItemByIngredientId.get(bomItem.ingredient().id());
            if (ingredientItem == null) {
                throw new ResourceNotFoundException("InventoryItem for ingredient", bomItem.ingredient().id());
            }

            BigDecimal requiredQuantity = computeRequiredQuantityInStockUnit(
                    bomItem, plannedQuantity, ingredientItem, unitById);

            BigDecimal availableStock = availableByItem.getOrDefault(ingredientItem.getId(), BigDecimal.ZERO);
            availableByItem.put(ingredientItem.getId(), availableStock.subtract(requiredQuantity));
            if (availableStock.compareTo(requiredQuantity) < 0) {
                throw new OutOfStockException(
                        "Không đủ tồn kho nguyên liệu \"" + formatIngredientLabel(ingredientItem)
                                + "\": cần " + formatQuantity(requiredQuantity)
                                + " nhưng chỉ có " + formatQuantity(availableStock));
            }
        }

        ProductionOrder order = new ProductionOrder();
        order.setOrderCode(generateDocumentCode());
        order.setProductVariant(variantItem);
        order.setPlannedQuantity(plannedQuantity);
        order.setUnitId(variant.unitId());
        order.setLocationId(location.getId());
        order.setNote(request.note());
        order.setStatus(ProductionOrderStatus.DRAFT);
        order.setExpectedCompletionDate(Instant.now().plus(1, ChronoUnit.DAYS));
        UUID currentUserId = getCurrentUserId();
        if (currentUserId != null) {
            order.setCreatedBy(currentUserId);
        }

        for (CatalogClient.BomItemResponse bomItem : bomItems) {
            if (bomItem.ingredient() == null) {
                continue;
            }
            InventoryItem ingredientItem = inventoryItemByIngredientId.get(bomItem.ingredient().id());
            if (ingredientItem == null) {
                throw new ResourceNotFoundException("InventoryItem for ingredient", bomItem.ingredient().id());
            }

            BigDecimal wasteRate = bomItem.wasteRate() != null ? bomItem.wasteRate() : BigDecimal.ZERO;
            BigDecimal requiredQuantity = computeRequiredQuantityInStockUnit(
                    bomItem, plannedQuantity, ingredientItem, unitById);

            ProductionOrderLine line = new ProductionOrderLine();
            line.setIngredient(ingredientItem);
            line.setRequiredQuantity(requiredQuantity);
            line.setUnitId(ingredientItem.getUnitId() != null
                    ? ingredientItem.getUnitId()
                    : (bomItem.unit() != null ? bomItem.unit().id() : null));
            line.setWasteRate(wasteRate);
            order.addLine(line);
        }

        ProductionOrder saved = productionOrderRepository.save(order);
        String createByName = fetchUserName(saved.getCreatedBy());
        return mapper.toResponse(saved, createByName);
    }


    @Override
    @Transactional
    public ProductionOrderResponse submit(UUID id) {
        ProductionOrder order = lockAndGetDocument(id);
        requireStatus(order, ProductionOrderStatus.DRAFT);
        if (order.getLines().isEmpty()) {
            throw new BadRequestException("Lệnh sản xuất chưa có dòng nguyên liệu nào");
        }
        order.setSubmittedBy(getCurrentUserId());
        order.setSubmittedAt(Instant.now());

        // Quản lý hoặc Admin: không cần duyệt, tự động phê duyệt và xuất kho/nhập kho ngay
        if (isManagerOrAdmin()) {
            return executeApprove(order);
        }
        // Nhân viên kho: giữ chỗ nguyên liệu (FEFO) và chuyển sang trạng thái PENDING_APPROVAL chờ Quản lý/Admin duyệt.
        // Dòng đã được khóa trước cho đơn chờ hàng (reserveMaterialsForSourceOrder) không bị giữ chỗ lần hai.
        reserveMaterials(order, true);
        validateSourceOrderMaterials(order);
        reservationService.syncProductionMaterialPending(order);
        order.setStatus(ProductionOrderStatus.PENDING_APPROVAL);
        ProductionOrder saved = productionOrderRepository.save(order);
        String createByName = fetchUserName(saved.getCreatedBy());
        return mapper.toResponse(saved, createByName);
    }

    //Dành cho lệnh sản xuất gắn với đơn bán chờ hàng
    @Override
    @Transactional
    public boolean reserveMaterialsForSourceOrder(UUID productionOrderId) {
        ProductionOrder order = lockAndGetDocument(productionOrderId);

        if (order.getSourceOrderId() == null
                || !RESERVABLE_STATUSES.contains(order.getStatus())) {
            return false;
        }

        if (order.getLines().isEmpty()) {
            throw new BadRequestException("Lệnh sản xuất chưa có dòng nguyên liệu nào");
        }
        boolean fullyReserved = reserveMaterials(order, false);
        reservationService.syncProductionMaterialPending(order);
        if (fullyReserved && order.getStatus() == ProductionOrderStatus.DRAFT) {
            validateSourceOrderMaterials(order);
            order.setSubmittedAt(Instant.now());
            order.setSubmittedBy(getCurrentUserId());
            order.setStatus(ProductionOrderStatus.PENDING_APPROVAL);
        }
        productionOrderRepository.save(order);
        return fullyReserved;
    }

    @Override
    @Transactional
    public ProductionOrderResponse approve(UUID id) {
        if (!isManagerOrAdmin()) {
            throw new AccessDeniedException("Chỉ Quản lý hoặc Admin mới có quyền duyệt lệnh sản xuất");
        }
        ProductionOrder order = lockAndGetDocument(id);
        if (order.getStatus() != ProductionOrderStatus.PENDING_APPROVAL && order.getStatus() != ProductionOrderStatus.DRAFT) {
            throw new BadRequestException(
                    "Lệnh sản xuất phải ở trạng thái DRAFT hoặc PENDING_APPROVAL (hiện tại: " + order.getStatus() + ")");
        }
        return executeApprove(order);
    }

    @Override
    @Transactional
    public ProductionOrderResponse reject(UUID id) {
        if (!isManagerOrAdmin()) {
            throw new AccessDeniedException("Chỉ Quản lý hoặc Admin mới có quyền từ chối lệnh sản xuất");
        }
        ProductionOrder order = lockAndGetDocument(id);
        requireStatus(order, ProductionOrderStatus.PENDING_APPROVAL);

        releaseReservedMaterials(order);
        order.setStatus(ProductionOrderStatus.REJECTED);
        order.setRejectedBy(getCurrentUserId());
        order.setRejectedAt(Instant.now());
        ProductionOrder saved = productionOrderRepository.save(order);
        String createByName = fetchUserName(saved.getCreatedBy());
        return mapper.toResponse(saved, createByName);
    }


    @Override
    @Transactional
    public ProductionOrderResponse cancel(UUID id, CancelProductionOrderRequest request) {
        ProductionOrder order = lockAndGetDocument(id);
        if (order.getStatus() != ProductionOrderStatus.DRAFT && order.getStatus() != ProductionOrderStatus.PENDING_APPROVAL) {
            throw new BadRequestException(
                    "Lệnh sản xuất phải ở trạng thái DRAFT hoặc PENDING_APPROVAL (hiện tại: " + order.getStatus() + ")");
        }

        // Check creator/submitter == currentUser (chỉ người tạo mới được quyền hủy)
        UUID currentUserId = getCurrentUserId();
        boolean isCreator = currentUserId != null && (currentUserId.equals(order.getCreatedBy()) || currentUserId.equals(order.getSubmittedBy()));
        if (!isCreator) {
            throw new BadRequestException("Chỉ người tạo mới có quyền hủy lệnh sản xuất");
        }

        releaseReservedMaterials(order);
        order.setStatus(ProductionOrderStatus.CANCELLED);
        order.setCancelledBy(currentUserId);
        order.setCancelledAt(Instant.now());
        order.setCancelReason(request.reason());
        ProductionOrder saved = productionOrderRepository.save(order);
        String createByName = fetchUserName(saved.getCreatedBy());
        return mapper.toResponse(saved, createByName);
    }

    @Override
    @Transactional
    public void delete(UUID id) {
        productionOrderRepository.findByIdForUpdate(id);
        ProductionOrder order = productionOrderRepository.findByIdAndIsDeletedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("ProductionOrder", id));

        UUID currentUserId = getCurrentUserId();
        if (!SecurityUtils.hasRole(Role.MANAGER) && (currentUserId == null || !currentUserId.equals(order.getCreatedBy()))) {
            throw ErrorCode.INVENTORY_DOCUMENT_DELETE_FORBIDDEN.exception();
        }

        if (order.getStatus() != ProductionOrderStatus.DRAFT
                && order.getStatus() != ProductionOrderStatus.CANCELLED) {
            throw ErrorCode.INVENTORY_DOCUMENT_NOT_DELETABLE.exception();
        }

        // Lệnh nháp của đơn chờ hàng có thể đang giữ chỗ nguyên liệu: xóa lệnh thì phải trả lại.
        releaseReservedMaterials(order);
        order.setIsDeleted(true);
        productionOrderRepository.save(order);
    }


    // =========================================================================
    // 3. INTERNAL WORKFLOW & STOCK HELPERS
    // =========================================================================

    /** Lệnh chờ hàng giữ từng phần theo FEFO. Gửi duyệt thủ công yêu cầu đủ mọi nguyên liệu. */
    private boolean reserveMaterials(ProductionOrder order, boolean failWhenShort) {
        List<ProductionOrderLine> pending = order.getLines().stream()
                .filter(line -> line.getRequiredQuantity() != null)
                .filter(line -> calculateRemainingQuantity(line).signum() > 0)
                .toList();
        if (pending.isEmpty()) {
            return true;
        }
        Map<UUID, BigDecimal> requiredByIngredient = new LinkedHashMap<>();
        Map<UUID, InventoryItem> ingredientById = new HashMap<>();
        for (ProductionOrderLine line : pending) {
            UUID ingredientId = line.getIngredient().getId();

            requiredByIngredient.merge(
                    ingredientId,
                    calculateRemainingQuantity(line),
                    BigDecimal::add
            );

            ingredientById.putIfAbsent(ingredientId, line.getIngredient());
        }
        List<UUID> ingredientIds = List.copyOf(requiredByIngredient.keySet());

        // Khóa (SELECT ... FOR UPDATE) các balance ứng viên trước khi đọc tồn khả dụng: hai lệnh không giữ trùng.
        Map<UUID, List<InventoryBatch>> candidatesByItem = batchRepository
                .findFefoCandidatesByItemIds(ingredientIds, InventoryBatchStatus.AVAILABLE)
                .stream()
                .collect(Collectors.groupingBy(b -> b.getInventoryItem().getId()));
        List<UUID> candidateBatchIds = candidatesByItem.values().stream()
                .flatMap(List::stream)
                .map(InventoryBatch::getId)
                .distinct()
                .toList();
        Map<UUID, List<InventoryBalance>> balancesByBatchId = loadBalancesByBatchIdForUpdate(candidateBatchIds);

        UUID preferredVariantId = order.getSourceOrderId() == null ? null : order.getProductVariant().getReferenceId();
        if (order.getSourceOrderId() != null) {
            balancesByBatchId = balancesByBatchId.values().stream().flatMap(List::stream)
                    .filter(b -> order.getLocationId().equals(b.getLocation().getId()))
                    .collect(Collectors.groupingBy(b -> b.getInventoryBatch().getId()));
        }
        MaterialHolds pool = materialPool(balancesByBatchId.values().stream().flatMap(List::stream).toList(), true);
        if (preferredVariantId != null) {
            // Giữ thứ tự tạo trong từng nhóm. transferSalesHold đọc chính danh sách này.
            pool.sales().values().forEach(sales -> sales.sort(Comparator.comparing(
                    a -> !preferredVariantId.equals(a.getReservation().getProductVariantId()))));
        }
        for (Map.Entry<UUID, BigDecimal> need : requiredByIngredient.entrySet()) {
            BigDecimal available = candidates(candidatesByItem.getOrDefault(need.getKey(), List.of()), balancesByBatchId)
                    .stream().map(balance -> availableForProduction(pool, balance)).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (available.compareTo(need.getValue()) < 0) {
                String message = "Không đủ tồn kho nguyên liệu \"" + formatIngredientLabel(ingredientById.get(need.getKey()))
                        + "\": cần " + formatQuantity(need.getValue())
                        + " nhưng chỉ có " + formatQuantity(available);
                if (failWhenShort) {
                    throw new OutOfStockException(message);
                }
                log.info("Production order {} keeps waiting for materials: {}", order.getOrderCode(), message);
            }
        }

        boolean fullyReserved = true;

        for (ProductionOrderLine line : pending) {
            BigDecimal remaining = calculateRemainingQuantity(line);
            BigDecimal lineReserved = line.getRequiredQuantity().subtract(remaining);

            var stock = candidates(
                    candidatesByItem.getOrDefault(line.getIngredient().getId(), List.of()),
                    balancesByBatchId);

            for (var entry : allocateMaterials(pool, stock, remaining, preferredVariantId).entrySet()) {
                InventoryBalance balance = entry.getKey();
                InventoryBatch batch = balance.getInventoryBatch();
                BigDecimal take = entry.getValue().total();

                balance.setQuantityReserved(
                        balance.getQuantityReserved().add(entry.getValue().fromFree()));
                saveBalance(balance);

                ProductionOrderBatchAllocation allocation = line.getAllocations().stream()
                        .filter(a -> a.getInventoryBatch().getId().equals(batch.getId()))
                        .findFirst()
                        .orElse(null);

                if (allocation == null) {
                    allocation = new ProductionOrderBatchAllocation();
                    allocation.setInventoryBatch(batch);
                    allocation.setLocationId(balance.getLocation().getId());
                    allocation.setReservedQuantity(BigDecimal.ZERO);
                    allocation.setConsumedQuantity(BigDecimal.ZERO);
                    allocation.setStatus(ReservationStatus.RESERVED);
                    line.addAllocation(allocation);
                } else if (allocation.getStatus() != ReservationStatus.RESERVED
                        || !Objects.equals(allocation.getLocationId(), balance.getLocation().getId())) {
                    throw new BadRequestException("Phân bổ nguyên liệu không khớp với lô đang giữ");
                }

                allocation.setReservedQuantity(
                        allocation.getReservedQuantity().add(take));

                transferSalesHold(pool, balance, entry.getValue().fromSales(), allocation, order.getSourceOrderId() != null);

                lineReserved = lineReserved.add(take);
                remaining = remaining.subtract(take);
            }

            line.setReservedQuantity(lineReserved);
            if (remaining.signum() > 0) {
                if (failWhenShort) {
                    throw new OutOfStockException(
                            "Không đủ tồn kho nguyên liệu \"" + formatIngredientLabel(line.getIngredient())
                                    + "\": còn thiếu " + formatQuantity(remaining));
                }
                fullyReserved = false;
            }
        }
        return fullyReserved;
    }

    // Tính lượng nguyên liệu còn thiếu chưa được giữ chỗ trên một dòng lệnh (required - reserved).
    private BigDecimal calculateRemainingQuantity(ProductionOrderLine line) {
        BigDecimal reserved = line.getAllocations().stream()
                .filter(a -> a.getStatus() == ReservationStatus.RESERVED)
                .map(ProductionOrderBatchAllocation::getReservedQuantity)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        return line.getRequiredQuantity()
                .subtract(reserved)
                .max(BigDecimal.ZERO);
    }

    //Gom danh sách InventoryBalance tương ứng với danh sách InventoryBatch ứng viên.
    private static List<InventoryBalance> candidates(List<InventoryBatch> batches,
                                                       Map<UUID, List<InventoryBalance>> byBatch) {
        return batches.stream().flatMap(batch -> byBatch.getOrDefault(batch.getId(), List.of()).stream()).toList();
    }

    private record MaterialTake(BigDecimal fromSales, BigDecimal fromFree) {
        BigDecimal total() {
            return fromSales.add(fromFree);
        }
    }

    private record BatchLocation(UUID batch, UUID location) {}

    private record MaterialHolds(Map<BatchLocation, List<InventoryReservationBatchAllocation>> sales) {}

    private BatchLocation key(InventoryBalance balance) {
        return new BatchLocation(balance.getInventoryBatch().getId(), balance.getLocation().getId());
    }

    // Tính số lượng tồn kho đang được giữ bởi đơn bán hàng (SALE) mà lệnh sản xuất có thể "mượn/chuyển đổi" sang để sản xuất.
    private BigDecimal reusable(MaterialHolds holds, InventoryBalance balance) {
        BatchLocation key = key(balance);
        BigDecimal reserved = balance.getQuantityReserved();
        if (reserved == null || reserved.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        if (balance.getQuantityOnHand().subtract(balance.getQuantityBlocked()).compareTo(reserved) < 0) {
            throw new BadRequestException("Tồn kho nguyên liệu không đủ cho số lượng đã giữ chỗ");
        }
        BigDecimal fromSales = holds.sales().getOrDefault(key, List.of()).stream()
                .map(InventoryReservationBatchAllocation::getQuantity).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (fromSales.compareTo(reserved) > 0) {
            throw new BadRequestException("Lượng giữ chỗ bán hàng vượt tổng giữ chỗ của lô nguyên liệu");
        }
        return fromSales;
    }

    private BigDecimal availableForProduction(MaterialHolds holds, InventoryBalance balance) {
        return balance.getAvailableQuantity().add(reusable(holds, balance));
    }

    // Thuật toán phân bổ từng lô tồn kho (ưu tiên lấy từ giữ chỗ SALE cùng sản phẩm hoặc tất cả SALE trước, sau đó mới lấy từ tồn tự do).
    private Map<InventoryBalance, MaterialTake> allocateMaterials(
            MaterialHolds holds, List<InventoryBalance> balances, BigDecimal required, UUID preferredVariantId) {
        Map<InventoryBalance, MaterialTake> result = new LinkedHashMap<>();
        // Lệnh thường lấy mọi SALE trước. Đơn chờ hàng chỉ ưu tiên SALE cùng sản phẩm.
        BigDecimal left = takeSalesMaterials(holds, balances, required, preferredVariantId, result);
        for (var balance : balances) {
            if (left.signum() <= 0) break;
            BigDecimal take = balance.getAvailableQuantity().min(left);
            if (take.signum() <= 0) continue;
            MaterialTake prior = result.get(balance);
            result.put(balance, new MaterialTake(prior == null ? BigDecimal.ZERO : prior.fromSales(), take));
            left = left.subtract(take);
        }
        if (preferredVariantId != null && left.signum() > 0) {
            takeSalesMaterials(holds, balances, left, null, result);
        }
        return result;
    }

    private BigDecimal takeSalesMaterials(MaterialHolds holds, List<InventoryBalance> balances,
                                         BigDecimal left, UUID variantId, Map<InventoryBalance, MaterialTake> result) {
        for (var balance : balances) {
            if (left.signum() <= 0) break;
            BigDecimal available = reusable(holds, balance);
            if (available.signum() <= 0) continue;
            if (variantId != null) {
                available = holds.sales().get(key(balance)).stream()
                        .filter(a -> variantId.equals(a.getReservation().getProductVariantId()))
                        .map(InventoryReservationBatchAllocation::getQuantity)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
            }
            MaterialTake prior = result.getOrDefault(balance, new MaterialTake(BigDecimal.ZERO, BigDecimal.ZERO));
            BigDecimal take = available.subtract(prior.fromSales()).min(left);
            if (take.signum() <= 0) continue;
            result.put(balance, new MaterialTake(prior.fromSales().add(take), prior.fromFree()));
            left = left.subtract(take);
        }
        return left;
    }

    //Nguyên liệu trong kho đang bị bộ phận Bán hàng giữ chỗ trước (cho đơn chờ hàng hoặc bán lẻ nguyên liệu), nhưng bây giờ Xưởng sản xuất cần lấy chính
    // lô nguyên liệu đó để sản xuất thành phẩm. Thay vì báo hết hàng, hệ thống sẽ chuyển quyền giữ chỗ từ 'Đơn bán hàng' sang 'Lệnh sản xuất'.
    private void transferSalesHold(MaterialHolds holds, InventoryBalance balance, BigDecimal quantity,
                                   ProductionOrderBatchAllocation target, boolean forSourceOrder) {
        if (quantity.signum() <= 0) return;
        BigDecimal left = quantity;
        for (var allocation : holds.sales().get(key(balance))) {
            if (left.signum() <= 0) break;
            BigDecimal take = allocation.getQuantity().min(left);
            if (take.signum() <= 0) continue;
            var claim = allocation.getReservation();
            if (!balance.getInventoryItem().getId().equals(claim.getEffectiveInventoryItem().getId())
                    || claim.getQuantity().compareTo(take) < 0) {
                throw new BadRequestException("Dữ liệu giữ chỗ nguyên liệu không khớp với lô tồn kho");
            }
            var link = target.getReservationAllocations().stream()
                    .filter(l -> l.getReservationAllocation() == allocation || (allocation.getId() != null
                            && allocation.getId().equals(l.getReservationAllocation().getId())))
                    .findFirst().orElse(null);
            if (link == null) {
                link = new ProductionOrderReservationAllocation();
                link.setReservationAllocation(allocation);
                link.setQuantity(take);
                target.addReservationAllocation(link);
            } else {
                link.setQuantity(link.getQuantity().add(take));
            }
            allocation.setQuantity(allocation.getQuantity().subtract(take));
            claim.setQuantity(claim.getQuantity().subtract(take));
            if (forSourceOrder) {
                claim.setQuantityPending(claim.getQuantityPending().add(take));
            }
            if (allocation.getQuantity().signum() == 0) allocation.setStatus(ReservationStatus.RELEASED);
            if (claim.getQuantity().signum() == 0 && claim.getQuantityPending().signum() == 0) {
                claim.setStatus(ReservationStatus.RELEASED);
            }
            left = left.subtract(take);
        }
        if (left.signum() != 0) {
            throw new BadRequestException("Không đủ giữ chỗ bán hàng để chuyển sang sản xuất");
        }
    }

    //Nạp danh sách các giữ chỗ SALE đang chiếm trên các lô nguyên liệu (có tùy chọn khóa FOR UPDATE).
    private MaterialHolds materialPool(List<InventoryBalance> balances, boolean lock) {
        List<UUID> ids = balances.stream().filter(b -> b.getQuantityReserved() != null && b.getQuantityReserved().signum() > 0)
                .map(b -> b.getInventoryBatch().getId()).distinct().sorted().toList();
        if (ids.isEmpty()) {
            return new MaterialHolds(Map.of());
        }
        List<InventoryReservationBatchAllocation> reservations = lock
                ? productionOrderRepository.findReservedSalesMaterialsByBatchIdsForUpdate(ids)
                : productionOrderRepository.findReservedSalesMaterialsByBatchIds(ids);
        return new MaterialHolds(reservations.stream().collect(Collectors.groupingBy(allocation ->
                new BatchLocation(allocation.getInventoryBatch().getId(), allocation.getReservation().getLocation().getId()))));
    }

    //Nhả toàn bộ giữ chỗ của lệnh sản xuất khi reject/cancel/delete, đồng thời trả lại tồn kho khả dụng cho lô.
    private void releaseReservedMaterials(ProductionOrder order) {
        if (order.getSourceOrderId() != null
                && RESERVABLE_STATUSES.contains(order.getStatus())) {
            reservationService.releaseProductionMaterialPending(order);
        }
        List<UUID> ids = order.getLines().stream()
                .filter(line -> line.getAllocations() != null)
                .flatMap(line -> line.getAllocations().stream())
                .filter(a -> a.getStatus() == ReservationStatus.RESERVED)
                .map(ProductionOrderBatchAllocation::getId).toList();
        if (ids.isEmpty()) return;

        Map<UUID, List<ProductionOrderReservationAllocation>> sources = productionOrderRepository
                .findRestorableAllocationsByProductionAllocationIdsForUpdate(ids).stream()
                .collect(Collectors.groupingBy(link -> link.getProductionAllocation().getId()));
        for (ProductionOrderLine line : order.getLines()) {
            if (line.getAllocations() == null) continue;
            for (ProductionOrderBatchAllocation allocation : line.getAllocations()) {
                if (allocation.getStatus() != ReservationStatus.RESERVED) continue;
                UUID batchId = allocation.getInventoryBatch().getId();
                UUID locationId = allocation.getLocationId();
                InventoryBalance balance = (locationId != null
                        ? balanceRepository.findForUpdateByBatchId(batchId, locationId)
                        : balanceRepository.findForUpdateByBatchId(batchId).stream().findFirst())
                        .orElseThrow(() -> new ResourceNotFoundException("InventoryBalance for batch", batchId));
                BigDecimal reserved = allocation.getReservedQuantity();
                BigDecimal restored = restoreSalesHolds(balance, sources.getOrDefault(allocation.getId(), List.of()), order.getSourceOrderId() != null);
                if (restored.compareTo(reserved) > 0 || balance.getQuantityReserved().compareTo(reserved) < 0) {
                    throw new BadRequestException("Số lượng giữ chỗ không khớp với lệnh sản xuất");
                }
                // Phần chuyển lại cho đơn bán vẫn nằm trong tổng giữ chỗ của lô.
                balance.setQuantityReserved(balance.getQuantityReserved().subtract(reserved).add(restored));
                saveBalance(balance);
                allocation.setStatus(ReservationStatus.RELEASED);
            }
            line.setReservedQuantity(BigDecimal.ZERO);
        }
    }

    //Khôi phục lại phần giữ chỗ đã từng "mượn" từ đơn bán hàng khi lệnh sản xuất bị hủy/từ chối
    private BigDecimal restoreSalesHolds(InventoryBalance balance, List<ProductionOrderReservationAllocation> links, boolean forSourceOrder) {
        BigDecimal restored = BigDecimal.ZERO;
        for (var link : links) {
            var source = link.getReservationAllocation();
            var claim = source.getReservation();
            if (claim.isReleasedByOrder()
                    || (claim.getStatus() != ReservationStatus.RESERVED && claim.getStatus() != ReservationStatus.RELEASED)
                    || (source.getStatus() != ReservationStatus.RESERVED && source.getStatus() != ReservationStatus.RELEASED)
                    || (claim.getExpiresAt() != null && !claim.getExpiresAt().isAfter(Instant.now()))) {
                continue;
            }
            if (!balance.getInventoryBatch().getId().equals(source.getInventoryBatch().getId())
                    || !balance.getLocation().getId().equals(claim.getLocation().getId())
                    || !balance.getInventoryItem().getId().equals(claim.getEffectiveInventoryItem().getId())
                    || link.getQuantity().signum() <= 0) {
                throw new BadRequestException("Nguồn giữ chỗ không khớp với lô nguyên liệu sản xuất");
            }
            BigDecimal restore = link.getQuantity();

            if (forSourceOrder) {
                restore = restore.min(claim.getQuantityPending());

                if (restore.signum() <= 0) {
                    continue;
                }

                claim.setQuantityPending(
                        claim.getQuantityPending().subtract(restore));
            }

            source.setQuantity(source.getQuantity().add(restore));
            source.setStatus(ReservationStatus.RESERVED);

            claim.setQuantity(claim.getQuantity().add(restore));
            claim.setStatus(ReservationStatus.RESERVED);

            restored = restored.add(restore);
        }
        return restored;
    }

    // Kiểm tra chặt chẽ với lệnh của đơn chờ hàng rằng lượng đã giữ chỗ phải khớp chính xác 100% với định mức (reserved == required).
    private void validateSourceOrderMaterials(ProductionOrder order) {
        if (order.getSourceOrderId() == null) {
            return;
        }

        if (order.getLines().isEmpty()) {
            throw new BadRequestException("Lệnh sản xuất chưa có dòng nguyên liệu nào");
        }

        for (ProductionOrderLine line : order.getLines()) {
            BigDecimal reserved = line.getAllocations().stream()
                    .filter(a -> a.getStatus() == ReservationStatus.RESERVED)
                    .map(ProductionOrderBatchAllocation::getReservedQuantity)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);

            BigDecimal required = line.getRequiredQuantity();

            if (reserved.compareTo(required) < 0) {
                throw new OutOfStockException(
                        "Nguyên liệu \"" + formatIngredientLabel(line.getIngredient())
                                + "\" cần " + formatQuantity(required)
                                + " nhưng mới giữ được " + formatQuantity(reserved));
            }

            if (reserved.compareTo(required) > 0) {
                throw new BadRequestException(
                        "Số lượng nguyên liệu giữ chỗ vượt định mức sản xuất");
            }
        }
    }

    private ProductionOrderResponse executeApprove(ProductionOrder order) {
        validateSourceOrderMaterials(order);
        InventoryLocation location = locationRepository.findById(order.getLocationId())
                .orElseThrow(() -> new ResourceNotFoundException("InventoryLocation", order.getLocationId()));
        UUID branchId = location.getBranchId();

        InventoryTransaction ingredientTransaction = new InventoryTransaction();
        ingredientTransaction.setTransactionCode(generateTransactionCode());
        ingredientTransaction.setType(InventoryTransactionType.PRODUCTION_ISSUE);
        ingredientTransaction.setReferenceType(InventoryReferenceType.PRODUCTION_ORDER);
        ingredientTransaction.setReferenceId(order.getId().toString());
        ingredientTransaction.setBranchId(branchId != null ? branchId : location.getId());


        List<UUID> unallocatedIngredientIds = order.getLines().stream()
                .filter(l -> l.getAllocations() == null || l.getAllocations().stream()
                        .noneMatch(a -> a.getStatus() == ReservationStatus.RESERVED))
                .map(l -> l.getIngredient().getId())
                .distinct()
                .toList();
        Map<UUID, List<InventoryBatch>> candidatesByItem = unallocatedIngredientIds.isEmpty()
                ? Map.of()
                : batchRepository.findFefoCandidatesByItemIds(unallocatedIngredientIds, InventoryBatchStatus.AVAILABLE)
                        .stream()
                        .collect(Collectors.groupingBy(b -> b.getInventoryItem().getId()));
        List<UUID> batchIdsToLock = new ArrayList<>();
        for (ProductionOrderLine line : order.getLines()) {
            if (line.getAllocations() != null) {
                for (ProductionOrderBatchAllocation alloc : line.getAllocations()) {
                    if (alloc.getStatus() == ReservationStatus.RESERVED) {
                        batchIdsToLock.add(alloc.getInventoryBatch().getId());
                    }
                }
            }
        }
        candidatesByItem.values().stream()
                .flatMap(List::stream)
                .map(InventoryBatch::getId)
                .forEach(batchIdsToLock::add);
        Map<UUID, List<InventoryBalance>> lockedBalancesByBatchId = loadBalancesByBatchIdForUpdate(
                batchIdsToLock.stream().distinct().toList());

        MaterialHolds pool = materialPool(candidatesByItem.values().stream()
                .flatMap(batches -> candidates(batches, lockedBalancesByBatchId).stream()).toList(), true);

        for (ProductionOrderLine line : order.getLines()) {
            BigDecimal remaining = line.getRequiredQuantity();

            List<ProductionOrderBatchAllocation> existingAllocations = line.getAllocations() != null
                    ? line.getAllocations().stream()
                            .filter(a -> a.getStatus() == ReservationStatus.RESERVED)
                            .toList()
                    : List.of();

            if (!existingAllocations.isEmpty()) {
                // Trường hợp đã giữ chỗ lúc gửi duyệt: tiêu thụ các lô đã giữ chỗ
                for (ProductionOrderBatchAllocation allocation : existingAllocations) {
                    BigDecimal take = allocation.getReservedQuantity();
                    UUID locId = allocation.getLocationId();
                    List<InventoryBalance> batchBalances = lockedBalancesByBatchId.getOrDefault(
                            allocation.getInventoryBatch().getId(), List.of());
                    InventoryBalance balance = (locId != null
                            ? batchBalances.stream().filter(b -> locId.equals(b.getLocation().getId())).findFirst()
                            : batchBalances.stream().findFirst())
                            .orElseThrow(() -> new ResourceNotFoundException("InventoryBalance for batch", allocation.getInventoryBatch().getId()));

                    BigDecimal beforeQuantity = balance.getQuantityOnHand();
                    BigDecimal afterQuantity = beforeQuantity.subtract(take);
                    balance.setQuantityOnHand(afterQuantity);
                    BigDecimal newReserved = balance.getQuantityReserved().subtract(take);
                    if (newReserved.signum() < 0 || afterQuantity.subtract(balance.getQuantityBlocked()).compareTo(newReserved) < 0) {
                        throw new BadRequestException("Tồn kho không khớp với nguyên liệu đã giữ cho lệnh sản xuất");
                    }
                    balance.setQuantityReserved(newReserved);
                    saveBalance(balance);

                    allocation.setConsumedQuantity(take);
                    allocation.setStatus(ReservationStatus.CONFIRMED);
                    line.setConsumedQuantity(line.getConsumedQuantity().add(take));

                    InventoryTransactionLine transLine = new InventoryTransactionLine();
                    transLine.setInventoryItem(line.getIngredient());
                    transLine.setLocation(balance.getLocation());
                    transLine.setQuantity(take.negate());
                    transLine.setBeforeQuantity(beforeQuantity);
                    transLine.setAfterQuantity(afterQuantity);

                    InventoryTransactionBatchAllocation transAlloc = new InventoryTransactionBatchAllocation();
                    transAlloc.setInventoryBatch(allocation.getInventoryBatch());
                    transAlloc.setQuantity(take.negate());
                    transAlloc.setBeforeBatchQuantity(beforeQuantity);
                    transAlloc.setAfterBatchQuantity(afterQuantity);
                    transLine.addBatchAllocation(transAlloc);

                    ingredientTransaction.addLine(transLine);
                }
            } else {
                var stock = candidates(candidatesByItem.getOrDefault(line.getIngredient().getId(), List.of()),
                        lockedBalancesByBatchId);
                for (var entry : allocateMaterials(pool, stock, remaining, null).entrySet()) {
                    InventoryBalance balance = entry.getKey();
                    InventoryBatch batch = balance.getInventoryBatch();
                    BigDecimal take = entry.getValue().total();
                    balance.setQuantityReserved(balance.getQuantityReserved().subtract(entry.getValue().fromSales()));
                    BigDecimal beforeQuantity = balance.getQuantityOnHand();
                    BigDecimal afterQuantity = beforeQuantity.subtract(take);
                    balance.setQuantityOnHand(afterQuantity);
                    saveBalance(balance);

                    ProductionOrderBatchAllocation allocation = new ProductionOrderBatchAllocation();
                    allocation.setInventoryBatch(batch);
                    allocation.setLocationId(balance.getLocation().getId());
                    allocation.setReservedQuantity(take);
                    allocation.setConsumedQuantity(take);
                    allocation.setStatus(ReservationStatus.CONFIRMED);
                    transferSalesHold(pool, balance, entry.getValue().fromSales(), allocation, order.getSourceOrderId() != null);
                    line.addAllocation(allocation);
                    line.setReservedQuantity(line.getReservedQuantity().add(take));
                    line.setConsumedQuantity(line.getConsumedQuantity().add(take));

                    // Create transaction line for ingredient deduction
                    InventoryTransactionLine transLine = new InventoryTransactionLine();
                    transLine.setInventoryItem(line.getIngredient());
                    transLine.setLocation(balance.getLocation());
                    transLine.setQuantity(take.negate());
                    transLine.setBeforeQuantity(beforeQuantity);
                    transLine.setAfterQuantity(afterQuantity);

                    InventoryTransactionBatchAllocation transAlloc = new InventoryTransactionBatchAllocation();
                    transAlloc.setInventoryBatch(batch);
                    transAlloc.setQuantity(take.negate());
                    transAlloc.setBeforeBatchQuantity(beforeQuantity);
                    transAlloc.setAfterBatchQuantity(afterQuantity);
                    transLine.addBatchAllocation(transAlloc);

                    ingredientTransaction.addLine(transLine);
                    remaining = remaining.subtract(take);
                }

                if (remaining.compareTo(BigDecimal.ZERO) > 0) {
                    throw new OutOfStockException(
                            "Không đủ tồn kho nguyên liệu \"" + formatIngredientLabel(line.getIngredient())
                                    + "\": còn thiếu " + formatQuantity(remaining));
                }
            }
        }

        transactionRepository.save(ingredientTransaction);

        // Add finished product to stock (plannedQuantity)
        InventoryItem outputItem = itemRepository
                .findByReferenceIdAndItemType(order.getProductVariant().getReferenceId(), InventoryItemType.PRODUCT_VARIANT)
                .orElseThrow(() -> new ResourceNotFoundException("InventoryItem for product variant", order.getProductVariant().getReferenceId()));

        String batchCode = order.getOrderCode() + "-TP";
        InventoryBatch finishedBatch = batchRepository.findByInventoryItemIdAndBatchCode(outputItem.getId(), batchCode)
                .orElseGet(() -> {
                    InventoryBatch newBatch = new InventoryBatch();
                    newBatch.setInventoryItem(outputItem);
                    newBatch.setBatchCode(batchCode);
                    LocalDate manufactureDate = LocalDate.now();
                    newBatch.setManufactureDate(manufactureDate);
                    newBatch.setExpiryDate(manufactureDate.plusYears(1));
                    newBatch.setStatus(InventoryBatchStatus.AVAILABLE);
                    newBatch.setSourceType(InventoryReferenceType.PRODUCTION_ORDER);
                    newBatch.setSourceReferenceId(order.getId().toString());
                    newBatch.setReceivedAt(Instant.now());
                    return batchRepository.save(newBatch);
                });

        InventoryBalance finishedBalance = balanceRepository.findForUpdateByBatchId(finishedBatch.getId(), location.getId())
                .orElseGet(() -> {
                    InventoryBalance newBalance = new InventoryBalance();
                    newBalance.setInventoryItem(outputItem);
                    newBalance.setInventoryBatch(finishedBatch);
                    newBalance.setLocation(location);
                    newBalance.setQuantityOnHand(BigDecimal.ZERO);
                    newBalance.setQuantityReserved(BigDecimal.ZERO);
                    newBalance.setQuantityBlocked(BigDecimal.ZERO);
                    return newBalance;
                });

        BigDecimal beforeProductQuantity = finishedBalance.getQuantityOnHand();
        BigDecimal afterProductQuantity = beforeProductQuantity.add(order.getPlannedQuantity());
        finishedBalance.setQuantityOnHand(afterProductQuantity);
        InventoryBalance savedFinishedBalance = saveBalance(finishedBalance);
        // Lệnh sản xuất cho đơn chờ hàng: giữ thành phẩm cho đơn đó để khách khác không mua mất.
        if (order.getSourceOrderId() != null) {
            reservationService.reserveBackorderOutput(order.getSourceOrderId(), outputItem.getReferenceId(),
                    savedFinishedBalance, order.getPlannedQuantity());
        }

        // Create transaction for finished product receipt
        InventoryTransaction productTransaction = new InventoryTransaction();
        productTransaction.setTransactionCode(generateTransactionCode());
        productTransaction.setType(InventoryTransactionType.PRODUCTION_RECEIPT);
        productTransaction.setReferenceType(InventoryReferenceType.PRODUCTION_ORDER);
        productTransaction.setReferenceId(order.getId().toString());
        productTransaction.setBranchId(branchId != null ? branchId : location.getId());

        InventoryTransactionLine productTransLine = new InventoryTransactionLine();
        productTransLine.setInventoryItem(outputItem);
        productTransLine.setLocation(location);
        productTransLine.setQuantity(order.getPlannedQuantity());
        productTransLine.setBeforeQuantity(beforeProductQuantity);
        productTransLine.setAfterQuantity(afterProductQuantity);

        InventoryTransactionBatchAllocation productTransAlloc = new InventoryTransactionBatchAllocation();
        productTransAlloc.setInventoryBatch(finishedBatch);
        productTransAlloc.setQuantity(order.getPlannedQuantity());
        productTransAlloc.setBeforeBatchQuantity(beforeProductQuantity);
        productTransAlloc.setAfterBatchQuantity(afterProductQuantity);
        productTransLine.addBatchAllocation(productTransAlloc);

        productTransaction.addLine(productTransLine);
        transactionRepository.save(productTransaction);

        order.setStatus(ProductionOrderStatus.APPROVED);
        UUID userId = getCurrentUserId();
        if (order.getApprovedBy() == null) {
            order.setApprovedBy(userId);
        }
        if (order.getApprovedAt() == null) {
            order.setApprovedAt(Instant.now());
        }
        ProductionOrder approved = productionOrderRepository.save(order);
        supplyLeadTimeService.onProductionCompleted(approved);
        String createByName = fetchUserName(approved.getCreatedBy());
        return mapper.toResponse(approved, createByName);
    }

    private record MaterialPlan(
            CatalogClient.VariantResponse variant,
            List<CatalogClient.BomItemResponse> bomItems,
            InventoryLocation location,
            InventoryItem variantItem,
            Map<UUID, InventoryItem> inventoryItemByIngredientId,
            Map<UUID, UnitConversionUtils.UnitNode> unitById) {
    }

    //Kiểm tra đầu vào tạo lệnh (số nguyên dương, variant còn bán, có BOM & BOM đã approved, location & item tồn tại, nạp map quy đổi đơn vị nếu cần).
    private MaterialPlan prepareMaterialPlan(CreateProductionOrderRequest request) {
        BigDecimal plannedQuantity = request.plannedQuantity();
        if (plannedQuantity == null || plannedQuantity.signum() <= 0 || plannedQuantity.stripTrailingZeros().scale() > 0) {
            throw new BadRequestException("Số lượng kế hoạch phải là số nguyên dương.");
        }
        CatalogClient.VariantResponse variant = catalogClient.getVariant(request.productVariantId());
        if (variant == null) {
            throw new ResourceNotFoundException("Product variant", request.productVariantId());
        }

        if (!variant.sellable()) {
            throw new BadRequestException("Mặt hàng đã ngừng hoạt động");
        }
        List<CatalogClient.BomItemResponse> bomItems = catalogClient.getBomItems(request.productVariantId());
        if (bomItems.isEmpty()) {
            throw new BadRequestException(
                    "Sản phẩm này chưa có định mức nguyên liệu (BOM) — vui lòng cập nhật BOM trước khi tạo lệnh sản xuất");
        }

        // Check BOM status = APPROVED
        if (!isBomApproved(request.productVariantId())) {
            throw new BadRequestException("BOM của sản phẩm phải ở trạng thái APPROVED trước khi tạo lệnh sản xuất");
        }

        InventoryLocation location = locationRepository.findById(request.locationId())
                .orElseThrow(() -> new ResourceNotFoundException("InventoryLocation", request.locationId()));

        // Get InventoryItem for product variant
        InventoryItem variantItem = itemRepository.findByReferenceIdAndItemType(
                request.productVariantId(), InventoryItemType.PRODUCT_VARIANT)
                .orElseThrow(() -> new ResourceNotFoundException("InventoryItem for variant", request.productVariantId()));

        // Collect ingredient IDs and check stock availability
        List<UUID> ingredientIds = bomItems.stream()
                .filter(bi -> bi.ingredient() != null)
                .map(bi -> bi.ingredient().id())
                .distinct()
                .toList();
        Set<UUID> unitIds = bomItems.stream().map(CatalogClient.BomItemResponse::unit)
                .filter(Objects::nonNull).map(CatalogClient.UnitRef::id).filter(Objects::nonNull).collect(Collectors.toSet());
        ActiveCatalog recipe = new ActiveCatalog();
        ingredientIds.forEach(id -> recipe.ingredient(id, true));
        unitIds.forEach(id -> recipe.unit(id, true));
        recipe.validate(catalogClient, null, null);
        Map<UUID, InventoryItem> inventoryItemByIngredientId = itemRepository
                .findByReferenceIdInAndItemType(ingredientIds, InventoryItemType.INGREDIENT).stream()
                .collect(Collectors.toMap(InventoryItem::getReferenceId, Function.identity()));

        boolean needsUnitConversion = bomItems.stream().anyMatch(bi -> {
            if (bi.ingredient() == null || bi.unit() == null || bi.unit().id() == null) {
                return false;
            }
            InventoryItem ing = inventoryItemByIngredientId.get(bi.ingredient().id());
            return ing != null && ing.getUnitId() != null && !bi.unit().id().equals(ing.getUnitId());
        });
        Map<UUID, UnitConversionUtils.UnitNode> unitById = needsUnitConversion
                ? UnitConversionUtils.toUnitMap(catalogClient.getAllUnits(),
                        u -> new UnitConversionUtils.UnitNode(u.id(), u.name(), u.symbol(), u.baseUnitId(), u.conversionRate()))
                : Map.of();

        return new MaterialPlan(variant, bomItems, location, variantItem, inventoryItemByIngredientId, unitById);
    }

    //Tính tổng tồn kho khả dụng cho sản xuất theo từng itemId.
    private Map<UUID, BigDecimal> availableForProductionByItem(Collection<InventoryItem> ingredientItems) {
        List<UUID> itemIds = ingredientItems.stream().map(InventoryItem::getId).distinct().toList();
        List<InventoryBalance> stock = itemIds.isEmpty()
                ? List.of()
                : balanceRepository.findActiveWarehouseBalancesByInventoryItemIds(itemIds, LocalDate.now());
        MaterialHolds preview = materialPool(stock, false);
        Map<UUID, BigDecimal> availableByItem = new HashMap<>();
        stock.forEach(b -> availableByItem.merge(b.getInventoryItem().getId(), availableForProduction(preview, b), BigDecimal::add));
        return availableByItem;
    }

    //Tính lượng nguyên liệu cần dùng = bomQty * plannedQty * (1 + wasteRate/100), sau đó quy đổi về đơn vị lưu kho của nguyên liệu.
    private BigDecimal computeRequiredQuantityInStockUnit(
            CatalogClient.BomItemResponse bomItem,
            BigDecimal plannedQuantity,
            InventoryItem ingredientItem,
            Map<UUID, UnitConversionUtils.UnitNode> unitById) {
        BigDecimal wasteRate = bomItem.wasteRate() != null ? bomItem.wasteRate() : BigDecimal.ZERO;
        BigDecimal wasteMultiplier = BigDecimal.ONE.add(
                wasteRate.divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP));
        BigDecimal rawRequired = bomItem.quantity()
                .multiply(plannedQuantity)
                .multiply(wasteMultiplier);
        UUID bomUnitId = bomItem.unit() != null ? bomItem.unit().id() : null;
        return UnitConversionUtils.convert(rawRequired, bomUnitId, ingredientItem.getUnitId(), unitById);
    }

    // =========================================================================
    // 4. MAPPING, ENRICHMENT & COMMON HELPERS
    // =========================================================================

    private String fetchUserName(UUID userId) {
        if (userId == null || identityClient == null) {
            return null;
        }
        try {
            List<IdentityClient.UserBriefResponse> users = identityClient.getUsersBatch(List.of(userId.toString()));
            if (users != null && !users.isEmpty() && users.getFirst() != null) {
                IdentityClient.UserBriefResponse u = users.getFirst();
                return (u.fullName() != null && !u.fullName().isBlank()) ? u.fullName() : u.username();
            }
        } catch (Exception ex) {
            log.warn("Không thể lấy tên user từ Identity-Service: {}", ex.getMessage());
        }
        return null;
    }

    private Map<UUID, String> fetchUserNames(Collection<UUID> userIds) {
        Map<UUID, String> map = new HashMap<>();
        if (userIds == null || userIds.isEmpty() || identityClient == null) {
            return map;
        }
        List<String> validIds = userIds.stream().filter(Objects::nonNull).map(UUID::toString).distinct().toList();
        if (validIds.isEmpty()) {
            return map;
        }
        try {
            List<IdentityClient.UserBriefResponse> users = identityClient.getUsersBatch(validIds);
            if (users != null) {
                for (IdentityClient.UserBriefResponse u : users) {
                    if (u != null && u.keycloakSubject() != null) {
                        try {
                            UUID uid = UUID.fromString(u.keycloakSubject());
                            String name = (u.fullName() != null && !u.fullName().isBlank()) ? u.fullName() : u.username();
                            map.put(uid, name);
                        } catch (IllegalArgumentException ignored) {
                        }
                    }
                }
            }
        } catch (Exception ex) {
            log.warn("Không thể lấy tên user từ Identity-Service: {}", ex.getMessage());
        }
        return map;
    }

    private boolean isBomApproved(UUID productVariantId) {
        List<CatalogClient.BomItemResponse> bomItems = catalogClient.getBomItems(productVariantId);
        return bomItems != null && !bomItems.isEmpty();
    }

    /**
     * Chỉ JOIN FETCH "lines" (1 bag) — không fetch kèm "lines.allocations" vì Hibernate không cho phép
     * fetch nhiều collection dạng List cùng lúc (MultipleBagFetchException). "allocations" của từng dòng
     * vẫn lazy-load bình thường khi thật sự cần (approve/release/cancel) — nhờ @BatchSize trên
     * {@code ProductionOrderLine.allocations}, Hibernate tự gộp các lần lazy-load đó của nhiều dòng
     * thành 1 câu "IN (...)" thay vì N query riêng lẻ, nên vẫn tránh được N+1 mà không cần tự tay
     * nạp/gán lại collection (collection có orphanRemoval=true không được phép thay bằng List mới).
     */
    private ProductionOrder getDocument(UUID id) {
        return productionOrderRepository.findByIdWithLines(id)
                .orElseThrow(() -> new ResourceNotFoundException("ProductionOrder", id));
    }

    /** Khóa dòng lệnh (SELECT ... FOR UPDATE) rồi nạp kèm các dòng nguyên liệu. */
    private ProductionOrder lockAndGetDocument(UUID id) {
        productionOrderRepository.findByIdForUpdate(id);
        return getDocument(id);
    }

    private void requireStatus(ProductionOrder order, ProductionOrderStatus expected) {
        if (order.getStatus() != expected) {
            throw new BadRequestException(
                    "Lệnh sản xuất phải ở trạng thái " + expected + " (hiện tại: " + order.getStatus() + ")");
        }
    }

    private String generateDocumentCode() {
        return sequenceService.nextCode(SEQUENCE_KEY, 5);
    }

    private String generateTransactionCode() {
        return "TX-" + java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE) + "-" +
                UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private boolean isManagerOrAdmin() {
        try {
            return SecurityUtils.hasAnyRole(Role.SUPER_ADMIN, Role.MANAGER);
        } catch (Exception ignored) {
            return false;
        }
    }

    private UUID getCurrentUserId() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof InternalUserPrincipal principal) {
            String userId = principal.userId();
            if (userId != null && !userId.isBlank()) {
                try {
                    return UUID.fromString(userId);
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        return null;
    }

    private InventoryBalance saveBalance(InventoryBalance balance) {
        return stockMutationService != null
                ? stockMutationService.saveBalance(balance)
                : balanceRepository.save(balance);
    }

    private Map<UUID, List<InventoryBalance>> loadBalancesByBatchIdForUpdate(List<UUID> batchIds) {
        if (batchIds == null || batchIds.isEmpty()) {
            return Map.of();
        }
        return balanceRepository.findForUpdateByBatchIdIn(batchIds).stream()
                .collect(Collectors.groupingBy(b -> b.getInventoryBatch().getId()));
    }

    private String formatIngredientLabel(InventoryItem ingredient) {
        if (ingredient == null) {
            return "";
        }
        String name = ingredient.getName();
        String code = ingredient.getReferenceCode();
        boolean hasName = name != null && !name.isBlank();
        boolean hasCode = code != null && !code.isBlank();
        if (hasName && hasCode) {
            return name + " - " + code;
        }
        if (hasName) {
            return name;
        }
        if (hasCode) {
            return code;
        }
        return String.valueOf(ingredient.getReferenceId());
    }
}
