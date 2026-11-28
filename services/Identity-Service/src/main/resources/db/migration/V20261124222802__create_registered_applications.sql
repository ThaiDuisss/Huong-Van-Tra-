-- Danh mục phân hệ (tài chính, kế toán, ...) đăng ký qua Identity-Service. Mỗi dòng ứng với một client
-- confidential trên Keycloak do Identity tạo; Keycloak vẫn là nơi ký token và công bố JWKS.
-- Quyền của phân hệ (client role của hvtra-pos gán cho service account) lưu trên Keycloak, không lưu ở đây.
-- code là clientId trên Keycloak; giữ UNIQUE cả khi đã xóa mềm để không tái sử dụng clientId cũ.
CREATE TABLE registered_applications (
    id                      BINARY(16)    NOT NULL PRIMARY KEY,
    code                    VARCHAR(50)   NOT NULL,
    name                    VARCHAR(255)  NOT NULL,
    description             VARCHAR(1000) NULL,
    app_type                VARCHAR(20)   NOT NULL,
    service_account_enabled BOOLEAN       NOT NULL DEFAULT FALSE,
    redirect_uris           TEXT          NULL,
    keycloak_client_uuid    VARCHAR(64)   NOT NULL,
    status                  VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE',
    secret_rotated_at       TIMESTAMP(3)  NULL,
    is_deleted              BOOLEAN       NOT NULL DEFAULT FALSE,
    created_by              BINARY(16)    NULL,
    updated_by              BINARY(16)    NULL,
    created_at              TIMESTAMP(3)  NOT NULL,
    updated_at              TIMESTAMP(3)  NOT NULL,
    version                 BIGINT        NULL,
    CONSTRAINT uk_registered_applications_code UNIQUE (code),
    CONSTRAINT uk_registered_applications_client UNIQUE (keycloak_client_uuid)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;
