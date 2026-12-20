package org.hvtra.iventoryservice.replenishmentAlert.service;

import lombok.extern.slf4j.Slf4j;
import org.hvtra.iventoryservice.domain.entity.InventoryReplenishmentAlert;
import org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertType;
import org.hvtra.iventoryservice.replenishmentAlert.repository.InventoryReplenishmentAlertRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * Mở cảnh báo bổ sung hàng mà không bao giờ làm hỏng nghiệp vụ gọi nó.
 *
 * <p>Bảng cảnh báo có khóa duy nhất cho mỗi (mặt hàng, vị trí, loại) đang mở. Nhiều luồng cùng
 * "kiểm tra rồi thêm" (bán hàng, giao đơn chờ, listener bất đồng bộ…) nên có thể đụng khóa. Trước
 * đây lỗi trùng khóa rollback cả giao dịch bán/giao hàng. Giờ việc ghi cảnh báo chạy trong giao dịch
 * riêng sau khi giao dịch gọi đã commit; trùng khóa nghĩa là cảnh báo đã có, chỉ ghi log.
 */
@Slf4j
@Component
public class ReplenishmentAlertWriter {

    private static final List<InventoryReplenishmentAlertStatus> ACTIVE_STATUSES = List.of(
            InventoryReplenishmentAlertStatus.OPEN,
            InventoryReplenishmentAlertStatus.ACKNOWLEDGED,
            InventoryReplenishmentAlertStatus.ORDERED);

    private final InventoryReplenishmentAlertRepository alertRepository;
    private final TransactionTemplate newTransaction;

    public ReplenishmentAlertWriter(InventoryReplenishmentAlertRepository alertRepository,
                                    PlatformTransactionManager transactionManager) {
        this.alertRepository = alertRepository;
        this.newTransaction = new TransactionTemplate(transactionManager);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * @param alert       cảnh báo mới (chưa lưu)
     * @param alreadyOpen kiểm tra đã có cảnh báo đang mở tương ứng chưa; chạy lại trước khi ghi
     * @return true nếu chưa có cảnh báo đang mở và cảnh báo này được yêu cầu ghi
     */
    public boolean openIfAbsent(InventoryReplenishmentAlert alert, BooleanSupplier alreadyOpen) {
        if (alreadyOpen.getAsBoolean()) {
            return false;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            // Ghi sau commit: giao dịch gọi đã nhả khóa, và lỗi ghi cảnh báo không thể rollback nó.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    insert(alert, alreadyOpen);
                }
            });
        } else {
            insert(alert, alreadyOpen);
        }
        return true;
    }

    public boolean openOrAccumulate(InventoryReplenishmentAlert alert, BigDecimal addQuantity,
                                    Collection<InventoryReplenishmentAlertType> relatedTypes) {
        BigDecimal quantityToAdd = addQuantity != null && addQuantity.signum() > 0 ? addQuantity : null;
        if (quantityToAdd == null && alertRepository.existsOpenAlert(
                alert.getInventoryItem().getId(), alert.getLocation().getId(), relatedTypes)) {
            return false;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    upsert(alert, quantityToAdd, relatedTypes);
                }
            });
        } else {
            upsert(alert, quantityToAdd, relatedTypes);
        }
        return true;
    }

    private void upsert(InventoryReplenishmentAlert alert, BigDecimal quantityToAdd,
                        Collection<InventoryReplenishmentAlertType> relatedTypes) {
        UUID itemId = alert.getInventoryItem().getId();
        UUID locationId = alert.getLocation().getId();
        try {
            newTransaction.executeWithoutResult(status -> {
                List<InventoryReplenishmentAlert> activeAlerts = alertRepository
                        .findByItemAndLocationAndStatusInForUpdate(itemId, locationId, ACTIVE_STATUSES).stream()
                        .filter(a -> relatedTypes.contains(a.getAlertType()))
                        .toList();
                if (!activeAlerts.isEmpty()) {
                    if (quantityToAdd != null) {
                        InventoryReplenishmentAlert current = activeAlerts.stream()
                                .filter(a -> a.getAlertType() == alert.getAlertType())
                                .findFirst()
                                .orElse(activeAlerts.get(0));
                        current.setSuggestedQuantity(current.getSuggestedQuantity().add(quantityToAdd));
                        current.setAvailableQuantitySnapshot(alert.getAvailableQuantitySnapshot());
                        alertRepository.save(current);
                    }
                    return;
                }
                reopenOrInsert(alert);
            });
        } catch (DataIntegrityViolationException duplicate) {
            log.info("Replenishment alert already open, skipped: item={}, location={}, type={}, addQuantity={}",
                    itemId, locationId, alert.getAlertType(), quantityToAdd);
        } catch (RuntimeException ex) {
            log.warn("Cannot open or accumulate replenishment alert: item={}, location={}, type={}, addQuantity={}",
                    itemId, locationId, alert.getAlertType(), quantityToAdd, ex);
        }
    }

    private void insert(InventoryReplenishmentAlert alert, BooleanSupplier alreadyOpen) {
        try {
            newTransaction.executeWithoutResult(status -> {
                if (!alreadyOpen.getAsBoolean()) {
                    reopenOrInsert(alert);
                }
            });
        } catch (DataIntegrityViolationException duplicate) {
            log.info("Replenishment alert already open, skipped: item={}, location={}, type={}",
                    alert.getInventoryItem().getId(), alert.getLocation().getId(), alert.getAlertType());
        } catch (RuntimeException ex) {
            log.warn("Cannot open replenishment alert: item={}, location={}, type={}",
                    alert.getInventoryItem().getId(), alert.getLocation().getId(), alert.getAlertType(), ex);
        }
    }

    private void reopenOrInsert(InventoryReplenishmentAlert alert) {
        UUID itemId = alert.getInventoryItem().getId();
        UUID locationId = alert.getLocation().getId();
        List<InventoryReplenishmentAlert> previousAlerts =
                alertRepository.findByItemAndLocationAndAlertTypeForUpdate(itemId, locationId, alert.getAlertType());
        if (previousAlerts.isEmpty()) {
            alertRepository.saveAndFlush(alert);
            return;
        }
        InventoryReplenishmentAlert reopened = previousAlerts.get(0);
        if (reopened.getStatus() != InventoryReplenishmentAlertStatus.RESOLVED) {
            return;
        }
        reopened.setStatus(InventoryReplenishmentAlertStatus.OPEN);
        reopened.setAvailableQuantitySnapshot(alert.getAvailableQuantitySnapshot());
        reopened.setReorderPointSnapshot(alert.getReorderPointSnapshot());
        reopened.setSuggestedQuantity(alert.getSuggestedQuantity());
        reopened.setOpenedAt(alert.getOpenedAt());
        reopened.setAcknowledgedBy(null);
        reopened.setAcknowledgedAt(null);
        reopened.setOrderedAt(null);
        reopened.setResolvedAt(null);
        alertRepository.saveAndFlush(reopened);
    }
}
