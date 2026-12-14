package org.hvtra.identityservice.auth.service;

/** Lỗi luồng phiên web. {@link Reason} quyết định HTTP status; message không chứa token hay secret. */
public class WebSessionException extends RuntimeException {

    public enum Reason {
        /** Tính năng tắt hoặc thiếu cấu hình. */
        DISABLED,
        /** state không tồn tại/hết hạn/đã dùng, hoặc id_token không hợp lệ. */
        INVALID_LOGIN,
        /** Refresh token bị Keycloak từ chối (phiên SSO đã hết hoặc bị thu hồi). */
        SESSION_EXPIRED,
        /** Keycloak hoặc Redis không phản hồi. */
        UNAVAILABLE
    }

    private final Reason reason;

    public WebSessionException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public WebSessionException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
