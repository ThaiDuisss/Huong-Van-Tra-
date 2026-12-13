package org.hvtra.catalog.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.UUID;

public record PriceConfigQuoteRequest(
        UUID variantId,
        List<@NotNull @Valid BomItemRequest> bomItems,
        @NotNull @Valid PriceConfigInput pricing
) {
}
