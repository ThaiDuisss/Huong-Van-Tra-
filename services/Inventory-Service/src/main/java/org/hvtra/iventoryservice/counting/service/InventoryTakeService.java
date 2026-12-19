package org.hvtra.iventoryservice.counting.service;

import org.hvtra.iventoryservice.counting.dto.request.CreateInventoryTakeRequest;
import org.hvtra.iventoryservice.counting.dto.request.UpdateInventoryCountsRequest;
import org.hvtra.iventoryservice.counting.dto.request.ReturnForRecountRequest;
import org.hvtra.iventoryservice.counting.dto.response.InventoryTakeResponse;
import org.hvtra.iventoryservice.counting.dto.response.InventoryTakeSummaryResponse;
import org.hvtra.iventoryservice.domain.enums.InventoryCountScopeType;
import org.hvtra.iventoryservice.domain.enums.InventoryCountStatus;
import org.hvtra.iventoryservice.shared.pagination.PageResponse;
import org.springframework.data.domain.Pageable;

import java.util.UUID;
import java.util.List;

public interface InventoryTakeService {
    PageResponse<InventoryTakeSummaryResponse> findAll(UUID branchId, List<InventoryCountStatus> statuses,
                                                 InventoryCountScopeType scopeType, String keyword,
                                                 Boolean staleOnly, Pageable pageable);
    InventoryTakeResponse findById(UUID id);
    InventoryTakeResponse create(CreateInventoryTakeRequest request);
    InventoryTakeResponse start(UUID id);
    InventoryTakeResponse updateCounts(UUID id, UpdateInventoryCountsRequest request);
    InventoryTakeResponse finish(UUID id);
    InventoryTakeResponse approve(UUID id, String approvalNote);
    InventoryTakeResponse returnForRecount(UUID id, ReturnForRecountRequest request);
    InventoryTakeResponse cancel(UUID id, String reason);
}
