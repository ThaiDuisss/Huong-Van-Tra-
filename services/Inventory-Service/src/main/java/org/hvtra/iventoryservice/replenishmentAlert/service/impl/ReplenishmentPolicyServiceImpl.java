package org.hvtra.iventoryservice.replenishmentAlert.service.impl;

import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hvtra.iventoryservice.integration.catalog.client.CatalogClient;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.InventoryReplenishmentPolicy;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryLocationType;
import org.hvtra.iventoryservice.domain.enums.InventoryStatus;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.replenishmentAlert.dto.request.BulkReplenishmentPolicyRequest;
import org.hvtra.iventoryservice.replenishmentAlert.dto.request.ReplenishmentPolicyRequest;
import org.hvtra.iventoryservice.replenishmentAlert.dto.response.ReplenishmentMonitoringRowResponse;
import org.hvtra.iventoryservice.replenishmentAlert.dto.response.ReplenishmentPolicyMatrixRowResponse;
import org.hvtra.iventoryservice.replenishmentAlert.dto.response.ReplenishmentPolicyResponse;
import org.hvtra.iventoryservice.replenishmentAlert.event.InventoryStockChangedEvent;
import org.hvtra.iventoryservice.replenishmentAlert.event.StockChangePublisher;
import org.hvtra.iventoryservice.replenishmentAlert.repository.InventoryReplenishmentPolicyRepository;
import org.hvtra.iventoryservice.replenishmentAlert.service.ReplenishmentPolicyService;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.hvtra.iventoryservice.shared.exception.ResourceNotFoundException;
import org.hvtra.iventoryservice.shared.pagination.PageResponse;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReplenishmentPolicyServiceImpl implements ReplenishmentPolicyService {

    private final InventoryReplenishmentPolicyRepository policyRepository;
    private final InventoryItemRepository itemRepository;
    private final InventoryLocationRepository locationRepository;
    private final CatalogClient catalogClient;
    private final StockChangePublisher stockChangePublisher;
    @Autowired(required = false)
    private InventoryBalanceRepository balanceRepository;

    @Override
    public PageResponse<ReplenishmentPolicyResponse> findAll(
            UUID inventoryItemId,
            InventoryLocationType locationType,
            InventoryItemType itemType,
            Boolean enabled,
            String search,
            Pageable pageable
    ) {
        Specification<InventoryReplenishmentPolicy> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.isFalse(root.get("isDeleted")));

            Join<InventoryReplenishmentPolicy, InventoryItem> itemJoin = root.join("inventoryItem");

            if (inventoryItemId != null) {
                predicates.add(cb.equal(itemJoin.get("id"), inventoryItemId));
            }
            if (locationType != null) {
                predicates.add(cb.equal(root.get("locationType"), locationType));
            }
            if (itemType != null) {
                predicates.add(cb.equal(itemJoin.get("itemType"), itemType));
            }
            if (enabled != null) {
                predicates.add(cb.equal(root.get("enabled"), enabled));
            }
            if (search != null && !search.isBlank()) {
                String pattern = "%" + search.trim().toLowerCase() + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(itemJoin.get("name")), pattern),
                        cb.like(cb.lower(itemJoin.get("referenceCode")), pattern)
                ));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };

        Page<InventoryReplenishmentPolicy> page = policyRepository.findAll(spec, pageable);
        return PageResponse.from(page.map(this::toResponse));
    }

    @Override
    public PageResponse<ReplenishmentPolicyMatrixRowResponse> findMatrix(
            InventoryItemType itemType,
            String search,
            Pageable pageable
    ) {
        String keyword = search != null && !search.isBlank() ? search.trim() : null;
        Page<InventoryItem> itemsPage = itemRepository.lookupActiveItems(keyword, itemType, pageable);

        List<UUID> itemIds = itemsPage.getContent().stream()
                .map(InventoryItem::getId)
                .toList();

        Map<UUID, Map<InventoryLocationType, InventoryReplenishmentPolicy>> policiesByItem = itemIds.isEmpty()
                ? Map.of()
                : policyRepository.findByInventoryItemIdInAndIsDeletedFalse(itemIds).stream()
                        .collect(Collectors.groupingBy(
                                p -> p.getInventoryItem().getId(),
                                Collectors.toMap(
                                        InventoryReplenishmentPolicy::getLocationType,
                                        p -> p,
                                        (a, b) -> a,
                                        () -> new EnumMap<>(InventoryLocationType.class)
                                )
                        ));

        List<UUID> unitIds = itemsPage.getContent().stream()
                .map(InventoryItem::getUnitId)
                .filter(id -> id != null)
                .distinct()
                .toList();
        Map<UUID, String> unitSymbols = new HashMap<>();
        if (!unitIds.isEmpty()) {
            try {
                for (var unit : catalogClient.getUnitsBatch(unitIds)) {
                    unitSymbols.put(unit.id(), unit.symbol());
                }
            } catch (Exception e) {
                log.warn("Failed to fetch units for replenishment policies: {}", e.getMessage());
            }
        }

        return PageResponse.from(itemsPage.map(item -> {
            Map<InventoryLocationType, InventoryReplenishmentPolicy> map =
                    policiesByItem.getOrDefault(item.getId(), Map.of());
            return new ReplenishmentPolicyMatrixRowResponse(
                    item.getId(),
                    item.getReferenceCode(),
                    item.getName(),
                    item.getItemType(),
                    unitSymbols.get(item.getUnitId()),
                    toCell(map.get(InventoryLocationType.WAREHOUSE)),
                    toCell(map.get(InventoryLocationType.SHELF))
            );
        }));
    }

    private ReplenishmentPolicyMatrixRowResponse.PolicyCell toCell(InventoryReplenishmentPolicy policy) {
        if (policy == null) {
            return null;
        }
        return new ReplenishmentPolicyMatrixRowResponse.PolicyCell(
                policy.getId(),
                policy.getMinimumStock(),
                policy.getMaximumStock(),
                policy.getProductionBatchQuantity(),
                policy.getEnabled()
        );
    }

    @Override
    public PageResponse<ReplenishmentMonitoringRowResponse> getMonitoring(
            InventoryItemType itemType,
            UUID branchId,
            Boolean onlyBelowThreshold,
            String search,
            Pageable pageable
    ) {
        String keyword = search != null && !search.isBlank() ? search.trim() : null;
        boolean filterBelow = Boolean.TRUE.equals(onlyBelowThreshold);
        Pageable queryPageable = filterBelow
                ? PageRequest.of(0, 1000, pageable.getSort())
                : pageable;

        Page<InventoryItem> itemsPage = itemRepository.lookupActiveItems(keyword, itemType, queryPageable);
        List<InventoryItem> items = itemsPage.getContent();
        List<UUID> itemIds = items.stream().map(InventoryItem::getId).toList();

        Map<UUID, Map<InventoryLocationType, InventoryReplenishmentPolicy>> policiesByItem = itemIds.isEmpty()
                ? Map.of()
                : policyRepository.findByInventoryItemIdInAndIsDeletedFalse(itemIds).stream()
                        .collect(Collectors.groupingBy(
                                p -> p.getInventoryItem().getId(),
                                Collectors.toMap(
                                        InventoryReplenishmentPolicy::getLocationType,
                                        p -> p,
                                        (a, b) -> a,
                                        () -> new EnumMap<>(InventoryLocationType.class)
                                )
                        ));

        Map<UUID, Map<InventoryLocationType, BigDecimal>> availableByItem = new HashMap<>();
        if (!itemIds.isEmpty() && balanceRepository != null) {
            for (Object[] row : balanceRepository.sumAvailableByItemsAndLocationTypes(itemIds, branchId)) {
                UUID id = (UUID) row[0];
                InventoryLocationType locType = (InventoryLocationType) row[1];
                BigDecimal qty = row[2] instanceof BigDecimal b ? b : BigDecimal.ZERO;
                availableByItem.computeIfAbsent(id, k -> new EnumMap<>(InventoryLocationType.class))
                        .put(locType, qty);
            }
        }

        List<ReplenishmentMonitoringRowResponse> rows = items.stream().map(item -> {
            Map<InventoryLocationType, InventoryReplenishmentPolicy> itemPolicies =
                    policiesByItem.getOrDefault(item.getId(), Map.of());
            Map<InventoryLocationType, BigDecimal> itemAvail =
                    availableByItem.getOrDefault(item.getId(), Map.of());

            ReplenishmentMonitoringRowResponse.MonitoringCell warehouseCell = toMonitoringCell(
                    item.getItemType(),
                    InventoryLocationType.WAREHOUSE,
                    itemAvail.getOrDefault(InventoryLocationType.WAREHOUSE, BigDecimal.ZERO),
                    itemPolicies.get(InventoryLocationType.WAREHOUSE)
            );
            ReplenishmentMonitoringRowResponse.MonitoringCell shelfCell =
                    item.getItemType() == InventoryItemType.PRODUCT_VARIANT
                            ? toMonitoringCell(
                                    item.getItemType(),
                                    InventoryLocationType.SHELF,
                                    itemAvail.getOrDefault(InventoryLocationType.SHELF, BigDecimal.ZERO),
                                    itemPolicies.get(InventoryLocationType.SHELF))
                            : null;

            return new ReplenishmentMonitoringRowResponse(
                    item.getId(),
                    item.getReferenceId(),
                    item.getReferenceCode(),
                    item.getName(),
                    item.getItemType(),
                    warehouseCell,
                    shelfCell
            );
        }).toList();

        if (!filterBelow) {
            return new PageResponse<>(
                    rows,
                    itemsPage.getNumber(),
                    itemsPage.getSize(),
                    itemsPage.getTotalElements(),
                    itemsPage.getTotalPages(),
                    itemsPage.isFirst(),
                    itemsPage.isLast()
            );
        }

        List<ReplenishmentMonitoringRowResponse> filtered = rows.stream()
                .filter(r -> isBelowStatus(r.warehouse().status())
                        || (r.shelf() != null && isBelowStatus(r.shelf().status())))
                .toList();
        int start = Math.min((int) pageable.getOffset(), filtered.size());
        int end = Math.min(start + pageable.getPageSize(), filtered.size());
        Page<ReplenishmentMonitoringRowResponse> filteredPage =
                new PageImpl<>(filtered.subList(start, end), pageable, filtered.size());
        return PageResponse.from(filteredPage);
    }

    private boolean isBelowStatus(String status) {
        return "BELOW_MINIMUM".equals(status) || "OUT_OF_STOCK".equals(status);
    }

    private ReplenishmentMonitoringRowResponse.MonitoringCell toMonitoringCell(
            InventoryItemType itemType,
            InventoryLocationType locationType,
            BigDecimal available,
            InventoryReplenishmentPolicy policy
    ) {
        if (policy == null || !Boolean.TRUE.equals(policy.getEnabled()) || policy.getMinimumStock() == null) {
            String status = policy == null ? "UNCONFIGURED" : "DISABLED";
            return new ReplenishmentMonitoringRowResponse.MonitoringCell(
                    available,
                    policy != null ? policy.getMinimumStock() : null,
                    policy != null ? policy.getMaximumStock() : null,
                    policy != null ? policy.getProductionBatchQuantity() : null,
                    policy != null && Boolean.TRUE.equals(policy.getEnabled()),
                    status,
                    BigDecimal.ZERO
            );
        }

        BigDecimal min = policy.getMinimumStock();
        BigDecimal max = policy.getMaximumStock();
        BigDecimal batch = policy.getProductionBatchQuantity();
        String status;
        if (available.compareTo(BigDecimal.ZERO) <= 0) {
            status = "OUT_OF_STOCK";
        } else if (available.compareTo(min) <= 0) {
            status = "BELOW_MINIMUM";
        } else {
            status = "OK";
        }

        BigDecimal suggested = BigDecimal.ZERO;
        if (!"OK".equals(status)) {
            BigDecimal toMax = max != null ? max.subtract(available).max(BigDecimal.ZERO) : BigDecimal.ZERO;
            if (toMax.compareTo(BigDecimal.ZERO) > 0) {
                suggested = toMax;
            } else if (itemType == InventoryItemType.PRODUCT_VARIANT
                    && locationType == InventoryLocationType.WAREHOUSE
                    && batch != null) {
                suggested = batch;
            } else {
                suggested = min.subtract(available).max(BigDecimal.ZERO);
            }
        }

        return new ReplenishmentMonitoringRowResponse.MonitoringCell(
                available, min, max, batch, true, status, suggested
        );
    }

    @Override
    public ReplenishmentPolicyResponse findById(UUID id) {
        InventoryReplenishmentPolicy policy = policyRepository.findByIdWithDetails(id)
                .orElseThrow(() -> new ResourceNotFoundException("InventoryReplenishmentPolicy", id));
        return toResponse(policy);
    }

    @Override
    @Transactional
    public ReplenishmentPolicyResponse create(ReplenishmentPolicyRequest request) {
        validateRequest(request);

        if (policyRepository.existsByInventoryItemIdAndLocationTypeAndIsDeletedFalse(
                request.inventoryItemId(), request.locationType())) {
            throw new BadRequestException("Đã tồn tại chính sách ngưỡng tồn cho mặt hàng tại loại vị trí này");
        }

        InventoryItem item = itemRepository.findById(request.inventoryItemId())
                .filter(i -> !Boolean.TRUE.equals(i.getIsDeleted()))
                .orElseThrow(() -> new ResourceNotFoundException("InventoryItem", request.inventoryItemId()));
        validateItemLocationCompatibility(item, request.locationType(), request.productionBatchQuantity());

        InventoryReplenishmentPolicy policy = new InventoryReplenishmentPolicy();
        return savePolicy(policy, item, request);
    }

    @Override
    @Transactional
    public ReplenishmentPolicyResponse update(UUID id, ReplenishmentPolicyRequest request) {
        validateRequest(request);

        InventoryReplenishmentPolicy policy = policyRepository.findByIdWithDetails(id)
                .orElseThrow(() -> new ResourceNotFoundException("InventoryReplenishmentPolicy", id));

        if (policyRepository.existsByInventoryItemIdAndLocationTypeAndIsDeletedFalseAndIdNot(
                request.inventoryItemId(), request.locationType(), id)) {
            throw new BadRequestException("Đã tồn tại chính sách ngưỡng tồn cho mặt hàng tại loại vị trí này");
        }

        InventoryItem item = itemRepository.findById(request.inventoryItemId())
                .filter(i -> !Boolean.TRUE.equals(i.getIsDeleted()))
                .orElseThrow(() -> new ResourceNotFoundException("InventoryItem", request.inventoryItemId()));
        validateItemLocationCompatibility(item, request.locationType(), request.productionBatchQuantity());

        return savePolicy(policy, item, request);
    }

    private ReplenishmentPolicyResponse savePolicy(
            InventoryReplenishmentPolicy policy, InventoryItem item, ReplenishmentPolicyRequest request) {
        BigDecimal previousMinimum = policy.getId() == null ? null : policy.getMinimumStock();
        applyRequest(policy, item, request);
        InventoryReplenishmentPolicy saved = policyRepository.save(policy);
        if (previousMinimum == null || previousMinimum.compareTo(request.minimumStock()) != 0) {
            publishPolicyChanges(List.of(saved));
        }
        return toResponse(saved);
    }

    private void publishPolicyChanges(List<InventoryReplenishmentPolicy> changed) {
        if (changed.isEmpty()) {
            return;
        }
        Map<InventoryLocationType, Set<UUID>> itemIdsByType = changed.stream()
                .filter(policy -> !Boolean.TRUE.equals(policy.getIsDeleted()))
                .collect(Collectors.groupingBy(InventoryReplenishmentPolicy::getLocationType,
                        Collectors.mapping(policy -> policy.getInventoryItem().getId(), Collectors.toSet())));
        if (itemIdsByType.isEmpty()) {
            return;
        }
        List<InventoryStockChangedEvent.StockTarget> targets = new ArrayList<>();
        boolean shelfIncluded = false;
        for (InventoryLocation location : locationRepository.findByTypeInAndStatusAndIsDeletedFalse(
                itemIdsByType.keySet(), InventoryStatus.ACTIVE)) {
            if (location.getType() == InventoryLocationType.SHELF) {
                if (shelfIncluded) {
                    continue;
                }
                shelfIncluded = true;
            }
            for (UUID itemId : itemIdsByType.get(location.getType())) {
                targets.add(new InventoryStockChangedEvent.StockTarget(itemId, location.getId()));
            }
        }
        stockChangePublisher.publishAll(targets);
    }

    @Override
    @Transactional
    public List<ReplenishmentPolicyResponse> bulkUpsert(BulkReplenishmentPolicyRequest request) {
        Map<UUID, Set<InventoryLocationType>> requestedTypes = new HashMap<>();
        for (BulkReplenishmentPolicyRequest.BulkReplenishmentPolicyItem item : request.items()) {
            if (!requestedTypes.computeIfAbsent(item.inventoryItemId(), id -> EnumSet.noneOf(InventoryLocationType.class))
                    .add(item.locationType())) {
                throw new BadRequestException("Trùng mặt hàng và loại vị trí trong danh sách cập nhật ngưỡng tồn");
            }
        }
        Set<UUID> itemIds = requestedTypes.keySet();

        Map<UUID, InventoryItem> itemById = itemRepository.findByIdInForUpdate(itemIds).stream()
                .filter(i -> !Boolean.TRUE.equals(i.getIsDeleted()))
                .collect(Collectors.toMap(InventoryItem::getId, Function.identity()));

        Map<UUID, Map<InventoryLocationType, InventoryReplenishmentPolicy>> existingByItemAndType = new HashMap<>();
        for (InventoryReplenishmentPolicy existing : policyRepository.findByInventoryItemIdIn(itemIds)) {
            existingByItemAndType
                    .computeIfAbsent(existing.getInventoryItem().getId(), k -> new EnumMap<>(InventoryLocationType.class))
                    .put(existing.getLocationType(), existing);
        }

        List<InventoryReplenishmentPolicy> toSave = new ArrayList<>();
        List<InventoryReplenishmentPolicy> changedPolicies = new ArrayList<>();
        List<InventoryReplenishmentPolicy> activeResults = new ArrayList<>();

        for (BulkReplenishmentPolicyRequest.BulkReplenishmentPolicyItem itemReq : request.items()) {
            InventoryItem item = itemById.get(itemReq.inventoryItemId());
            if (item == null) {
                throw new ResourceNotFoundException("InventoryItem", itemReq.inventoryItemId());
            }
            if (itemReq.locationType() != InventoryLocationType.WAREHOUSE
                    && itemReq.locationType() != InventoryLocationType.SHELF) {
                throw new BadRequestException("Chỉ hỗ trợ cấu hình ngưỡng tồn cho Kho (WAREHOUSE) hoặc Kệ (SHELF)");
            }
            validateItemLocationCompatibility(item, itemReq.locationType(), itemReq.productionBatchQuantity());

            Map<InventoryLocationType, InventoryReplenishmentPolicy> byType =
                    existingByItemAndType.computeIfAbsent(item.getId(), k -> new EnumMap<>(InventoryLocationType.class));
            InventoryReplenishmentPolicy existing = byType.get(itemReq.locationType());

            if (itemReq.minimumStock() == null && itemReq.maximumStock() == null && itemReq.productionBatchQuantity() == null) {
                if (existing != null && !Boolean.TRUE.equals(existing.getIsDeleted())) {
                    existing.setIsDeleted(true);
                    toSave.add(existing);
                }
                continue;
            }

            if (itemReq.minimumStock() == null) {
                throw new BadRequestException("Vui lòng nhập Tồn tối thiểu khi đã nhập Tồn tối đa hoặc SL lô sản xuất");
            }
            if (itemReq.maximumStock() != null && itemReq.maximumStock().compareTo(itemReq.minimumStock()) <= 0) {
                throw new BadRequestException("Tồn tối đa phải lớn hơn tồn tối thiểu");
            }

            InventoryReplenishmentPolicy policy = existing != null ? existing : new InventoryReplenishmentPolicy();
            boolean enabled = itemReq.enabled() == null || itemReq.enabled();
            if (existing == null || Boolean.TRUE.equals(policy.getIsDeleted())
                    || enabled != Boolean.TRUE.equals(policy.getEnabled()) || policy.getMinimumStock() == null
                    || policy.getMinimumStock().compareTo(itemReq.minimumStock()) != 0) {
                changedPolicies.add(policy);
            }
            policy.setIsDeleted(false);
            policy.setInventoryItem(item);
            policy.setLocationType(itemReq.locationType());
            policy.setMinimumStock(itemReq.minimumStock());
            policy.setMaximumStock(itemReq.maximumStock());
            policy.setProductionBatchQuantity(itemReq.productionBatchQuantity());
            policy.setEnabled(enabled);
            toSave.add(policy);
            activeResults.add(policy);
        }

        if (!toSave.isEmpty()) {
            policyRepository.saveAll(toSave);
            publishPolicyChanges(changedPolicies);
        }
        return activeResults.stream().map(this::toResponse).toList();
    }

    @Override
    @Transactional
    public ReplenishmentPolicyResponse toggleEnabled(UUID id, boolean enabled) {
        InventoryReplenishmentPolicy policy = policyRepository.findByIdWithDetails(id)
                .orElseThrow(() -> new ResourceNotFoundException("InventoryReplenishmentPolicy", id));
        policy.setEnabled(enabled);
        return toResponse(policyRepository.save(policy));
    }

    @Override
    @Transactional
    public void delete(UUID id) {
        InventoryReplenishmentPolicy policy = policyRepository.findByIdWithDetails(id)
                .orElseThrow(() -> new ResourceNotFoundException("InventoryReplenishmentPolicy", id));
        policy.setIsDeleted(true);
        policyRepository.save(policy);
    }

    @Override
    @Transactional(readOnly = true)
    public BigDecimal resolveEffectiveMinimumStock(UUID inventoryItemId, InventoryLocationType locationType) {
        if (inventoryItemId == null || locationType == null) {
            return null;
        }
        return policyRepository
                .findByInventoryItemIdAndLocationTypeAndIsDeletedFalse(inventoryItemId, locationType)
                .filter(p -> Boolean.TRUE.equals(p.getEnabled()))
                .map(InventoryReplenishmentPolicy::getMinimumStock)
                .orElse(null);
    }

    private void validateItemLocationCompatibility(
            InventoryItem item,
            InventoryLocationType locationType,
            BigDecimal productionBatchQuantity
    ) {
        if (item.getItemType() == InventoryItemType.INGREDIENT
                && locationType == InventoryLocationType.SHELF) {
            throw new BadRequestException("Nguyên liệu chỉ được cấu hình ngưỡng tồn Trong Kho (WAREHOUSE)");
        }
        if (productionBatchQuantity != null
                && (item.getItemType() != InventoryItemType.PRODUCT_VARIANT
                || locationType != InventoryLocationType.WAREHOUSE)) {
            throw new BadRequestException("Chỉ cấu hình số lượng lô sản xuất cho Thành phẩm tại Kho (WAREHOUSE)");
        }
    }

    private void validateRequest(ReplenishmentPolicyRequest request) {
        if (request.locationType() != InventoryLocationType.WAREHOUSE
                && request.locationType() != InventoryLocationType.SHELF) {
            throw new BadRequestException("Chỉ hỗ trợ cấu hình ngưỡng tồn cho Kho (WAREHOUSE) hoặc Kệ (SHELF)");
        }
        if (request.maximumStock() != null && request.maximumStock().compareTo(request.minimumStock()) <= 0) {
            throw new BadRequestException("Tồn tối đa phải lớn hơn tồn tối thiểu");
        }
    }

    private void applyRequest(
            InventoryReplenishmentPolicy policy,
            InventoryItem item,
            ReplenishmentPolicyRequest request
    ) {
        policy.setInventoryItem(item);
        policy.setLocationType(request.locationType());
        policy.setMinimumStock(request.minimumStock());
        policy.setMaximumStock(request.maximumStock());
        policy.setProductionBatchQuantity(request.productionBatchQuantity());
        policy.setEnabled(request.enabled());
    }

    private ReplenishmentPolicyResponse toResponse(InventoryReplenishmentPolicy policy) {
        InventoryItem item = policy.getInventoryItem();
        return new ReplenishmentPolicyResponse(
                policy.getId(),
                item.getId(),
                item.getReferenceCode(),
                item.getName(),
                item.getItemType(),
                policy.getLocationType(),
                policy.getMinimumStock(),
                policy.getMaximumStock(),
                policy.getProductionBatchQuantity(),
                policy.getEnabled(),
                policy.getCreatedAt(),
                policy.getUpdatedAt()
        );
    }
}
