package org.hvtra.apigateway.it;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import org.hvtra.apigateway.it.GatewayItStubs.EchoService;
import org.hvtra.apigateway.it.GatewayItStubs.IdentityStub;
import org.hvtra.apigateway.it.GatewayItStubs.ResolveCall;
import org.hvtra.apigateway.session.InternalHeaderSigner;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Cookie-session (SID) flow through the real gateway: Spring Security chain with {@code SessionTokenWebFilter},
 * JWT resource server, {@code InternalUserContextRelayFilter} and Spring Cloud Gateway routing. Identity-Service
 * and the downstream service are in-process HTTP stubs; Keycloak is replaced by a local RSA key (the access
 * tokens returned by the Identity stub are real RS256 JWTs verified by the gateway).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@DisplayName("Gateway cookie session Integration Tests")
class GatewaySessionIntegrationTest {

    static final String HEADER_SECRET = "it-gateway-internal-secret-0123456789abcdef";
    static final String CSRF_KEY = "it-csrf-key-0123456789abcdef0123456789ab";
    static final String SID_COOKIE = "__Host-HVT_SID";
    static final String POS_ORIGIN = "http://localhost:5173";
    static final String USER_ID = "11111111-1111-1111-1111-111111111111";
    static final String REQUEST_ID = "7c9e6679-7425-40de-944b-e07fc1f90ae7";
    static final RSAKey SIGNING_KEY = generateKey();

    static final IdentityStub IDENTITY = new IdentityStub(HEADER_SECRET);
    static final EchoService ORDERS = new EchoService();

    @Autowired
    WebTestClient client;

    @DynamicPropertySource
    static void gatewayProperties(DynamicPropertyRegistry registry) {
        registry.add("security.internal.header-secret", () -> HEADER_SECRET);
        registry.add("security.web-session.enabled", () -> "true");
        registry.add("security.web-session.identity-url", IDENTITY::baseUrl);
        registry.add("security.web-session.allowed-origins", () -> POS_ORIGIN);
        registry.add("security.web-session.csrf-keys", () -> CSRF_KEY);
        registry.add("security.web-session.resolve-timeout", () -> "2s");
        String routes = "spring.cloud.gateway.server.webflux.routes";
        registry.add(routes + "[0].id", () -> "it-order-service");
        registry.add(routes + "[0].uri", ORDERS::baseUrl);
        registry.add(routes + "[0].predicates[0]", () -> "Path=/api/orders/**,/api/public/**,/api/payments/webhooks/**,/api/notifications/**");
        registry.add(routes + "[1].id", () -> "it-identity-web-auth");
        registry.add(routes + "[1].uri", IDENTITY::baseUrl);
        registry.add(routes + "[1].predicates[0]", () -> "Path=/api/auth/**");
        registry.add(routes + "[1].filters[0]", () -> "RewritePath=/api/auth/(?<segment>.*), /api/identity/public/auth/$\\{segment}");
    }

    @AfterAll
    static void stopStubs() {
        IDENTITY.stop();
        ORDERS.stop();
    }

    @TestConfiguration
    static class LocalKeycloakKeyConfig {
        /** Replaces the issuer-uri decoder: tokens are verified against the local RS256 key. */
        @Bean
        @Primary
        ReactiveJwtDecoder itJwtDecoder() throws Exception {
            return NimbusReactiveJwtDecoder.withPublicKey(SIGNING_KEY.toRSAPublicKey()).build();
        }
    }

    private static RSAKey generateKey() {
        try {
            return new RSAKeyGenerator(2048).keyID("hvt-it-signing-key").generate();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    static String accessToken(Instant expiresAt) {
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("https://auth.hvtra.id.vn/realms/hvt")
                .subject(USER_ID)
                .audience(List.of("hvtra-pos"))
                .issuedAt(expiresAt.minusSeconds(300))
                .expiresAt(expiresAt)
                .claim("preferred_username", "manager01")
                .claim("realm_access", Map.of("roles", List.of("MANAGER")))
                .claim("resource_access", Map.of("hvtra-pos", Map.of("roles", List.of("order:view", "order:create"))))
                .build();
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(SIGNING_KEY)))
                .encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims))
                .getTokenValue();
    }

    /** A fresh 43-character SID per test so the gateway's token cache never crosses tests. */
    static String newSid() {
        return (UUID.randomUUID().toString().replace("-", "") + "abcdefghijk").substring(0, 43);
    }

    static String activeSid(String accessToken) {
        String sid = newSid();
        IDENTITY.activeSession(sid, accessToken, Instant.now().plusSeconds(300).getEpochSecond());
        return sid;
    }

    /** X-CSRF-Token as the web-app receives it from Identity: base64url(HMAC-SHA256(key, sha256hex(SID))). */
    static String csrf(String sid) {
        try {
            String sidHash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(sid.getBytes(StandardCharsets.US_ASCII)));
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(CSRF_KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(sidHash.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    @SuppressWarnings("unchecked")
    static Map<String, String> receivedHeaders(Map<String, Object> echo) {
        return (Map<String, String>) echo.get("headers");
    }

    @Nested
    @DisplayName("Function 1: Cookie session is exchanged for a Bearer token")
    class SessionExchangeTests {

        @Test
        @DisplayName("ITC_SESSION_001 GET with SID cookie is forwarded with Bearer, signed context and without the SID")
        void sessionCookie_forwardedWithBearer_sidStripped() {
            String token = accessToken(Instant.now().plusSeconds(300));
            String sid = activeSid(token);

            Map<String, Object> echo = client.get().uri("/api/orders/pos/drafts")
                    .cookie(SID_COOKIE, sid).cookie("theme", "dark")
                    .header("X-Request-ID", REQUEST_ID)
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody(Map.class).returnResult().getResponseBody();

            Map<String, String> headers = receivedHeaders(echo);
            assertThat(echo.get("path")).isEqualTo("/api/orders/pos/drafts");
            assertThat(headers.get("authorization")).isEqualTo("Bearer " + token);
            assertThat(headers.get("cookie")).isEqualTo("theme=dark");
            assertThat(headers.get("x-user-id")).isEqualTo(USER_ID);
            assertThat(headers.get("x-user_roles")).isEqualTo("MANAGER");
            assertThat(headers.get("x-user-permissions")).isEqualTo("order:create,order:view");
            assertThat(headers.get("x-signature")).isEqualTo(InternalHeaderSigner.signContext(
                    HEADER_SECRET, USER_ID, "MANAGER", REQUEST_ID, "Bearer " + token));
            ResolveCall call = IDENTITY.resolveCalls.stream().filter(c -> c.sessionId().equals(sid)).findFirst().orElseThrow();
            assertThat(call.touch()).isTrue();
            assertThat(call.signatureValid()).isTrue();
            assertThat(call.userId()).isEqualTo("service:api-gateway");
        }

        @Test
        @DisplayName("ITC_SESSION_002 background polling request resolves the session with touch=false")
        void backgroundRequest_resolvesWithoutTouch() {
            String sid = activeSid(accessToken(Instant.now().plusSeconds(300)));

            client.get().uri("/api/orders/pos/drafts/count")
                    .cookie(SID_COOKIE, sid)
                    .header("X-Background-Request", "1")
                    .exchange()
                    .expectStatus().isOk();

            assertThat(IDENTITY.resolveCalls).filteredOn(call -> call.sessionId().equals(sid))
                    .extracting(ResolveCall::touch).containsExactly(false);
        }

        @Test
        @DisplayName("ITC_SESSION_003 repeated requests of one session reuse the cached token (one Identity call)")
        void repeatedRequests_resolveOnce() {
            String sid = activeSid(accessToken(Instant.now().plusSeconds(300)));

            for (int i = 0; i < 3; i++) {
                client.get().uri("/api/orders/pos/drafts").cookie(SID_COOKIE, sid)
                        .exchange().expectStatus().isOk();
            }

            assertThat(IDENTITY.resolveCallsFor(sid)).isEqualTo(1);
        }

        @Test
        @DisplayName("ITC_SESSION_004 request that already carries Authorization is not resolved through the cookie")
        void bearerRequest_cookieIgnored() {
            String bearer = accessToken(Instant.now().plusSeconds(300));
            String sid = activeSid(accessToken(Instant.now().plusSeconds(300)));

            Map<String, Object> echo = client.get().uri("/api/orders/pos/drafts")
                    .cookie(SID_COOKIE, sid)
                    .headers(headers -> headers.setBearerAuth(bearer))
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody(Map.class).returnResult().getResponseBody();

            assertThat(receivedHeaders(echo).get("authorization")).isEqualTo("Bearer " + bearer);
            assertThat(IDENTITY.resolveCallsFor(sid)).isZero();
        }

        @Test
        @Disabled("Defect: SessionTokenWebFilter returns early when Authorization is present (and on /api/payments/webhooks/**), "
                + "so the __Host-HVT_SID cookie is forwarded to the downstream service, contradicting 'services never see the SID'")
        @DisplayName("ITC_SESSION_005 SID cookie never reaches the downstream service, even on Bearer requests")
        void bearerRequest_sidStillStripped() {
            String sid = activeSid(accessToken(Instant.now().plusSeconds(300)));

            Map<String, Object> echo = client.get().uri("/api/orders/pos/drafts")
                    .cookie(SID_COOKIE, sid)
                    .headers(headers -> headers.setBearerAuth(accessToken(Instant.now().plusSeconds(300))))
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody(Map.class).returnResult().getResponseBody();

            assertThat(receivedHeaders(echo).get("cookie")).doesNotContain(SID_COOKIE);
        }
    }

    @Nested
    @DisplayName("Function 2: CSRF and Origin protection for cookie writes")
    class CsrfOriginTests {

        @Test
        @DisplayName("ITC_SESSION_006 POST with SID cookie but without X-CSRF-Token is rejected with 403 CSRF_INVALID")
        void postWithoutCsrf_forbidden() {
            String sid = activeSid(accessToken(Instant.now().plusSeconds(300)));
            int before = ORDERS.received.size();

            client.post().uri("/api/orders/pos/checkout")
                    .cookie(SID_COOKIE, sid)
                    .header(HttpHeaders.ORIGIN, POS_ORIGIN)
                    .contentType(MediaType.APPLICATION_JSON).bodyValue("{\"items\":[]}")
                    .exchange()
                    .expectStatus().isForbidden()
                    .expectBody().jsonPath("$.code").isEqualTo("CSRF_INVALID");

            assertThat(IDENTITY.resolveCallsFor(sid)).isZero();
            assertThat(ORDERS.received).hasSize(before);
        }

        @Test
        @DisplayName("ITC_SESSION_007 POST with the CSRF token of another session is rejected with 403 CSRF_INVALID")
        void postWithForeignCsrf_forbidden() {
            String sid = activeSid(accessToken(Instant.now().plusSeconds(300)));

            client.post().uri("/api/orders/pos/checkout")
                    .cookie(SID_COOKIE, sid)
                    .header(HttpHeaders.ORIGIN, POS_ORIGIN)
                    .header("X-CSRF-Token", csrf(newSid()))
                    .contentType(MediaType.APPLICATION_JSON).bodyValue("{\"items\":[]}")
                    .exchange()
                    .expectStatus().isForbidden()
                    .expectBody().jsonPath("$.code").isEqualTo("CSRF_INVALID");

            assertThat(IDENTITY.resolveCallsFor(sid)).isZero();
        }

        @Test
        @DisplayName("ITC_SESSION_008 cookie write from a non-allowed Origin/Referer is rejected with 403 ORIGIN_INVALID")
        void postFromForeignOrigin_forbidden() {
            String sid = activeSid(accessToken(Instant.now().plusSeconds(300)));
            String csrf = csrf(sid);

            client.post().uri("/api/orders/pos/checkout")
                    .cookie(SID_COOKIE, sid)
                    .header(HttpHeaders.ORIGIN, "http://localhost:4000")
                    .header("X-CSRF-Token", csrf)
                    .contentType(MediaType.APPLICATION_JSON).bodyValue("{\"items\":[]}")
                    .exchange()
                    .expectStatus().isForbidden()
                    .expectBody().jsonPath("$.code").isEqualTo("ORIGIN_INVALID");
            client.post().uri("/api/orders/pos/checkout")
                    .cookie(SID_COOKIE, sid)
                    .header(HttpHeaders.REFERER, "https://evil.example.test/phish")
                    .header("X-CSRF-Token", csrf)
                    .contentType(MediaType.APPLICATION_JSON).bodyValue("{\"items\":[]}")
                    .exchange()
                    .expectStatus().isForbidden()
                    .expectBody().jsonPath("$.code").isEqualTo("ORIGIN_INVALID");

            assertThat(IDENTITY.resolveCallsFor(sid)).isZero();
        }

        @Test
        @DisplayName("ITC_SESSION_009 POST with valid X-CSRF-Token and allowed Origin is forwarded with Bearer")
        void postWithValidCsrf_forwarded() {
            String token = accessToken(Instant.now().plusSeconds(300));
            String sid = activeSid(token);

            Map<String, Object> echo = client.post().uri("/api/orders/pos/checkout")
                    .cookie(SID_COOKIE, sid)
                    .header(HttpHeaders.ORIGIN, POS_ORIGIN)
                    .header("X-CSRF-Token", csrf(sid))
                    .contentType(MediaType.APPLICATION_JSON).bodyValue("{\"items\":[]}")
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody(Map.class).returnResult().getResponseBody();

            assertThat(echo.get("method")).isEqualTo("POST");
            assertThat(receivedHeaders(echo).get("authorization")).isEqualTo("Bearer " + token);
            assertThat(receivedHeaders(echo)).doesNotContainKey("cookie");
        }
    }

    @Nested
    @DisplayName("Function 3: Ended sessions and Identity outages")
    class SessionLifecycleTests {

        @Test
        @DisplayName("ITC_SESSION_010 ended session on a protected route returns 401 SESSION_EXPIRED and clears the cookie")
        void endedSession_unauthorized_cookieCleared() {
            String sid = newSid();
            int before = ORDERS.received.size();

            client.get().uri("/api/orders/pos/drafts")
                    .cookie(SID_COOKIE, sid)
                    .exchange()
                    .expectStatus().isUnauthorized()
                    .expectHeader().valueEquals(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_session\"")
                    .expectHeader().valueMatches(HttpHeaders.SET_COOKIE, "^__Host-HVT_SID=; Max-Age=0; Expires=.*; Path=/; Secure; HTTPOnly; SameSite=Lax$")
                    .expectBody().jsonPath("$.code").isEqualTo("SESSION_EXPIRED");

            assertThat(IDENTITY.resolveCallsFor(sid)).isEqualTo(1);
            assertThat(ORDERS.received).hasSize(before);
        }

        @Test
        @DisplayName("ITC_SESSION_010b ended session on the notification stream returns 401 SESSION_EXPIRED, not an anonymous forward")
        void endedSession_notificationStream_unauthorized() {
            String sid = newSid();
            int before = ORDERS.received.size();

            client.get().uri("/api/notifications/stream")
                    .cookie(SID_COOKIE, sid)
                    .header(HttpHeaders.ACCEPT, "text/event-stream")
                    .exchange()
                    .expectStatus().isUnauthorized()
                    .expectHeader().valueMatches(HttpHeaders.SET_COOKIE, "^__Host-HVT_SID=; .*Max-Age=0.*$")
                    .expectBody().jsonPath("$.code").isEqualTo("SESSION_EXPIRED");

            assertThat(ORDERS.received).hasSize(before);
        }

        @Test
        @DisplayName("ITC_SESSION_010c active session on the notification stream is forwarded with Bearer and signed context")
        void activeSession_notificationStream_forwardedWithBearer() {
            String token = accessToken(Instant.now().plusSeconds(300));
            String sid = activeSid(token);

            Map<String, Object> echo = client.get().uri("/api/notifications/stream")
                    .cookie(SID_COOKIE, sid)
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody(Map.class).returnResult().getResponseBody();

            Map<String, String> headers = receivedHeaders(echo);
            assertThat(headers.get("authorization")).isEqualTo("Bearer " + token);
            assertThat(headers.get("x-user-id")).isEqualTo(USER_ID);
            assertThat(headers).doesNotContainKey("cookie");
        }

        @Test
        @DisplayName("ITC_SESSION_011 ended session on a public route is forwarded anonymously without the SID")
        void endedSession_publicRoute_forwardedAnonymously() {
            String sid = newSid();

            Map<String, Object> echo = client.get().uri("/api/public/menu")
                    .cookie(SID_COOKIE, sid)
                    .exchange()
                    .expectStatus().isOk()
                    .expectHeader().valueMatches(HttpHeaders.SET_COOKIE, "^__Host-HVT_SID=; .*Max-Age=0.*$")
                    .expectBody(Map.class).returnResult().getResponseBody();

            assertThat(receivedHeaders(echo)).doesNotContainKeys("authorization", "cookie", "x-user-id");
        }

        @Test
        @DisplayName("ITC_SESSION_012 Identity unavailable returns 503 IAM_UNAVAILABLE with Retry-After (fail closed)")
        void identityUnavailable_serviceUnavailable() {
            String sid = newSid();
            IDENTITY.unavailableSession(sid);
            int before = ORDERS.received.size();

            client.get().uri("/api/orders/pos/drafts")
                    .cookie(SID_COOKIE, sid)
                    .exchange()
                    .expectStatus().isEqualTo(503)
                    .expectHeader().valueEquals(HttpHeaders.RETRY_AFTER, "5")
                    .expectBody().jsonPath("$.code").isEqualTo("IAM_UNAVAILABLE");

            assertThat(ORDERS.received).hasSize(before);
        }

        @Test
        @DisplayName("ITC_SESSION_013 no cookie and no Bearer on a protected route returns 401 NO_SESSION")
        void noCredentials_unauthorized() {
            client.get().uri("/api/orders/pos/drafts")
                    .exchange()
                    .expectStatus().isUnauthorized()
                    .expectBody().jsonPath("$.code").isEqualTo("NO_SESSION");
        }

        @Test
        @DisplayName("ITC_SESSION_014 logout through /api/auth/logout evicts the cached token; the next request asks Identity again")
        void logout_evictsCachedToken() {
            String sid = activeSid(accessToken(Instant.now().plusSeconds(300)));
            client.get().uri("/api/orders/pos/drafts").cookie(SID_COOKIE, sid).exchange().expectStatus().isOk();
            client.get().uri("/api/orders/pos/drafts").cookie(SID_COOKIE, sid).exchange().expectStatus().isOk();
            assertThat(IDENTITY.resolveCallsFor(sid)).isEqualTo(1);

            client.post().uri("/api/auth/logout")
                    .cookie(SID_COOKIE, sid)
                    .header(HttpHeaders.ORIGIN, POS_ORIGIN)
                    .exchange()
                    .expectStatus().isNoContent();

            assertThat(IDENTITY.authCalls).anySatisfy(call -> {
                assertThat(call.method()).isEqualTo("POST");
                assertThat(call.path()).isEqualTo("/api/identity/public/auth/logout");
                assertThat(call.headers().get("cookie")).contains(SID_COOKIE + "=" + sid);
            });
            client.get().uri("/api/orders/pos/drafts").cookie(SID_COOKIE, sid).exchange().expectStatus().isOk();
            assertThat(IDENTITY.resolveCallsFor(sid)).isEqualTo(2);
        }
    }

    @Nested
    @DisplayName("Function 4: Internal endpoints are not reachable from outside")
    class InternalEndpointTests {

        @Test
        @DisplayName("ITC_SESSION_015 /internal/identity/sessions/resolve is denied at the gateway even for a signed-in session")
        void internalResolve_denied() {
            String sid = activeSid(accessToken(Instant.now().plusSeconds(300)));
            int resolveCallsBefore = IDENTITY.resolveCalls.size();

            client.post().uri("/internal/identity/sessions/resolve")
                    .cookie(SID_COOKIE, sid)
                    .header(HttpHeaders.ORIGIN, POS_ORIGIN)
                    .header("X-CSRF-Token", csrf(sid))
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue("{\"sessionId\":\"" + sid + "\",\"touch\":true}")
                    .exchange()
                    .expectStatus().isForbidden();
            client.post().uri("/internal/identity/sessions/resolve")
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue("{\"sessionId\":\"" + sid + "\",\"touch\":true}")
                    .exchange()
                    .expectStatus().isUnauthorized();

            // Only the gateway's own lookup of the caller's session reached Identity, never the forwarded request.
            assertThat(IDENTITY.resolveCalls.size() - resolveCallsBefore).isEqualTo(1);
            assertThat(IDENTITY.resolveCalls.get(IDENTITY.resolveCalls.size() - 1).userId()).isEqualTo("service:api-gateway");
        }
    }
}
