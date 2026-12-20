package org.hvtra.iventoryservice.replenishmentAlert.event;

import org.hvtra.iventoryservice.replenishmentAlert.dto.request.BulkReplenishmentPolicyRequest.BulkReplenishmentPolicyItem;

import java.util.List;

public record ImportedReplenishmentPoliciesEvent(List<BulkReplenishmentPolicyItem> items) {
    public ImportedReplenishmentPoliciesEvent {
        items = List.copyOf(items);
    }
}
