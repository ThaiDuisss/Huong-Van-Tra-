-- Màn chọn phân hệ sau đăng nhập (giống portal IAM): mỗi phân hệ là một dòng registered_applications, người dùng thấy
-- phân hệ khi có ít nhất một realm role nằm trong application_roles (SUPER_ADMIN luôn thấy tất cả).
-- INTERNAL là phân hệ có sẵn trong HVTra, không có client Keycloak nên keycloak_client_uuid được phép NULL
-- (UNIQUE của MySQL cho phép nhiều NULL).
ALTER TABLE registered_applications
    MODIFY keycloak_client_uuid VARCHAR(64) NULL,
    ADD COLUMN home_url       VARCHAR(2000) NULL AFTER redirect_uris,
    ADD COLUMN icon           VARCHAR(40)   NULL AFTER home_url,
    ADD COLUMN color          VARCHAR(20)   NULL AFTER icon,
    ADD COLUMN display_order  INT           NOT NULL DEFAULT 0 AFTER color,
    ADD COLUMN show_in_portal BOOLEAN       NOT NULL DEFAULT TRUE AFTER display_order;

CREATE TABLE application_roles (
    application_id BINARY(16)  NOT NULL,
    role_name      VARCHAR(50) NOT NULL,
    PRIMARY KEY (application_id, role_name),
    CONSTRAINT fk_application_roles_application FOREIGN KEY (application_id) REFERENCES registered_applications (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;

INSERT INTO registered_applications (id, code, name, description, app_type, service_account_enabled, home_url, icon,
                                     color, display_order, show_in_portal, status, is_deleted, created_at, updated_at,
                                     version)
VALUES (UUID_TO_BIN(UUID()), 'quan-tri-he-thong', 'Quản trị hệ thống',
        'Tài khoản, phân quyền, phân hệ tích hợp, nhật ký hoạt động, cấu hình bán hàng', 'INTERNAL', FALSE, '/admin',
        'settings', 'purple', 0, TRUE, 'ACTIVE', FALSE, NOW(3), NOW(3), 0),
       (UUID_TO_BIN(UUID()), 'hvtra-ban-hang', 'HVTra POS',
        'Bán hàng, đơn hàng, hàng hóa, sản xuất, kho, khách hàng, marketing', 'INTERNAL', FALSE, '/workspace',
        'store', 'green', 1, TRUE, 'ACTIVE', FALSE, NOW(3), NOW(3), 0);

INSERT INTO application_roles (application_id, role_name)
SELECT id, r.role_name
FROM registered_applications
         CROSS JOIN (SELECT 'MANAGER' AS role_name
                     UNION ALL SELECT 'INVENTORY_STAFF'
                     UNION ALL SELECT 'SALE_STAFF'
                     UNION ALL SELECT 'QC') r
WHERE code = 'hvtra-ban-hang';
