package org.hvtra.iventoryservice.replenishment.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import java.util.List;
import java.util.UUID;

public record ShelfStockCheckRequest(
        UUID slipId,
        UUID shelfId,
        UUID warehouseId,
        UUID branchId,
        @NotEmpty @Valid List<ShelfReplenishmentLineRequest> lines
) {
}
