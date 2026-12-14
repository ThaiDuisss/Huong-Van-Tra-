package org.hvtra.orderservice.domain.enums;

public enum PaymentStatus {
    UNPAID,
    WAITING_PAYMENT,
    PAID,
    FAILED,
    REFUNDED,
    PARTIALLY_REFUNDED,
    /** Đơn đặt trước mới thu tiền cọc. */
    PARTIALLY_PAID,
    /** Đơn đã cọc, đang chờ khách chuyển khoản phần còn lại (QR đang mở). Hết hạn/huỷ QR thì về PARTIALLY_PAID. */
    WAITING_REMAINING,
    /** Tiền chuyển khoản về nhưng lệch số tiền hoặc về sau khi QR hết hạn: giữ đơn, chờ kiểm tra tay. */
    NEED_REVIEW
}