package org.hvtra.iventoryservice.stock.service;

import lombok.RequiredArgsConstructor;
import org.hvtra.iventoryservice.replenishmentAlert.event.InventoryStockChangedEvent.StockTarget;
import org.hvtra.iventoryservice.replenishmentAlert.event.StockChangePublisher;
import org.hvtra.iventoryservice.domain.entity.InventoryBalance;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Trung tâm lưu biến động tồn kho (InventoryBalance) và tự động gom các cặp (itemId, locationId)
 * trong cùng transaction để phát sự kiện kiểm tra ngưỡng tồn kho bất đồng bộ 1 lần trước khi commit.
 */
@Service
@RequiredArgsConstructor
public class InventoryStockMutationService {

    private static final Object TX_TARGETS_KEY = new Object();

    private final InventoryBalanceRepository balanceRepository;
    private final StockChangePublisher stockChangePublisher;

    public InventoryBalance saveBalance(InventoryBalance balance) {
        InventoryBalance saved = balanceRepository.save(balance);
        recordStockChange(saved);
        return saved;
    }

    public InventoryBalance setOnHand(InventoryBalance balance, BigDecimal afterOnHand) {
        balance.setQuantityOnHand(afterOnHand);
        return saveBalance(balance);
    }

    public InventoryBalance reserve(InventoryBalance balance, BigDecimal quantity) {
        BigDecimal current = balance.getQuantityReserved() != null ? balance.getQuantityReserved() : BigDecimal.ZERO;
        balance.setQuantityReserved(current.add(quantity));
        return saveBalance(balance);
    }

    public InventoryBalance releaseReserved(InventoryBalance balance, BigDecimal quantity) {
        BigDecimal current = balance.getQuantityReserved() != null ? balance.getQuantityReserved() : BigDecimal.ZERO;
        BigDecimal next = current.subtract(quantity);
        balance.setQuantityReserved(next.compareTo(BigDecimal.ZERO) < 0 ? BigDecimal.ZERO : next);
        return saveBalance(balance);
    }

    public InventoryBalance consumeReserved(InventoryBalance balance, BigDecimal quantity) {
        BigDecimal onHand = balance.getQuantityOnHand() != null ? balance.getQuantityOnHand() : BigDecimal.ZERO;
        balance.setQuantityOnHand(onHand.subtract(quantity));
        BigDecimal reserved = balance.getQuantityReserved() != null ? balance.getQuantityReserved() : BigDecimal.ZERO;
        BigDecimal nextReserved = reserved.subtract(quantity);
        balance.setQuantityReserved(nextReserved.compareTo(BigDecimal.ZERO) < 0 ? BigDecimal.ZERO : nextReserved);
        return saveBalance(balance);
    }

    @SuppressWarnings("unchecked")
    private void recordStockChange(InventoryBalance balance) {
        if (stockChangePublisher == null || balance == null
                || balance.getInventoryItem() == null || balance.getLocation() == null) {
            return;
        }
        UUID itemId = balance.getInventoryItem().getId();
        UUID locationId = balance.getLocation().getId();
        if (itemId == null || locationId == null) {
            return;
        }

        StockTarget target = new StockTarget(itemId, locationId);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            stockChangePublisher.publish(itemId, locationId);
            return;
        }

        Set<StockTarget> targets = (Set<StockTarget>) TransactionSynchronizationManager.getResource(TX_TARGETS_KEY);
        if (targets == null) {
            targets = new LinkedHashSet<>();
            TransactionSynchronizationManager.bindResource(TX_TARGETS_KEY, targets);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    if (readOnly) {
                        return;
                    }
                    Set<StockTarget> collected = (Set<StockTarget>) TransactionSynchronizationManager.unbindResourceIfPossible(TX_TARGETS_KEY);
                    if (collected != null && !collected.isEmpty()) {
                        stockChangePublisher.publishAll(new ArrayList<>(collected));
                    }
                }

                @Override
                public void afterCompletion(int status) {
                    TransactionSynchronizationManager.unbindResourceIfPossible(TX_TARGETS_KEY);
                }
            });
        }
        targets.add(target);
    }
}
