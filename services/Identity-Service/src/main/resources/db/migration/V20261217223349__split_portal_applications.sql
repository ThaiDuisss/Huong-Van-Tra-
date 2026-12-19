-- Tách phân hệ "HVTra POS" thành 3 ô trên màn chọn phân hệ: POS, Quản lý kho, Quản lý hệ thống.
-- Chạy lại an toàn: DB dev đã được cập nhật tay cùng nội dung trước khi có migration này.

UPDATE registered_applications
SET name          = 'POS',
    description   = 'Bán hàng tại quầy, đơn từ xa, trả hàng, khách hàng tại quầy',
    home_url      = '/pos/sales',
    icon          = 'shopping-cart',
    color         = 'green',
    display_order = 1,
    updated_at    = NOW(3),
    version       = COALESCE(version, 0) + 1
WHERE code = 'hvtra-ban-hang';

DELETE r
FROM application_roles r
         JOIN registered_applications a ON a.id = r.application_id
WHERE a.code = 'hvtra-ban-hang'
  AND r.role_name NOT IN ('MANAGER', 'SALE_STAFF');

INSERT INTO registered_applications (id, code, name, description, app_type, service_account_enabled, home_url, icon,
                                     color, display_order, show_in_portal, status, is_deleted, created_at, updated_at,
                                     version)
SELECT UUID_TO_BIN(UUID()), 'quan-ly-kho', 'Quản lý kho',
       'Tồn kho, nhập / xuất, kiểm kê, kệ hàng, xử lý hàng trả và tiêu hủy', 'INTERNAL', FALSE,
       '/system/inventory/warehouse', 'boxes', 'teal', 2, TRUE, 'ACTIVE', FALSE, NOW(3), NOW(3), 0
WHERE NOT EXISTS (SELECT 1 FROM registered_applications WHERE code = 'quan-ly-kho');

INSERT INTO registered_applications (id, code, name, description, app_type, service_account_enabled, home_url, icon,
                                     color, display_order, show_in_portal, status, is_deleted, created_at, updated_at,
                                     version)
SELECT UUID_TO_BIN(UUID()), 'quan-ly-he-thong', 'Quản lý hệ thống',
       'Tổng quan, đơn hàng, hàng hóa, sản xuất, khách hàng, marketing, AI', 'INTERNAL', FALSE,
       '/system', 'chart-column', 'blue', 3, TRUE, 'ACTIVE', FALSE, NOW(3), NOW(3), 0
WHERE NOT EXISTS (SELECT 1 FROM registered_applications WHERE code = 'quan-ly-he-thong');

INSERT INTO application_roles (application_id, role_name)
SELECT a.id, r.role_name
FROM registered_applications a
         CROSS JOIN (SELECT 'MANAGER' AS role_name
                     UNION ALL SELECT 'INVENTORY_STAFF'
                     UNION ALL SELECT 'QC') r
WHERE a.code = 'quan-ly-kho'
  AND NOT EXISTS (SELECT 1 FROM application_roles x WHERE x.application_id = a.id AND x.role_name = r.role_name);

INSERT INTO application_roles (application_id, role_name)
SELECT a.id, 'MANAGER'
FROM registered_applications a
WHERE a.code = 'quan-ly-he-thong'
  AND NOT EXISTS (SELECT 1 FROM application_roles x WHERE x.application_id = a.id AND x.role_name = 'MANAGER');
