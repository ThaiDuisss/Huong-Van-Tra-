-- Widen core stock balance, reservation, and movement ledger quantity columns from DECIMAL(18, 2)
-- to DECIMAL(20, 4) so 16 integer digits are preserved while fractional kg quantities (e.g. 0.001 kg = 1 g,
-- 0.015 kg = 15 g, 0.025 kg = 25 g) align with custom_bundle_packing_lines and production_order_lines (scale 4)
-- without silent two-decimal truncation.

ALTER TABLE inventory_balances
    MODIFY COLUMN quantity_on_hand DECIMAL(20, 4) NOT NULL DEFAULT 0.0000,
    MODIFY COLUMN quantity_reserved DECIMAL(20, 4) NOT NULL DEFAULT 0.0000,
    MODIFY COLUMN quantity_blocked DECIMAL(20, 4) NOT NULL DEFAULT 0.0000;

ALTER TABLE inventory_reservations
    MODIFY COLUMN quantity DECIMAL(20, 4) NOT NULL;

ALTER TABLE inventory_reservation_batch_allocations
    MODIFY COLUMN quantity DECIMAL(20, 4) NOT NULL;

ALTER TABLE inventory_transaction_lines
    MODIFY COLUMN quantity DECIMAL(20, 4) NOT NULL,
    MODIFY COLUMN before_quantity DECIMAL(20, 4) NOT NULL,
    MODIFY COLUMN after_quantity DECIMAL(20, 4) NOT NULL;

ALTER TABLE inventory_transaction_batch_allocations
    MODIFY COLUMN quantity DECIMAL(20, 4) NOT NULL,
    MODIFY COLUMN before_batch_quantity DECIMAL(20, 4) NOT NULL,
    MODIFY COLUMN after_batch_quantity DECIMAL(20, 4) NOT NULL;
