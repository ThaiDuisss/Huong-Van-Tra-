package org.hvtra.iventoryservice.counting.dto.response;

import org.hvtra.iventoryservice.counting.dto.response.InventoryTakeResponse.AdjustmentSummary;
import org.hvtra.iventoryservice.domain.enums.InventoryCountScopeType;
import org.hvtra.iventoryservice.domain.enums.InventoryCountStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryCountType;

import java.time.Instant;
import java.util.UUID;

/**
 * Dòng của danh sách phiếu kiểm kê: chỉ thông tin hiển thị trên bảng và số liệu tiến độ đã tổng hợp,
 * không kèm lines / attempts / phạm vi như {@link InventoryTakeResponse} (dùng cho màn chi tiết).
 */
public record InventoryTakeSummaryResponse(
        UUID id,
        String countCode,
        UUID branchId,
        InventoryCountType countType,
        InventoryCountScopeType scopeType,
        InventoryCountStatus status,
        Boolean blindCount,
        Instant startedAt,
        Instant submittedAt,
        Instant completedAt,
        String returnReason,
        Instant cancelledAt,
        String cancelReason,
        String note,
        Instant createdAt,
        UUID createdBy,
        AdjustmentSummary adjustmentDocument,
        long totalLines,
        long countedLines,
        long varianceLines,
        /** Phiên bị bỏ dở: đang đếm hoặc chờ duyệt quá ngưỡng {@code inventory.counting.stale-after}. */
        boolean stale
) {}
