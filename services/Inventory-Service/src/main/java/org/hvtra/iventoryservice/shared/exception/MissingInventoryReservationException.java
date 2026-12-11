package org.hvtra.iventoryservice.shared.exception;

import java.util.UUID;

/** Only this pre-write failure may be committed as a failed confirmation inbox. */
public class MissingInventoryReservationException extends BadRequestException {
    public MissingInventoryReservationException(UUID orderId) {
        super("No active reservation found for order " + orderId);
    }
}
