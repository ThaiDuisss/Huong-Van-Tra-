package org.hvtra.identityservice.auth.controller;

import lombok.extern.slf4j.Slf4j;
import org.hvtra.commonservice.common_core.utils.SecurityUtils;
import org.hvtra.identityservice.auth.model.WebSessionModels.ResolvedSession;
import org.hvtra.identityservice.auth.service.WebSessionException;
import org.hvtra.identityservice.auth.service.WebSessionService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.Optional;

/**
 * Api-Gateway đổi SID → access token. Gateway chặn {@code /internal/**} từ ngoài; endpoint này còn tự kiểm
 * caller phải là {@code service:api-gateway}. Đây là chỗ DUY NHẤT trả token ra khỏi Identity.
 */
@Slf4j
@RestController
@RequestMapping("/internal/identity/sessions")
public class InternalSessionController {

    private final WebSessionService sessions;
    private final String gatewayIdentity;

    public InternalSessionController(WebSessionService sessions,
                                     @Value("${hvtra.web-session.gateway-identity:service:api-gateway}") String gatewayIdentity) {
        this.sessions = sessions;
        this.gatewayIdentity = gatewayIdentity;
    }

    /** {@code touch=false}: request nền (polling) không gia hạn idle, như X-Background-Request của iam-be. */
    public record ResolveRequest(String sessionId, Boolean touch) {
        @Override
        public String toString() {
            return "ResolveRequest{}";
        }
    }

    @PostMapping("/resolve")
    public ResponseEntity<Map<String, Object>> resolve(@RequestBody ResolveRequest request) {
        String caller = SecurityUtils.currentUserId();
        if (!gatewayIdentity.equalsIgnoreCase(caller)) {
            log.warn("Session resolve rejected for caller={}", caller);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("code", "FORBIDDEN"));
        }
        Optional<ResolvedSession> resolved = sessions.resolve(
                request == null ? null : request.sessionId(),
                request == null || !Boolean.FALSE.equals(request.touch()));
        ResponseEntity.BodyBuilder ok = ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store");
        return resolved
                .map(session -> ok.body(Map.<String, Object>of(
                        "active", true,
                        "subject", session.subject(),
                        "accessToken", session.accessToken(),
                        "expiresAt", session.expiresAt().getEpochSecond())))
                .orElseGet(() -> ok.body(Map.of("active", false)));
    }

    @ExceptionHandler(WebSessionException.class)
    public ResponseEntity<Map<String, Object>> handle(WebSessionException ex) {
        HttpStatus status = switch (ex.reason()) {
            case DISABLED -> HttpStatus.NOT_FOUND;
            case INVALID_LOGIN, SESSION_EXPIRED -> HttpStatus.OK;
            case UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
        };
        if (status == HttpStatus.OK) {
            return ResponseEntity.ok(Map.of("active", false));
        }
        log.warn("Session resolve failed: reason={}, detail={}", ex.reason(), ex.getMessage());
        String code = ex.reason() == WebSessionException.Reason.UNAVAILABLE ? "IAM_UNAVAILABLE" : "WEB_SESSION_DISABLED";
        return ResponseEntity.status(status).body(Map.of("code", code));
    }
}
