-- Đặt hàng từ xa: báo giá cho khách (Quotation). Giá chốt do Manager quyết định, mặc định bằng giá sản phẩm.
-- Khách đồng ý thì báo giá được chuyển thành đơn hàng (orders) và giữ liên kết qua order_id.

CREATE TABLE quotations (
    id BINARY(16) NOT NULL,
    quotation_code VARCHAR(50) NOT NULL,
    branch_id BINARY(16) NULL,
    customer_id BINARY(16) NOT NULL,
    customer_name_snapshot VARCHAR(255) NOT NULL,
    customer_phone_snapshot VARCHAR(30) NULL,
    recipient_name VARCHAR(255) NOT NULL,
    recipient_phone VARCHAR(30) NOT NULL,
    shipping_address VARCHAR(500) NOT NULL,
    urgent BOOLEAN NOT NULL DEFAULT FALSE,
    note VARCHAR(1000) NULL,
    status VARCHAR(30) NOT NULL,
    total_amount DECIMAL(18, 2) NOT NULL DEFAULT 0,
    expected_delivery_date DATE NULL,
    valid_until DATE NULL,
    priced_by BINARY(16) NULL,
    priced_at DATETIME(6) NULL,
    sent_at DATETIME(6) NULL,
    order_id BINARY(16) NULL,
    reject_reason VARCHAR(500) NULL,
    cancel_reason VARCHAR(500) NULL,
    created_by BINARY(16) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_by BINARY(16) NULL,
    updated_at DATETIME(6) NULL ON UPDATE CURRENT_TIMESTAMP(6),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (id),
    UNIQUE KEY uk_quotations_code (quotation_code),
    UNIQUE KEY uk_quotations_order (order_id),
    CONSTRAINT fk_quotations_order
        FOREIGN KEY (order_id) REFERENCES orders(id)
            ON DELETE RESTRICT,
    INDEX idx_quotations_status (status),
    INDEX idx_quotations_customer (customer_id),
    INDEX idx_quotations_status_valid_until (status, valid_until),
    INDEX idx_quotations_created_at (created_at)
);

CREATE TABLE quotation_items (
    id BINARY(16) NOT NULL,
    quotation_id BINARY(16) NOT NULL,
    line_no INT NOT NULL,
    product_variant_id BINARY(16) NOT NULL,
    sku_snapshot VARCHAR(100) NULL,
    product_name_snapshot VARCHAR(255) NULL,
    variant_name_snapshot VARCHAR(255) NULL,
    quantity DECIMAL(18, 2) NOT NULL,
    product_price DECIMAL(18, 2) NOT NULL,
    final_unit_price DECIMAL(18, 2) NOT NULL,
    line_amount DECIMAL(18, 2) NOT NULL,
    short_quantity DECIMAL(18, 2) NOT NULL DEFAULT 0,
    created_by BINARY(16) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_by BINARY(16) NULL,
    updated_at DATETIME(6) NULL ON UPDATE CURRENT_TIMESTAMP(6),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (id),
    CONSTRAINT fk_quotation_items_quotation
        FOREIGN KEY (quotation_id) REFERENCES quotations(id)
            ON DELETE CASCADE,
    UNIQUE KEY uk_quotation_items_variant (quotation_id, product_variant_id),
    INDEX idx_quotation_items_variant (product_variant_id)
);

CREATE TABLE quotation_status_histories (
    id BINARY(16) NOT NULL,
    quotation_id BINARY(16) NOT NULL,
    from_status VARCHAR(30) NULL,
    to_status VARCHAR(30) NOT NULL,
    reason VARCHAR(500) NULL,
    changed_by BINARY(16) NULL,
    changed_by_name VARCHAR(255) NULL,
    changed_at DATETIME(6) NOT NULL,
    created_by BINARY(16) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_by BINARY(16) NULL,
    updated_at DATETIME(6) NULL ON UPDATE CURRENT_TIMESTAMP(6),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (id),
    CONSTRAINT fk_quotation_status_histories_quotation
        FOREIGN KEY (quotation_id) REFERENCES quotations(id)
            ON DELETE CASCADE,
    INDEX idx_quotation_status_histories_quotation (quotation_id, changed_at)
);
