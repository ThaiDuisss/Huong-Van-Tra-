package org.hvtra.orderservice.dto.response.quotation;

import org.hvtra.orderservice.dto.response.OrderResponse;

public record QuotationConvertResponse(QuotationResponse quotation, OrderResponse order) {
}
