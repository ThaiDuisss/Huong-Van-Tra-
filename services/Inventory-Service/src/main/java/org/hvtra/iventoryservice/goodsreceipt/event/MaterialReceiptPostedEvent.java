package org.hvtra.iventoryservice.goodsreceipt.event;

import java.util.Set;
import java.util.UUID;

/**
 * Phát ra khi một phiếu nhập kho có nguyên liệu được ghi sổ (tồn nguyên liệu tăng). Chỉ xử lý sau khi commit.
 *
 * @param materialItemIds id InventoryItem (loại INGREDIENT) vừa được nhập
 */
public record MaterialReceiptPostedEvent(UUID goodsReceiptId, UUID locationId, Set<UUID> materialItemIds) {
}
