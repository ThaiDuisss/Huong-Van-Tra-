package org.hvtra.iventoryservice.replenishmentpolicy.dto;

/** Loại phiếu mà gợi ý bổ sung hàng phục vụ. */
public enum ReplenishmentSuggestionType {
    /** Phiếu nhập kệ: chuyển thành phẩm từ kho lên kệ (ngưỡng SHELF). */
    SHELF,
    /** Lệnh sản xuất thành phẩm để bù tồn kho (ngưỡng WAREHOUSE của thành phẩm). */
    PRODUCTION,
    /** Phiếu nhập nguyên liệu từ nhà cung cấp (ngưỡng WAREHOUSE của nguyên liệu). */
    PURCHASE
}
