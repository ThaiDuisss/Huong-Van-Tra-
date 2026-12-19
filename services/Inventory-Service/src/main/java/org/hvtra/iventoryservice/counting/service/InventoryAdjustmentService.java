package org.hvtra.iventoryservice.counting.service;

import org.hvtra.iventoryservice.counting.dto.response.AdjustmentResponse;
import org.hvtra.iventoryservice.domain.entity.counting.InventoryCount;
import org.hvtra.iventoryservice.domain.entity.document.InventoryAdjustment;
import org.hvtra.iventoryservice.domain.enums.InventoryDocumentStatus;
import org.hvtra.iventoryservice.shared.pagination.PageResponse;
import org.springframework.data.domain.Pageable;

import java.util.UUID;

public interface InventoryAdjustmentService {
    PageResponse<AdjustmentResponse> findAll(
            UUID branchId, InventoryDocumentStatus status, String keyword, Pageable pageable);
    AdjustmentResponse findById(UUID id);
    /** @param approvalNote ghi chú của người duyệt, nối vào ghi chú phiếu điều chỉnh; có thể null. */
    InventoryAdjustment createAndPostFromCount(InventoryCount count, UUID approvedBy, String approvalNote);
}
