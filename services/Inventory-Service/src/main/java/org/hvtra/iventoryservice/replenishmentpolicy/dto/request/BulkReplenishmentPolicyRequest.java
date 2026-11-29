package org.hvtra.iventoryservice.replenishmentpolicy.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.hvtra.iventoryservice.domain.enums.InventoryLocationType;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record BulkReplenishmentPolicyRequest(
        @NotEmpty(message = "items must not be empty")
        @Valid
        List<BulkReplenishmentPolicyItem> items
) {
    public record BulkReplenishmentPolicyItem(
            @NotNull(message = "inventoryItemId is required")
            UUID inventoryItemId,

            @NotNull(message = "locationType is required")
            InventoryLocationType locationType,

            @DecimalMin(value = "0.00", message = "minimumStock must not be negative")
            BigDecimal minimumStock,

            @DecimalMin(value = "0.00", message = "maximumStock must not be negative")
            BigDecimal maximumStock,

            @DecimalMin(value = "0.01", message = "productionBatchQuantity must be greater than 0")
            BigDecimal productionBatchQuantity,

            Boolean enabled
    ) {
    }
}
