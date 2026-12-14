package org.hvtra.apigateway.session;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;

/**
 * Lỗi xác thực của gateway theo dạng iam-be forward-auth: {@code {"code","message"}}, 401 kèm
 * {@code WWW-Authenticate: Bearer error="invalid_session"}, 503 kèm {@code Retry-After}.
 */
@Slf4j
public final class GatewayAuthErrors {

    private GatewayAuthErrors() {
    }

    public static Mono<Void> write(ServerWebExchange exchange, HttpStatus status, String code, String message) {
        ServerHttpResponse response = exchange.getResponse();
        //Kiếm tra response được ghi chưa, nếu chưa thì được sửa response
        if (response.isCommitted()) {
            return Mono.empty();
        }
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        response.getHeaders().setCacheControl("no-store");
        if (status == HttpStatus.UNAUTHORIZED) {
            response.getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_session\"");
        }
        if (status == HttpStatus.SERVICE_UNAVAILABLE) {
            response.getHeaders().set(HttpHeaders.RETRY_AFTER, "5");
        }
        String body = "{\"code\":\"" + code + "\",\"message\":\"" + message.replace("\"", "'") + "\"}";
        DataBuffer buffer = response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8));
        return response.writeWith(Mono.just(buffer));
    }

    /**
     * Entry point cho route cần đăng nhập: NO_SESSION (không có gì), SESSION_EXPIRED (cookie còn nhưng phiên hết),
     * TOKEN_INVALID (Bearer không hợp lệ).
     */
    public static ServerAuthenticationEntryPoint entryPoint() {
        return (ServerWebExchange exchange, AuthenticationException ex) -> {
            Object sessionError = exchange.getAttribute(SessionTokenWebFilter.AUTH_ERROR_ATTRIBUTE);
            if (sessionError != null) {
                return write(exchange, HttpStatus.UNAUTHORIZED, sessionError.toString(), "Phiên đăng nhập đã hết hạn");
            }
            if (exchange.getRequest().getHeaders().containsKey(HttpHeaders.AUTHORIZATION)) {
                // Lý do (sai aud / iss / hết hạn / chữ ký) giúp chẩn đoán cấu hình Keycloak; không chứa token.
                log.warn("Rejected bearer token: path={}, reason={}",
                        exchange.getRequest().getPath().value(), ex.getMessage());
                return write(exchange, HttpStatus.UNAUTHORIZED, "TOKEN_INVALID", "Token không hợp lệ hoặc đã hết hạn");
            }
            return write(exchange, HttpStatus.UNAUTHORIZED, "NO_SESSION", "Chưa đăng nhập");
        };
    }
}
