package org.hvtra.iventoryservice.alert;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record ProductionRequiredAlertRequest(
        @NotNull UUID variantId,
        UUID branchId
) {}
