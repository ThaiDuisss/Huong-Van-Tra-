package org.hvtra.identityservice.auth.service;

import org.hvtra.identityservice.auth.config.WebSessionProperties;
import org.hvtra.identityservice.auth.service.WebSessionException.Reason;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Kiểm id_token nhận từ Keycloak: chữ ký (JWKS), iss công khai, exp, aud chứa client đăng nhập, nonce khớp.
 * Decoder tạo lười để service khởi động được khi Keycloak chưa sẵn sàng.
 */
@Component
public class IdTokenValidator {

    private final WebSessionProperties properties;
    private volatile JwtDecoder decoder;

    public IdTokenValidator(WebSessionProperties properties) {
        this.properties = properties;
    }

    /** @return subject (sub) của người dùng */
    public String validate(String idToken, String expectedNonce) {
        if (!StringUtils.hasText(idToken)) {
            throw new WebSessionException(Reason.INVALID_LOGIN, "Keycloak response has no id_token");
        }
        Jwt jwt;
        try {
            jwt = decoder().decode(idToken);
        } catch (JwtException ex) {
            throw new WebSessionException(Reason.INVALID_LOGIN, "id_token rejected: " + ex.getClass().getSimpleName());
        }
        String nonce = jwt.getClaimAsString("nonce");
        if (!SessionCrypto.constantTimeEquals(nonce, expectedNonce)) {
            throw new WebSessionException(Reason.INVALID_LOGIN, "id_token nonce mismatch");
        }
        if (!StringUtils.hasText(jwt.getSubject())) {
            throw new WebSessionException(Reason.INVALID_LOGIN, "id_token has no subject");
        }
        return jwt.getSubject();
    }

    JwtDecoder decoder() {
        JwtDecoder current = decoder;
        if (current == null) {
            synchronized (this) {
                current = decoder;
                if (current == null) {
                    NimbusJwtDecoder nimbus = NimbusJwtDecoder.withJwkSetUri(properties.jwksEndpoint()).build();
                    OAuth2TokenValidator<Jwt> audience = jwt -> jwt.getAudience() != null
                            && jwt.getAudience().contains(properties.getClientId())
                            ? OAuth2TokenValidatorResult.success()
                            : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "aud mismatch", null));
                    nimbus.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                            JwtValidators.createDefaultWithIssuer(properties.getPublicIssuer()), audience));
                    decoder = nimbus;
                    current = nimbus;
                }
            }
        }
        return current;
    }

    /** Cho test thay decoder giả. */
    void useDecoder(JwtDecoder testDecoder) {
        this.decoder = testDecoder;
    }
}
