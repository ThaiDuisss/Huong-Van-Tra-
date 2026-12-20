package org.hvtra.iventoryservice.replenishmentAlert.controller;

import lombok.RequiredArgsConstructor;
import org.hvtra.commonservice.common_core.logging.action.UserAction;
import org.hvtra.iventoryservice.replenishmentAlert.dto.ReplenishmentSuggestionType;
import org.hvtra.iventoryservice.replenishmentAlert.dto.response.ReplenishmentAlertResponse;
import org.hvtra.iventoryservice.replenishmentAlert.dto.response.ReplenishmentAlertSummaryResponse;
import org.hvtra.iventoryservice.replenishmentAlert.dto.response.ReplenishmentSuggestionResponse;
import org.hvtra.iventoryservice.replenishmentAlert.service.ReplenishmentAlertService;
import org.hvtra.iventoryservice.replenishmentAlert.service.ReplenishmentSuggestionService;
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

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/inventory")
@RequiredArgsConstructor
public class ReplenishmentAlertController {

    private final ReplenishmentAlertService alertService;
    private final ReplenishmentSuggestionService suggestionService;

    @GetMapping("/replenishment-alerts")
    public PageResponse<ReplenishmentAlertResponse> findAll(
            @RequestParam(name = "status", required = false) InventoryReplenishmentAlertStatus status,
            @RequestParam(name = "alertType", required = false) InventoryReplenishmentAlertType alertType,
            @RequestParam(name = "itemType", required = false) InventoryItemType itemType,
            @RequestParam(name = "inventoryItemId", required = false) UUID inventoryItemId,
            @RequestParam(name = "search", required = false) String search,
            @PageableDefault(size = 20, sort = "openedAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return alertService.findAll(status, alertType, itemType, inventoryItemId, search, pageable);
    }

    @GetMapping("/replenishment-alerts/summary")
    public ReplenishmentAlertSummaryResponse getSummary() {
        return alertService.getSummary();
    }

    @PatchMapping("/replenishment-alerts/{id}/status")
    @UserAction(value = "REPLENISHMENT_ALERT_STATUS_UPDATE", entityType = "InventoryReplenishmentAlert", entityId = "#id")
    public ReplenishmentAlertResponse updateStatus(
            @PathVariable("id") UUID id,
            @RequestParam("status") InventoryReplenishmentAlertStatus status
    ) {
        return alertService.updateStatus(id, status);
    }

    @GetMapping("/replenishment-suggestions")
    public List<ReplenishmentSuggestionResponse> suggest(
            @RequestParam("type") ReplenishmentSuggestionType type,
            @RequestParam(name = "branchId", required = false) UUID branchId) {
        return suggestionService.suggest(type, branchId);
    }
}
