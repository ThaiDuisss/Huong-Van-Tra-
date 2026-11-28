package org.hvtra.apigateway.session;

import lombok.extern.slf4j.Slf4j;
import org.hvtra.apigateway.session.SessionTokenResolver.SessionUnavailableException;
import org.springframework.http.HttpCookie;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Cookie SID → {@code Authorization: Bearer <access token>}, đối chiếu forward-auth của iam-be. Chạy TRƯỚC bước
 * xác thực của Spring Security nên phần còn lại (resource server kiểm JWT, relay HMAC xuống service) không đổi.
 * <ul>
 *   <li>Request đã có {@code Authorization} (FE cũ, Postman, mobile) → để nguyên.</li>
 *   <li>Request ghi đi bằng cookie: Origin phải hợp lệ (403 ORIGIN_INVALID), rồi header {@code X-CSRF-Token}
 *       phải bằng HMAC(SID) (403 CSRF_INVALID).</li>
 *   <li>Phiên hết → không gắn token, đánh dấu {@code SESSION_EXPIRED} để entry point trả mã đúng; Identity lỗi → 503
 *       IAM_UNAVAILABLE (fail-closed).</li>
 *   <li>Cookie SID bị gỡ khỏi request chuyển xuống service.</li>
 * </ul>
 * Không đăng ký như bean {@code WebFilter} (để không chạy hai lần); {@code GatewaySecurityConfig} gắn vào chain.
 */
@Slf4j
public class SessionTokenWebFilter implements WebFilter {

    /** Thuộc tính exchange: lý do không xác thực được bằng cookie, để entry point trả mã lỗi kiểu iam-be. */
    public static final String AUTH_ERROR_ATTRIBUTE = SessionTokenWebFilter.class.getName() + ".authError";

    private static final Set<HttpMethod> SAFE_METHODS = Set.of(HttpMethod.GET, HttpMethod.HEAD, HttpMethod.OPTIONS, HttpMethod.TRACE);
    private static final String AUTH_PREFIX = "/api/auth/";

    private final WebSessionGatewayProperties properties;
    private final SessionTokenResolver resolver;
    private final CsrfTokenVerifier csrfVerifier;

    public SessionTokenWebFilter(WebSessionGatewayProperties properties, SessionTokenResolver resolver) {
        this.properties = properties;
        this.resolver = resolver;
        this.csrfVerifier = new CsrfTokenVerifier(properties.getCsrfKeys());
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (!properties.isEnabled()) {
            return chain.filter(exchange);
        }
        ServerHttpRequest request = exchange.getRequest();
        String path = request.getPath().pathWithinApplication().value();
        String sessionId = cookieValue(request, properties.getCookieName());

        if (path.startsWith(AUTH_PREFIX)) {
            // Đăng xuất / ép refresh: bỏ token đã cache ngay, Identity xử lý phần còn lại.
            if (sessionId != null && HttpMethod.POST.equals(request.getMethod())) {
                resolver.evict(sessionId);
            }
            return chain.filter(exchange);
        }
        if (sessionId == null || path.startsWith("/actuator") || path.startsWith("/api/payments/webhooks")
                || request.getHeaders().containsKey(HttpHeaders.AUTHORIZATION)) {
            return chain.filter(exchange);
        }
        if (!SAFE_METHODS.contains(request.getMethod())) {
            if (!passesOriginCheck(request)) {
                log.warn("Cookie request rejected: reason=ORIGIN_INVALID, method={}, path={}, origin={}",
                        request.getMethod(), path, request.getHeaders().getOrigin());
                return GatewayAuthErrors.write(exchange, HttpStatus.FORBIDDEN, "ORIGIN_INVALID", "Nguồn yêu cầu không hợp lệ");
            }
            if (!csrfVerifier.verify(sessionId, request.getHeaders().getFirst(WebSessionGatewayProperties.CSRF_HEADER))) {
                log.warn("Cookie request rejected: reason=CSRF_INVALID, method={}, path={}", request.getMethod(), path);
                return GatewayAuthErrors.write(exchange, HttpStatus.FORBIDDEN, "CSRF_INVALID", "CSRF token không hợp lệ");
            }
        }
        boolean background = "1".equals(request.getHeaders().getFirst(WebSessionGatewayProperties.BACKGROUND_HEADER));
        return resolver.resolve(sessionId, !background)
                .map(token -> withBearer(exchange, token))
                .flatMap(mutated -> chain.filter(mutated).thenReturn(Boolean.TRUE))
                .switchIfEmpty(Mono.defer(() -> {
                    // Phiên hết hạn: xoá cookie, để Spring Security trả 401 (SESSION_EXPIRED) cho route cần đăng nhập;
                    // route công khai vẫn chạy như request chưa đăng nhập.
                    exchange.getAttributes().put(AUTH_ERROR_ATTRIBUTE, "SESSION_EXPIRED");
                    exchange.getResponse().addCookie(expiredCookie());
                    return chain.filter(withoutSessionCookie(exchange)).thenReturn(Boolean.TRUE);
                }))
                .onErrorResume(SessionUnavailableException.class,
                        ex -> GatewayAuthErrors.write(exchange, HttpStatus.SERVICE_UNAVAILABLE, "IAM_UNAVAILABLE",
                                "Hệ thống xác thực tạm thời không phản hồi").thenReturn(Boolean.TRUE))
                .then();
    }

    /**
     * Như iam-be: có Origin (hoặc Referer) thì phải thuộc danh sách cho phép; không có cả hai thì dựa vào CSRF.
     */
    boolean passesOriginCheck(ServerHttpRequest request) {
        String origin = request.getHeaders().getOrigin();
        if (origin != null) {
            return properties.isAllowedOrigin(origin);
        }
        String referer = request.getHeaders().getFirst(HttpHeaders.REFERER);
        return referer == null || properties.isAllowedOrigin(originOf(referer));
    }

    private ServerWebExchange withBearer(ServerWebExchange exchange, String accessToken) {
        ServerHttpRequest mutated = exchange.getRequest().mutate()
                .headers(headers -> {
                    headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken);
                    stripSessionCookie(headers);
                })
                .build();
        return exchange.mutate().request(mutated).build();
    }

    private ServerWebExchange withoutSessionCookie(ServerWebExchange exchange) {
        ServerHttpRequest mutated = exchange.getRequest().mutate().headers(this::stripSessionCookie).build();
        return exchange.mutate().request(mutated).build();
    }

    /** Service phía sau không bao giờ thấy SID. */
    private void stripSessionCookie(HttpHeaders headers) {
        List<String> cookieHeaders = headers.get(HttpHeaders.COOKIE);
        if (cookieHeaders == null) {
            return;
        }
        String prefix = properties.getCookieName() + "=";
        String remaining = cookieHeaders.stream()
                .flatMap(header -> List.of(header.split(";")).stream())
                .map(String::trim)
                .filter(part -> !part.isEmpty() && !part.startsWith(prefix))
                .collect(Collectors.joining("; "));
        if (remaining.isEmpty()) {
            headers.remove(HttpHeaders.COOKIE);
        } else {
            headers.set(HttpHeaders.COOKIE, remaining);
        }
    }

    private ResponseCookie expiredCookie() {
        return ResponseCookie.from(properties.getCookieName(), "")
                .httpOnly(true).secure(true).sameSite("Lax").path("/").maxAge(0).build();
    }

    private static String cookieValue(ServerHttpRequest request, String name) {
        HttpCookie cookie = request.getCookies().getFirst(name);
        if (cookie == null || cookie.getValue() == null || cookie.getValue().isBlank()) {
            return null;
        }
        return cookie.getValue();
    }

    private static String originOf(String url) {
        int schemeEnd = url.indexOf("://");
        if (schemeEnd < 0) {
            return url;
        }
        int pathStart = url.indexOf('/', schemeEnd + 3);
        return pathStart < 0 ? url : url.substring(0, pathStart);
    }
}
