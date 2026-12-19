package org.hvtra.catalog.outbox.polling;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("catalog.outbox.item-sync")
public record CatalogItemSyncProperties(
        @DefaultValue("POLLING") Mode mode,
        @DefaultValue("1000") long intervalMs,
        @DefaultValue("25") int batchSize,
        @DefaultValue("12000") int ackTimeoutMs,
        @DefaultValue("60000") long leaseMs,
        @DefaultValue("1000") long retryInitialMs,
        @DefaultValue("120000") long retryMaxMs
) {
    public enum Mode { SHADOW, POLLING }

    public CatalogItemSyncProperties {
        if (intervalMs < 1 || batchSize < 1 || batchSize > 100 || ackTimeoutMs < 100
                || leaseMs <= 3L * ackTimeoutMs || leaseMs > 3600000
                || retryInitialMs < 1 || retryMaxMs < retryInitialMs || retryMaxMs > 3600000) {
            throw new IllegalArgumentException("Invalid ITEM_SYNC polling timing or batch limit");
        }
    }

    long retryDelayMs(int attempts) {
        return Math.min(retryMaxMs, retryInitialMs << Math.clamp(attempts - 1, 0, 22));
    }
}
