-- Align the inherited Long optimistic-lock version with the database column.
ALTER TABLE order_discounts MODIFY COLUMN version BIGINT NOT NULL;
