package org.hvtra.iventoryservice.transaction.repository.projection;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Một biến động tồn (không theo lô) của mặt hàng tại một vị trí. */
public interface ItemMovementEntry {
    UUID getInventoryItemId();

    UUID getLocationId();

    Instant getOccurredAt();

    BigDecimal getQuantity();
}
