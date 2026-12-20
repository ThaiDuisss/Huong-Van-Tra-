package org.hvtra.iventoryservice.counting.mapper;

import org.hvtra.commonservice.common_core.domain.constants.Role;
import org.hvtra.iventoryservice.counting.dto.response.InventoryTakeLineResponse;
import org.hvtra.iventoryservice.counting.dto.response.InventoryTakeResponse;
import org.hvtra.iventoryservice.counting.dto.response.InventoryTakeResponse.AdjustmentSummary;
import org.hvtra.iventoryservice.counting.dto.response.InventoryTakeSummaryResponse;
import org.hvtra.iventoryservice.counting.repository.projection.InventoryCountLineStats;
import org.hvtra.iventoryservice.domain.entity.document.InventoryAdjustment;
import org.hvtra.iventoryservice.domain.entity.batch.InventoryBatch;
import org.hvtra.iventoryservice.domain.entity.counting.InventoryCount;
import org.hvtra.iventoryservice.domain.entity.counting.InventoryCountLine;
import org.springframework.stereotype.Component;
import org.hvtra.commonservice.common_core.utils.SecurityUtils;
import org.hvtra.iventoryservice.domain.enums.InventoryCountStatus;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class InventoryTakeMapper {

    /**
     * @param unitSymbols            ký hiệu đơn vị theo unitId; thiếu thì dòng có {@code unitSymbol} null.
     * @param largeVarianceThreshold ngưỡng tổng giá trị chênh lệch phải kèm ghi chú duyệt.
     */
    public InventoryTakeResponse toResponse(
            InventoryCount count, Map<UUID, String> unitSymbols, BigDecimal largeVarianceThreshold) {
        var adjustment = count.getAdjustmentDocument();
        return new InventoryTakeResponse(
                count.getId(),
                count.getCountCode(),
                count.getBranchId(),
                count.getWarehouseId(),
                count.getCountType(),
                count.getScopeType(),
                count.getStatus(),
                count.getLockMode(),
                count.getBlindCount(),
                count.getStartedAt(),
                count.getSubmittedAt(),
                count.getCompletedAt(),
                count.getCompletedBy(),
                count.getReturnReason(),
                count.getCancelledAt(),
                count.getCancelledBy(),
                count.getCancelReason(),
                count.getNote(),
                count.getCreatedAt(),
                count.getCreatedBy(),
                List.copyOf(count.getScopeLocationIds()),
                List.copyOf(count.getScopeInventoryItemIds()),
                List.copyOf(count.getScopeBatchIds()),
                count.getAssignments().stream()
                        .map(assignment -> new InventoryTakeResponse.AssignmentSummary(
                                assignment.getId(),
                                assignment.getUserId(),
                                assignment.getRole(),
                                assignment.getStatus(),
                                assignment.getLocation() == null ? null : assignment.getLocation().getId()))
                        .toList(),
                toAdjustmentSummary(adjustment),
                count.getLines().stream()
                        .map(line -> toLineResponse(line, shouldHideExpectedQuantities(count), unitSymbols))
                        .toList(),
                count.hasLargeVariance(largeVarianceThreshold),
                largeVarianceThreshold
        );
    }

    /** Dòng danh sách; {@code stats} null nghĩa là phiếu chưa có dòng nào. */
    public InventoryTakeSummaryResponse toSummaryResponse(
            InventoryCount count, InventoryCountLineStats stats, boolean stale) {
        return new InventoryTakeSummaryResponse(
                count.getId(),
                count.getCountCode(),
                count.getBranchId(),
                count.getCountType(),
                count.getScopeType(),
                count.getStatus(),
                count.getBlindCount(),
                count.getStartedAt(),
                count.getSubmittedAt(),
                count.getCompletedAt(),
                count.getReturnReason(),
                count.getCancelledAt(),
                count.getCancelReason(),
                count.getNote(),
                count.getCreatedAt(),
                count.getCreatedBy(),
                toAdjustmentSummary(count.getAdjustmentDocument()),
                stats == null ? 0 : zeroIfNull(stats.getTotalLines()),
                stats == null ? 0 : zeroIfNull(stats.getCountedLines()),
                stats == null ? 0 : zeroIfNull(stats.getVarianceLines()),
                stale
        );
    }

    private AdjustmentSummary toAdjustmentSummary(InventoryAdjustment adjustment) {
        if (adjustment == null) {
            return null;
        }
        return new AdjustmentSummary(
                adjustment.getId(),
                adjustment.getDocumentCode(),
                adjustment.getDocumentType(),
                adjustment.getStatus(),
                adjustment.getApprovedBy(),
                adjustment.getApprovedAt(),
                adjustment.getPostedAt()
        );
    }

    private static long zeroIfNull(Long value) {
        return value == null ? 0 : value;
    }

    private InventoryTakeLineResponse toLineResponse(
            InventoryCountLine line, boolean hideExpected, Map<UUID, String> unitSymbols) {
        InventoryBatch batch = line.getInventoryBatch();
        var item = line.getInventoryItem();
        var location = line.getLocation();
        return new InventoryTakeLineResponse(
                line.getId(),
                item.getId(),
                item.getReferenceCode(),
                item.getName(),
                location.getId(),
                location.getName(),
                item.getUnitId() == null ? null : unitSymbols.get(item.getUnitId()),
                batch != null ? batch.getId() : null,
                batch != null ? batch.getBatchCode() : null,
                batch != null ? batch.getExpiryDate() : null,
                hideExpected ? null : line.getSnapshotQuantity(),
                line.getMovementQuantity(),
                hideExpected ? null : line.getExpectedQuantity(),
                hideExpected ? null : line.getSnapshotUnitCost(),
                line.hasBeenCounted(),
                line.getCountedQuantity(),
                line.getVarianceQuantity(),
                line.getVarianceValue(),
                line.getGoodQuantity(),
                line.getDamagedQuantity(),
                line.getExpiredQuantity(),
                line.getQuarantinedQuantity(),
                line.getReasonCode(),
                line.getNote(),
                line.getAttempts().stream()
                        .map(attempt -> new InventoryTakeLineResponse.AttemptSummary(
                                attempt.getId(), attempt.getAttemptNo(), attempt.getCounterId(),
                                attempt.getCountedQuantity(), attempt.getNote(),
                                attempt.getSubmittedAt()))
                        .toList()
        );
    }

    private boolean shouldHideExpectedQuantities(InventoryCount count) {
        if (!Boolean.TRUE.equals(count.getBlindCount()) || count.getStatus() != InventoryCountStatus.COUNTING) {
            return false;
        }
        return !SecurityUtils.hasAnyRole(Role.SUPER_ADMIN, Role.MANAGER);
    }
}
