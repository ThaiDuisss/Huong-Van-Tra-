package org.hvtra.paymentservice.domain.enums;

public enum PaymentStatus {
    PENDING,              // mới tạo, chưa có tiền
    WAITING_PAYMENT,      // đang chờ khách thanh toán/chuyển khoản
    WAITING_COLLECTION,   // đơn cash/COD, chờ nhân viên/shipper thu tiền
    PARTIALLY_PAID,       // trả thiếu (đơn đặt trước đã thu cọc)
    WAITING_REMAINING,    // đã thu cọc, đang chờ khách chuyển khoản phần còn lại (QR đang mở)
    PAID,                 // đủ tiền
    OVERPAID,             // chuyển thừa
    FAILED,
    EXPIRED,
    CANCELLED,
    NEED_REVIEW,          // lệch tiền, không match nội dung, duplicate nghi ngờ
    REFUND_PENDING,
    PARTIALLY_REFUNDED,
    REFUNDED
}