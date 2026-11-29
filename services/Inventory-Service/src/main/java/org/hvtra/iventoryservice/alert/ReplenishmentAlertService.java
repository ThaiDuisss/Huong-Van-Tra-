package org.hvtra.iventoryservice.alert;

import org.hvtra.iventoryservice.alert.dto.ReplenishmentAlertResponse;
import org.hvtra.iventoryservice.alert.dto.ReplenishmentAlertSummaryResponse;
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
            String search,
            Pageable pageable
    );

    ReplenishmentAlertSummaryResponse getSummary();

    ReplenishmentAlertResponse updateStatus(UUID id, InventoryReplenishmentAlertStatus status);
}
