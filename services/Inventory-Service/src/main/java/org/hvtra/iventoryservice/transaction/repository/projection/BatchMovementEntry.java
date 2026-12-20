package org.hvtra.iventoryservice.transaction.repository.projection;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Một biến động tồn theo lô tại một vị trí. */
public interface BatchMovementEntry {
    UUID getBatchId();

    UUID getLocationId();

    Instant getOccurredAt();

    BigDecimal getQuantity();
}
