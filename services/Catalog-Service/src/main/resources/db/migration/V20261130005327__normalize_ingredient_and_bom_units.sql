-- 1. Normalize ingredients whose unit_id is not a base unit (base_unit_id IS NOT NULL)
--    by resolving up the base_unit_id chain to its root unit.
WITH RECURSIVE unit_roots AS (
    SELECT id AS unit_id, id AS root_id, base_unit_id, 0 AS depth
    FROM units
    UNION ALL
    SELECT ur.unit_id, p.id AS root_id, p.base_unit_id, ur.depth + 1
    FROM unit_roots ur
    JOIN units p ON p.id = ur.base_unit_id
    WHERE ur.base_unit_id IS NOT NULL
      AND ur.depth < 20
),
resolved_roots AS (
    SELECT unit_id, root_id
    FROM unit_roots
    WHERE base_unit_id IS NULL
)
UPDATE ingredients i
JOIN units u ON u.id = i.unit_id
JOIN resolved_roots rr ON rr.unit_id = u.id
SET i.unit_id = rr.root_id
WHERE i.unit_id IS NOT NULL
  AND u.base_unit_id IS NOT NULL
  AND i.unit_id <> rr.root_id;

-- 2. Normalize bom_items whose unit_id does not belong to the ingredient's unit hierarchy
--    (neither the ingredient's root unit nor any descendant of it) back to ingredient.unit_id.
WITH RECURSIVE unit_roots AS (
    SELECT id AS unit_id, id AS root_id, base_unit_id, 0 AS depth
    FROM units
    UNION ALL
    SELECT ur.unit_id, p.id AS root_id, p.base_unit_id, ur.depth + 1
    FROM unit_roots ur
    JOIN units p ON p.id = ur.base_unit_id
    WHERE ur.base_unit_id IS NOT NULL
      AND ur.depth < 20
),
resolved_roots AS (
    SELECT unit_id, root_id
    FROM unit_roots
    WHERE base_unit_id IS NULL
)
UPDATE bom_items bi
JOIN ingredients i ON i.id = bi.ingredient_id
LEFT JOIN resolved_roots bi_root ON bi_root.unit_id = bi.unit_id
LEFT JOIN resolved_roots ing_root ON ing_root.unit_id = i.unit_id
SET bi.unit_id = i.unit_id
WHERE i.unit_id IS NOT NULL
  AND (
      bi_root.root_id IS NULL
      OR ing_root.root_id IS NULL
      OR bi_root.root_id <> ing_root.root_id
  );
