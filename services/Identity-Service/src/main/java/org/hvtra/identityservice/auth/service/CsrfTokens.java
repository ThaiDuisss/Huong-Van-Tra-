package org.hvtra.identityservice.auth.service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.List;

/**
 * CSRF token gắn với phiên, cùng công thức iam-be (CsrfTokenService):
 * {@code base64url(HMAC-SHA256(key, sha256hex(SID)))}. Không cần lưu: ai có SID và khoá đều tính lại được,
 * nên Api-Gateway kiểm được mà không hỏi Identity. Khoá đầu dùng để cấp, các khoá sau chấp nhận khi xoay.
 * Gateway có bản sao công thức này ({@code CsrfTokenVerifier}); hai bên phải giữ khớp.
 */
public final class CsrfTokens {

    private final List<String> keys;

    public CsrfTokens(List<String> keys) {
        if (keys == null || keys.isEmpty()) {
            throw new IllegalStateException("CSRF keys are required");
        }
        this.keys = List.copyOf(keys);
    }

    public String issue(String sessionId) {
        return compute(keys.get(0), sessionId);
    }

    public boolean verify(String sessionId, String presented) {
        if (sessionId == null || presented == null || presented.isBlank()) {
            return false;
        }
        boolean match = false;
        for (String key : keys) {
            // Không dừng sớm: thời gian so sánh không lộ khoá nào khớp.
            match |= SessionCrypto.constantTimeEquals(compute(key, sessionId), presented.trim());
        }
        return match;
    }

    private static String compute(String key, String sessionId) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal(SessionCrypto.sha256Hex(sessionId).getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Cannot compute CSRF token", ex);
        }
    }
}
