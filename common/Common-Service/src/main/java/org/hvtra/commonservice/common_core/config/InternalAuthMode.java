package org.hvtra.commonservice.common_core.config;

import java.util.Locale;

/**
 * Chế độ xác thực của {@link InternalHeaderAuthenticationFilter} (property {@code security.internal.auth-mode},
 * env {@code INTERNAL_AUTH_MODE}).
 * <ul>
 *     <li>{@link #STRICT}: danh tính user chỉ lấy từ JWT Keycloak (verify JWKS tại service). Header HMAC chỉ còn được
 *     chấp nhận cho lời gọi nền service-to-service ({@code X-User-ID = service:<tên>}).</li>
 *     <li>{@link #DUAL}: như STRICT nhưng vẫn chấp nhận header HMAC của user (log WARN). Dùng khi rollout/rollback.</li>
 *     <li>{@link #HMAC}: hành vi cũ, không verify JWT, chỉ tin header HMAC do gateway ký.</li>
 * </ul>
 */
public enum InternalAuthMode {
    STRICT,
    DUAL,
    HMAC;

    public static InternalAuthMode from(String raw) {
        if (raw == null || raw.isBlank()) {
            return STRICT;
        }
        return valueOf(raw.trim().toUpperCase(Locale.ROOT));
    }

    public boolean verifiesJwt() {
        return this != HMAC;
    }

    public boolean acceptsSignedUserHeaders() {
        return this != STRICT;
    }
}
