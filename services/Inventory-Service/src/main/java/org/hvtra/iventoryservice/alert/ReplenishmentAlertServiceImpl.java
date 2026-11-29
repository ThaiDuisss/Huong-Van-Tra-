package org.hvtra.iventoryservice.alert;

import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.hvtra.commonservice.common_core.utils.SecurityUtils;
import org.hvtra.iventoryservice.alert.dto.ReplenishmentAlertResponse;
import org.hvtra.iventoryservice.alert.dto.ReplenishmentAlertSummaryResponse;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.InventoryReplenishmentAlert;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertType;
import org.hvtra.iventoryservice.shared.exception.ResourceNotFoundException;
import org.hvtra.iventoryservice.shared.pagination.PageResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReplenishmentAlertServiceImpl implements ReplenishmentAlertService {

    private final InventoryReplenishmentAlertRepository alertRepository;

    @Override
    public PageResponse<ReplenishmentAlertResponse> findAll(
            InventoryReplenishmentAlertStatus status,
            InventoryReplenishmentAlertType alertType,
            InventoryItemType itemType,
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

    private ReplenishmentAlertResponse toResponse(InventoryReplenishmentAlert alert) {
        InventoryItem item = alert.getInventoryItem();
        InventoryLocation loc = alert.getLocation();
        return new ReplenishmentAlertResponse(
                alert.getId(),
                item.getId(),
                item.getReferenceId(),
                item.getReferenceCode(),
                item.getName(),
                item.getItemType(),
                loc.getId(),
                loc.getCode(),
                loc.getName(),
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
