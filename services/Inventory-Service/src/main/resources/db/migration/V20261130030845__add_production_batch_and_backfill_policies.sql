-- Bổ sung production_batch_quantity cho policy và backfill ngưỡng cũ từ inventory_items
ALTER TABLE inventory_replenishment_policies
    ADD COLUMN production_batch_quantity DECIMAL(18, 2) NULL AFTER maximum_stock;

INSERT INTO inventory_replenishment_policies (
    id, inventory_item_id, location_type, minimum_stock, maximum_stock, production_batch_quantity,
    enabled, is_deleted, version, created_at, updated_at
)
SELECT
    UUID_TO_BIN(UUID()),
    i.id,
    'WAREHOUSE',
    CAST(i.reorder_point AS DECIMAL(18, 2)),
    NULL,
    NULL,
    TRUE,
    FALSE,
    0,
    NOW(6),
    NOW(6)
FROM inventory_items i
WHERE i.is_deleted = FALSE
  AND i.reorder_point IS NOT NULL
  AND i.reorder_point > 0
  AND NOT EXISTS (
      SELECT 1
      FROM inventory_replenishment_policies p
      WHERE p.inventory_item_id = i.id
        AND p.location_type = 'WAREHOUSE'
  );
