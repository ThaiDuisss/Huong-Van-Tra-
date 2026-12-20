package org.hvtra.iventoryservice.production.event;

import lombok.extern.slf4j.Slf4j;
import org.hvtra.iventoryservice.domain.enums.InventoryDocumentStatus;
import org.hvtra.iventoryservice.domain.enums.ProductionOrderStatus;
import org.hvtra.iventoryservice.goodsreceipt.repository.GoodsReceiptRepository;
import org.hvtra.iventoryservice.goodsreceipt.event.MaterialReceiptPostedEvent;
import org.hvtra.iventoryservice.production.repository.ProductionOrderRepository;
import org.hvtra.iventoryservice.production.service.ProductionOrderService;
import org.hvtra.iventoryservice.reservation.service.PendingMaterialService;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Sau ghi sổ, ưu tiên các lệnh chờ hàng cùng kho theo thứ tự tạo, rồi mới giữ bù cho SALE. */
@Slf4j
@Component
public class SourceOrderMaterialLockListener {

    private static final List<ProductionOrderStatus> WAITING_STATUSES =
            List.of(ProductionOrderStatus.DRAFT, ProductionOrderStatus.PENDING_APPROVAL);

    private final ProductionOrderRepository productionOrderRepository;
    private final ProductionOrderService productionOrderService;
    private final GoodsReceiptRepository goodsReceiptRepository;
    private final PendingMaterialService pendingMaterialService;

    public SourceOrderMaterialLockListener(ProductionOrderRepository productionOrderRepository,
                                           ProductionOrderService productionOrderService,
                                           GoodsReceiptRepository goodsReceiptRepository,
                                           PendingMaterialService pendingMaterialService) {
        this.productionOrderRepository = productionOrderRepository;
        this.productionOrderService = productionOrderService;
        this.goodsReceiptRepository = goodsReceiptRepository;
        this.pendingMaterialService = pendingMaterialService;
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onMaterialReceiptPosted(MaterialReceiptPostedEvent event) {
        if (event == null || event.materialItemIds() == null || event.materialItemIds().isEmpty()) {
            return;
        }
        UUID locationId;
        List<UUID> orderIds;
        try {
            var receipt = goodsReceiptRepository.findByIdAndIsDeletedFalse(event.goodsReceiptId()).orElse(null);
            if (receipt == null || receipt.getStatus() != InventoryDocumentStatus.POSTED
                    || receipt.getLocationId() == null || !receipt.getLocationId().equals(event.locationId())) {
                return;
            }
            locationId = receipt.getLocationId();
            orderIds = productionOrderRepository.findSourceOrderIdsUsingIngredients(
                    locationId, WAITING_STATUSES, event.materialItemIds());
        } catch (RuntimeException exception) {
            log.warn("Cannot look up backorder production orders after receipt {}: {}",
                    event.goodsReceiptId(), exception.getMessage());
            return;
        }
        boolean failed = false;
        for (UUID orderId : orderIds) {
            try {
                productionOrderService.reserveMaterialsForSourceOrder(orderId);
            } catch (RuntimeException exception) {
                failed = true;
                log.warn("Locking materials for production order {} after receipt {} failed: {}",
                        orderId, event.goodsReceiptId(), exception.getMessage());
            }
        }
        if (failed) return;
        reservePendingSales(event, event.materialItemIds());
    }

    private void reservePendingSales(MaterialReceiptPostedEvent event, Set<UUID> itemIds) {
        try {
            pendingMaterialService.reservePendingMaterials(event.locationId(), itemIds);
        } catch (RuntimeException exception) {
            if (itemIds.size() == 1) {
                log.error("Cannot reserve pending material {} after receipt {} at location {}",
                        itemIds, event.goodsReceiptId(), event.locationId(), exception);
                return;
            }
            log.warn("Retrying pending materials separately after receipt {}", event.goodsReceiptId(), exception);
            for (UUID itemId : itemIds) {
                reservePendingSales(event, Set.of(itemId));
            }
        }
    }
}
