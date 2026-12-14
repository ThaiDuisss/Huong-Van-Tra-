package org.hvtra.identityservice.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import jakarta.servlet.http.Cookie;
import org.hvtra.commonservice.common_core.domain.constants.HeaderConstants;
import org.hvtra.commonservice.common_core.logging.action.ActionLogEvent;
import org.hvtra.identityservice.auth.service.SessionCrypto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("Web session (cookie SID / BFF) Integration Tests")
class WebSessionIntegrationTest extends IdentityIntegrationTestSupport {

    private static final String LAN = "6f1c2b8e-3d4a-4f5b-9c6d-7e8f9a0b1c2d";
    private static final String ROOT = "0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d";

    @BeforeEach
    void seedUsers() {
        KEYCLOAK.addUser(LAN, "lan.nguyen", List.of("SALE_STAFF", "default-roles-hvt"), List.of("order:create", "order:view"));
        KEYCLOAK.addUser(ROOT, "root", List.of("SUPER_ADMIN"), List.of());
    }

    private static String sessionKey(String sessionId) {
        return "hvt:sess:" + SessionCrypto.sha256Hex(sessionId);
    }

    private JsonNode storedSession(String sessionId) throws Exception {
        String raw = REDIS.values().get(sessionKey(sessionId));
        return raw == null ? null : objectMapper.readTree(raw);
    }

    private static JWTClaimsSet claims(String jwt) throws Exception {
        return SignedJWT.parse(jwt).getJWTClaimsSet();
    }

    @Nested
    @DisplayName("Function 1: Browser login through Keycloak (authorization code + PKCE)")
    class BrowserLoginTests {

        @Test
        @DisplayName("ITC_WEBSESSION_001 - /login redirects to Keycloak with state, nonce and an S256 PKCE challenge")
        void login_redirectsWithStateNonceAndPkce() throws Exception {
            MvcResult result = mvc.perform(get(AUTH + "/login").param("returnUrl", "/pos/sale"))
                    .andExpect(status().isFound())
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andReturn();

            String location = result.getResponse().getHeader("Location");
            assertThat(location).startsWith(KEYCLOAK.issuer() + "/protocol/openid-connect/auth?");
            Map<String, String> query = startLogin("/pos/sale");
            assertThat(query).containsEntry("client_id", "hvtra-web")
                    .containsEntry("response_type", "code")
                    .containsEntry("scope", "openid")
                    .containsEntry("code_challenge_method", "S256")
                    .containsEntry("redirect_uri", "https://pos.example.test/api/auth/callback");
            assertThat(query.get("state")).matches("^[A-Za-z0-9_-]{43}$");
            assertThat(query.get("nonce")).matches("^[A-Za-z0-9_-]{43}$");
            assertThat(query.get("code_challenge")).matches("^[A-Za-z0-9_-]{43}$");
            String stateKey = "hvt:auth:state:" + query.get("state");
            assertThat(REDIS.values()).containsKey(stateKey);
            assertThat(REDIS.values().get(stateKey)).contains("\"returnPath\":\"/pos/sale\"");
            assertThat(REDIS.ttl(stateKey)).isEqualTo(Duration.ofMinutes(10));
        }

        @Test
        @DisplayName("ITC_WEBSESSION_002 - callback creates the session: HttpOnly Secure SameSite SID cookie without Max-Age plus XSRF cookie")
        void callback_createsSessionAndCookies() throws Exception {
            Login login = login(LAN, "/pos/sale");

            assertThat(login.location()).isEqualTo("/pos/sale");
            assertThat(login.sessionId()).matches("^[A-Za-z0-9_-]{43}$");
            assertThat(login.setCookies()).anySatisfy(cookie -> assertThat(cookie)
                    .startsWith(COOKIE + "=" + login.sessionId())
                    .contains("Path=/", "Secure", "HttpOnly", "SameSite=Lax")
                    .doesNotContain("Max-Age", "Expires"));
            assertThat(login.setCookies()).anySatisfy(cookie -> assertThat(cookie)
                    .startsWith("XSRF-TOKEN=" + login.xsrf())
                    .contains("Secure", "SameSite=Lax")
                    .doesNotContain("HttpOnly"));
            JsonNode stored = storedSession(login.sessionId());
            assertThat(stored.get("subject").asText()).isEqualTo(LAN);
            assertThat(stored.get("encryptedRefreshToken").asText()).doesNotStartWith("rt-");
            assertThat(REDIS.ttl(sessionKey(login.sessionId()))).isEqualTo(Duration.ofMinutes(30));
            assertThat(REDIS.members("hvt:user-sess:" + LAN)).containsExactly(SessionCrypto.sha256Hex(login.sessionId()));
            assertThat(REDIS.values().keySet()).noneMatch(key -> key.startsWith("hvt:auth:state:"));
            assertThat(KEYCLOAK.codeExchanges()).isEqualTo(1);
            ArgumentCaptor<ActionLogEvent> audit = ArgumentCaptor.forClass(ActionLogEvent.class);
            verify(actionLogPublisher, atLeastOnce()).publish(audit.capture());
            assertThat(audit.getAllValues()).anySatisfy(event -> {
                assertThat(event.getAction()).isEqualTo("WEB_LOGIN");
                assertThat(event.getStatus()).isEqualTo("SUCCESS");
                assertThat(event.getUserId()).isEqualTo(LAN);
            });
        }

        @Test
        @DisplayName("ITC_WEBSESSION_003 - a replayed or unknown state is rejected with SSO_LOGIN_FAILED and no cookie")
        void callback_replayedOrUnknownState_rejected() throws Exception {
            Map<String, String> authorize = startLogin("/home");
            String code = KEYCLOAK.authorize(authorize, LAN, null);
            assertThat(callback(code, authorize.get("state")).getResponse().getStatus()).isEqualTo(302);

            String secondCode = KEYCLOAK.authorize(authorize, LAN, null);
            MvcResult replay = callback(secondCode, authorize.get("state"));
            MvcResult unknown = callback(secondCode, "Qm9vdHN0cmFwU3RhdGVWYWx1ZTAxMjM0NTY3ODkwYWI");

            for (MvcResult result : List.of(replay, unknown)) {
                assertThat(result.getResponse().getHeader("Location")).isEqualTo("/?authError=SSO_LOGIN_FAILED");
                assertThat(result.getResponse().getHeaders("Set-Cookie")).isEmpty();
            }
            assertThat(KEYCLOAK.codeExchanges()).isEqualTo(1);
            assertThat(REDIS.members("hvt:user-sess:" + LAN)).hasSize(1);
        }

        @Test
        @DisplayName("ITC_WEBSESSION_004 - a code issued for another PKCE challenge is refused by Keycloak and no session is created")
        void callback_pkceMismatch_rejected() throws Exception {
            Map<String, String> authorize = startLogin("/home");
            String code = KEYCLOAK.authorize(authorize, LAN, new StubKeycloak.LoginOverrides()
                    .codeChallenge(SessionCrypto.pkceChallenge("attacker-verifier-0123456789012345678901234")));

            MvcResult result = callback(code, authorize.get("state"));

            assertThat(result.getResponse().getHeader("Location")).isEqualTo("/?authError=SSO_LOGIN_FAILED");
            assertThat(KEYCLOAK.codeExchanges()).isEqualTo(1);
            assertThat(REDIS.values().keySet()).noneMatch(key -> key.startsWith("hvt:sess:"));
        }

        @Test
        @DisplayName("ITC_WEBSESSION_005 - an id_token with a wrong nonce is rejected and no session is created")
        void callback_wrongNonce_rejected() throws Exception {
            Map<String, String> authorize = startLogin("/home");
            String code = KEYCLOAK.authorize(authorize, LAN, new StubKeycloak.LoginOverrides().nonce("replayed-nonce-value"));

            MvcResult result = callback(code, authorize.get("state"));

            assertThat(result.getResponse().getHeader("Location")).isEqualTo("/?authError=SSO_LOGIN_FAILED");
            assertThat(result.getResponse().getHeaders("Set-Cookie")).isEmpty();
            assertThat(REDIS.values().keySet()).noneMatch(key -> key.startsWith("hvt:sess:"));
        }

        @Test
        @DisplayName("ITC_WEBSESSION_006 - an id_token from another issuer (realm master) is rejected")
        void callback_wrongIssuer_rejected() throws Exception {
            Map<String, String> authorize = startLogin("/home");
            String code = KEYCLOAK.authorize(authorize, LAN, new StubKeycloak.LoginOverrides()
                    .issuer(KEYCLOAK.baseUrl() + "/realms/master"));

            MvcResult result = callback(code, authorize.get("state"));

            assertThat(result.getResponse().getHeader("Location")).isEqualTo("/?authError=SSO_LOGIN_FAILED");
            assertThat(REDIS.values().keySet()).noneMatch(key -> key.startsWith("hvt:sess:"));
        }

        @Test
        @DisplayName("ITC_WEBSESSION_007 - user cancels at Keycloak: SSO_CANCELLED without calling the token endpoint")
        void callback_userCancelled() throws Exception {
            startLogin("/home");

            mvc.perform(get(AUTH + "/callback").param("error", "access_denied"))
                    .andExpect(status().isFound())
                    .andExpect(header().string("Location", "/?authError=SSO_CANCELLED"));
            assertThat(KEYCLOAK.codeExchanges()).isZero();
        }

        @Test
        @DisplayName("ITC_WEBSESSION_008 - an absolute returnUrl is replaced by \"/\" (no open redirect)")
        void login_absoluteReturnUrl_landsOnRoot() throws Exception {
            Login login = login(LAN, "https://evil.example/phish");

            assertThat(login.location()).isEqualTo("/");
            assertThat(login.sessionId()).isNotNull();
        }
    }

    @Nested
    @DisplayName("Function 2: Session status for the web app")
    class SessionStatusTests {

        @Test
        @DisplayName("ITC_WEBSESSION_009 - /session of an active session reports authenticated, re-issues XSRF and never returns a token")
        void session_active() throws Exception {
            Login login = login(LAN, "/home");
            Instant before = Instant.now();

            MvcResult result = mvc.perform(get(AUTH + "/session").cookie(login.cookie()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.authenticated").value(true))
                    .andExpect(jsonPath("$.loginUrl").value("/api/auth/login"))
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andReturn();

            Instant expiresAt = Instant.parse(objectMapper.readTree(result.getResponse().getContentAsString()).get("expiresAt").asText());
            assertThat(expiresAt).isBetween(before.plus(Duration.ofMinutes(29)), before.plus(Duration.ofMinutes(31)));
            assertThat(result.getResponse().getContentAsString()).doesNotContain("eyJ");
            assertThat(cookieValue(result.getResponse().getHeaders("Set-Cookie"), "XSRF-TOKEN")).isEqualTo(login.xsrf());
        }

        @Test
        @DisplayName("ITC_WEBSESSION_010 - /session without cookie or with an unknown SID reports unauthenticated and clears stale cookies")
        void session_inactive() throws Exception {
            assertThat(sessionStatus(null).get("authenticated").asBoolean()).isFalse();

            MvcResult stale = mvc.perform(get(AUTH + "/session").cookie(new Cookie(COOKIE, "x".repeat(43))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.authenticated").value(false))
                    .andReturn();
            assertThat(stale.getResponse().getHeaders("Set-Cookie")).hasSize(2)
                    .allSatisfy(cookie -> assertThat(cookie).contains("Max-Age=0"));
        }
    }

    @Nested
    @DisplayName("Function 3: Api-Gateway exchanges the SID for an access token")
    class GatewayResolveTests {

        @Test
        @DisplayName("ITC_WEBSESSION_011 - the gateway gets the Keycloak access token of the session; background calls do not slide the idle timeout")
        void resolve_gatewayGetsAccessToken() throws Exception {
            Login login = login(LAN, "/home");
            REDIS.template().expire(sessionKey(login.sessionId()), Duration.ofSeconds(60));

            JsonNode background = json(resolveAs("service:api-gateway", login.sessionId(), false));
            assertThat(REDIS.ttl(sessionKey(login.sessionId()))).isEqualTo(Duration.ofSeconds(60));
            JsonNode active = resolveAsGateway(login.sessionId());

            assertThat(background.get("active").asBoolean()).isTrue();
            assertThat(active.get("active").asBoolean()).isTrue();
            assertThat(active.get("subject").asText()).isEqualTo(LAN);
            JWTClaimsSet claims = claims(active.get("accessToken").asText());
            assertThat(claims.getSubject()).isEqualTo(LAN);
            assertThat(claims.getIssuer()).isEqualTo(KEYCLOAK.issuer());
            assertThat(claims.getAudience()).contains("hvtra-pos");
            assertThat(active.get("expiresAt").asLong()).isEqualTo(claims.getExpirationTime().toInstant().getEpochSecond());
            assertThat(REDIS.ttl(sessionKey(login.sessionId()))).isEqualTo(Duration.ofMinutes(30));
            assertThat(KEYCLOAK.refreshCalls()).isZero();
        }

        @Test
        @DisplayName("ITC_WEBSESSION_012 - resolve is refused for other services, unsigned or tampered calls and user tokens")
        void resolve_onlyForGateway() throws Exception {
            Login login = login(LAN, "/home");
            String body = "{\"sessionId\":\"" + login.sessionId() + "\"}";

            resolveAs("service:order-service", login.sessionId(), true)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            mvc.perform(post(RESOLVE).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isUnauthorized());
            String correlationId = UUID.randomUUID().toString();
            mvc.perform(post(RESOLVE).contentType(MediaType.APPLICATION_JSON).content(body)
                            .header(HeaderConstants.HEADER_USER_ID, "service:api-gateway")
                            .header(HeaderConstants.HEADER_USER_ROLES, "SYSTEM")
                            .header(HeaderConstants.HEADER_CORRELATION_ID, correlationId)
                            .header(HeaderConstants.HEADER_AUTHOR, "Bearer service:api-gateway")
                            .header(HeaderConstants.HEADER_SIGNATURE, sign("service:order-service", "SYSTEM", correlationId,
                                    "Bearer service:api-gateway")))
                    .andExpect(status().isUnauthorized());
            mvc.perform(post(RESOLVE).contentType(MediaType.APPLICATION_JSON).content(body)
                            .header("Authorization", bearer(KEYCLOAK.userAccessToken(ROOT, "root", List.of("SUPER_ADMIN"), List.of()))))
                    .andExpect(status().isForbidden());
            assertThat(KEYCLOAK.refreshCalls()).isZero();
        }

        @Test
        @DisplayName("ITC_WEBSESSION_013 - a token close to expiry is refreshed at Keycloak with refresh-token rotation")
        void resolve_refreshesNearExpiry() throws Exception {
            KEYCLOAK.setAccessLifetime(LAN, 30);
            Login login = login(LAN, "/home");
            JsonNode before = storedSession(login.sessionId());

            JsonNode resolved = resolveAsGateway(login.sessionId());

            assertThat(KEYCLOAK.refreshCalls()).isEqualTo(1);
            assertThat(resolved.get("accessToken").asText()).isNotEqualTo(before.get("accessToken").asText());
            assertThat(claims(resolved.get("accessToken").asText()).getSubject()).isEqualTo(LAN);
            JsonNode after = storedSession(login.sessionId());
            assertThat(after.get("encryptedRefreshToken").asText()).isNotEqualTo(before.get("encryptedRefreshToken").asText());
            assertThat(after.get("absoluteExpiresAtEpochSecond").asLong()).isEqualTo(before.get("absoluteExpiresAtEpochSecond").asLong());
            assertThat(KEYCLOAK.activeRefreshTokensOf(LAN)).isEqualTo(1);
            assertThat(REDIS.values().keySet()).noneMatch(key -> key.startsWith("hvt:sess-lock:"));
        }

        @Test
        @DisplayName("ITC_WEBSESSION_014 - when Keycloak answers invalid_grant (SSO session ended) the web session is removed")
        void resolve_invalidGrant_endsSession() throws Exception {
            KEYCLOAK.setAccessLifetime(LAN, 30);
            Login login = login(LAN, "/home");
            KEYCLOAK.endSsoSession(LAN);

            JsonNode resolved = resolveAsGateway(login.sessionId());

            assertThat(resolved.get("active").asBoolean()).isFalse();
            assertThat(resolved.has("accessToken")).isFalse();
            assertThat(storedSession(login.sessionId())).isNull();
            assertThat(sessionStatus(login.sessionId()).get("authenticated").asBoolean()).isFalse();
        }

        @Test
        @DisplayName("ITC_WEBSESSION_015 - POST /refresh with CSRF forces a new token from Keycloak (after a permission change)")
        void forceRefresh_withCsrf() throws Exception {
            Login login = login(LAN, "/home");

            mvc.perform(post(AUTH + "/refresh").cookie(login.cookie()))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
            mvc.perform(post(AUTH + "/refresh").cookie(login.cookie()).header("X-CSRF-Token", login.xsrf()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.authenticated").value(true));

            assertThat(KEYCLOAK.refreshCalls()).isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("Function 4: Logout and session lifetime")
    class LogoutAndLifetimeTests {

        @Test
        @DisplayName("ITC_WEBSESSION_016 - logout without the CSRF header is refused and the session stays active")
        void logout_withoutCsrf_refused() throws Exception {
            Login login = login(LAN, "/home");

            mvc.perform(post(AUTH + "/logout").cookie(login.cookie()))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
            mvc.perform(post(AUTH + "/logout").cookie(login.cookie()).header("X-CSRF-Token", "forged-csrf-token"))
                    .andExpect(status().isForbidden());

            assertThat(sessionStatus(login.sessionId()).get("authenticated").asBoolean()).isTrue();
            assertThat(KEYCLOAK.loggedOutRefreshTokens()).isEmpty();
        }

        @Test
        @DisplayName("ITC_WEBSESSION_017 - logout with the CSRF header ends the session here and at Keycloak and clears cookies")
        void logout_withCsrf_endsEverywhere() throws Exception {
            Login login = login(LAN, "/home");

            MvcResult result = mvc.perform(post(AUTH + "/logout").cookie(login.cookie()).header("X-CSRF-Token", login.xsrf()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.redirectUrl").value("/api/auth/login?returnUrl=/"))
                    .andReturn();

            assertThat(result.getResponse().getHeaders("Set-Cookie")).hasSize(2)
                    .allSatisfy(cookie -> assertThat(cookie).contains("Max-Age=0"));
            assertThat(storedSession(login.sessionId())).isNull();
            assertThat(KEYCLOAK.loggedOutRefreshTokens()).hasSize(1).allMatch(token -> token.startsWith("rt-"));
            assertThat(KEYCLOAK.activeRefreshTokensOf(LAN)).isZero();
            assertThat(resolveAsGateway(login.sessionId()).get("active").asBoolean()).isFalse();
            ArgumentCaptor<ActionLogEvent> audit = ArgumentCaptor.forClass(ActionLogEvent.class);
            verify(actionLogPublisher, atLeastOnce()).publish(audit.capture());
            assertThat(audit.getAllValues()).anySatisfy(event -> assertThat(event.getAction()).isEqualTo("WEB_LOGOUT"));
        }

        @Test
        @DisplayName("ITC_WEBSESSION_018 - a session past its 12 h absolute lifetime is rejected and deleted even if used continuously")
        void absoluteTimeout_endsSession() throws Exception {
            Login login = login(LAN, "/home");
            ObjectNode stored = (ObjectNode) storedSession(login.sessionId());
            stored.put("absoluteExpiresAtEpochSecond", Instant.now().minusSeconds(1).getEpochSecond());
            REDIS.values().put(sessionKey(login.sessionId()), objectMapper.writeValueAsString(stored));

            assertThat(resolveAsGateway(login.sessionId()).get("active").asBoolean()).isFalse();
            assertThat(storedSession(login.sessionId())).isNull();
            assertThat(sessionStatus(login.sessionId()).get("authenticated").asBoolean()).isFalse();
        }

        @Test
        @DisplayName("ITC_WEBSESSION_019 - SUPER_ADMIN locking an account ends every web session of that user")
        void lockAccount_endsAllWebSessions() throws Exception {
            Login phone = login(LAN, "/home");
            Login laptop = login(LAN, "/pos/sale");
            Login admin = login(ROOT, "/admin");
            String adminToken = KEYCLOAK.userAccessToken(ROOT, "root", List.of("SUPER_ADMIN"), List.of());

            mvc.perform(patch("/api/identity/accounts/" + LAN + "/status")
                            .header("Authorization", bearer(adminToken))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"enabled\":false}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.enabled").value(false));

            assertThat(KEYCLOAK.userEnabled(LAN)).isFalse();
            assertThat(KEYCLOAK.adminLogouts()).containsExactly(LAN);
            assertThat(resolveAsGateway(phone.sessionId()).get("active").asBoolean()).isFalse();
            assertThat(resolveAsGateway(laptop.sessionId()).get("active").asBoolean()).isFalse();
            assertThat(REDIS.members("hvt:user-sess:" + LAN)).isEmpty();
            assertThat(resolveAsGateway(admin.sessionId()).get("active").asBoolean()).isTrue();
        }
    }
}
