package org.hvtra.iventoryservice.production.event;

import lombok.extern.slf4j.Slf4j;
import org.hvtra.iventoryservice.domain.enums.ProductionOrderStatus;
import org.hvtra.iventoryservice.goodsreceipt.event.MaterialReceiptPostedEvent;
import org.hvtra.iventoryservice.production.repository.ProductionOrderRepository;
import org.hvtra.iventoryservice.production.service.ProductionOrderService;
import org.hvtra.iventoryservice.reservation.service.PendingMaterialService;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;
import java.util.UUID;

/**
 * Nguyên liệu vừa nhập kho xong: khóa ngay nguyên liệu cho các lệnh sản xuất của đơn chờ hàng đang chờ nguyên
 * liệu đó ("mua trước trừ sau phải khóa"), lệnh tạo trước được khóa trước. Mỗi lệnh khóa trong transaction riêng
 * của {@link ProductionOrderService#reserveMaterialsForSourceOrder}; lệnh vẫn thiếu thì để nguyên, lỗi của một
 * lệnh không ảnh hưởng lệnh khác và không ảnh hưởng phiếu nhập đã ghi sổ.
 */
@Slf4j
@Component
public class SourceOrderMaterialLockListener {

    private static final List<ProductionOrderStatus> WAITING_STATUSES =
            List.of(ProductionOrderStatus.DRAFT, ProductionOrderStatus.PENDING_APPROVAL);

    private final ProductionOrderRepository productionOrderRepository;
    private final ProductionOrderService productionOrderService;

    private final PendingMaterialService pendingMaterialService;

    public SourceOrderMaterialLockListener(ProductionOrderRepository productionOrderRepository,
                                           ProductionOrderService productionOrderService,
                                           PendingMaterialService pendingMaterialService) {
        this.pendingMaterialService = pendingMaterialService;
        this.productionOrderRepository = productionOrderRepository;
        this.productionOrderService = productionOrderService;
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onMaterialReceiptPosted(MaterialReceiptPostedEvent event) {
        if (event == null || event.materialItemIds() == null || event.materialItemIds().isEmpty()) {
            return;
        }
        reserveSourceOrders(event);
        try {
            pendingMaterialService.reservePendingMaterials(event.locationId(), event.materialItemIds());
        } catch (RuntimeException exception) {
            log.error("Cannot reserve pending materials after receipt {} at location {}",
                    event.goodsReceiptId(), event.locationId(), exception);
        }
    }

    private void reserveSourceOrders(MaterialReceiptPostedEvent event) {
        List<UUID> orderIds;
        try {
            orderIds = productionOrderRepository.findSourceOrderIdsUsingIngredients(
                    WAITING_STATUSES, event.materialItemIds());
        } catch (RuntimeException exception) {
            log.warn("Cannot look up backorder production orders after receipt {}: {}",
                    event.goodsReceiptId(), exception.getMessage());
            return;
        }
        for (UUID orderId : orderIds) {
            try {
                productionOrderService.reserveMaterialsForSourceOrder(orderId);
            } catch (RuntimeException exception) {
                log.warn("Locking materials for production order {} after receipt {} failed: {}",
                        orderId, event.goodsReceiptId(), exception.getMessage());
            }
        }
    }
}
