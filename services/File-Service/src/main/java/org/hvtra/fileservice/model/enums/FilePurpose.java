package org.hvtra.fileservice.model.enums;

public enum FilePurpose {
    USER_AVATAR,
    USER_DOCUMENT,
    PAYMENT_PROOF,
    INVOICE,

    PRODUCT_IMAGE,
    ITEM_IMAGE,
    CATEGORY_IMAGE,
    PROMOTION_IMAGE,
    BANNER_IMAGE,

    /** File của phân hệ tích hợp bên ngoài (private, chỉ phân hệ đã upload mới thấy). */
    APPLICATION_FILE
}
