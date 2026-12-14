package org.hvtra.orderservice.dto.request.quotation;

import jakarta.validation.constraints.DecimalMin;

import java.math.BigDecimal;

/**
 * Khách đồng ý báo giá. paymentMethod để trống = tạo đơn chưa thu tiền.
 * depositAmount > 0 chỉ áp dụng khi đơn thiếu hàng (đơn chờ hàng), đơn đủ hàng phải thu đủ (quy tắc sẵn có của đơn).
 * paidAmount: tiền khách đưa khi trả tiền mặt.
 */
public record QuotationConvertRequest(
        String paymentMethod,
        @DecimalMin(value = "0.00", message = "Tiền cọc không được âm") BigDecimal depositAmount,
        @DecimalMin(value = "0.00", message = "Tiền khách đưa không được âm") BigDecimal paidAmount
) {
}
