ALTER TABLE inventory_reservations
    ADD COLUMN reference_type VARCHAR(50) NULL AFTER reservation_type;

-- Đơn bán lưu ID đơn hàng, còn trà theo yêu cầu lưu ID phiếu đóng gói.
UPDATE inventory_reservations r
LEFT JOIN custom_bundle_packings p ON p.id = r.order_id
SET r.reference_type = CASE WHEN p.id IS NULL THEN 'SALE' ELSE 'CUSTOM_BUNDLE' END
WHERE r.reservation_type = 'MATERIAL' AND r.reference_type IS NULL;
