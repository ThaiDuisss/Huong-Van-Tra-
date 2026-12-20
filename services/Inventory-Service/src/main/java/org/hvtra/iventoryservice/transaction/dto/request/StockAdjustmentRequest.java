package org.hvtra.iventoryservice.transaction.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.hvtra.iventoryservice.domain.enums.InventoryReferenceType;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record StockAdjustmentRequest(
        @NotNull UUID branchId,
        @NotBlank String createdBy,
        @NotNull InventoryReferenceType referenceType,
        String referenceId,
        @NotEmpty List<@Valid LineRequest> lines
) {
    public record LineRequest(
            @NotNull UUID inventoryItemId,
            @NotNull UUID locationId,
            @NotNull @DecimalMin("0.00") BigDecimal actualQuantity
    ) {
    }
}
