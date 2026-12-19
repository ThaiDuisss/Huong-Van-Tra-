-- Thành phẩm được giữ cho đơn bán, gồm cả đơn nháp và đơn chờ hàng.
UPDATE inventory_reservations
SET reference_type = 'SALE'
WHERE reservation_type = 'PRODUCT_VARIANT' AND reference_type IS NULL;

ALTER TABLE inventory_reservations
    MODIFY COLUMN reference_type VARCHAR(50) NOT NULL;
