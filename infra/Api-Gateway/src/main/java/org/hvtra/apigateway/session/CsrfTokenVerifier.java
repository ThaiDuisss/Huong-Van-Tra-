package org.hvtra.apigateway.session;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/**
 * Kiểm CSRF token gắn với phiên, cùng công thức với Identity-Service ({@code CsrfTokens}) và iam-be:
 * {@code base64url(HMAC-SHA256(key, sha256hex(SID)))}. Chấp nhận mọi khoá trong danh sách (xoay khoá).
 */
public final class CsrfTokenVerifier {

    private final List<String> keys;

    public CsrfTokenVerifier(List<String> keys) {
        this.keys = List.copyOf(keys);
    }

    public boolean verify(String sessionId, String presented) {
        if (sessionId == null || presented == null || presented.isBlank() || keys.isEmpty()) {
            return false;
        }
        byte[] presentedBytes = presented.trim().getBytes(StandardCharsets.UTF_8);
        boolean match = false;
        for (String key : keys) {
            match |= MessageDigest.isEqual(compute(key, sessionId).getBytes(StandardCharsets.UTF_8), presentedBytes);
        }
        return match;
    }

    static String compute(String key, String sessionId) {
        try {
            String sidHash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(sessionId.getBytes(StandardCharsets.US_ASCII)));
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(sidHash.getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Cannot compute CSRF token", ex);
        }
    }
}
