package org.hvtra.apigateway.session;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

/**
 * HMAC-SHA256 hex dùng cho header nội bộ, cùng công thức với {@code InternalHeaderAuthenticationFilter}
 * ({@code userId\nroles\ncorrelationId\nAuthorization}).
 */
public final class InternalHeaderSigner {

    private InternalHeaderSigner() {
    }

    public static String signContext(String secret, String userId, String roles, String correlationId, String authorization) {
        return hmacHex(secret, String.join("\n", userId, roles, correlationId, authorization));
    }

    public static String hmacHex(String secret, String raw) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot sign internal request context", ex);
        }
    }
}
