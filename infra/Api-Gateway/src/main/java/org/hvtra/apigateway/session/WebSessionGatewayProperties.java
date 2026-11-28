package org.hvtra.apigateway.session;

import lombok.Getter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;

/** Cấu hình gateway cho phiên web (cookie SID). {@code csrfKeys} là secret: không log, không in ra. */
@Getter
@Component
public class WebSessionGatewayProperties {

    /** Cùng tên header với iam-be. */
    public static final String CSRF_HEADER = "X-CSRF-Token";
    /** Request nền (polling) không gia hạn idle của phiên, như iam-be. */
    public static final String BACKGROUND_HEADER = "X-Background-Request";
    private static final int MIN_CSRF_KEY_LENGTH = 32;

    private final boolean enabled;
    private final String cookieName;
    private final String identityUrl;
    private final List<String> allowedOrigins;
    private final Duration cacheTtl;
    private final Duration resolveTimeout;
    private final List<String> csrfKeys;

    @Autowired
    public WebSessionGatewayProperties(
            @Value("${security.web-session.enabled:false}") boolean enabled,
            @Value("${security.web-session.cookie-name:__Host-HVT_SID}") String cookieName,
            @Value("${security.web-session.identity-url:http://localhost:8183}") String identityUrl,
            @Value("${security.web-session.allowed-origins:http://localhost:*}") String allowedOrigins,
            @Value("${security.web-session.cache-ttl:30s}") Duration cacheTtl,
            @Value("${security.web-session.resolve-timeout:3s}") Duration resolveTimeout,
            @Value("${security.web-session.csrf-keys:}") String csrfKeys
    ) {
        this.enabled = enabled;
        this.cookieName = cookieName;
        this.identityUrl = identityUrl == null ? "" : identityUrl.replaceAll("/+$", "");
        this.allowedOrigins = Arrays.stream(allowedOrigins == null ? new String[0] : allowedOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .distinct()
                .toList();
        this.cacheTtl = cacheTtl;
        this.resolveTimeout = resolveTimeout;
        this.csrfKeys = Arrays.stream(csrfKeys == null ? new String[0] : csrfKeys.split(","))
                .map(String::trim)
                .filter(key -> !key.isEmpty())
                .toList();
        if (enabled && (this.csrfKeys.isEmpty()
                || this.csrfKeys.stream().anyMatch(key -> key.length() < MIN_CSRF_KEY_LENGTH))) {
            throw new IllegalStateException(
                    "security.web-session.enabled=true requires WEB_CSRF_KEYS (each key >= 32 characters)");
        }
    }

    /** Khớp chính xác, hoặc mẫu {@code scheme://host:*} cho mọi cổng. */
    public boolean isAllowedOrigin(String origin) {
        if (origin == null) {
            return false;
        }
        String value = origin.trim().replaceAll("/+$", "");
        for (String allowed : allowedOrigins) {
            if (allowed.endsWith(":*")) {
                String prefix = allowed.substring(0, allowed.length() - 1);
                if (value.startsWith(prefix) && value.substring(prefix.length()).matches("\\d{1,5}")) {
                    return true;
                }
            } else if (allowed.equalsIgnoreCase(value)) {
                return true;
            }
        }
        return false;
    }
}
