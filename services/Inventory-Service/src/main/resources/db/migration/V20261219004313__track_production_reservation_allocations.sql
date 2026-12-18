-- Phân biệt đơn đã nhả giữ chỗ với reservation tạm hết do chuyển sang sản xuất.
ALTER TABLE inventory_reservations
    ADD COLUMN released_by_order BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE production_order_reservation_allocations (
    id BINARY(16) NOT NULL PRIMARY KEY,
    production_order_batch_allocation_id BINARY(16) NOT NULL,
    inventory_reservation_batch_allocation_id BINARY(16) NOT NULL,
    quantity DECIMAL(18,4) NOT NULL,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    created_by BINARY(16) NULL,
    updated_by BINARY(16) NULL,
    created_at DATETIME(6) NULL,
    updated_at DATETIME(6) NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT chk_prod_res_quantity CHECK (quantity > 0),
    CONSTRAINT uq_prod_res_alloc UNIQUE (production_order_batch_allocation_id, inventory_reservation_batch_allocation_id),
    INDEX idx_prod_res_source (inventory_reservation_batch_allocation_id),
    CONSTRAINT fk_prod_res_production FOREIGN KEY (production_order_batch_allocation_id)
        REFERENCES production_order_batch_allocations(id),
    CONSTRAINT fk_prod_res_source FOREIGN KEY (inventory_reservation_batch_allocation_id)
        REFERENCES inventory_reservation_batch_allocations(id)
) ENGINE = InnoDB;
