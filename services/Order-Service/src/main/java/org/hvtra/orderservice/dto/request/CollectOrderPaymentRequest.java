package org.hvtra.orderservice.dto.request;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;

import java.math.BigDecimal;

/**
 * Thu tiền sau cho đơn giao hàng đã tạo ở trạng thái chờ thanh toán (vd. khách đồng ý báo giá nhưng trả sau).
 * depositAmount > 0 chỉ hợp lệ khi đơn thiếu hàng (đơn chờ hàng); paidAmount là tiền khách đưa khi trả tiền mặt.
 */
public record CollectOrderPaymentRequest(
        @NotBlank(message = "Vui lòng chọn phương thức thanh toán") String paymentMethod,
        @DecimalMin(value = "0.00", message = "Tiền khách đưa không được âm") BigDecimal paidAmount,
        @DecimalMin(value = "0.00", message = "Tiền cọc không được âm") BigDecimal depositAmount
) {
}
