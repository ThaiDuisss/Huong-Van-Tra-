package org.hvtra.iventoryservice.stock.dto.request;

import java.util.List;
import java.util.UUID;

/**
 * @param orderId hóa đơn nháp POS (tùy chọn): số "Trên kệ" cộng lại phần chính hóa đơn này đang giữ trên kệ,
 *                để POS so số khách đặt với hàng thật có trên kệ cho đơn (SHELF-01).
 */
public record StockVariantBatchRequest(
        List<UUID> variantIds,
        UUID warehouseId,
        UUID orderId
) {
    public StockVariantBatchRequest(List<UUID> variantIds, UUID warehouseId) {
        this(variantIds, warehouseId, null);
    }
}
