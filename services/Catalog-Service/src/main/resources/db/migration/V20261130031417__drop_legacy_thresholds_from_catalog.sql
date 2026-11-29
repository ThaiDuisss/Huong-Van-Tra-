-- Xóa các cột ngưỡng tồn kho cũ ở Catalog-Service (đã chuyển sang inventory_replenishment_policies ở Inventory-Service)
ALTER TABLE categories
    DROP COLUMN default_reorder_point;

ALTER TABLE ingredients
    DROP COLUMN reorder_point;

ALTER TABLE product_variants
    DROP COLUMN production_threshold,
    DROP COLUMN production_batch_quantity;
