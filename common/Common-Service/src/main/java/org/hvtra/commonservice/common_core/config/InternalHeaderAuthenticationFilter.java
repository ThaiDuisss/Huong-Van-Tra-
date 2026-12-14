package org.hvtra.commonservice.common_core.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.AccessLevel;
import lombok.extern.slf4j.Slf4j;
import lombok.experimental.FieldDefaults;
import org.hvtra.commonservice.common_core.domain.constants.HeaderConstants;
import org.hvtra.commonservice.common_core.domain.constants.Role;
import org.hvtra.commonservice.common_core.domain.entity.InternalUserPrincipal;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoderInitializationException;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Xác thực request vào service.
 * <ul>
 *     <li>Có {@code Authorization: Bearer <JWT>} (mode STRICT/DUAL): verify chữ ký JWKS + issuer + audience tại service,
 *     danh tính lấy từ claim; header {@code X-User-*} bị bỏ qua.</li>
 *     <li>Không có JWT: header nội bộ ký HMAC. Mode STRICT chỉ chấp nhận danh tính nền {@code service:<tên>};
 *     DUAL/HMAC chấp nhận cả user (hành vi cũ).</li>
 * </ul>
 */
@FieldDefaults(level = AccessLevel.PRIVATE)
@Slf4j
public class InternalHeaderAuthenticationFilter extends OncePerRequestFilter {

    static final String SERVICE_IDENTITY_PREFIX = "service:";
    private static final String BEARER_PREFIX = "Bearer ";

    final String headerSecret;
    final String applicationName;
    final JwtDecoder jwtDecoder;
    final KeycloakJwtPrincipalMapper principalMapper;
    final InternalAuthMode mode;
    /**
     * Có còn chấp nhận header HMAC cho danh tính nền {@code service:*} không. Tắt (false) khi mọi bên gọi đã dùng
     * token {@code client_credentials}; khi đó secret HMAC không còn mở được cửa nào. Chỉ có tác dụng ở mode STRICT.
     */
    final boolean allowHmacServiceCalls;

    /** Hành vi cũ (chỉ HMAC) — giữ cho test và code chưa cấu hình JWT. */
    public InternalHeaderAuthenticationFilter(String headerSecret, String applicationName) {
        this(headerSecret, applicationName, null, null, InternalAuthMode.HMAC, true);
    }

    public InternalHeaderAuthenticationFilter(
            String headerSecret,
            String applicationName,
            JwtDecoder jwtDecoder,
            KeycloakJwtPrincipalMapper principalMapper,
            InternalAuthMode mode) {
        this(headerSecret, applicationName, jwtDecoder, principalMapper, mode, true);
    }

    public InternalHeaderAuthenticationFilter(
            String headerSecret,
            String applicationName,
            JwtDecoder jwtDecoder,
            KeycloakJwtPrincipalMapper principalMapper,
            InternalAuthMode mode,
            boolean allowHmacServiceCalls) {
        if (mode.verifiesJwt() && (jwtDecoder == null || principalMapper == null)) {
            throw new IllegalArgumentException("JwtDecoder and principal mapper are required for auth mode " + mode);
        }
        this.headerSecret = headerSecret;
        this.applicationName = applicationName;
        this.jwtDecoder = jwtDecoder;
        this.principalMapper = principalMapper;
        this.mode = mode;
        this.allowHmacServiceCalls = allowHmacServiceCalls;
        log.info(
                "Internal auth configured: service={}, mode={}, allowHmacServiceCalls={}, "
                        + "property=security.internal.header-secret, length={}, fingerprint={}",
                applicationName,
                mode,
                allowHmacServiceCalls,
                headerSecret.length(),
                secretFingerprint()
        );
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String userId = value(request.getHeader(HeaderConstants.HEADER_USER_ID));
        String rolesRaw = value(request.getHeader(HeaderConstants.HEADER_USER_ROLES));

        String correlationId = value(request.getHeader(HeaderConstants.HEADER_CORRELATION_ID));
        String signature = value(request.getHeader(HeaderConstants.HEADER_SIGNATURE));
        String authorization = value(request.getHeader(HeaderConstants.HEADER_AUTHOR));
        String permissionsRaw = request.getHeader(HeaderConstants.HEADER_USER_PERMISSIONS);
        String permissionsSignature = value(request.getHeader(HeaderConstants.HEADER_PERMISSIONS_SIGNATURE));

        if (isPublicPath(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        String bearerJwt = mode.verifiesJwt() ? extractBearerJwt(authorization) : null;
        if (bearerJwt != null) {
            authenticateWithJwt(request, response, filterChain, bearerJwt, correlationId);
            return;
        }

        boolean hasUserId = !isBlank(userId);
        boolean hasRoles = !isBlank(rolesRaw);
        boolean hasRequestId = !isBlank(correlationId);
        boolean hasSignature = !isBlank(signature);
        boolean hasAuthorization = !isBlank(authorization);

        if (!hasUserId || !hasSignature || !hasAuthorization) {
            log.warn(
                    "Internal auth rejected: service={}, reason=missing_headers, method={}, path={}, requestId={}, "
                            + "hasAuthorization={}, hasUserId={}, hasRoles={}, hasSignature={}, principalPresent={}",
                    applicationName,
                    request.getMethod(),
                    request.getRequestURI(),
                    hasRequestId ? correlationId : "missing",
                    hasAuthorization,
                    hasUserId,
                    hasRoles,
                    hasSignature,
                    SecurityContextHolder.getContext().getAuthentication() != null
            );
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Missing internal authentication headers");
            return;
        }

        boolean serviceIdentity = userId.startsWith(SERVICE_IDENTITY_PREFIX);
        if (!serviceIdentity && !mode.acceptsSignedUserHeaders()) {
            // STRICT: danh tính user phải đến từ JWT Keycloak, không tin header HMAC (secret chung có thể bị lộ).
            log.warn(
                    "Internal auth rejected: service={}, reason=user_requires_jwt, method={}, path={}, requestId={}",
                    applicationName,
                    request.getMethod(),
                    request.getRequestURI(),
                    hasRequestId ? correlationId : "missing"
            );
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Access token required");
            return;
        }
        if (serviceIdentity && mode == InternalAuthMode.STRICT && !allowHmacServiceCalls) {
            // Đã chuyển hết sang token client_credentials: không tin HMAC kể cả cho danh tính service.
            log.warn(
                    "Internal auth rejected: service={}, reason=service_requires_token, method={}, path={}, caller={}",
                    applicationName,
                    request.getMethod(),
                    request.getRequestURI(),
                    userId
            );
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Access token required");
            return;
        }

        String expectedSignature = sign(
                userId,
                rolesRaw,
                correlationId,
                authorization);

        boolean signatureValid = constantTimeEquals(expectedSignature, signature);
        if (!signatureValid) {
            log.warn(
                    "Internal auth rejected: service={}, reason=signature_mismatch, method={}, path={}, requestId={}, "
                            + "hasAuthorization={}, hasUserId={}, hasRoles={}, hasSignature={}, secretLength={}, "
                            + "secretFingerprint={}, signatureValid=false, principalPresent={}",
                    applicationName,
                    request.getMethod(),
                    request.getRequestURI(),
                    hasRequestId ? correlationId : "missing",
                    hasAuthorization,
                    hasUserId,
                    hasRoles,
                    hasSignature,
                    headerSecret.length(),
                    secretFingerprint(),
                    SecurityContextHolder.getContext().getAuthentication() != null
            );
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Invalid internal authentication signature");
            return;
        }
        if (!serviceIdentity && mode == InternalAuthMode.DUAL) {
            log.warn(
                    "Internal auth accepted signed user headers without JWT (auth-mode=DUAL): service={}, method={}, path={}, requestId={}",
                    applicationName,
                    request.getMethod(),
                    request.getRequestURI(),
                    hasRequestId ? correlationId : "missing"
            );
        }
        // Permission do gateway relay (header có thể vắng với gateway cũ). Có header thì bắt buộc chữ ký riêng hợp lệ.
        Set<String> permissions = null;
        if (permissionsRaw != null) {
            String expectedPermissionsSignature = signPermissions(userId, permissionsRaw, correlationId);
            if (!constantTimeEquals(expectedPermissionsSignature, permissionsSignature)) {
                log.warn(
                        "Internal auth rejected: service={}, reason=permissions_signature_mismatch, method={}, path={}, requestId={}",
                        applicationName,
                        request.getMethod(),
                        request.getRequestURI(),
                        hasRequestId ? correlationId : "missing"
                );
                response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Invalid internal permissions signature");
                return;
            }
            permissions = Arrays.stream(permissionsRaw.split(","))
                    .map(String::trim)
                    .filter(permission -> !permission.isBlank())
                    .collect(Collectors.toUnmodifiableSet());
        }
        // Chuẩn hóa về Role chung (bỏ tiền tố ROLE_, hoa/thường, alias cũ như ADMIN → SUPER_ADMIN);
        // role không thuộc hệ thống (vd. offline_access) giữ nguyên tên.
        Set<String> roles = Arrays.stream(rolesRaw.split(","))
                .map(String::trim)
                .filter(role -> !role.isBlank())
                .map(role -> Role.fromName(role).map(Role::name).orElse(role))
                // Đánh dấu phân hệ tích hợp chỉ có ở token đã verify (KeycloakJwtPrincipalMapper), không nhận qua header.
                .filter(role -> !KeycloakJwtPrincipalMapper.APPLICATION_ROLE.equalsIgnoreCase(role))
                .collect(Collectors.toSet());

        List<SimpleGrantedAuthority> authorities = new ArrayList<>(roles.stream()
                .map(role -> role.startsWith("ROLE_") ? role : "ROLE_" + role)
                .map(SimpleGrantedAuthority::new)
                .toList());
        if (permissions != null) {
            // Permission giữ nguyên tên (order:create) để phân biệt với ROLE_*.
            permissions.forEach(permission -> authorities.add(new SimpleGrantedAuthority(permission)));
        }

        InternalUserPrincipal principal = new InternalUserPrincipal(
                userId,
                "",
                "",
                roles,
                correlationId,
                permissions);

        UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                principal,
                null,
                authorities);

        SecurityContextHolder.getContext().setAuthentication(authentication);

        log.debug(
                "Internal auth accepted: service={}, method={}, path={}, requestId={}, signatureValid=true, "
                        + "principalPresent=true, authorities={}",
                applicationName,
                request.getMethod(),
                request.getRequestURI(),
                hasRequestId ? correlationId : "missing",
                authorities
        );

        filterChain.doFilter(request, response);
    }

    private void authenticateWithJwt(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain,
            String token,
            String correlationIdHeader) throws IOException, ServletException {
        Jwt jwt;
        try {
            jwt = jwtDecoder.decode(token);
        } catch (BadJwtException ex) {
            // Không log token; chỉ log loại lỗi để chẩn đoán (hết hạn, sai issuer/audience, sai chữ ký...).
            log.warn(
                    "Internal auth rejected: service={}, reason=invalid_jwt, method={}, path={}, error={}",
                    applicationName,
                    request.getMethod(),
                    request.getRequestURI(),
                    ex.getMessage()
            );
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Invalid access token");
            return;
        } catch (JwtException | JwtDecoderInitializationException ex) {
            // Không lấy được cấu hình issuer / JWKS (Keycloak không truy cập được): lỗi hạ tầng, không phải token sai.
            log.error(
                    "Internal auth unavailable: service={}, reason=jwks_unavailable, method={}, path={}, error={}",
                    applicationName,
                    request.getMethod(),
                    request.getRequestURI(),
                    ex.getClass().getSimpleName()
            );
            response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE, "Authentication service unavailable");
            return;
        }

        if (isBlank(jwt.getSubject())) {
            log.warn(
                    "Internal auth rejected: service={}, reason=jwt_without_subject, method={}, path={}",
                    applicationName,
                    request.getMethod(),
                    request.getRequestURI()
            );
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Invalid access token");
            return;
        }

        String correlationId = isBlank(correlationIdHeader) ? UUID.randomUUID().toString() : correlationIdHeader;
        InternalUserPrincipal principal = principalMapper.toPrincipal(jwt, correlationId);
        List<GrantedAuthority> authorities = principalMapper.authorities(principal);

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, authorities));

        log.debug(
                "Internal auth accepted via JWT: service={}, method={}, path={}, requestId={}, subject={}, authorities={}",
                applicationName,
                request.getMethod(),
                request.getRequestURI(),
                correlationId,
                principal.userId(),
                authorities
        );

        filterChain.doFilter(request, response);
    }

    /** Trả về chuỗi token nếu header là {@code Bearer <header>.<payload>.<signature>}, ngược lại null. */
    static String extractBearerJwt(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return null;
        }
        String token = authorization.substring(BEARER_PREFIX.length()).trim();
        if (token.isEmpty()) {
            return null;
        }
        int firstDot = token.indexOf('.');
        int secondDot = firstDot < 0 ? -1 : token.indexOf('.', firstDot + 1);
        boolean threeParts = firstDot > 0
                && secondDot > firstDot + 1
                && secondDot < token.length() - 1
                && token.indexOf('.', secondDot + 1) < 0;
        return threeParts ? token : null;
    }

    private boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) {
            return false;
        }

        byte[] aBytes = a.getBytes(StandardCharsets.UTF_8);
        byte[] bBytes = b.getBytes(StandardCharsets.UTF_8);

        if (aBytes.length != bBytes.length) {
            return false;
        }

        int result = 0;
        for (int i = 0; i < aBytes.length; i++) {
            result |= aBytes[i] ^ bBytes[i];
        }

        return result == 0;
    }

    private boolean isPublicPath(HttpServletRequest request) {
        String path = request.getRequestURI();

        return path.startsWith("/actuator")
                || path.contains("/v3/api-docs")
                || path.contains("/swagger-ui")
                || path.contains("/api/inventory/reservations/release-order")
                || path.matches("^/api/[^/]+/public(/.*)?$")
                || path.matches("^/api/payments/webhooks(/.*)?$");
    }

    private String sign(
            String userId,
            String roles,
            String correlationId,
            String authorization) {
        try {
            String raw = String.join("\n",
                    userId,
                    roles,
                    correlationId,
                    authorization);

            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(
                    headerSecret.getBytes(StandardCharsets.UTF_8),
                    "HmacSHA256"));

            byte[] digest = mac.doFinal(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot sign internal user context", ex);
        }
    }

    /** Chữ ký riêng cho header permission: userId, permissions, correlationId (không gồm roles/authorization). */
    private String signPermissions(String userId, String permissions, String correlationId) {
        try {
            String raw = String.join("\n", "permissions", userId, permissions, correlationId);
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(
                    headerSecret.getBytes(StandardCharsets.UTF_8),
                    "HmacSHA256"));
            byte[] digest = mac.doFinal(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot sign internal permissions context", ex);
        }
    }

    private String value(String value) {
        return value == null ? "" : value;
    }

    private String secretFingerprint() {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(headerSecret.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of()
                    .formatHex(hash)
                    .substring(0, 8)
                    .toUpperCase(Locale.ROOT);
        } catch (Exception ex) {
            return "UNAVAILABLE";
        }
    }


    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
