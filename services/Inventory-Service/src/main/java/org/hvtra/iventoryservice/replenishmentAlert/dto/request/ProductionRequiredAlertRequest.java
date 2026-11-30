package org.hvtra.iventoryservice.replenishmentAlert.dto.request;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record ProductionRequiredAlertRequest(
        @NotNull UUID variantId,
        UUID branchId
) {}
