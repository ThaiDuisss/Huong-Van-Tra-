package org.hvtra.iventoryservice.counting.service;

import org.hvtra.commonservice.common_core.domain.constants.Role;
import jakarta.persistence.criteria.Predicate;
import org.hvtra.iventoryservice.counting.dto.request.CreateInventoryTakeRequest;
import org.hvtra.iventoryservice.counting.dto.request.UpdateInventoryCountsRequest;
import org.hvtra.iventoryservice.counting.dto.request.ReturnForRecountRequest;
import org.hvtra.iventoryservice.counting.dto.response.InventoryTakeResponse;
import org.hvtra.iventoryservice.counting.dto.response.InventoryTakeSummaryResponse;
import org.hvtra.iventoryservice.counting.repository.projection.InventoryCountLineStats;
import org.hvtra.iventoryservice.counting.mapper.InventoryTakeMapper;
import org.hvtra.iventoryservice.counting.repository.InventoryCountRepository;
import org.hvtra.iventoryservice.domain.entity.InventoryBalance;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.counting.InventoryCount;
import org.hvtra.iventoryservice.domain.entity.counting.InventoryCountLine;
import org.hvtra.iventoryservice.domain.entity.counting.InventoryCountAssignment;
import org.hvtra.iventoryservice.domain.entity.counting.InventoryCountAttempt;
import org.hvtra.iventoryservice.domain.entity.document.InventoryAdjustment;
import org.hvtra.iventoryservice.domain.enums.InventoryCountScopeType;
import org.hvtra.iventoryservice.domain.enums.InventoryCountStatus;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.hvtra.iventoryservice.shared.exception.ResourceNotFoundException;
import org.hvtra.iventoryservice.shared.pagination.PageResponse;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.domain.enums.InventoryStatus;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.hvtra.iventoryservice.transaction.repository.InventoryTransactionLineRepository;
import org.hvtra.iventoryservice.transaction.repository.projection.BatchMovementEntry;
import org.hvtra.iventoryservice.transaction.repository.projection.ItemMovementEntry;
import org.hvtra.iventoryservice.integration.catalog.client.CatalogClient;
import org.hvtra.commonservice.common_core.utils.SecurityUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.function.Function;
import org.hvtra.iventoryservice.domain.enums.InventoryCountType;
import org.hvtra.iventoryservice.domain.enums.InventoryCountAssignmentRole;

@Service
@Transactional(readOnly = true)
public class InventoryTakeServiceImpl implements InventoryTakeService {

    private static final DateTimeFormatter CODE_DATE = DateTimeFormatter.BASIC_ISO_DATE;
    /** Mã lý do "Khác" (frontend): bắt buộc kèm ghi chú. */
    private static final String OTHER_REASON = "OTHER";

    private final InventoryCountRepository countRepository;
    private final InventoryBalanceRepository balanceRepository;
    private final InventoryLocationRepository locationRepository;
    private final InventoryItemRepository itemRepository;
    private final InventoryTakeMapper mapper;
    private final InventoryTransactionLineRepository transactionLineRepository;
    private final CatalogClient catalogClient;
    private final InventoryAdjustmentService adjustmentService;
    /** Phiên đang đếm / chờ duyệt lâu hơn ngưỡng này bị coi là bỏ dở (cảnh báo, chặn duyệt). */
    private final Duration staleAfter;
    /** Tổng giá trị chênh lệch (đ) từ ngưỡng này trở lên thì duyệt phải kèm ghi chú. */
    private final BigDecimal largeVarianceThreshold;

    public InventoryTakeServiceImpl(
            InventoryCountRepository countRepository,
            InventoryBalanceRepository balanceRepository,
            InventoryLocationRepository locationRepository,
            InventoryItemRepository itemRepository,
            InventoryTakeMapper mapper,
            InventoryTransactionLineRepository transactionLineRepository,
            CatalogClient catalogClient,
            InventoryAdjustmentService adjustmentService,
            @Value("${inventory.counting.stale-after:3d}") Duration staleAfter,
            @Value("${inventory.counting.large-variance-value:5000000}") BigDecimal largeVarianceThreshold) {
        this.countRepository = countRepository;
        this.balanceRepository = balanceRepository;
        this.locationRepository = locationRepository;
        this.itemRepository = itemRepository;
        this.mapper = mapper;
        this.transactionLineRepository = transactionLineRepository;
        this.catalogClient = catalogClient;
        this.adjustmentService = adjustmentService;
        this.staleAfter = staleAfter;
        this.largeVarianceThreshold = largeVarianceThreshold;
    }

    @Override
    public PageResponse<InventoryTakeSummaryResponse> findAll(
            UUID branchId, List<InventoryCountStatus> statuses,
            InventoryCountScopeType scopeType, String keyword, Boolean staleOnly, Pageable pageable) {
        Instant staleCutoff = staleCutoff();
        Specification<InventoryCount> spec = (root, query, cb) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(cb.isFalse(root.get("isDeleted")));
            if (branchId != null) predicates.add(cb.equal(root.get("branchId"), branchId));
            if (statuses != null && !statuses.isEmpty()) predicates.add(root.get("status").in(statuses));
            if (scopeType != null) predicates.add(cb.equal(root.get("scopeType"), scopeType));
            if (keyword != null && !keyword.isBlank()) {
                predicates.add(cb.like(
                        cb.lower(root.get("countCode")),
                        "%" + keyword.trim().toLowerCase() + "%"));
            }
            if (Boolean.TRUE.equals(staleOnly)) {
                // Cùng điều kiện với InventoryCount#isStale
                predicates.add(cb.or(
                        cb.and(
                                cb.equal(root.get("status"), InventoryCountStatus.COUNTING),
                                cb.lessThan(root.<Instant>get("startedAt"), staleCutoff)),
                        cb.and(
                                cb.equal(root.get("status"), InventoryCountStatus.PENDING_APPROVAL),
                                cb.lessThan(root.<Instant>get("submittedAt"), staleCutoff))));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        Page<InventoryCount> page = countRepository.findAll(spec, pageable);
        if (page.isEmpty()) {
            return PageResponse.from(page.map(count -> mapper.toSummaryResponse(count, null, false)));
        }
        // Một câu GROUP BY cho cả trang thay vì nạp toàn bộ lines/attempts của từng phiếu (N+1).
        Map<UUID, InventoryCountLineStats> statsByCount = countRepository
                .summarizeLines(page.map(InventoryCount::getId).getContent())
                .stream()
                .collect(Collectors.toMap(InventoryCountLineStats::getCountId, Function.identity()));
        return PageResponse.from(
                page.map(count -> mapper.toSummaryResponse(
                        count, statsByCount.get(count.getId()), count.isStale(staleCutoff))));
    }

    @Override
    public InventoryTakeResponse findById(UUID id) {
        InventoryCount count = findCountOrThrow(id);
        return toDetailResponse(count);
    }

    @Override
    @Transactional
    public InventoryTakeResponse create(CreateInventoryTakeRequest request) {
        requireAnyRole(Role.SUPER_ADMIN, Role.MANAGER);
        validateScopeInput(request);

        InventoryCount count = new InventoryCount();
        count.setCountCode(generateCountCode());
        count.setBranchId(request.branchId());
        count.setWarehouseId(request.warehouseId());
        count.setCountType(request.countType() != null ? request.countType() : inferCountType(request.scopeType()));
        count.setScopeType(request.scopeType());
        count.setSupervisorId(request.supervisorId());
        count.setBlindCount(Boolean.TRUE.equals(request.blindCount()));
        count.setNote(request.note());
        if (request.locationIds() != null) {
            count.getScopeLocationIds().addAll(request.locationIds());
        }
        if (request.inventoryItemIds() != null) {
            count.getScopeInventoryItemIds().addAll(request.inventoryItemIds());
        }
        if (request.batchIds() != null) {
            count.getScopeBatchIds().addAll(request.batchIds());
        }
        if (request.assignedUserIds() != null) {
            request.assignedUserIds().stream().distinct().forEach(userId -> {
                InventoryCountAssignment assignment = new InventoryCountAssignment();
                assignment.setUserId(userId);
                assignment.setRole(InventoryCountAssignmentRole.COUNTER);
                count.addAssignment(assignment);
            });
        }
        if (request.supervisorId() != null) {
            InventoryCountAssignment assignment = new InventoryCountAssignment();
            assignment.setUserId(request.supervisorId());
            assignment.setRole(InventoryCountAssignmentRole.SUPERVISOR);
            count.addAssignment(assignment);
        }

        return toDetailResponse(countRepository.save(count));
    }

    @Override
    @Transactional
    public InventoryTakeResponse start(UUID id) {
        requireAnyRole(Role.SUPER_ADMIN, Role.MANAGER);
        InventoryCount count = findCountOrThrow(id);
        ensureNoOverlappingOpenCount(count);

        // Delegate state transition to entity: DRAFT → COUNTING, khoá phạm vi
        count.start();

        // === Orchestration: generate lines from balance data ===

        // 1. Lines từ InventoryBalance (item × location, không phân biệt batch)
        List<InventoryBalance> balances = queryBalancesForScope(count);

        // 2. Lines tồn kho chi tiết theo lô (item × location × batch)
        List<InventoryBalance> batchBalances = queryBatchBalancesForScope(count);

        if (balances.isEmpty() && batchBalances.isEmpty()) {
            throw new BadRequestException("Không tìm thấy tồn kho để kiểm kê");
        }

        // (item × location) đã có tồn theo lô → sinh dòng chi tiết theo lô, bỏ dòng tổng.
        // Tra bằng Set thay vì quét toàn bộ batchBalances cho mỗi balance (O(n×m) với kho lớn).
        Set<MovementKey> itemLocationsWithBatches = batchBalances.stream()
                .map(bb -> new MovementKey(
                        bb.getInventoryBatch().getInventoryItem().getId(),
                        bb.getLocation().getId()))
                .collect(Collectors.toSet());

        // Generate lines cho non-batch balances
        for (InventoryBalance balance : balances) {
            boolean hasBatchLines = itemLocationsWithBatches.contains(new MovementKey(
                    balance.getInventoryItem().getId(), balance.getLocation().getId()));

            if (!hasBatchLines) {
                InventoryCountLine line = new InventoryCountLine();
                line.setInventoryItem(balance.getInventoryItem());
                line.setLocation(balance.getLocation());
                // inventoryBatch = null (non-batch tracking)
                line.takeSnapshot(balance.getQuantityOnHand());
                count.addLine(line);
            }
        }

        // Generate lines cho batch balances (1 line per item × location × batch)
        for (InventoryBalance batchBalance : batchBalances) {
            InventoryCountLine line = new InventoryCountLine();
            line.setInventoryItem(batchBalance.getInventoryBatch().getInventoryItem());
            line.setLocation(batchBalance.getLocation());
            line.setInventoryBatch(batchBalance.getInventoryBatch());
            line.takeSnapshot(batchBalance.getQuantityOnHand());
            count.addLine(line);
        }

        snapshotUnitCosts(count);

        return toDetailResponse(countRepository.save(count));
    }

    @Override
    @Transactional
    public InventoryTakeResponse updateCounts(UUID id, UpdateInventoryCountsRequest request) {
        requireAnyRole(Role.SUPER_ADMIN, Role.MANAGER, Role.INVENTORY_STAFF);
        InventoryCount count = findCountOrThrow(id);
        UUID currentUserId = currentUserId();
        ensureCounterCanUpdate(count, currentUserId, request);

        // Delegate validation to entity
        count.validateCanRecordCounts();

        for (UpdateInventoryCountsRequest.CountLineUpdate lineUpdate : request.lines()) {
            InventoryCountLine line = count.getLines().stream()
                    .filter(l -> l.getId().equals(lineUpdate.lineId()))
                    .findFirst()
                    .orElseThrow(() -> new ResourceNotFoundException("Inventory count line", lineUpdate.lineId()));

            // Delegate recording to entity
            line.recordCount(lineUpdate.countedQuantity(), lineUpdate.reasonCode(), lineUpdate.note());
            line.recordConditions(
                    lineUpdate.goodQuantity(),
                    lineUpdate.damagedQuantity(),
                    lineUpdate.expiredQuantity(),
                    lineUpdate.quarantinedQuantity());
            InventoryCountAttempt attempt = new InventoryCountAttempt();
            attempt.setAttemptNo(line.getAttempts().size() + 1);
            attempt.setCounterId(currentUserId);
            attempt.setCountedQuantity(lineUpdate.countedQuantity());
            attempt.setNote(lineUpdate.note());
            line.addAttempt(attempt);
        }

        if (count.getLines().stream().allMatch(InventoryCountLine::hasBeenCounted)) {
            count.getAssignments().stream()
                    .filter(assignment -> assignment.getRole() == InventoryCountAssignmentRole.COUNTER)
                    .filter(assignment -> assignment.getUserId().equals(currentUserId))
                    .forEach(InventoryCountAssignment::markDone);
        }

        return toDetailResponse(countRepository.save(count));
    }

    @Override
    @Transactional
    public InventoryTakeResponse finish(UUID id) {
        requireAnyRole(Role.SUPER_ADMIN, Role.MANAGER, Role.INVENTORY_STAFF);
        InventoryCount count = findCountOrThrow(id);
        ensureAssignedCounter(count, currentUserId());
        reconcileMovements(count);
        ensureVarianceReasons(count);
        // Không chênh lệch → COMPLETED, có chênh lệch → PENDING_APPROVAL
        count.finish(currentUserId());
        return toDetailResponse(countRepository.save(count));
    }

    @Override
    @Transactional
    public InventoryTakeResponse approve(UUID id, String approvalNote) {
        requireAnyRole(Role.SUPER_ADMIN, Role.MANAGER);
        InventoryCount count = findCountOrThrow(id);
        UUID userId = currentUserId();
        if (count.getStatus() == InventoryCountStatus.PENDING_APPROVAL && count.isStale(staleCutoff())) {
            throw new BadRequestException("Kỳ kiểm kê đã chờ duyệt quá " + staleAfter.toDays()
                    + " ngày nên số đếm có thể không còn khớp thực tế. "
                    + "Hãy trả về đếm lại hoặc hủy kỳ kiểm kê, không duyệt trực tiếp.");
        }
        if (count.hasLargeVariance(largeVarianceThreshold) && (approvalNote == null || approvalNote.isBlank())) {
            throw new BadRequestException("Tổng giá trị chênh lệch " + formatMoney(count.getGrossVarianceValue())
                    + " đ đạt ngưỡng " + formatMoney(largeVarianceThreshold)
                    + " đ: cần nhập ghi chú duyệt (đã kiểm tra nguyên nhân / giá vốn).");
        }
        count.approve(userId);
        // Ghi sổ lỗi (vd. tồn âm) sẽ rollback cả thao tác duyệt, kỳ kiểm kê giữ PENDING_APPROVAL
        InventoryAdjustment adjustment = adjustmentService.createAndPostFromCount(count, userId, approvalNote);
        count.linkAdjustmentDocument(adjustment);
        return toDetailResponse(countRepository.save(count));
    }

    @Override
    @Transactional
    public InventoryTakeResponse returnForRecount(UUID id, ReturnForRecountRequest request) {
        requireAnyRole(Role.SUPER_ADMIN, Role.MANAGER);
        InventoryCount count = findCountOrThrow(id);
        var requestedIds = new HashSet<>(request.lineIds());
        List<InventoryCountLine> requestedLines = count.getLines().stream()
                .filter(line -> requestedIds.contains(line.getId()))
                .toList();
        if (requestedLines.size() != requestedIds.size()) {
            throw new BadRequestException("Một hoặc nhiều dòng yêu cầu kiểm kê lại không thuộc kỳ này");
        }

        count.returnForRecount(request.reason());
        requestedLines.forEach(InventoryCountLine::resetForRecount);

        List<InventoryCountAssignment> counters = count.getAssignments().stream()
                .filter(assignment -> assignment.getRole() == InventoryCountAssignmentRole.COUNTER)
                .toList();
        if (request.assignedUserId() == null) {
            counters.forEach(InventoryCountAssignment::reopen);
        } else {
            counters.stream()
                    .filter(assignment -> assignment.getUserId().equals(request.assignedUserId()))
                    .findFirst()
                    .ifPresentOrElse(InventoryCountAssignment::reopen, () -> {
                        InventoryCountAssignment assignment = new InventoryCountAssignment();
                        assignment.setUserId(request.assignedUserId());
                        assignment.setRole(InventoryCountAssignmentRole.COUNTER);
                        count.addAssignment(assignment);
                    });
        }
        return toDetailResponse(countRepository.save(count));
    }

    @Override
    @Transactional
    public InventoryTakeResponse cancel(UUID id, String reason) {
        requireAnyRole(Role.SUPER_ADMIN, Role.MANAGER);
        InventoryCount count = findCountOrThrow(id);
        count.cancel(currentUserId(), reason);
        return toDetailResponse(countRepository.save(count));
    }

    // ====== Private Helpers ======

    private InventoryCount findCountOrThrow(UUID id) {
        return countRepository.findByIdAndIsDeletedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("Inventory count", id));
    }

    /**
     * Số kỳ vọng của mỗi dòng = snapshot + biến động từ lúc bắt đầu kiểm kê đến lúc dòng đó được đếm.
     * Biến động sau lúc đếm đã nằm sẵn trong số đếm thực tế, cộng thêm sẽ sinh chênh lệch ảo
     * (càng kết thúc muộn càng sai). Nạp biến động của cả phiên bằng 2 câu truy vấn thay vì 1 câu mỗi dòng.
     */
    private void reconcileMovements(InventoryCount count) {
        Instant snapshotAt = count.getStartedAt();
        if (snapshotAt == null) {
            throw new BadRequestException("Kỳ kiểm kê chưa có snapshot");
        }
        List<InventoryCountLine> itemLines = count.getLines().stream()
                .filter(line -> line.getInventoryBatch() == null)
                .toList();
        List<InventoryCountLine> batchLines = count.getLines().stream()
                .filter(line -> line.getInventoryBatch() != null)
                .toList();

        Map<MovementKey, List<ItemMovementEntry>> itemMovements = itemLines.isEmpty()
                ? Map.of()
                : transactionLineRepository.findItemMovementsAfterSnapshot(
                                idsOf(itemLines, line -> line.getInventoryItem().getId()),
                                idsOf(itemLines, line -> line.getLocation().getId()),
                                snapshotAt)
                        .stream()
                        .collect(Collectors.groupingBy(entry ->
                                new MovementKey(entry.getInventoryItemId(), entry.getLocationId())));
        Map<MovementKey, List<BatchMovementEntry>> batchMovements = batchLines.isEmpty()
                ? Map.of()
                : transactionLineRepository.findBatchMovementsAfterSnapshot(
                                idsOf(batchLines, line -> line.getInventoryBatch().getId()),
                                idsOf(batchLines, line -> line.getLocation().getId()),
                                snapshotAt)
                        .stream()
                        .collect(Collectors.groupingBy(entry ->
                                new MovementKey(entry.getBatchId(), entry.getLocationId())));

        itemLines.forEach(line -> line.reconcileMovements(sumUntil(
                itemMovements.get(new MovementKey(line.getInventoryItem().getId(), line.getLocation().getId())),
                ItemMovementEntry::getOccurredAt,
                ItemMovementEntry::getQuantity,
                line.getLastCountedAt())));
        batchLines.forEach(line -> line.reconcileMovements(sumUntil(
                batchMovements.get(new MovementKey(line.getInventoryBatch().getId(), line.getLocation().getId())),
                BatchMovementEntry::getOccurredAt,
                BatchMovementEntry::getQuantity,
                line.getLastCountedAt())));
    }

    /** Cộng các biến động xảy ra không muộn hơn {@code countedAt}; countedAt null (dữ liệu cũ) thì cộng tất cả. */
    private static <T> BigDecimal sumUntil(
            List<T> movements,
            Function<T, Instant> occurredAt,
            Function<T, BigDecimal> quantity,
            Instant countedAt) {
        if (movements == null) {
            return BigDecimal.ZERO;
        }
        return movements.stream()
                .filter(movement -> countedAt == null || !occurredAt.apply(movement).isAfter(countedAt))
                .map(quantity)
                .filter(value -> value != null)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static Set<UUID> idsOf(List<InventoryCountLine> lines, Function<InventoryCountLine, UUID> id) {
        return lines.stream().map(id).collect(Collectors.toSet());
    }

    /** Phiếu đầy đủ cho màn chi tiết (kèm đơn vị), dùng cho GET và mọi thao tác để frontend không phải tải lại. */
    private InventoryTakeResponse toDetailResponse(InventoryCount count) {
        return mapper.toResponse(count, loadUnitSymbols(count), largeVarianceThreshold);
    }

    /**
     * Dòng có chênh lệch (sau khi đối chiếu biến động) phải có lý do; lý do "Khác" phải kèm ghi chú.
     * Gọi trước {@link InventoryCount#finish} để không gửi duyệt khi thiếu lý do.
     */
    private void ensureVarianceReasons(InventoryCount count) {
        List<String> missing = count.getLines().stream()
                .filter(InventoryCountLine::hasBeenCounted)
                .filter(line -> line.getCountedQuantity().compareTo(line.getExpectedQuantity()) != 0)
                .filter(line -> isBlank(line.getReasonCode())
                        || (OTHER_REASON.equals(line.getReasonCode()) && isBlank(line.getNote())))
                .map(line -> line.getInventoryItem().getReferenceCode() != null
                        ? line.getInventoryItem().getReferenceCode()
                        : line.getInventoryItem().getName())
                .toList();
        if (!missing.isEmpty()) {
            throw new BadRequestException("Dòng có chênh lệch phải có lý do (lý do \"Khác\" cần ghi chú): "
                    + String.join(", ", missing));
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String formatMoney(BigDecimal value) {
        return String.format(Locale.forLanguageTag("vi-VN"), "%,.0f", value);
    }

    private static String statusLabel(InventoryCountStatus status) {
        return switch (status) {
            case COUNTING -> "đang kiểm kê";
            case PENDING_APPROVAL -> "chờ duyệt";
            default -> status.name();
        };
    }

    /**
     * Ký hiệu đơn vị cho các dòng: một lệnh batch sang Catalog (bảng đơn vị rất nhỏ).
     * Lỗi Catalog không được chặn màn chi tiết, khi đó các dòng không có đơn vị.
     */
    private Map<UUID, String> loadUnitSymbols(InventoryCount count) {
        List<UUID> unitIds = count.getLines().stream()
                .map(line -> line.getInventoryItem().getUnitId())
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (unitIds.isEmpty()) {
            return Map.of();
        }
        try {
            return catalogClient.getUnitsBatch(unitIds).stream()
                    .filter(unit -> unit.id() != null && unit.symbol() != null)
                    .collect(Collectors.toMap(
                            CatalogClient.UnitResponse::id,
                            CatalogClient.UnitResponse::symbol,
                            (left, right) -> left));
        } catch (RuntimeException exception) {
            return Map.of();
        }
    }

    private Instant staleCutoff() {
        return Instant.now().minus(staleAfter);
    }

    /** Khoá (mặt hàng hoặc lô) × vị trí: gom biến động khi đối chiếu, tra tồn theo lô khi bắt đầu. */
    private record MovementKey(UUID referenceId, UUID locationId) {}

    private void snapshotUnitCosts(InventoryCount count) {
        List<UUID> variantIds = count.getLines().stream()
                .map(line -> line.getInventoryItem().getReferenceId())
                .distinct()
                .toList();
        if (variantIds.isEmpty()) return;
        var variants = catalogClient.getVariantsBatch(variantIds).stream()
                .collect(Collectors.toMap(
                        CatalogClient.VariantResponse::id,
                        Function.identity(),
                        (left, right) -> left));
        count.getLines().forEach(line -> {
            var variant = variants.get(line.getInventoryItem().getReferenceId());
            line.takeCostSnapshot(variant == null ? BigDecimal.ZERO : variant.costPrice());
        });
    }

    private void ensureCounterCanUpdate(
            InventoryCount count,
            UUID userId,
            UpdateInventoryCountsRequest request) {
        List<InventoryCountAssignment> counters = count.getAssignments().stream()
                .filter(assignment -> assignment.getRole() == InventoryCountAssignmentRole.COUNTER)
                .toList();
        if (counters.isEmpty()) {
            return; // Compatibility for legacy counts created before assignment support.
        }
        InventoryCountAssignment assignment = counters.stream()
                .filter(item -> item.getUserId().equals(userId))
                .findFirst()
                .orElseThrow(() -> new BadRequestException("Bạn không được phân công kiểm kê kỳ này"));
        if (assignment.getLocation() != null) {
            var requestedIds = request.lines().stream()
                    .map(UpdateInventoryCountsRequest.CountLineUpdate::lineId)
                    .collect(Collectors.toSet());
            boolean outsideLocation = count.getLines().stream()
                    .filter(line -> requestedIds.contains(line.getId()))
                    .anyMatch(line -> !line.getLocation().getId().equals(assignment.getLocation().getId()));
            if (outsideLocation) {
                throw new BadRequestException("Có dòng không thuộc vị trí được phân công");
            }
        }
    }

    private void ensureAssignedCounter(InventoryCount count, UUID userId) {
        List<InventoryCountAssignment> counters = count.getAssignments().stream()
                .filter(assignment -> assignment.getRole() == InventoryCountAssignmentRole.COUNTER)
                .toList();
        if (!counters.isEmpty() && counters.stream().noneMatch(item -> item.getUserId().equals(userId))) {
            throw new BadRequestException("Bạn không được phân công kiểm kê kỳ này");
        }
    }

    private UUID currentUserId() {
        try {
            return UUID.fromString(SecurityUtils.currentUserId());
        } catch (IllegalArgumentException exception) {
            throw new BadRequestException("User ID hiện tại không phải UUID hợp lệ");
        }
    }

    private void requireAnyRole(Role... roles) {
        if (SecurityUtils.hasAnyRole(roles)) return;
        throw new AccessDeniedException("Bạn không có quyền thực hiện thao tác kiểm kê này");
    }

    private void validateScopeInput(CreateInventoryTakeRequest request) {
        switch (request.scopeType()) {
            case LOCATION -> {
                if (request.locationIds() == null || request.locationIds().isEmpty()) {
                    throw new BadRequestException("locationIds bắt buộc khi scopeType = LOCATION");
                }
            }
            case PARTIAL, ITEM -> {
                if (request.inventoryItemIds() == null || request.inventoryItemIds().isEmpty()) {
                    throw new BadRequestException("inventoryItemIds bắt buộc khi scopeType = PARTIAL");
                }
            }
            case BATCH -> {
                if (request.batchIds() == null || request.batchIds().isEmpty()) {
                    throw new BadRequestException("batchIds bắt buộc khi scopeType = BATCH");
                }
            }
            case FULL, WAREHOUSE, MIXED -> { /* validated by the selected dimensions */ }
        }

        if (request.scopeType() == InventoryCountScopeType.LOCATION) {
            List<InventoryLocation> locations = locationRepository.findAllById(request.locationIds());
            if (locations.size() != request.locationIds().stream().distinct().count()) {
                throw new BadRequestException("Một hoặc nhiều vị trí kiểm kê không tồn tại");
            }
            boolean invalidLocation = locations.stream().anyMatch(location ->
                    !location.getBranchId().equals(request.branchId())
                            || location.getStatus() != InventoryStatus.ACTIVE);
            if (invalidLocation) {
                throw new BadRequestException("Vị trí kiểm kê phải hoạt động và thuộc chi nhánh đã chọn");
            }
        }

        if (request.scopeType() == InventoryCountScopeType.PARTIAL
                || request.scopeType() == InventoryCountScopeType.ITEM) {
            List<InventoryItem> items = itemRepository.findAllById(request.inventoryItemIds());
            if (items.size() != request.inventoryItemIds().stream().distinct().count()) {
                throw new BadRequestException("Một hoặc nhiều mặt hàng kiểm kê không tồn tại");
            }
            if (items.stream().anyMatch(item -> item.getStatus() != InventoryStatus.ACTIVE)) {
                throw new BadRequestException("Mặt hàng kiểm kê phải ở trạng thái hoạt động");
            }
        }
    }

    private InventoryCountType inferCountType(InventoryCountScopeType scopeType) {
        return switch (scopeType) {
            case FULL, WAREHOUSE -> InventoryCountType.FULL_COUNT;
            case PARTIAL, ITEM, MIXED -> InventoryCountType.CYCLE_COUNT;
            case LOCATION, BATCH -> InventoryCountType.SPOT_COUNT;
        };
    }

    private void ensureNoOverlappingOpenCount(InventoryCount candidate) {
        // DRAFT chưa khoá phạm vi nên không tính là trùng
        var openStatuses = EnumSet.of(
                InventoryCountStatus.COUNTING,
                InventoryCountStatus.PENDING_APPROVAL
        );
        countRepository
                .findByBranchIdAndStatusInAndIsDeletedFalse(candidate.getBranchId(), openStatuses)
                .stream()
                .filter(existing -> !existing.getId().equals(candidate.getId()))
                .filter(existing -> scopesOverlap(candidate, existing))
                .findFirst()
                .ifPresent(existing -> {
                    // Nêu mã phiên đang chặn để người dùng tìm và xử lý (hoàn tất / hủy)
                    throw new BadRequestException("Đã có kỳ kiểm kê " + existing.getCountCode()
                            + " (" + statusLabel(existing.getStatus()) + ") đang mở trùng phạm vi");
                });
    }

    private boolean scopesOverlap(InventoryCount left, InventoryCount right) {
        if (left.getWarehouseId() != null && right.getWarehouseId() != null
                && !left.getWarehouseId().equals(right.getWarehouseId())) {
            return false;
        }
        if (isWholeWarehouse(left) || isWholeWarehouse(right)) {
            return true;
        }
        return intersects(left.getScopeLocationIds(), right.getScopeLocationIds())
                || intersects(left.getScopeInventoryItemIds(), right.getScopeInventoryItemIds())
                || intersects(left.getScopeBatchIds(), right.getScopeBatchIds());
    }

    private boolean isWholeWarehouse(InventoryCount count) {
        return count.getScopeType() == InventoryCountScopeType.FULL
                || count.getScopeType() == InventoryCountScopeType.WAREHOUSE;
    }

    private boolean intersects(List<UUID> left, List<UUID> right) {
        if (left.isEmpty() || right.isEmpty()) return false;
        var values = new HashSet<>(left);
        return right.stream().anyMatch(values::contains);
    }

    private List<InventoryBalance> queryBalancesForScope(InventoryCount count) {
        if (count.getScopeType() == InventoryCountScopeType.BATCH) {
            return List.of();
        }
        Specification<InventoryBalance> spec = (root, query, cb) -> {
            var predicates = new ArrayList<Predicate>();
            root.fetch("inventoryItem");
            root.fetch("location");

            predicates.add(cb.equal(root.get("location").get("branchId"), count.getBranchId()));
            if (count.getWarehouseId() != null) {
                predicates.add(cb.equal(root.get("location").get("parentLocation").get("id"), count.getWarehouseId()));
            }
            if (count.getScopeType() == InventoryCountScopeType.LOCATION
                    || count.getScopeType() == InventoryCountScopeType.MIXED) {
                predicates.add(root.get("location").get("id").in(count.getScopeLocationIds()));
            }
            if (count.getScopeType() == InventoryCountScopeType.PARTIAL
                    || count.getScopeType() == InventoryCountScopeType.ITEM
                    || count.getScopeType() == InventoryCountScopeType.MIXED) {
                predicates.add(root.get("inventoryItem").get("id").in(count.getScopeInventoryItemIds()));
            }

            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return balanceRepository.findAll(spec);
    }

    private List<InventoryBalance> queryBatchBalancesForScope(InventoryCount count) {
        return switch (count.getScopeType()) {
            case FULL, WAREHOUSE -> balanceRepository
                    .findByBranchWithPositiveBalance(count.getBranchId());
            case LOCATION -> balanceRepository
                    .findByLocationIdsWithPositiveBalance(count.getScopeLocationIds());
            case PARTIAL, ITEM -> balanceRepository
                    .findByItemIdsAndBranchWithPositiveBalance(
                            count.getScopeInventoryItemIds(), count.getBranchId());
            case BATCH -> balanceRepository
                    .findByBatchIdsAndBranchWithPositiveBalance(
                            count.getScopeBatchIds(), count.getBranchId());
            case MIXED -> balanceRepository
                    .findByItemIdsAndBranchWithPositiveBalance(
                            count.getScopeInventoryItemIds(), count.getBranchId()).stream()
                    .filter(balance -> count.getScopeLocationIds().contains(balance.getLocation().getId()))
                    .toList();
        };
    }

    private String generateCountCode() {
        String code;
        do {
            code = "CT-" + LocalDate.now().format(CODE_DATE) + "-"
                    + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        } while (countRepository.existsByCountCode(code));
        return code;
    }
}
