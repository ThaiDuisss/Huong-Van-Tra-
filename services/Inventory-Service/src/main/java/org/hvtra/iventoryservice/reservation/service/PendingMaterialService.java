package org.hvtra.iventoryservice.reservation.service;

import lombok.RequiredArgsConstructor;
import org.hvtra.iventoryservice.domain.entity.InventoryBalance;
import org.hvtra.iventoryservice.domain.entity.InventoryReplenishmentPolicy;
import org.hvtra.iventoryservice.domain.entity.InventoryReservation;
import org.hvtra.iventoryservice.domain.entity.InventoryReservationBatchAllocation;
import org.hvtra.iventoryservice.domain.enums.InventoryLocationType;
import org.hvtra.iventoryservice.domain.enums.ReservationStatus;
import org.hvtra.iventoryservice.replenishmentAlert.repository.InventoryReplenishmentPolicyRepository;
import org.hvtra.iventoryservice.reservation.repository.InventoryReservationRepository;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.hvtra.iventoryservice.stock.service.InventoryStockMutationService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class PendingMaterialService {

    private final InventoryReservationRepository reservationRepository;
    private final InventoryBalanceRepository balanceRepository;
    private final InventoryReplenishmentPolicyRepository policyRepository;
    private final InventoryStockMutationService stockMutationService;

    @Transactional(readOnly = true)
    public Map<UUID, BigDecimal> findWarehouseMinimums(Set<UUID> itemIds) {
        Map<UUID, BigDecimal> minimums = new HashMap<>();
        for (InventoryReplenishmentPolicy policy : policyRepository.findByInventoryItemIdInAndIsDeletedFalse(itemIds)) {
            if (policy.getLocationType() == InventoryLocationType.WAREHOUSE
                    && Boolean.TRUE.equals(policy.getEnabled()) && policy.getMinimumStock() != null) {
                minimums.put(policy.getInventoryItem().getId(), policy.getMinimumStock());
            }
        }
        return minimums;
    }

    @Transactional
    public void reservePendingMaterials(UUID locationId, Set<UUID> receivedItemIds) {
        Map<UUID, ArrayDeque<InventoryBalance>> batches = new HashMap<>();
        Map<UUID, BigDecimal> available = new HashMap<>();
        for (InventoryBalance balance : balanceRepository.findMaterialBalancesByItemsAndLocationForUpdate(receivedItemIds, locationId)) {
            UUID itemId = balance.getInventoryItem().getId();
            batches.computeIfAbsent(itemId, key -> new ArrayDeque<>()).add(balance);
            available.merge(itemId, balance.getAvailableQuantity(), BigDecimal::add);
        }
        if (available.isEmpty()) {
            return;
        }
        List<InventoryReservation> pending = reservationRepository
                .findPendingSaleMaterialsForUpdate(available.keySet(), locationId);
        if (pending.isEmpty()) {
            return;
        }
        Map<UUID, BigDecimal> minimums = findWarehouseMinimums(available.keySet());
        Instant now = Instant.now();
        for (InventoryReservation reservation : pending) {
            if (reservation.getExpiresAt() != null && !reservation.getExpiresAt().isAfter(now)) {
                continue;
            }
            UUID itemId = reservation.getInventoryItemIngredient().getId();
            BigDecimal stock = available.getOrDefault(itemId, BigDecimal.ZERO);
            BigDecimal usable = stock.subtract(minimums.getOrDefault(itemId, BigDecimal.ZERO));
            if (usable.signum() <= 0) {
                continue;
            }
            BigDecimal quantity = usable.min(reservation.getQuantityPending());
            reserveBatches(reservation, batches.get(itemId), quantity);
            reservation.setQuantity(reservation.getQuantity().add(quantity));
            reservation.setQuantityPending(reservation.getQuantityPending().subtract(quantity));
            available.put(itemId, stock.subtract(quantity));
        }
    }

    private void reserveBatches(InventoryReservation reservation, ArrayDeque<InventoryBalance> batches, BigDecimal remaining) {
        Map<UUID, InventoryReservationBatchAllocation> allocations = reservation.getBatchAllocations().stream()
                .collect(Collectors.toMap(a -> a.getInventoryBatch().getId(), a -> a));
        while (remaining.signum() > 0) {
            InventoryBalance balance = batches.getFirst();
            BigDecimal take = remaining.min(balance.getAvailableQuantity());
            InventoryReservationBatchAllocation allocation = allocations.get(balance.getInventoryBatch().getId());
            if (allocation == null) {
                allocation = new InventoryReservationBatchAllocation();
                allocation.setInventoryBatch(balance.getInventoryBatch());
                reservation.addBatchAllocation(allocation);
            } else if (Boolean.TRUE.equals(allocation.getIsDeleted())
                    || (allocation.getStatus() != ReservationStatus.RESERVED
                    && !(allocation.getStatus() == ReservationStatus.RELEASED && allocation.getQuantity().signum() == 0))) {
                throw new BadRequestException("Phân bổ nguyên liệu bán hàng không hợp lệ");
            }
            allocation.setStatus(ReservationStatus.RESERVED);
            allocation.setQuantity(allocation.getQuantity().add(take));
            balance.setQuantityReserved(balance.getQuantityReserved().add(take));
            stockMutationService.recordStockChange(balance);
            remaining = remaining.subtract(take);
            if (balance.getAvailableQuantity().signum() == 0) {
                batches.removeFirst();
            }
        }
    }
}
