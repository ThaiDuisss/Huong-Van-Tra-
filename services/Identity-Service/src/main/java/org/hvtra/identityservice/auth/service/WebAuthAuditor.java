package org.hvtra.identityservice.auth.service;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.hvtra.commonservice.common_core.logging.action.ActionLogEvent;
import org.hvtra.commonservice.common_core.logging.action.ActionLogPublisher;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Nhật ký đăng nhập/đăng xuất web vào action log chung (tương đương AUTHEN_LOG của iam-be).
 * Chỉ ghi subject, IP, user-agent rút gọn và mã lỗi; không bao giờ ghi SID, code hay token.
 */
@Slf4j
@Component
public class WebAuthAuditor {

    public static final String WEB_LOGIN = "WEB_LOGIN";
    public static final String WEB_LOGOUT = "WEB_LOGOUT";

    private static final int MAX_USER_AGENT = 200;

    private final ActionLogPublisher publisher;

    public WebAuthAuditor(ActionLogPublisher publisher) {
        this.publisher = publisher;
    }

    public void loginSucceeded(String subject, HttpServletRequest request) {
        publish(WEB_LOGIN, subject, "SUCCESS", null, request);
    }

    public void loginFailed(String errorCode, HttpServletRequest request) {
        publish(WEB_LOGIN, null, "FAIL", errorCode, request);
    }

    public void loggedOut(String subject, HttpServletRequest request) {
        publish(WEB_LOGOUT, subject, "SUCCESS", null, request);
    }

    private void publish(String action, String subject, String status, String errorCode, HttpServletRequest request) {
        try {
            publisher.publish(ActionLogEvent.builder()
                    .action(action)
                    .userId(subject)
                    .entityType("WebSession")
                    .entityId(subject)
                    .status(status)
                    .errorMessage(errorCode)
                    .httpMethod(request == null ? null : request.getMethod())
                    .path(request == null ? null : request.getRequestURI())
                    .ip(clientIp(request))
                    .detail(userAgent(request))
                    .build());
        } catch (RuntimeException ex) {
            log.warn("Cannot publish {} audit: {}", action, ex.getClass().getSimpleName());
        }
    }

    private static String clientIp(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(forwarded)) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }

    private static String userAgent(HttpServletRequest request) {
        String value = request == null ? null : request.getHeader("User-Agent");
        if (value == null) {
            return null;
        }
        return value.length() > MAX_USER_AGENT ? value.substring(0, MAX_USER_AGENT) : value;
    }
}
