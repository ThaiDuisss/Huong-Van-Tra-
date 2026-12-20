package org.hvtra.catalog.event;

import org.hvtra.catalog.dto.request.PriceConfigUpdate;
import org.hvtra.catalog.service.PriceConfigService.ItemType;

import java.util.List;

public record ImportedPriceConfigEvent(ItemType type, List<PriceConfigUpdate> rows) {
    public ImportedPriceConfigEvent {
        rows = List.copyOf(rows);
    }
}
