package org.hvtra.iventoryservice.replenishmentAlert.service;

import org.hvtra.iventoryservice.replenishmentAlert.dto.request.ProductionRequiredAlertRequest;
import org.hvtra.iventoryservice.replenishmentAlert.dto.response.ReplenishmentAlertResponse;
import org.hvtra.iventoryservice.replenishmentAlert.dto.response.ReplenishmentAlertSummaryResponse;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertType;
import org.hvtra.iventoryservice.shared.pagination.PageResponse;
import org.springframework.data.domain.Pageable;

import java.util.UUID;

public interface ReplenishmentAlertService {

    PageResponse<ReplenishmentAlertResponse> findAll(
            InventoryReplenishmentAlertStatus status,
            InventoryReplenishmentAlertType alertType,
            InventoryItemType itemType,
            UUID inventoryItemId,
            String search,
            Pageable pageable
    );

    ReplenishmentAlertSummaryResponse getSummary();

    ReplenishmentAlertResponse updateStatus(UUID id, InventoryReplenishmentAlertStatus status);

    void createProductionAlertIfAbsent(ProductionRequiredAlertRequest request);
}
