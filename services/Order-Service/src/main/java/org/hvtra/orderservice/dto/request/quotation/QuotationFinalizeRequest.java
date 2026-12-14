package org.hvtra.orderservice.dto.request.quotation;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.util.List;

/**
 * Giá chốt Manager nhập cho từng dòng (dòng không gửi giữ giá chốt hiện tại), kèm ngày giao dự kiến và hạn hiệu lực.
 * Để trống ngày thì hệ thống dùng giá trị gợi ý.
 */
public record QuotationFinalizeRequest(
        List<@Valid @NotNull QuotationPriceLineRequest> items,
        LocalDate expectedDeliveryDate,
        LocalDate validUntil
) {
    public List<QuotationPriceLineRequest> itemsOrEmpty() {
        return items == null ? List.of() : items;
    }
}
