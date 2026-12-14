package org.hvtra.orderservice.domain.enums;

/**
 * Vòng đời báo giá của luồng Đặt hàng từ xa.
 * DRAFT → PRICED (Manager chốt giá) → SENT (đã gửi khách) → CONVERTED (khách đồng ý, đã tạo đơn).
 * PRICED / SENT có thể mở lại về DRAFT. SENT có thể sang REJECTED hoặc EXPIRED. DRAFT / PRICED / SENT có thể huỷ.
 */
public enum QuotationStatus {
    DRAFT,
    PRICED,
    SENT,
    CONVERTED,
    REJECTED,
    EXPIRED,
    CANCELLED;

    public boolean isEditable() {
        return this == DRAFT;
    }

    public boolean isFinal() {
        return this == CONVERTED || this == REJECTED || this == EXPIRED || this == CANCELLED;
    }
}
