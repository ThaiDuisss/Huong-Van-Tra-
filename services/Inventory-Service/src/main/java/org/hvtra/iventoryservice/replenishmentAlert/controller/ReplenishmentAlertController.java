package org.hvtra.iventoryservice.replenishmentAlert.controller;

import lombok.RequiredArgsConstructor;
import org.hvtra.commonservice.common_core.logging.action.UserAction;
import org.hvtra.iventoryservice.replenishmentAlert.dto.response.ReplenishmentAlertResponse;
import org.hvtra.iventoryservice.replenishmentAlert.dto.response.ReplenishmentAlertSummaryResponse;
import org.hvtra.iventoryservice.replenishmentAlert.service.ReplenishmentAlertService;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertType;
import org.hvtra.iventoryservice.shared.pagination.PageResponse;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/inventory/replenishment-alerts")
@RequiredArgsConstructor
public class ReplenishmentAlertController {

    private final ReplenishmentAlertService alertService;

    @GetMapping
    public PageResponse<ReplenishmentAlertResponse> findAll(
            @RequestParam(name = "status", required = false) InventoryReplenishmentAlertStatus status,
            @RequestParam(name = "alertType", required = false) InventoryReplenishmentAlertType alertType,
            @RequestParam(name = "inventoryItemId", required = false) UUID inventoryItemId,
            @RequestParam(name = "itemType", required = false) InventoryItemType itemType,
            @RequestParam(name = "search", required = false) String search,
            @PageableDefault(size = 20, sort = "openedAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return alertService.findAll(status, alertType, inventoryItemId, itemType, search, pageable);
    }

    @GetMapping("/summary")
    public ReplenishmentAlertSummaryResponse getSummary() {
        return alertService.getSummary();
    }

    @PatchMapping("/{id}/status")
    @UserAction(value = "REPLENISHMENT_ALERT_STATUS_UPDATE", entityType = "InventoryReplenishmentAlert", entityId = "#id")
    public ReplenishmentAlertResponse updateStatus(
            @PathVariable("id") UUID id,
            @RequestParam("status") InventoryReplenishmentAlertStatus status
    ) {
        return alertService.updateStatus(id, status);
    }
}
