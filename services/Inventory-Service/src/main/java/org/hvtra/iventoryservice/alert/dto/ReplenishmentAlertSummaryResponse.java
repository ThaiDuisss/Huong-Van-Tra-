package org.hvtra.iventoryservice.alert.dto;

public record ReplenishmentAlertSummaryResponse(
        long openCount,
        long acknowledgedCount,
        long orderedCount,
        long totalActiveCount
) {
}
