package org.hvtra.iventoryservice.replenishmentAlert.service.impl;

import org.hvtra.iventoryservice.replenishmentAlert.service.ReplenishmentAlertWriter;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.hvtra.commonservice.common_core.utils.SecurityUtils;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.InventoryReplenishmentAlert;
import org.hvtra.iventoryservice.domain.entity.InventoryReplenishmentPolicy;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryLocationType;
import org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertType;
import org.hvtra.iventoryservice.domain.enums.InventoryStatus;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.replenishmentAlert.dto.request.ProductionRequiredAlertRequest;
import org.hvtra.iventoryservice.replenishmentAlert.dto.response.ReplenishmentAlertResponse;
import org.hvtra.iventoryservice.replenishmentAlert.dto.response.ReplenishmentAlertSummaryResponse;
import org.hvtra.iventoryservice.replenishmentAlert.repository.InventoryReplenishmentAlertRepository;
import org.hvtra.iventoryservice.replenishmentAlert.repository.InventoryReplenishmentPolicyRepository;
import org.hvtra.iventoryservice.replenishmentAlert.service.ReplenishmentAlertService;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.hvtra.iventoryservice.shared.exception.ResourceNotFoundException;
import org.hvtra.iventoryservice.shared.pagination.PageResponse;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReplenishmentAlertServiceImpl implements ReplenishmentAlertService {

    private final InventoryReplenishmentAlertRepository alertRepository;
    private final InventoryItemRepository itemRepository;
    private final InventoryLocationRepository locationRepository;
    private final InventoryReplenishmentPolicyRepository policyRepository;
    private final InventoryBalanceRepository balanceRepository;
    private final ReplenishmentAlertWriter alertWriter;

    @Override
    public PageResponse<ReplenishmentAlertResponse> findAll(
            InventoryReplenishmentAlertStatus status,
            InventoryReplenishmentAlertType alertType,
            InventoryItemType itemType,
            UUID inventoryItemId,
            String search,
            Pageable pageable
    ) {
        Specification<InventoryReplenishmentAlert> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.isFalse(root.get("isDeleted")));

            Join<InventoryReplenishmentAlert, InventoryItem> itemJoin = root.join("inventoryItem");

            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (alertType != null) {
                predicates.add(cb.equal(root.get("alertType"), alertType));
            }
            if (itemType != null) {
                predicates.add(cb.equal(itemJoin.get("itemType"), itemType));
            }
            if (inventoryItemId != null) {
                predicates.add(cb.equal(itemJoin.get("id"), inventoryItemId));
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

        Page<InventoryReplenishmentAlert> page = alertRepository.findAll(spec, pageable);
        return PageResponse.from(page.map(this::toResponse));
    }

    @Override
    public ReplenishmentAlertSummaryResponse getSummary() {
        long open = alertRepository.count((root, q, cb) -> cb.and(
                cb.isFalse(root.get("isDeleted")),
                cb.equal(root.get("status"), InventoryReplenishmentAlertStatus.OPEN)
        ));
        long ack = alertRepository.count((root, q, cb) -> cb.and(
                cb.isFalse(root.get("isDeleted")),
                cb.equal(root.get("status"), InventoryReplenishmentAlertStatus.ACKNOWLEDGED)
        ));
        long ordered = alertRepository.count((root, q, cb) -> cb.and(
                cb.isFalse(root.get("isDeleted")),
                cb.equal(root.get("status"), InventoryReplenishmentAlertStatus.ORDERED)
        ));
        return new ReplenishmentAlertSummaryResponse(open, ack, ordered, open + ack + ordered);
    }

    @Override
    @Transactional
    public ReplenishmentAlertResponse updateStatus(UUID id, InventoryReplenishmentAlertStatus status) {
        InventoryReplenishmentAlert alert = alertRepository.findById(id)
                .filter(a -> !Boolean.TRUE.equals(a.getIsDeleted()))
                .orElseThrow(() -> new ResourceNotFoundException("InventoryReplenishmentAlert", id));

        Instant now = Instant.now();
        alert.setStatus(status);
        switch (status) {
            case ACKNOWLEDGED -> {
                alert.setAcknowledgedAt(now);
                String userId = SecurityUtils.currentUserId();
                if (userId != null && !userId.isBlank()) {
                    try {
                        alert.setAcknowledgedBy(UUID.fromString(userId));
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }
            case ORDERED -> alert.setOrderedAt(now);
            case RESOLVED -> alert.setResolvedAt(now);
            case OPEN -> {
                alert.setResolvedAt(null);
            }
        }
        return toResponse(alertRepository.save(alert));
    }

    @Override
    @Transactional
    public void createProductionAlertIfAbsent(ProductionRequiredAlertRequest request) {
        InventoryItem item = itemRepository.findByReferenceIdAndItemType(request.variantId(), InventoryItemType.PRODUCT_VARIANT)
                .orElseThrow(() -> new BadRequestException("Product variant inventory item not found"));
        var location = request.branchId() == null
                ? locationRepository.findFirstByTypeAndStatus(InventoryLocationType.WAREHOUSE, InventoryStatus.ACTIVE)
                : locationRepository.findFirstByBranchIdAndTypeAndStatus(
                        request.branchId(), InventoryLocationType.WAREHOUSE, InventoryStatus.ACTIVE);
        InventoryLocation warehouse = location.orElseThrow(() -> new BadRequestException("Active warehouse not found"));

        InventoryReplenishmentPolicy policy = policyRepository
                .findByInventoryItemIdAndLocationTypeAndIsDeletedFalse(item.getId(), InventoryLocationType.WAREHOUSE)
                .filter(p -> Boolean.TRUE.equals(p.getEnabled()))
                .orElse(null);
        if (policy == null || policy.getMinimumStock() == null) {
            return;
        }

        BigDecimal warehouseAvailable = BigDecimal.ZERO;
        for (Object[] row : balanceRepository.sumAvailableByItemsAndLocations(
                List.of(item.getId()), List.of(warehouse.getId()))) {
            if (row[2] instanceof BigDecimal qty) {
                warehouseAvailable = qty;
            }
        }

        if (warehouseAvailable.compareTo(policy.getMinimumStock()) > 0) {
            return;
        }
        BigDecimal toTarget = policy.getMaximumStock() != null
                ? policy.getMaximumStock().subtract(warehouseAvailable)
                : BigDecimal.ZERO;
        BigDecimal suggested = toTarget.compareTo(BigDecimal.ZERO) > 0
                ? toTarget
                : (policy.getProductionBatchQuantity() != null ? policy.getProductionBatchQuantity() : BigDecimal.ZERO);

        InventoryReplenishmentAlert alert = new InventoryReplenishmentAlert();
        alert.setInventoryItem(item);
        alert.setLocation(warehouse);
        alert.setAlertType(InventoryReplenishmentAlertType.PRODUCTION_REQUIRED);
        alert.setAvailableQuantitySnapshot(warehouseAvailable);
        alert.setReorderPointSnapshot(policy.getMinimumStock());
        alert.setSuggestedQuantity(suggested);
        alert.setOpenedAt(Instant.now());
        alertWriter.openIfAbsent(alert,
                () -> alertRepository.existsOpenProductionAlert(item.getId(), warehouse.getId()));
    }

    private ReplenishmentAlertResponse toResponse(InventoryReplenishmentAlert alert) {
        InventoryItem item = alert.getInventoryItem();
        InventoryLocation loc = alert.getLocation();
        boolean allShelves = loc.getType() == InventoryLocationType.SHELF
                && alert.getAlertType() == InventoryReplenishmentAlertType.LOW_STOCK;
        return new ReplenishmentAlertResponse(
                alert.getId(),
                item.getId(),
                item.getReferenceId(),
                item.getReferenceCode(),
                item.getName(),
                item.getItemType(),
                loc.getId(),
                loc.getCode(),
                allShelves ? "Tất cả kệ" : loc.getName(),
                loc.getType(),
                loc.getBranchId(),
                alert.getAlertType(),
                alert.getStatus(),
                alert.getAvailableQuantitySnapshot(),
                alert.getReorderPointSnapshot(),
                alert.getSuggestedQuantity(),
                alert.getOpenedAt(),
                alert.getAcknowledgedAt(),
                alert.getOrderedAt(),
                alert.getResolvedAt()
        );
    }
}
