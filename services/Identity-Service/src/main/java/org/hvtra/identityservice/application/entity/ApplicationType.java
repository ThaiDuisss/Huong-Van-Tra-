package org.hvtra.identityservice.application.entity;

/**
 * WEB: phân hệ có giao diện, người dùng đăng nhập SSO (authorization code + PKCE), có redirect URI.
 * SERVICE: chỉ có backend, gọi API bằng client_credentials (service account), không có người dùng đăng nhập.
 * INTERNAL: phân hệ có sẵn trong chính HVTra (Quản trị hệ thống, HVTra POS); được seed bằng migration, không có client
 * Keycloak riêng, không xóa / tắt / đổi secret được.
 */
public enum ApplicationType {
    WEB,
    SERVICE,
    INTERNAL
}
