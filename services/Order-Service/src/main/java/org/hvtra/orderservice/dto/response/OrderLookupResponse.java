package org.hvtra.orderservice.dto.response;

import java.util.UUID;

public record OrderLookupResponse(
        UUID id,
        String orderCode,
        String customerName,
        String branchName,
        String cashierName
) {
}
