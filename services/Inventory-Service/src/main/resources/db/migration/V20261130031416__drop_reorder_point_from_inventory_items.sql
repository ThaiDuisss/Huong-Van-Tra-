-- Xóa cột reorder_point cũ trên inventory_items sau khi đã backfill sang inventory_replenishment_policies
ALTER TABLE inventory_items
    DROP COLUMN reorder_point;
