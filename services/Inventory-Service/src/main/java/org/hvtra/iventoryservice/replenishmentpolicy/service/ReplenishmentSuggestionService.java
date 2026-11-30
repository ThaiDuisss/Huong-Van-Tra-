package org.hvtra.iventoryservice.replenishmentpolicy.service;

import org.hvtra.iventoryservice.availability.repository.AvailabilityQueryRepository;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.InventoryReplenishmentPolicy;
import org.hvtra.iventoryservice.domain.entity.document.InventoryDocument;
import org.hvtra.iventoryservice.domain.entity.document.InventoryDocumentLine;
import org.hvtra.iventoryservice.domain.enums.InventoryDocumentStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryLocationType;
import org.hvtra.iventoryservice.domain.enums.InventoryStatus;
import org.hvtra.iventoryservice.domain.enums.ProductionOrderStatus;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.replenishmentpolicy.dto.ReplenishmentSuggestionType;
import org.hvtra.iventoryservice.replenishmentpolicy.dto.response.ReplenishmentSuggestionResponse;
import org.hvtra.iventoryservice.replenishmentpolicy.repository.InventoryReplenishmentPolicyRepository;
import org.hvtra.iventoryservice.replenishmentpolicy.repository.ReplenishmentSuggestionQueryRepository;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Gợi ý số lượng cần bổ sung theo ngưỡng tồn (min/max) đã cấu hình: tồn dự kiến chạm tối thiểu thì bù lên tối đa.
 * Chỉ đọc dữ liệu, không tạo phiếu; người dùng xem/sửa số gợi ý rồi mới lập phiếu.
 */
@Service
public class ReplenishmentSuggestionService {

    static final List<ProductionOrderStatus> OPEN_PRODUCTION_STATUSES = List.of(
            ProductionOrderStatus.DRAFT, ProductionOrderStatus.PENDING_APPROVAL);
    static final List<InventoryDocumentStatus> OPEN_RECEIPT_STATUSES = List.of(
            InventoryDocumentStatus.DRAFT, InventoryDocumentStatus.PENDING_APPROVAL, InventoryDocumentStatus.APPROVED,
            InventoryDocumentStatus.RECEIVING, InventoryDocumentStatus.PENDING_EXCEPTION_APPROVAL);
    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private final InventoryReplenishmentPolicyRepository policyRepository;
    private final ReplenishmentSuggestionQueryRepository suggestionQueries;
    private final AvailabilityQueryRepository availabilityQueries;
    private final InventoryLocationRepository locationRepository;
    private final InventoryBalanceRepository balanceRepository;

    public ReplenishmentSuggestionService(
            InventoryReplenishmentPolicyRepository policyRepository,
            ReplenishmentSuggestionQueryRepository suggestionQueries,
            AvailabilityQueryRepository availabilityQueries,
            InventoryLocationRepository locationRepository,
            InventoryBalanceRepository balanceRepository) {
        this.policyRepository = policyRepository;
        this.suggestionQueries = suggestionQueries;
        this.availabilityQueries = availabilityQueries;
        this.locationRepository = locationRepository;
        this.balanceRepository = balanceRepository;
    }

    @Transactional(readOnly = true)
    public List<ReplenishmentSuggestionResponse> suggest(ReplenishmentSuggestionType type, UUID branchId) {
        if (type == null) {
            throw new BadRequestException("type is required (SHELF, PRODUCTION, PURCHASE)");
        }
        return switch (type) {
            case SHELF -> suggestShelf(branchId);
            case PRODUCTION -> suggestProduction(branchId);
            case PURCHASE -> suggestPurchase(branchId);
        };
    }

    private List<ReplenishmentSuggestionResponse> suggestShelf(UUID branchId) {
        List<InventoryReplenishmentPolicy> policies = activePolicies(InventoryLocationType.SHELF,
                InventoryItemType.PRODUCT_VARIANT);
        if (policies.isEmpty()) {
            return List.of();
        }
        InventoryLocation warehouse = resolveWarehouse(branchId);
        Set<UUID> shelfIds = locationRepository
                .findByParentLocation_IdAndTypeAndStatusAndIsDeletedFalseOrderByCreatedAtAsc(
                        warehouse.getId(), InventoryLocationType.SHELF, InventoryStatus.ACTIVE)
                .stream().map(InventoryLocation::getId).collect(Collectors.toSet());
        if (shelfIds.isEmpty()) {
            return List.of();
        }
        Set<UUID> itemIds = itemIds(policies);
        Map<UUID, BigDecimal> onShelf = sumAvailable(itemIds, shelfIds);
        Map<UUID, BigDecimal> inWarehouse = sumAvailable(itemIds, Set.of(warehouse.getId()));

        List<ReplenishmentSuggestionResponse> result = new ArrayList<>();
        for (InventoryReplenishmentPolicy policy : policies) {
            InventoryItem item = policy.getInventoryItem();
            BigDecimal current = onShelf.getOrDefault(item.getId(), ZERO);
            BigDecimal source = inWarehouse.getOrDefault(item.getId(), ZERO).max(ZERO);
            Calculation calc = calculate(policy, current, ZERO, ZERO, true);
            if (calc == null) {
                continue;
            }
            BigDecimal suggested = calc.suggested().min(source.setScale(0, RoundingMode.DOWN));
            boolean limited = suggested.compareTo(calc.suggested()) < 0;
            if (suggested.signum() <= 0) {
                result.add(response(ReplenishmentSuggestionType.SHELF, policy, calc, ZERO, source, true, null,
                        "Kệ dưới tối thiểu nhưng trong kho không còn hàng để chuyển lên."));
                continue;
            }
            result.add(response(ReplenishmentSuggestionType.SHELF, policy, calc, suggested, source, limited, null,
                    limited ? "Chỉ chuyển được phần trong kho đang có." : null));
        }
        return sorted(result);
    }

    private List<ReplenishmentSuggestionResponse> suggestProduction(UUID branchId) {
        List<InventoryReplenishmentPolicy> policies = activePolicies(InventoryLocationType.WAREHOUSE,
                InventoryItemType.PRODUCT_VARIANT);
        if (policies.isEmpty()) {
            return List.of();
        }
        InventoryLocation warehouse = resolveWarehouse(branchId);
        Set<UUID> itemIds = itemIds(policies);
        Map<UUID, BigDecimal> inWarehouse = sumAvailable(itemIds, Set.of(warehouse.getId()));
        Map<UUID, BigDecimal> producing = toMap(
                suggestionQueries.sumOpenProductionByItem(itemIds, OPEN_PRODUCTION_STATUSES));

        List<ReplenishmentSuggestionResponse> result = new ArrayList<>();
        for (InventoryReplenishmentPolicy policy : policies) {
            UUID itemId = policy.getInventoryItem().getId();
            Calculation calc = calculate(policy, inWarehouse.getOrDefault(itemId, ZERO),
                    producing.getOrDefault(itemId, ZERO), ZERO, true);
            if (calc != null) {
                result.add(response(ReplenishmentSuggestionType.PRODUCTION, policy, calc, calc.suggested(), null,
                        false, null, null));
            }
        }
        return sorted(result);
    }

    private List<ReplenishmentSuggestionResponse> suggestPurchase(UUID branchId) {
        List<InventoryReplenishmentPolicy> policies = activePolicies(InventoryLocationType.WAREHOUSE,
                InventoryItemType.INGREDIENT);
        if (policies.isEmpty()) {
            return List.of();
        }
        InventoryLocation warehouse = resolveWarehouse(branchId);
        Set<UUID> itemIds = itemIds(policies);
        Map<UUID, BigDecimal> inWarehouse = sumAvailable(itemIds, Set.of(warehouse.getId()));
        Map<UUID, BigDecimal> incoming = incomingReceipts(itemIds);
        Map<UUID, BigDecimal> committed = toMap(
                suggestionQueries.sumUnreservedMaterialNeedByItem(itemIds, OPEN_PRODUCTION_STATUSES));

        List<ReplenishmentSuggestionResponse> result = new ArrayList<>();
        for (InventoryReplenishmentPolicy policy : policies) {
            UUID itemId = policy.getInventoryItem().getId();
            Calculation calc = calculate(policy, inWarehouse.getOrDefault(itemId, ZERO),
                    incoming.getOrDefault(itemId, ZERO), committed.getOrDefault(itemId, ZERO).max(ZERO), false);
            if (calc != null) {
                result.add(response(ReplenishmentSuggestionType.PURCHASE, policy, calc, calc.suggested(), null,
                        false, lastSupplier(itemId), null));
            }
        }
        return sorted(result);
    }

    /**
     * Tồn dự kiến chạm tối thiểu thì gợi ý bù lên tối đa (chưa có tối đa thì bù lên tối thiểu).
     * Trả null khi chưa cần bổ sung.
     */
    static Calculation calculate(InventoryReplenishmentPolicy policy, BigDecimal current, BigDecimal incoming,
                                 BigDecimal committed, boolean wholeUnits) {
        BigDecimal minimum = nz(policy.getMinimumStock());
        BigDecimal target = policy.getMaximumStock() != null ? policy.getMaximumStock() : minimum;
        BigDecimal projected = nz(current).add(nz(incoming)).subtract(nz(committed));
        if (projected.compareTo(minimum) > 0) {
            return null;
        }
        BigDecimal suggested = target.subtract(projected).max(ZERO)
                .setScale(wholeUnits ? 0 : 2, RoundingMode.CEILING);
        if (suggested.signum() <= 0) {
            return null;
        }
        return new Calculation(minimum, target, nz(current), nz(incoming), nz(committed), projected, suggested);
    }

    record Calculation(BigDecimal minimum, BigDecimal target, BigDecimal current, BigDecimal incoming,
                       BigDecimal committed, BigDecimal projected, BigDecimal suggested) {
    }

    private ReplenishmentSuggestionResponse response(ReplenishmentSuggestionType type, InventoryReplenishmentPolicy policy,
                                                     Calculation calc, BigDecimal suggested, BigDecimal source,
                                                     boolean limited, UUID lastSupplierId, String note) {
        InventoryItem item = policy.getInventoryItem();
        String finalNote = note;
        if (finalNote == null && policy.getMaximumStock() == null) {
            finalNote = "Chưa cấu hình tồn tối đa: chỉ bù lên mức tối thiểu.";
        }
        return new ReplenishmentSuggestionResponse(
                type,
                item.getId(),
                item.getItemType() == InventoryItemType.PRODUCT_VARIANT ? item.getReferenceId() : null,
                item.getReferenceCode(),
                item.getName(),
                item.getItemType(),
                item.getUnitId(),
                calc.minimum(),
                policy.getMaximumStock(),
                calc.target(),
                calc.current(),
                calc.incoming(),
                calc.committed(),
                calc.projected(),
                suggested,
                source,
                limited,
                lastSupplierId,
                finalNote);
    }

    private List<InventoryReplenishmentPolicy> activePolicies(InventoryLocationType locationType, InventoryItemType itemType) {
        return policyRepository.findEnabledWithItem(locationType, itemType).stream()
                .filter(policy -> policy.getInventoryItem().getStatus() == InventoryStatus.ACTIVE)
                .toList();
    }

    private InventoryLocation resolveWarehouse(UUID branchId) {
        if (branchId != null) {
            var byBranch = locationRepository.findFirstByBranchIdAndTypeAndStatus(
                    branchId, InventoryLocationType.WAREHOUSE, InventoryStatus.ACTIVE);
            if (byBranch.isPresent()) {
                return byBranch.get();
            }
        }
        return locationRepository
                .findFirstByTypeAndStatusOrderByCreatedAtAsc(InventoryLocationType.WAREHOUSE, InventoryStatus.ACTIVE)
                .orElseThrow(() -> new BadRequestException("Chưa có kho nào đang hoạt động"));
    }

    private Map<UUID, BigDecimal> sumAvailable(Collection<UUID> itemIds, Collection<UUID> locationIds) {
        Map<UUID, BigDecimal> totals = new HashMap<>();
        for (Object[] row : balanceRepository.sumAvailableByItemsAndLocations(itemIds, locationIds)) {
            totals.merge((UUID) row[0], nz((BigDecimal) row[2]), BigDecimal::add);
        }
        return totals;
    }

    /** Phiếu nhập chưa ghi sổ: số đặt, hoặc số QC chấp nhận khi đang chờ xử lý ngoại lệ. */
    private Map<UUID, BigDecimal> incomingReceipts(Collection<UUID> itemIds) {
        Map<UUID, BigDecimal> totals = new HashMap<>();
        for (InventoryDocumentLine line : availabilityQueries.findOpenReceiptLines(itemIds, OPEN_RECEIPT_STATUSES)) {
            BigDecimal quantity = line.getDocument().getStatus() == InventoryDocumentStatus.PENDING_EXCEPTION_APPROVAL
                    ? nz(line.getAcceptedQuantity())
                    : nz(line.getOrderedQuantity());
            totals.merge(line.getInventoryItem().getId(), quantity, BigDecimal::add);
        }
        return totals;
    }

    private UUID lastSupplier(UUID itemId) {
        List<InventoryDocument> recent = availabilityQueries.findRecentPostedReceiptsByItem(itemId, PageRequest.of(0, 1));
        return recent.isEmpty() ? null : recent.getFirst().getSupplierId();
    }

    private static Map<UUID, BigDecimal> toMap(List<Object[]> rows) {
        Map<UUID, BigDecimal> totals = new HashMap<>();
        for (Object[] row : rows) {
            totals.merge((UUID) row[0], nz((BigDecimal) row[1]), BigDecimal::add);
        }
        return totals;
    }

    private static Set<UUID> itemIds(List<InventoryReplenishmentPolicy> policies) {
        return policies.stream().map(policy -> policy.getInventoryItem().getId()).collect(Collectors.toSet());
    }

    /** Thiếu nhiều nhất (so với tối thiểu) lên đầu. */
    private static List<ReplenishmentSuggestionResponse> sorted(List<ReplenishmentSuggestionResponse> rows) {
        return rows.stream()
                .sorted(Comparator.comparing((ReplenishmentSuggestionResponse row) ->
                                row.projectedStock().subtract(row.minimumStock()))
                        .thenComparing(ReplenishmentSuggestionResponse::itemName,
                                Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? ZERO : value;
    }
}
