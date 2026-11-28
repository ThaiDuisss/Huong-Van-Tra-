package org.hvtra.identityservice.auth.model;

import java.time.Instant;

/** Các kiểu dữ liệu của phiên web. Không record nào in token ra {@code toString}. */
public final class WebSessionModels {

    private WebSessionModels() {
    }

    /** Trạng thái tạm của một lần đăng nhập (lưu Redis, dùng đúng 1 lần). */
    public record LoginState(String codeVerifier, String nonce, String returnPath) {
        @Override
        public String toString() {
            return "LoginState{returnPath=" + returnPath + "}";
        }
    }

    /**
     * Phiên đã đăng nhập. {@code encryptedRefreshToken} được mã hoá AES-GCM; access token để nguyên vì sống ngắn
     * và gateway cần đọc nhanh.
     */
    public record StoredSession(
            String subject,
            String accessToken,
            long accessExpiresAtEpochSecond,
            String encryptedRefreshToken,
            long refreshExpiresAtEpochSecond,
            String idToken,
            long createdAtEpochSecond,
            /** Giới hạn tuyệt đối kể từ lúc đăng nhập (không trượt). */
            long absoluteExpiresAtEpochSecond,
            /** Thời gian không hoạt động tối đa, chốt lúc tạo phiên. */
            long idleSeconds
    ) {
        public Instant absoluteExpiresAt() {
            return Instant.ofEpochSecond(absoluteExpiresAtEpochSecond);
        }

        public Instant accessExpiresAt() {
            return Instant.ofEpochSecond(accessExpiresAtEpochSecond);
        }

        public Instant refreshExpiresAt() {
            return Instant.ofEpochSecond(refreshExpiresAtEpochSecond);
        }

        @Override
        public String toString() {
            return "StoredSession{subject=" + subject + ", accessExpiresAt=" + accessExpiresAtEpochSecond + "}";
        }
    }

    /** Kết quả gateway nhận: access token hợp lệ và thời điểm hết hạn. */
    public record ResolvedSession(String subject, String accessToken, Instant expiresAt) {
        @Override
        public String toString() {
            return "ResolvedSession{subject=" + subject + ", expiresAt=" + expiresAt + "}";
        }
    }

    /** Kết quả callback: SID mới (đặt vào cookie), CSRF token gắn với SID và đường dẫn quay về. */
    public record CompletedLogin(String sessionId, String csrfToken, String subject, String returnPath) {
        @Override
        public String toString() {
            return "CompletedLogin{subject=" + subject + ", returnPath=" + returnPath + "}";
        }
    }

    /** Bộ token Keycloak trả về từ token endpoint. */
    public record OidcTokenSet(
            String accessToken,
            String refreshToken,
            String idToken,
            long expiresInSeconds,
            long refreshExpiresInSeconds
    ) {
        @Override
        public String toString() {
            return "OidcTokenSet{expiresIn=" + expiresInSeconds + ", refreshExpiresIn=" + refreshExpiresInSeconds + "}";
        }
    }
}
