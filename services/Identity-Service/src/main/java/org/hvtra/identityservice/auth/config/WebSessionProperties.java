package org.hvtra.identityservice.auth.config;

import lombok.Getter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;

/**
 * Cấu hình phiên web kiểu IAM: trình duyệt chỉ giữ cookie SID, token Keycloak nằm trong Redis.
 * Secret (client secret, khoá mã hoá) chỉ đọc từ biến môi trường và không bao giờ được in ra.
 */
@Getter
@Component
public class WebSessionProperties {

    public static final String CALLBACK_PATH = "/api/auth/callback";
    public static final String XSRF_COOKIE_NAME = "XSRF-TOKEN";
    /** Cùng tên header với IAM (iam-be: iam.csrf.header-name). */
    public static final String CSRF_HEADER_NAME = "X-CSRF-Token";
    private static final int MIN_CSRF_KEY_LENGTH = 32;

    private final boolean enabled;
    private final String publicBaseUrl;
    private final String publicIssuer;
    /** Gốc Keycloak gọi từ server (có thể là URL nội bộ), dùng cho token/logout/JWKS. */
    private final String backchannelBaseUrl;
    private final String realm;
    private final String clientId;
    private final String clientSecret;
    private final String cookieName;
    private final boolean cookieSecure;
    private final String encryptionKey;
    private final Duration loginStateTtl;
    private final Duration refreshSkew;
    private final Duration fallbackSessionTtl;
    /** Hết hạn khi không hoạt động (trượt theo request), giống iam-be web-idle PT30M. */
    private final Duration idleTimeout;
    /** Thời gian sống tối đa kể từ lúc đăng nhập, giống iam-be web-max PT12H. */
    private final Duration absoluteTimeout;
    /** Khoá HMAC cho CSRF token; phần tử đầu dùng để cấp, các phần tử sau chỉ để chấp nhận khi xoay khoá. */
    private final List<String> csrfKeys;

    @Autowired
    public WebSessionProperties(
            @Value("${hvtra.web-session.enabled:false}") boolean enabled,
            @Value("${hvtra.web-session.public-base-url:https://pos.hvtra.id.vn}") String publicBaseUrl,
            @Value("${hvtra.web-session.public-issuer:https://auth.hvtra.id.vn/realms/hvt}") String publicIssuer,
            @Value("${idp.url:}") String backchannelBaseUrl,
            @Value("${idp.realm:hvt}") String realm,
            @Value("${idp.client-id:}") String clientId,
            @Value("${idp.clientSecret:}") String clientSecret,
            @Value("${hvtra.web-session.cookie-name:__Host-HVT_SID}") String cookieName,
            @Value("${hvtra.web-session.cookie-secure:true}") boolean cookieSecure,
            @Value("${hvtra.web-session.encryption-key:}") String encryptionKey,
            @Value("${hvtra.web-session.login-state-ttl:10m}") Duration loginStateTtl,
            @Value("${hvtra.web-session.refresh-skew:60s}") Duration refreshSkew,
            @Value("${hvtra.web-session.fallback-session-ttl:12h}") Duration fallbackSessionTtl,
            @Value("${hvtra.web-session.idle-timeout:30m}") Duration idleTimeout,
            @Value("${hvtra.web-session.absolute-timeout:12h}") Duration absoluteTimeout,
            @Value("${hvtra.web-session.csrf-keys:}") String csrfKeys
    ) {
        this.enabled = enabled;
        this.publicBaseUrl = trimTrailingSlash(publicBaseUrl);
        this.publicIssuer = trimTrailingSlash(publicIssuer);
        this.backchannelBaseUrl = trimTrailingSlash(backchannelBaseUrl);
        this.realm = realm;
        this.clientId = clientId == null ? "" : clientId.trim();
        this.clientSecret = clientSecret == null ? "" : clientSecret;
        this.cookieName = cookieName;
        this.cookieSecure = cookieSecure;
        this.encryptionKey = encryptionKey == null ? "" : encryptionKey.trim();
        this.loginStateTtl = loginStateTtl;
        this.refreshSkew = refreshSkew;
        this.fallbackSessionTtl = fallbackSessionTtl;
        this.idleTimeout = idleTimeout;
        this.absoluteTimeout = absoluteTimeout;
        this.csrfKeys = Arrays.stream(csrfKeys == null ? new String[0] : csrfKeys.split(","))
                .map(String::trim)
                .filter(key -> !key.isEmpty())
                .toList();
    }

    public String redirectUri() {
        return publicBaseUrl + CALLBACK_PATH;
    }

    public String authorizationEndpoint() {
        return publicIssuer + "/protocol/openid-connect/auth";
    }

    public String tokenEndpoint() {
        return realmBase() + "/protocol/openid-connect/token";
    }

    public String logoutEndpoint() {
        return realmBase() + "/protocol/openid-connect/logout";
    }

    public String jwksEndpoint() {
        return realmBase() + "/protocol/openid-connect/certs";
    }

    /** Thiếu cấu hình bắt buộc khi đã bật thì trả mô tả (không chứa giá trị secret), đủ thì trả null. */
    public String missingConfiguration() {
        if (!StringUtils.hasText(clientId)) {
            return "idp.client-id (KEYCLOAK_CLIENT_ID)";
        }
        if (!StringUtils.hasText(clientSecret)) {
            return "idp.clientSecret (KEYCLOAK_CLIENT_SECRET)";
        }
        if (!StringUtils.hasText(encryptionKey)) {
            return "hvtra.web-session.encryption-key (SESSION_ENCRYPTION_KEY)";
        }
        if (!StringUtils.hasText(backchannelBaseUrl)) {
            return "idp.url (KEYCLOAK_URL)";
        }
        if (csrfKeys.isEmpty() || csrfKeys.stream().anyMatch(key -> key.length() < MIN_CSRF_KEY_LENGTH)) {
            return "hvtra.web-session.csrf-keys (WEB_CSRF_KEYS, mỗi khoá >= 32 ký tự)";
        }
        if (idleTimeout.isZero() || idleTimeout.isNegative() || absoluteTimeout.compareTo(idleTimeout) < 0) {
            return "hvtra.web-session.idle-timeout/absolute-timeout (idle > 0, absolute >= idle)";
        }
        return null;
    }

    private String realmBase() {
        String base = StringUtils.hasText(backchannelBaseUrl) ? backchannelBaseUrl + "/realms/" + realm : publicIssuer;
        return trimTrailingSlash(base);
    }

    private static String trimTrailingSlash(String value) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    @Override
    public String toString() {
        return "WebSessionProperties{enabled=" + enabled + ", publicBaseUrl=" + publicBaseUrl
                + ", publicIssuer=" + publicIssuer + ", clientId=" + clientId + ", cookieName=" + cookieName + "}";
    }
}
