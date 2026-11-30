package org.hvtra.iventoryservice.replenishmentAlert.dto.response;

public record ReplenishmentAlertSummaryResponse(
        long openCount,
        long acknowledgedCount,
        long orderedCount,
        long totalActiveCount
) {
}
