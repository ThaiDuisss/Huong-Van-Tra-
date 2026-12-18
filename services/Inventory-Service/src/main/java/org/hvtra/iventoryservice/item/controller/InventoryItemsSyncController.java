package org.hvtra.iventoryservice.item.controller;

import lombok.RequiredArgsConstructor;
import org.hvtra.commonservice.common_core.domain.constants.Role;
import org.hvtra.commonservice.common_core.utils.SecurityUtils;
import org.hvtra.iventoryservice.item.service.InventoryItemsSyncService;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/inventory/inventory-items/sync")
public class InventoryItemsSyncController {
    private final InventoryItemsSyncService service;

    @GetMapping
    public List<InventoryItemsSyncService.Gap> preview() {
        checkAccess();
        return service.preview();
    }

    @PostMapping
    public void sync(@RequestBody InventoryItemsSyncService.Request request) {
        checkAccess();
        service.sync(request);
    }

    @PostMapping("/bulk")
    public List<InventoryItemsSyncService.Result> bulk(@RequestBody List<InventoryItemsSyncService.Request> requests) {
        checkAccess();
        return service.bulk(requests);
    }

    private void checkAccess() {
        if (!SecurityUtils.hasRole(Role.SUPER_ADMIN) && !SecurityUtils.hasRole(Role.MANAGER)) {
            throw new AccessDeniedException("Bạn không có quyền đồng bộ dữ liệu kho");
        }
    }
}
