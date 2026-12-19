package org.hvtra.iventoryservice.counting.controller;

import org.hvtra.iventoryservice.counting.dto.response.AdjustmentResponse;
import org.hvtra.iventoryservice.counting.service.InventoryAdjustmentService;
import org.hvtra.iventoryservice.domain.enums.InventoryDocumentStatus;
import org.hvtra.iventoryservice.shared.pagination.PageResponse;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/inventory/adjustments")
public class InventoryAdjustmentController {

    private final InventoryAdjustmentService service;

    public InventoryAdjustmentController(InventoryAdjustmentService service) {
        this.service = service;
    }

    @GetMapping
    public PageResponse<AdjustmentResponse> findAll(
            @RequestParam(required = false) UUID branchId,
            @RequestParam(required = false) InventoryDocumentStatus status,
            @RequestParam(required = false) String keyword,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return service.findAll(branchId, status, keyword, pageable);
    }

    @GetMapping("/{id}")
    public AdjustmentResponse findById(@PathVariable UUID id) {
        return service.findById(id);
    }
}
