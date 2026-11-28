package org.hvtra.apigateway.config;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import org.hvtra.apigateway.session.SessionTokenResolver;
import org.hvtra.apigateway.session.WebSessionGatewayProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.config.EnableWebFlux;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Checks the security chain wiring added for the cookie session: the session filter runs before JWT
 * authentication and both entry points answer with the {code, message} body.
 */
@DisplayName("GatewaySecurityConfig web session wiring Unit Tests")
class GatewaySecurityConfigSessionTest {

    private static final String SID_COOKIE = "__Host-HVT_SID";
    private static final String SID = "s".repeat(43);
    private static final String CSRF_KEY = "test-csrf-key-0123456789abcdef0123456789";
    private static final RSAKey KEY = generateKey();

    static final List<String> RESOLVED = new ArrayList<>();
    static Mono<String> nextToken = Mono.empty();

    private static RSAKey generateKey() {
        try {
            return new RSAKeyGenerator(2048).keyID("gateway-ut").generate();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    static String jwt(Instant expiresAt) {
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject("11111111-1111-1111-1111-111111111111")
                .issuedAt(expiresAt.minusSeconds(300))
                .expiresAt(expiresAt)
                .claim("realm_access", Map.of("roles", List.of("MANAGER")))
                .build();
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(KEY)))
                .encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims))
                .getTokenValue();
    }

    @BeforeEach
    void reset() {
        RESOLVED.clear();
        nextToken = Mono.empty();
    }

    private static WebTestClient client(Class<?>... configs) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(configs);
        return WebTestClient.bindToApplicationContext(context).build();
    }

    @Nested
    @DisplayName("securityFilterChain tests")
    class SecurityFilterChainTests {

        @Test
        @DisplayName("securityFilterChain authenticates a cookie request with the token resolved from the session")
        void securityFilterChain_WhenSessionActive_ShouldAuthenticateWithResolvedJwt() {
            nextToken = Mono.just(jwt(Instant.now().plusSeconds(300)));

            client(BaseConfig.class, SessionConfig.class).get().uri("/api/orders")
                    .cookie(SID_COOKIE, SID)
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody(String.class).isEqualTo("11111111-1111-1111-1111-111111111111");

            assertThat(RESOLVED).containsExactly(SID);
        }

        @Test
        @DisplayName("securityFilterChain answers 401 SESSION_EXPIRED and clears the cookie for an ended session")
        void securityFilterChain_WhenSessionEnded_ShouldReturnSessionExpired() {
            client(BaseConfig.class, SessionConfig.class).get().uri("/api/orders")
                    .cookie(SID_COOKIE, SID)
                    .exchange()
                    .expectStatus().isUnauthorized()
                    .expectHeader().valueMatches(HttpHeaders.SET_COOKIE, "^__Host-HVT_SID=; .*Max-Age=0.*$")
                    .expectBody().jsonPath("$.code").isEqualTo("SESSION_EXPIRED");
        }

        @Test
        @DisplayName("securityFilterChain answers 401 NO_SESSION when neither cookie nor Bearer is sent")
        void securityFilterChain_WhenNoCredentials_ShouldReturnNoSession() {
            client(BaseConfig.class, SessionConfig.class).get().uri("/api/orders")
                    .exchange()
                    .expectStatus().isUnauthorized()
                    .expectHeader().valueEquals(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_session\"")
                    .expectBody().jsonPath("$.code").isEqualTo("NO_SESSION");
        }

        @Test
        @DisplayName("securityFilterChain answers 401 TOKEN_INVALID for an expired Bearer token")
        void securityFilterChain_WhenBearerExpired_ShouldReturnTokenInvalid() {
            String expired = jwt(Instant.now().minusSeconds(600));

            client(BaseConfig.class, SessionConfig.class).get().uri("/api/orders")
                    .headers(headers -> headers.setBearerAuth(expired))
                    .exchange()
                    .expectStatus().isUnauthorized()
                    .expectBody().jsonPath("$.code").isEqualTo("TOKEN_INVALID");
        }

        @Test
        @DisplayName("securityFilterChain still builds without session beans and keeps Bearer-only behaviour")
        void securityFilterChain_WhenNoSessionBeans_ShouldIgnoreCookie() {
            WebTestClient client = client(BaseConfig.class);

            client.get().uri("/api/orders").cookie(SID_COOKIE, SID)
                    .exchange()
                    .expectStatus().isUnauthorized()
                    .expectBody().jsonPath("$.code").isEqualTo("NO_SESSION");
            client.get().uri("/api/orders")
                    .headers(headers -> headers.setBearerAuth(jwt(Instant.now().plusSeconds(300))))
                    .exchange()
                    .expectStatus().isOk();
            assertThat(RESOLVED).isEmpty();
        }

        @Test
        @DisplayName("securityFilterChain denies /internal/** even for an authenticated session")
        void securityFilterChain_WhenInternalPath_ShouldReturnForbidden() {
            nextToken = Mono.just(jwt(Instant.now().plusSeconds(300)));

            client(BaseConfig.class, SessionConfig.class).get().uri("/internal/identity/sessions/resolve")
                    .cookie(SID_COOKIE, SID)
                    .exchange()
                    .expectStatus().isForbidden();
        }
    }

    @TestConfiguration
    @EnableWebFlux
    @Import(GatewaySecurityConfig.class)
    static class BaseConfig {

        @Bean
        ReactiveJwtDecoder jwtDecoder() throws Exception {
            return NimbusReactiveJwtDecoder.withPublicKey(KEY.toRSAPublicKey()).build();
        }

        @Bean
        RouterFunction<ServerResponse> routes() {
            return RouterFunctions.route()
                    .GET("/api/orders", request -> request.principal()
                            .flatMap(principal -> ServerResponse.ok().bodyValue(principal.getName())))
                    .GET("/internal/identity/sessions/resolve", request -> ServerResponse.ok().bodyValue("leaked"))
                    .build();
        }
    }

    @TestConfiguration
    static class SessionConfig {

        @Bean
        WebSessionGatewayProperties webSessionGatewayProperties() {
            return new WebSessionGatewayProperties(true, SID_COOKIE, "http://identity", "https://pos.example.test",
                    Duration.ofSeconds(30), Duration.ofSeconds(3), CSRF_KEY);
        }

        @Bean
        SessionTokenResolver sessionTokenResolver() {
            return new SessionTokenResolver() {
                @Override
                public Mono<String> resolve(String sessionId, boolean touch) {
                    RESOLVED.add(sessionId);
                    return nextToken;
                }

                @Override
                public void evict(String sessionId) {
                }
            };
        }
    }
}
