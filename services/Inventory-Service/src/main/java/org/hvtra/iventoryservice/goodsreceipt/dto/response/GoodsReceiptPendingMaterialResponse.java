package org.hvtra.iventoryservice.goodsreceipt.dto.response;

import java.math.BigDecimal;
import java.util.UUID;

public record GoodsReceiptPendingMaterialResponse(
        UUID inventoryItemId,
        BigDecimal pendingQuantity,
        BigDecimal incomingQuantity,
        BigDecimal suggestedQuantity
) {
}
