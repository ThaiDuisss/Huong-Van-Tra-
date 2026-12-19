ALTER TABLE inventory_reservations
    ADD COLUMN quantity_pending DECIMAL(20, 4) NOT NULL DEFAULT 0;
