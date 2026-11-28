package org.hvtra.identityservice.auth.controller;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.hvtra.identityservice.auth.config.WebSessionProperties;
import org.hvtra.identityservice.auth.model.WebSessionModels.CompletedLogin;
import org.hvtra.identityservice.auth.service.WebAuthAuditor;
import org.hvtra.identityservice.auth.service.WebSessionException;
import org.hvtra.identityservice.auth.service.WebSessionException.Reason;
import org.hvtra.identityservice.auth.service.WebSessionService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Đăng nhập/đăng xuất web kiểu IAM. Gateway map {@code /api/auth/**} → {@code /api/identity/public/auth/**};
 * prefix {@code public} nên không cần header nội bộ. Response không bao giờ chứa token.
 * Lỗi JSON theo dạng {@code {code, message}} và mã của iam-be (NO_SESSION, SESSION_EXPIRED, CSRF_INVALID, ...).
 */
@Slf4j
@RestController
@RequestMapping("/api/identity/public/auth")
public class WebAuthController {

    private static final String LOGIN_PATH = "/api/auth/login";

    private final WebSessionService sessions;
    private final WebSessionProperties properties;
    private final WebAuthAuditor auditor;

    public WebAuthController(WebSessionService sessions, WebSessionProperties properties, WebAuthAuditor auditor) {
        this.sessions = sessions;
        this.properties = properties;
        this.auditor = auditor;
    }

    @GetMapping("/login")
    public ResponseEntity<Void> login(@RequestParam(name = "returnUrl", required = false) String returnUrl) {
        return redirect(sessions.startLogin(returnUrl), null);
    }

    @GetMapping("/callback")
    public ResponseEntity<Void> callback(@RequestParam(name = "code", required = false) String code,
                                         @RequestParam(name = "state", required = false) String state,
                                         @RequestParam(name = "error", required = false) String error,
                                         HttpServletRequest request) {
        if (error != null) {
            log.info("Keycloak returned error on callback: {}", error.length() > 64 ? "invalid" : error);
            auditor.loginFailed("SSO_CANCELLED", request);
            return redirect("/?authError=SSO_CANCELLED", null);
        }
        try {
            CompletedLogin login = sessions.completeLogin(code, state);
            HttpHeaders headers = new HttpHeaders();
            headers.add(HttpHeaders.SET_COOKIE, sessionCookie(login.sessionId()).toString());
            headers.add(HttpHeaders.SET_COOKIE, xsrfCookie(login.csrfToken()).toString());
            auditor.loginSucceeded(login.subject(), request);
            return redirect(login.returnPath(), headers);
        } catch (WebSessionException ex) {
            String authError = ex.reason() == Reason.UNAVAILABLE ? "IAM_UNAVAILABLE" : "SSO_LOGIN_FAILED";
            log.warn("Web login failed: reason={}, detail={}", ex.reason(), ex.getMessage());
            auditor.loginFailed(authError, request);
            return redirect("/?authError=" + authError, null);
        }
    }

    /** FE gọi lúc khởi động: còn phiên không. Còn phiên thì cấp lại cookie XSRF-TOKEN (như /auth/me của iam-be). */
    @GetMapping("/session")
    public ResponseEntity<Map<String, Object>> session(HttpServletRequest request) {
        String sessionId = readCookie(request, properties.getCookieName());
        Optional<Instant> expiry = sessions.sessionExpiry(sessionId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("authenticated", expiry.isPresent());
        expiry.ifPresent(value -> body.put("expiresAt", value.toString()));
        body.put("loginUrl", LOGIN_PATH);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store");
        if (expiry.isPresent()) {
            response.header(HttpHeaders.SET_COOKIE, xsrfCookie(sessions.csrfToken(sessionId)).toString());
        } else if (sessionId != null) {
            response.header(HttpHeaders.SET_COOKIE, clearCookie(properties.getCookieName(), true).toString());
            response.header(HttpHeaders.SET_COOKIE, clearCookie(WebSessionProperties.XSRF_COOKIE_NAME, false).toString());
        }
        return response.body(body);
    }

    /** Ép refresh token phiên (sau khi đổi quyền). */
    @PostMapping("/refresh")
    public ResponseEntity<Map<String, Object>> refresh(HttpServletRequest request) {
        String sessionId = requireSessionWithCsrf(request);
        if (sessions.forceRefresh(sessionId).isEmpty()) {
            return error(HttpStatus.UNAUTHORIZED, "SESSION_EXPIRED", "Phiên đăng nhập đã hết hạn", true);
        }
        return ResponseEntity.ok(Map.of("authenticated", true));
    }

    /**
     * Đăng xuất. Khác iam-be (chỉ dựa SameSite), ở đây vẫn bắt buộc CSRF để trang khác không đăng xuất được người dùng.
     * Không còn phiên thì vẫn trả 200 và xoá cookie (idempotent).
     */
    @PostMapping("/logout")
    public ResponseEntity<Map<String, Object>> logout(HttpServletRequest request) {
        String sessionId = readCookie(request, properties.getCookieName());
        if (sessionId != null && sessions.sessionExpiry(sessionId).isPresent()) {
            if (!sessions.verifyCsrf(sessionId, request.getHeader(WebSessionProperties.CSRF_HEADER_NAME))) {
                return error(HttpStatus.FORBIDDEN, "CSRF_INVALID", "CSRF token không hợp lệ", false);
            }
            sessions.logout(sessionId).ifPresent(subject -> auditor.loggedOut(subject, request));
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, clearCookie(properties.getCookieName(), true).toString())
                .header(HttpHeaders.SET_COOKIE, clearCookie(WebSessionProperties.XSRF_COOKIE_NAME, false).toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(Map.of("redirectUrl", LOGIN_PATH + "?returnUrl=/"));
    }

    @ExceptionHandler(WebSessionException.class)
    public ResponseEntity<Map<String, Object>> handle(WebSessionException ex) {
        return switch (ex.reason()) {
            case DISABLED -> error(HttpStatus.NOT_FOUND, "WEB_SESSION_DISABLED", "Đăng nhập web chưa được bật", false);
            case INVALID_LOGIN -> error(HttpStatus.BAD_REQUEST, "SSO_LOGIN_FAILED", "Đăng nhập không thành công", false);
            case SESSION_EXPIRED -> error(HttpStatus.UNAUTHORIZED, "SESSION_EXPIRED", "Phiên đăng nhập đã hết hạn", true);
            case UNAVAILABLE -> {
                log.warn("Web session unavailable: {}", ex.getMessage());
                yield error(HttpStatus.SERVICE_UNAVAILABLE, "IAM_UNAVAILABLE", "Hệ thống xác thực tạm thời không phản hồi", false);
            }
        };
    }

    @ExceptionHandler(SessionRequiredException.class)
    public ResponseEntity<Map<String, Object>> handleSessionRequired(SessionRequiredException ex) {
        return ex.csrf
                ? error(HttpStatus.FORBIDDEN, "CSRF_INVALID", "CSRF token không hợp lệ", false)
                : error(HttpStatus.UNAUTHORIZED, "NO_SESSION", "Chưa đăng nhập", true);
    }

    private String requireSessionWithCsrf(HttpServletRequest request) {
        String sessionId = readCookie(request, properties.getCookieName());
        if (sessionId == null) {
            throw new SessionRequiredException(false);
        }
        if (!sessions.verifyCsrf(sessionId, request.getHeader(WebSessionProperties.CSRF_HEADER_NAME))) {
            throw new SessionRequiredException(true);
        }
        return sessionId;
    }

    private ResponseEntity<Map<String, Object>> error(HttpStatus status, String code, String message, boolean clearSession) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(status).header(HttpHeaders.CACHE_CONTROL, "no-store");
        if (status == HttpStatus.UNAUTHORIZED) {
            builder.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_session\"");
        }
        if (clearSession) {
            builder.header(HttpHeaders.SET_COOKIE, clearCookie(properties.getCookieName(), true).toString());
        }
        return builder.body(Map.of("code", code, "message", message));
    }

    /** Cookie phiên không đặt Max-Age (giống iam-be): hạn do máy chủ quyết định (idle + tuyệt đối). */
    ResponseCookie sessionCookie(String value) {
        return ResponseCookie.from(properties.getCookieName(), value)
                .httpOnly(true)
                .secure(properties.isCookieSecure())
                .sameSite("Lax")
                .path("/")
                .build();
    }

    /** JS của FE đọc được để gửi lại trong header X-CSRF-Token. */
    ResponseCookie xsrfCookie(String value) {
        return ResponseCookie.from(WebSessionProperties.XSRF_COOKIE_NAME, value)
                .httpOnly(false)
                .secure(properties.isCookieSecure())
                .sameSite("Lax")
                .path("/")
                .build();
    }

    private ResponseCookie clearCookie(String name, boolean httpOnly) {
        return ResponseCookie.from(name, "")
                .httpOnly(httpOnly)
                .secure(properties.isCookieSecure())
                .sameSite("Lax")
                .path("/")
                .maxAge(Duration.ZERO)
                .build();
    }

    private static ResponseEntity<Void> redirect(String location, HttpHeaders extraHeaders) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(location))
                .header(HttpHeaders.CACHE_CONTROL, "no-store");
        if (extraHeaders != null) {
            builder.headers(extraHeaders);
        }
        return builder.build();
    }

    static String readCookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName()) && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                return cookie.getValue();
            }
        }
        return null;
    }

    static class SessionRequiredException extends RuntimeException {
        private final boolean csrf;

        SessionRequiredException(boolean csrf) {
            super(csrf ? "CSRF token invalid" : "No session");
            this.csrf = csrf;
        }
    }
}
