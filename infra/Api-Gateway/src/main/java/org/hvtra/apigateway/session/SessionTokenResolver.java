package org.hvtra.apigateway.session;

import reactor.core.publisher.Mono;

/**
 * Đổi SID → access token. Empty = phiên không còn (gateway coi như chưa đăng nhập).
 * Lỗi {@link SessionUnavailableException} = Identity/Redis/Keycloak không phản hồi (gateway trả 503).
 */
public interface SessionTokenResolver {

    Mono<String> resolve(String sessionId, boolean touch);

    void evict(String sessionId);

    class SessionUnavailableException extends RuntimeException {
        public SessionUnavailableException(String message) {
            super(message);
        }
    }
}
