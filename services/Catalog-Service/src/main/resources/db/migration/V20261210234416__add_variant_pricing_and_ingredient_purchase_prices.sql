ALTER TABLE ingredients
    ADD COLUMN purchase_price_per_unit DECIMAL(18,6) NULL;

CREATE TABLE product_variant_pricing (
    id BINARY(16) NOT NULL PRIMARY KEY,
    product_variant_id BINARY(16) NULL,
    production_cost DECIMAL(18,2) NOT NULL,
    profit_percent DECIMAL(16,6) NOT NULL,
    default_marker TINYINT GENERATED ALWAYS AS (CASE WHEN product_variant_id IS NULL THEN 1 ELSE NULL END) VIRTUAL,
    CONSTRAINT uq_product_variant_pricing_variant UNIQUE (product_variant_id),
    CONSTRAINT uq_product_variant_pricing_default UNIQUE (default_marker),
    CONSTRAINT fk_product_variant_pricing_variant FOREIGN KEY (product_variant_id)
        REFERENCES product_variants(id) ON DELETE CASCADE
);

INSERT INTO product_variant_pricing (id, product_variant_id, production_cost, profit_percent)
VALUES (UNHEX('00000000000000000000000000000001'), NULL, 0.00, 0.000000);
