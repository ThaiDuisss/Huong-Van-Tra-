SET @apply_variant_cost = 1;
DROP TEMPORARY TABLE IF EXISTS tmp_variant_cost_review;
SET TRANSACTION ISOLATION LEVEL REPEATABLE READ;
START TRANSACTION;

SELECT sequence_key
FROM business_sequences
WHERE sequence_key = 'CATALOG_TASTE_WRITE' AND @apply_variant_cost = 1
FOR UPDATE;

CREATE TEMPORARY TABLE tmp_variant_cost_review
ENGINE = InnoDB
AS
WITH RECURSIVE unit_tree (unit_id, root_id, factor) AS (
    SELECT id, id, CAST(1 AS DECIMAL(48, 16))
    FROM units
    WHERE is_deleted = 0 AND base_unit_id IS NULL

    UNION ALL

    SELECT u.id, t.root_id, CAST(t.factor * u.conversion_rate AS DECIMAL(48, 16))
    FROM units u
    JOIN unit_tree t ON t.unit_id = u.base_unit_id
    WHERE u.is_deleted = 0 AND u.conversion_rate > 0
      AND t.factor * u.conversion_rate < 100000000000000000000000000000000
      AND t.factor * u.conversion_rate = ROUND(t.factor * u.conversion_rate, 16)
),
bom_cost_lines AS (
    SELECT b.product_variant_id,
           CASE
               WHEN i.id IS NULL THEN 'MISSING_INGREDIENT'
               WHEN i.purchase_price_per_unit IS NULL OR i.purchase_price_per_unit < 0 THEN 'INVALID_PRICE'
               WHEN t.unit_id IS NULL OR i.unit_id IS NULL OR t.root_id <> i.unit_id THEN 'INVALID_UNIT'
               WHEN b.quantity IS NULL OR b.quantity < 0.01 THEN 'INVALID_QUANTITY'
               WHEN b.waste_rate IS NULL OR b.waste_rate NOT BETWEEN 0 AND 100 THEN 'INVALID_WASTE'
           END AS issue,
           ROUND(b.quantity, 2) * t.factor * (1 + ROUND(b.waste_rate, 2) * 0.01)
               * i.purchase_price_per_unit AS line_cost
    FROM bom_items b
    LEFT JOIN ingredients i ON i.id = b.ingredient_id AND i.is_deleted = 0
    LEFT JOIN unit_tree t ON t.unit_id = b.unit_id
    WHERE b.is_deleted = 0
),
totals AS (
    SELECT product_variant_id, COUNT(*) AS line_count, MAX(issue) AS issue,
           ROUND(SUM(line_cost), 2) AS amount
    FROM bom_cost_lines
    GROUP BY product_variant_id
)
SELECT v.id, v.sku, v.cost_price AS old_cost,
       COALESCE(t.line_count, 0) AS bom_lines,
       CASE
           WHEN t.issue IS NOT NULL THEN NULL
           WHEN t.product_variant_id IS NULL THEN 0.00
           WHEN t.amount BETWEEN 0 AND 9999999999999999.99 THEN t.amount
       END AS new_cost,
       CASE
           WHEN t.issue IS NOT NULL THEN t.issue
           WHEN t.product_variant_id IS NULL THEN 'EMPTY_BOM'
           WHEN t.amount IS NULL OR t.amount NOT BETWEEN 0 AND 9999999999999999.99 THEN 'INVALID_TOTAL'
           ELSE 'OK'
       END AS result
FROM product_variants v
LEFT JOIN totals t ON t.product_variant_id = v.id
WHERE v.is_deleted = 0;

SELECT result, COUNT(*) AS variants,
       SUM(new_cost IS NOT NULL AND NOT (old_cost <=> new_cost)) AS to_change
FROM tmp_variant_cost_review
GROUP BY result;

SELECT sku, bom_lines, old_cost, new_cost, result
FROM tmp_variant_cost_review
WHERE new_cost IS NULL OR NOT (old_cost <=> new_cost)
ORDER BY sku;

UPDATE product_variants v
JOIN tmp_variant_cost_review r ON r.id = v.id
SET v.cost_price = r.new_cost, v.updated_at = v.updated_at
WHERE @apply_variant_cost = 1 AND v.is_deleted = 0
  AND r.new_cost IS NOT NULL AND v.cost_price <=> r.old_cost
  AND NOT (v.cost_price <=> r.new_cost);

SELECT @apply_variant_cost AS apply_mode, ROW_COUNT() AS updated_variants;
COMMIT;
DROP TEMPORARY TABLE tmp_variant_cost_review;
SET @apply_variant_cost = 0;
