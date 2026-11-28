package org.hvtra.commonservice.common_core.config;

import org.hvtra.commonservice.common_core.domain.constants.Role;
import org.hvtra.commonservice.common_core.domain.entity.InternalUserPrincipal;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Dựng {@link InternalUserPrincipal} từ access token Keycloak đã verify, cùng quy tắc với Api-Gateway
 * ({@code GatewaySecurityConfig.extractAuthorities} và {@code InternalUserContextRelayFilter.extractPermissions}):
 * <ul>
 *     <li>role = {@code realm_access.roles}, chuẩn hóa qua {@link Role#fromName(String)} (role lạ giữ nguyên tên);</li>
 *     <li>permission = {@code resource_access.<permissionClientId>.roles}; luôn khác null (gateway luôn relay).</li>
 * </ul>
 */
public class KeycloakJwtPrincipalMapper {

    /** Role của lời gọi nền service-to-service, giống danh tính HMAC cũ ({@code service:<tên>} + SYSTEM). */
    public static final String SYSTEM_ROLE = "SYSTEM";
    /**
     * Đánh dấu token service account của phân hệ tích hợp bên ngoài (đăng ký ở màn Phân hệ tích hợp, không nằm trong
     * danh sách service nội bộ). Chỉ mapper gắn đánh dấu này: realm role cùng tên trong token bị bỏ, header relay cũng
     * bị lọc (xem {@link InternalHeaderAuthenticationFilter}). Phân hệ chỉ có permission, không có vai trò nghiệp vụ.
     */
    public static final String APPLICATION_ROLE = "APPLICATION";
    static final String SERVICE_ACCOUNT_PREFIX = "service-account-";

    private final String permissionClientId;
    private final Set<String> trustedServiceClients;

    public KeycloakJwtPrincipalMapper(String permissionClientId) {
        this(permissionClientId, Set.of());
    }

    /**
     * @param trustedServiceClients client Keycloak (service account) được coi là service nội bộ. Token
     *                              {@code client_credentials} của các client này thành danh tính {@code service:<clientId>}.
     */
    public KeycloakJwtPrincipalMapper(String permissionClientId, Set<String> trustedServiceClients) {
        this.permissionClientId = permissionClientId;
        this.trustedServiceClients = Set.copyOf(trustedServiceClients);
    }

    public InternalUserPrincipal toPrincipal(Jwt jwt, String correlationId) {
        String issuer = jwt.getIssuer() == null ? "" : jwt.getIssuer().toString();
        String username = jwt.getClaimAsString("preferred_username");
        String serviceClient = trustedServiceClient(jwt, username);
        if (serviceClient != null) {
            // permissions = null: lời gọi nền trước đây cũng không relay permission (giữ nguyên ngữ nghĩa cũ).
            return new InternalUserPrincipal(
                    InternalHeaderAuthenticationFilter.SERVICE_IDENTITY_PREFIX + serviceClient,
                    username,
                    issuer,
                    Set.of(SYSTEM_ROLE),
                    correlationId,
                    null);
        }
        Set<String> roles = new LinkedHashSet<>(roles(jwt));
        if (isServiceAccount(jwt, username)) {
            roles.add(APPLICATION_ROLE);
        }
        return new InternalUserPrincipal(
                jwt.getSubject(),
                username == null ? "" : username,
                issuer,
                roles,
                correlationId,
                permissions(jwt));
    }

    /** Token client_credentials: {@code preferred_username} của service account Keycloak luôn là {@code service-account-<azp>}. */
    static boolean isServiceAccount(Jwt jwt, String username) {
        String azp = jwt.getClaimAsString("azp");
        return azp != null && !azp.isBlank() && (SERVICE_ACCOUNT_PREFIX + azp).equals(username);
    }

    public List<GrantedAuthority> authorities(InternalUserPrincipal principal) {
        List<GrantedAuthority> authorities = new ArrayList<>();
        principal.roles().stream()
                .map(role -> role.startsWith("ROLE_") ? role : "ROLE_" + role)
                .map(SimpleGrantedAuthority::new)
                .forEach(authorities::add);
        if (principal.permissions() != null) {
            principal.permissions().stream()
                    .map(SimpleGrantedAuthority::new)
                    .forEach(authorities::add);
        }
        return authorities;
    }

    /**
     * Token service account của Keycloak: {@code azp} là client đã xin token và {@code preferred_username} luôn là
     * {@code service-account-<clientId>}. Chỉ client nằm trong danh sách tin cậy mới được coi là service nội bộ;
     * token của user (đăng nhập qua client web) có azp là client web nên không bao giờ khớp.
     */
    String trustedServiceClient(Jwt jwt, String username) {
        String azp = jwt.getClaimAsString("azp");
        if (azp == null || azp.isBlank() || !trustedServiceClients.contains(azp)) {
            return null;
        }
        return (SERVICE_ACCOUNT_PREFIX + azp).equals(username) ? azp : null;
    }

    Set<String> roles(Jwt jwt) {
        Map<String, Object> realmAccess = jwt.getClaimAsMap("realm_access");
        if (realmAccess == null || !(realmAccess.get("roles") instanceof Collection<?> roles)) {
            return Set.of();
        }
        return roles.stream()
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .map(String::trim)
                .filter(role -> !role.isEmpty())
                .map(role -> Role.fromName(role).map(Role::name).orElse(role))
                // APPLICATION chỉ do mapper gắn cho service account, không nhận từ realm role.
                .filter(role -> !APPLICATION_ROLE.equalsIgnoreCase(role))
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    Set<String> permissions(Jwt jwt) {
        Map<String, Object> resourceAccess = jwt.getClaimAsMap("resource_access");
        if (resourceAccess == null || !(resourceAccess.get(permissionClientId) instanceof Map<?, ?> client)) {
            return Set.of();
        }
        if (!(client.get("roles") instanceof Collection<?> permissionRoles)) {
            return Set.of();
        }
        return permissionRoles.stream()
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .map(String::trim)
                .filter(permission -> !permission.isEmpty() && !permission.contains(","))
                .collect(Collectors.toUnmodifiableSet());
    }
}
