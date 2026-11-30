package org.hvtra.iventoryservice.replenishmentpolicy.dto.response;

import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.replenishmentpolicy.dto.ReplenishmentSuggestionType;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Số lượng nên bổ sung cho một mặt hàng đang chạm ngưỡng tối thiểu, kèm các con số đã dùng để tính
 * (để giao diện giải thích được vì sao ra số này).
 *
 * <pre>
 * projectedStock    = currentStock + incomingQuantity - committedQuantity
 * targetStock       = maximumStock (chưa cấu hình thì dùng minimumStock)
 * suggestedQuantity = targetStock - projectedStock (làm tròn lên; phiếu nhập kệ không vượt sourceAvailable)
 * </pre>
 */
public record ReplenishmentSuggestionResponse(
        ReplenishmentSuggestionType type,
        UUID inventoryItemId,
        UUID productVariantId,
        String itemCode,
        String itemName,
        InventoryItemType itemType,
        UUID unitId,
        BigDecimal minimumStock,
        BigDecimal maximumStock,
        BigDecimal targetStock,
        /** Tồn khả dụng tại nơi cần bổ sung (kệ, hoặc kho). */
        BigDecimal currentStock,
        /** Hàng sắp về: lệnh sản xuất chưa xong (không gắn đơn chờ) hoặc phiếu nhập chưa ghi sổ. */
        BigDecimal incomingQuantity,
        /** Nguyên liệu các lệnh sản xuất đang mở còn cần mà chưa giữ chỗ. */
        BigDecimal committedQuantity,
        BigDecimal projectedStock,
        BigDecimal suggestedQuantity,
        /** Phiếu nhập kệ: tồn khả dụng trong kho để chuyển lên; loại khác là null. */
        BigDecimal sourceAvailable,
        /** Phiếu nhập kệ: số gợi ý đã bị giới hạn bởi tồn trong kho. */
        boolean limitedBySource,
        /** Phiếu nhập nguyên liệu: nhà cung cấp của lần nhập đã ghi sổ gần nhất. */
        UUID lastSupplierId,
        String note
) {
}
