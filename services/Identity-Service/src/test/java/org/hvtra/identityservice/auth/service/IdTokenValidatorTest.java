package org.hvtra.identityservice.auth.service;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.hvtra.identityservice.auth.AuthTestFixtures;
import org.hvtra.identityservice.auth.config.WebSessionProperties;
import org.hvtra.identityservice.auth.service.WebSessionException.Reason;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("IdTokenValidator Unit Tests")
class IdTokenValidatorTest {

    private static final String SUBJECT = "550e8400-e29b-41d4-a716-446655440000";
    private static final String NONCE = "bm9uY2UtdmFsdWUtMDEyMzQ1Njc4OWFiY2RlZg";
    private static final String ID_TOKEN = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ1c2VyIn0.c2lnbmF0dXJl";

    private static HttpServer jwksServer;
    private static RSAKey signingKey;
    private static String backchannel;

    @Mock
    private JwtDecoder decoder;

    private IdTokenValidator validator;

    @BeforeAll
    static void startJwks() throws Exception {
        signingKey = new RSAKeyGenerator(2048).keyID("hvt-test-key").generate();
        jwksServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        byte[] jwks = new JWKSet(signingKey.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        jwksServer.createContext("/realms/hvt/protocol/openid-connect/certs", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, jwks.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(jwks);
            }
        });
        jwksServer.start();
        backchannel = "http://127.0.0.1:" + jwksServer.getAddress().getPort();
    }

    @AfterAll
    static void stopJwks() {
        jwksServer.stop(0);
    }

    @BeforeEach
    void setUp() {
        validator = new IdTokenValidator(AuthTestFixtures.enabledProperties());
        validator.useDecoder(decoder);
    }

    private static Jwt jwt(String subject, String nonce) {
        Jwt.Builder builder = Jwt.withTokenValue(ID_TOKEN).header("alg", "RS256");
        if (subject != null) {
            builder.subject(subject);
        }
        if (nonce != null) {
            builder.claim("nonce", nonce);
        }
        return builder.claim("azp", "hvtra-web").build();
    }

    private static WebSessionProperties localRealmProperties() {
        return new WebSessionProperties(true, "https://pos.example.test", "https://auth.example.test/realms/hvt",
                backchannel, "hvt", "hvtra-web", "test-client-secret", "__Host-HVT_SID", true,
                AuthTestFixtures.TEST_KEY, Duration.ofMinutes(10), Duration.ofSeconds(60), Duration.ofHours(12),
                Duration.ofMinutes(30), Duration.ofHours(12), AuthTestFixtures.CSRF_KEY);
    }

    private static String signedIdToken(Consumer<JWTClaimsSet.Builder> customizer) throws JOSEException {
        Instant now = Instant.now();
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .issuer("https://auth.example.test/realms/hvt")
                .audience(List.of("hvtra-web"))
                .subject(SUBJECT)
                .claim("nonce", NONCE)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(300)));
        customizer.accept(claims);
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("hvt-test-key").build(),
                claims.build());
        jwt.sign(new RSASSASigner(signingKey));
        return jwt.serialize();
    }

    private static Reason reasonOf(Throwable ex) {
        return ((WebSessionException) ex).reason();
    }

    @Nested
    @DisplayName("validate tests")
    class ValidateTests {

        @Test
        @DisplayName("validate returns the subject when the decoded id_token carries the expected nonce")
        void validate_WhenNonceMatches_ShouldReturnSubject() {
            when(decoder.decode(ID_TOKEN)).thenReturn(jwt(SUBJECT, NONCE));

            assertThat(validator.validate(ID_TOKEN, NONCE)).isEqualTo(SUBJECT);
        }

        @Test
        @DisplayName("validate rejects a missing id_token without decoding")
        void validate_WhenIdTokenBlank_ShouldThrowInvalidLogin() {
            assertThatThrownBy(() -> validator.validate(" ", NONCE))
                    .isInstanceOf(WebSessionException.class)
                    .hasMessage("Keycloak response has no id_token")
                    .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.INVALID_LOGIN));
            assertThatThrownBy(() -> validator.validate(null, NONCE)).isInstanceOf(WebSessionException.class);
            verifyNoInteractions(decoder);
        }

        @Test
        @DisplayName("validate maps a decoder rejection to INVALID_LOGIN with only the exception class name")
        void validate_WhenDecoderRejects_ShouldThrowInvalidLogin() {
            when(decoder.decode(ID_TOKEN)).thenThrow(new BadJwtException("Jwt expired at 2026-11-26T03:00:00Z"));

            assertThatThrownBy(() -> validator.validate(ID_TOKEN, NONCE))
                    .hasMessage("id_token rejected: BadJwtException")
                    .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.INVALID_LOGIN));
        }

        @Test
        @DisplayName("validate rejects a nonce that differs from the one stored with the login state")
        void validate_WhenNonceDiffers_ShouldThrowInvalidLogin() {
            when(decoder.decode(ID_TOKEN)).thenReturn(jwt(SUBJECT, "replayed-nonce"));

            assertThatThrownBy(() -> validator.validate(ID_TOKEN, NONCE))
                    .hasMessage("id_token nonce mismatch")
                    .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.INVALID_LOGIN));
        }

        @Test
        @DisplayName("validate rejects an id_token without nonce claim")
        void validate_WhenNonceMissing_ShouldThrowInvalidLogin() {
            when(decoder.decode(ID_TOKEN)).thenReturn(jwt(SUBJECT, null));

            assertThatThrownBy(() -> validator.validate(ID_TOKEN, NONCE)).hasMessage("id_token nonce mismatch");
        }

        @Test
        @DisplayName("validate rejects an id_token without subject")
        void validate_WhenSubjectMissing_ShouldThrowInvalidLogin() {
            when(decoder.decode(ID_TOKEN)).thenReturn(jwt(null, NONCE));

            assertThatThrownBy(() -> validator.validate(ID_TOKEN, NONCE))
                    .hasMessage("id_token has no subject")
                    .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.INVALID_LOGIN));
        }
    }

    @Nested
    @DisplayName("decoder tests")
    class DecoderTests {

        @Test
        @DisplayName("decoder is built lazily once and reused")
        void decoder_WhenCalledTwice_ShouldReturnSameNimbusDecoder() {
            IdTokenValidator lazy = new IdTokenValidator(AuthTestFixtures.enabledProperties());

            JwtDecoder first = lazy.decoder();

            assertThat(first).isInstanceOf(NimbusJwtDecoder.class).isSameAs(lazy.decoder());
        }

        @Test
        @DisplayName("real decoder accepts an RS256 id_token signed by the realm key for aud=hvtra-web")
        void decoder_WhenTokenValid_ShouldReturnSubject() throws Exception {
            IdTokenValidator real = new IdTokenValidator(localRealmProperties());

            assertThat(real.validate(signedIdToken(claims -> { }), NONCE)).isEqualTo(SUBJECT);
        }

        @Test
        @DisplayName("real decoder rejects an id_token issued for another client (aud mismatch)")
        void decoder_WhenAudienceIsAnotherClient_ShouldThrowInvalidLogin() throws Exception {
            IdTokenValidator real = new IdTokenValidator(localRealmProperties());
            String token = signedIdToken(claims -> claims.audience(List.of("account")));

            assertThatThrownBy(() -> real.validate(token, NONCE))
                    .isInstanceOf(WebSessionException.class)
                    .hasMessageStartingWith("id_token rejected:");
        }

        @Test
        @DisplayName("real decoder rejects an id_token from another issuer")
        void decoder_WhenIssuerDiffers_ShouldThrowInvalidLogin() throws Exception {
            IdTokenValidator real = new IdTokenValidator(localRealmProperties());
            String token = signedIdToken(claims -> claims.issuer("https://auth.example.test/realms/master"));

            assertThatThrownBy(() -> real.validate(token, NONCE)).hasMessageStartingWith("id_token rejected:");
        }

        @Test
        @DisplayName("real decoder rejects an expired id_token (beyond the 60 s clock skew)")
        void decoder_WhenExpired_ShouldThrowInvalidLogin() throws Exception {
            IdTokenValidator real = new IdTokenValidator(localRealmProperties());
            String token = signedIdToken(claims -> claims
                    .issueTime(Date.from(Instant.now().minusSeconds(900)))
                    .expirationTime(Date.from(Instant.now().minusSeconds(600))));

            assertThatThrownBy(() -> real.validate(token, NONCE)).hasMessageStartingWith("id_token rejected:");
        }

        @Test
        @DisplayName("real decoder rejects an id_token signed with a key not in the realm JWKS")
        void decoder_WhenSignedWithForeignKey_ShouldThrowInvalidLogin() throws Exception {
            IdTokenValidator real = new IdTokenValidator(localRealmProperties());
            RSAKey foreign = new RSAKeyGenerator(2048).keyID("hvt-test-key").generate();
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("hvt-test-key").build(),
                    SignedJWT.parse(signedIdToken(claims -> { })).getJWTClaimsSet());
            jwt.sign(new RSASSASigner(foreign));

            assertThatThrownBy(() -> real.validate(jwt.serialize(), NONCE)).hasMessageStartingWith("id_token rejected:");
        }
    }
}
