package org.hvtra.identityservice.auth.service;

import org.hvtra.identityservice.auth.AuthTestFixtures;
import org.hvtra.identityservice.auth.client.KeycloakOidcClient;
import org.hvtra.identityservice.auth.model.WebSessionModels.CompletedLogin;
import org.hvtra.identityservice.auth.model.WebSessionModels.LoginState;
import org.hvtra.identityservice.auth.model.WebSessionModels.OidcTokenSet;
import org.hvtra.identityservice.auth.model.WebSessionModels.ResolvedSession;
import org.hvtra.identityservice.auth.model.WebSessionModels.StoredSession;
import org.hvtra.identityservice.auth.service.WebSessionException.Reason;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("WebSessionService Unit Tests")
class WebSessionServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-26T03:00:00Z");
    private static final String SUBJECT = "user-1";

    private FakeStore store;
    private KeycloakOidcClient oidc;
    private IdTokenValidator idTokenValidator;
    private MutableClock clock;
    private WebSessionService service;

    @BeforeEach
    void setUp() {
        store = new FakeStore();
        oidc = mock(KeycloakOidcClient.class);
        idTokenValidator = mock(IdTokenValidator.class);
        clock = new MutableClock(NOW);
        service = new WebSessionService(AuthTestFixtures.enabledProperties(), store, oidc, idTokenValidator, clock);
    }

    private static Reason reasonOf(Throwable ex) {
        return ((WebSessionException) ex).reason();
    }

    private WebSessionService disabledService() {
        return new WebSessionService(AuthTestFixtures.properties(false, ""), store, oidc, idTokenValidator, clock);
    }

    @Nested
    @DisplayName("constructor tests")
    class ConstructorTests {

        @Test
        @DisplayName("constructor fails fast when the feature is enabled without an encryption key")
        void constructor_WhenEnabledWithoutEncryptionKey_ShouldThrowIllegalStateException() {
            assertThatThrownBy(() -> new WebSessionService(AuthTestFixtures.properties(true, ""), store, oidc,
                    idTokenValidator, clock))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Web session enabled but missing configuration: "
                            + "hvtra.web-session.encryption-key (SESSION_ENCRYPTION_KEY)");
        }

        @Test
        @DisplayName("constructor accepts a disabled feature without any secret")
        void constructor_WhenDisabled_ShouldNotRequireSecrets() {
            assertThat(disabledService().isEnabled()).isFalse();
            assertThat(service.isEnabled()).isTrue();
        }
    }

    @Nested
    @DisplayName("startLogin tests")
    class StartLoginTests {

        @Test
        @DisplayName("startLogin builds a PKCE S256 authorize URL and stores a one-time state")
        void startLogin_WhenReturnUrlRelative_ShouldBuildPkceUrlAndStoreState() {
            String url = service.startLogin("/pos/sale?x=1");

            Map<String, String> query = UriComponentsBuilder.fromUriString(url).build().getQueryParams().toSingleValueMap();
            assertThat(url).startsWith("https://auth.example.test/realms/hvt/protocol/openid-connect/auth?");
            assertThat(query).containsEntry("client_id", "hvtra-web")
                    .containsEntry("response_type", "code")
                    .containsEntry("scope", "openid")
                    .containsEntry("code_challenge_method", "S256")
                    .containsKey("code_challenge").containsKey("nonce").containsKey("state");
            assertThat(query.get("state")).matches("^[A-Za-z0-9_-]{43}$");
            LoginState saved = store.states.get(query.get("state"));
            assertThat(saved.returnPath()).isEqualTo("/pos/sale?x=1");
            assertThat(saved.nonce()).isEqualTo(query.get("nonce"));
            assertThat(SessionCrypto.pkceChallenge(saved.codeVerifier())).isEqualTo(query.get("code_challenge"));
        }

        @Test
        @DisplayName("startLogin stores \"/\" as return path when the return URL points to another site")
        void startLogin_WhenReturnUrlAbsolute_ShouldStoreRootPath() {
            String url = service.startLogin("https://evil.test/phish");

            String state = UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst("state");
            assertThat(store.states.get(state).returnPath()).isEqualTo("/");
        }

        @Test
        @DisplayName("startLogin is rejected with DISABLED when the feature is off")
        void startLogin_WhenDisabled_ShouldThrowDisabled() {
            assertThatThrownBy(() -> disabledService().startLogin("/"))
                    .isInstanceOf(WebSessionException.class)
                    .hasMessage("Web session is disabled")
                    .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.DISABLED));
        }
    }

    @Nested
    @DisplayName("safeReturnPath tests")
    class SafeReturnPathTests {

        @Test
        @DisplayName("safeReturnPath keeps a same-origin relative path")
        void safeReturnPath_WhenRelativePath_ShouldKeepIt() {
            assertThat(WebSessionService.safeReturnPath("/orders/1")).isEqualTo("/orders/1");
            assertThat(WebSessionService.safeReturnPath("  /orders/1  ")).isEqualTo("/orders/1");
        }

        @Test
        @DisplayName("safeReturnPath rejects absolute, protocol-relative, backslash, CRLF and auth URLs (open redirect)")
        void safeReturnPath_WhenUnsafe_ShouldReturnRoot() {
            assertThat(WebSessionService.safeReturnPath("https://evil.test/x")).isEqualTo("/");
            assertThat(WebSessionService.safeReturnPath("//evil.test")).isEqualTo("/");
            assertThat(WebSessionService.safeReturnPath("/\\evil.test")).isEqualTo("/");
            assertThat(WebSessionService.safeReturnPath("/a\\b")).isEqualTo("/");
            assertThat(WebSessionService.safeReturnPath("/a\r\nSet-Cookie:x")).isEqualTo("/");
            assertThat(WebSessionService.safeReturnPath("/a\u007fb")).isEqualTo("/");
            assertThat(WebSessionService.safeReturnPath("/api/auth/login")).isEqualTo("/");
        }

        @Test
        @DisplayName("safeReturnPath returns \"/\" for null, blank and paths longer than 1024 characters")
        void safeReturnPath_WhenEmptyOrTooLong_ShouldReturnRoot() {
            assertThat(WebSessionService.safeReturnPath(null)).isEqualTo("/");
            assertThat(WebSessionService.safeReturnPath("   ")).isEqualTo("/");
            assertThat(WebSessionService.safeReturnPath("/" + "a".repeat(1024))).isEqualTo("/");
            String exactly1024 = "/" + "a".repeat(1023);
            assertThat(WebSessionService.safeReturnPath(exactly1024)).isEqualTo(exactly1024);
        }
    }

    @Nested
    @DisplayName("completeLogin tests")
    class CompleteLoginTests {

        @Test
        @DisplayName("completeLogin creates a new SID, encrypts the refresh token, uses the idle TTL and binds CSRF to the SID")
        void completeLogin_WhenStateValid_ShouldCreateSession() {
            String state = startAndGetState();
            when(oidc.exchangeCode(eq("code-1"), anyString())).thenReturn(tokens("access-1", "refresh-1", 300, 36000));
            when(idTokenValidator.validate(eq("id-token"), anyString())).thenReturn(SUBJECT);

            CompletedLogin login = service.completeLogin("code-1", state);

            String hash = SessionCrypto.sha256Hex(login.sessionId());
            assertThat(login.sessionId()).matches("^[A-Za-z0-9_-]{43}$");
            assertThat(login.subject()).isEqualTo(SUBJECT);
            assertThat(login.returnPath()).isEqualTo("/home");
            StoredSession stored = store.sessions.get(hash);
            assertThat(stored.encryptedRefreshToken()).isNotEqualTo("refresh-1");
            assertThat(stored.accessExpiresAt()).isEqualTo(NOW.plusSeconds(300));
            assertThat(stored.absoluteExpiresAt()).isEqualTo(NOW.plus(Duration.ofHours(12)));
            assertThat(store.ttls.get(hash)).isEqualTo(Duration.ofMinutes(30));
            assertThat(service.verifyCsrf(login.sessionId(), login.csrfToken())).isTrue();
            assertThat(service.verifyCsrf(login.sessionId(), "forged")).isFalse();
            assertThat(service.verifyCsrf("x".repeat(43), login.csrfToken())).isFalse();
            assertThat(store.states).isEmpty();
            assertThat(login.toString()).doesNotContain(login.sessionId());
        }

        @Test
        @DisplayName("completeLogin bounds the session TTL by a 600 s refresh token lifetime")
        void completeLogin_WhenRefreshLifetimeShorterThanIdle_ShouldUseRefreshLifetime() {
            String state = startAndGetState();
            when(oidc.exchangeCode(anyString(), anyString())).thenReturn(tokens("access-1", "refresh-1", 300, 600));
            when(idTokenValidator.validate(any(), anyString())).thenReturn(SUBJECT);

            CompletedLogin login = service.completeLogin("code-1", state);

            assertThat(store.ttls.get(SessionCrypto.sha256Hex(login.sessionId()))).isEqualTo(Duration.ofSeconds(600));
        }

        @Test
        @DisplayName("completeLogin uses the 12 h fallback when Keycloak sends refresh_expires_in=0 and at least 1 s access lifetime")
        void completeLogin_WhenLifetimesZero_ShouldUseFallbacks() {
            String state = startAndGetState();
            when(oidc.exchangeCode(anyString(), anyString())).thenReturn(tokens("access-1", "refresh-1", 0, 0));
            when(idTokenValidator.validate(any(), anyString())).thenReturn(SUBJECT);

            CompletedLogin login = service.completeLogin("code-1", state);

            StoredSession stored = store.sessions.get(SessionCrypto.sha256Hex(login.sessionId()));
            assertThat(stored.refreshExpiresAt()).isEqualTo(NOW.plus(Duration.ofHours(12)));
            assertThat(stored.accessExpiresAt()).isEqualTo(NOW.plusSeconds(1));
        }

        @Test
        @DisplayName("completeLogin accepts a state only once")
        void completeLogin_WhenStateReused_ShouldThrowInvalidLogin() {
            String state = startAndGetState();
            when(oidc.exchangeCode(anyString(), anyString())).thenReturn(tokens("a", "r", 300, 1800));
            when(idTokenValidator.validate(anyString(), anyString())).thenReturn(SUBJECT);
            service.completeLogin("code-1", state);

            assertThatThrownBy(() -> service.completeLogin("code-1", state))
                    .isInstanceOf(WebSessionException.class)
                    .hasMessage("Unknown, expired or reused login state")
                    .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.INVALID_LOGIN));
        }

        @Test
        @DisplayName("completeLogin rejects a malformed state or blank code without calling Keycloak")
        void completeLogin_WhenStateMalformedOrCodeBlank_ShouldThrowWithoutKeycloak() {
            assertThatThrownBy(() -> service.completeLogin("code", "../x"))
                    .isInstanceOf(WebSessionException.class)
                    .hasMessage("Missing or malformed code/state");
            assertThatThrownBy(() -> service.completeLogin(" ", "Qm9vdHN0cmFwU3RhdGVWYWx1ZTAx"))
                    .hasMessage("Missing or malformed code/state");
            assertThatThrownBy(() -> service.completeLogin("code", null))
                    .hasMessage("Missing or malformed code/state");
            assertThatThrownBy(() -> service.completeLogin("code", "short-state"))
                    .hasMessage("Missing or malformed code/state");
            verify(oidc, never()).exchangeCode(anyString(), anyString());
        }

        @Test
        @DisplayName("completeLogin creates no session when the id_token is rejected")
        void completeLogin_WhenIdTokenInvalid_ShouldNotCreateSession() {
            String state = startAndGetState();
            when(oidc.exchangeCode(anyString(), anyString())).thenReturn(tokens("a", "r", 300, 1800));
            when(idTokenValidator.validate(any(), anyString()))
                    .thenThrow(new WebSessionException(Reason.INVALID_LOGIN, "id_token nonce mismatch"));

            assertThatThrownBy(() -> service.completeLogin("code-1", state)).hasMessage("id_token nonce mismatch");
            assertThat(store.sessions).isEmpty();
        }
    }

    @Nested
    @DisplayName("resolve tests")
    class ResolveTests {

        @Test
        @DisplayName("resolve returns the stored token and slides the idle TTL unless the request is background")
        void resolve_WhenTokenFresh_ShouldReturnStoredTokenAndTouchUnlessBackground() {
            String sid = login("access-1", 300);
            String hash = SessionCrypto.sha256Hex(sid);
            store.touches.clear();

            assertThat(service.resolve(sid, true)).get().extracting(ResolvedSession::accessToken).isEqualTo("access-1");
            assertThat(store.touches).containsExactly(hash);

            service.resolve(sid, false);
            assertThat(store.touches).containsExactly(hash);
            verify(oidc, never()).refresh(anyString());
        }

        @Test
        @DisplayName("resolve deletes and rejects a session one second past its 12 h absolute lifetime")
        void resolve_WhenPastAbsoluteLifetime_ShouldDeleteSession() {
            String sid = login("access-1", 300);
            clock.advance(Duration.ofHours(12).plusSeconds(1));

            assertThat(service.resolve(sid, true)).isEmpty();
            assertThat(store.sessions).isEmpty();
        }

        @Test
        @DisplayName("resolve rejects a session exactly at its absolute deadline")
        void resolve_WhenExactlyAtAbsoluteDeadline_ShouldReturnEmpty() {
            String sid = login("access-1", 300);
            clock.advance(Duration.ofHours(12));

            assertThat(service.resolve(sid, true)).isEmpty();
        }

        @Test
        @DisplayName("resolve keeps a token with 61 s left but refreshes one with exactly 60 s left (60 s skew)")
        void resolve_WhenAtRefreshSkewBoundary_ShouldRefreshOnlyAtOrBelowSkew() {
            String fresh = login("access-61", 61);
            assertThat(service.resolve(fresh, true)).get().extracting(ResolvedSession::accessToken).isEqualTo("access-61");
            verify(oidc, never()).refresh(anyString());

            String edge = login("access-60", 60);
            when(oidc.refresh("refresh-1")).thenReturn(tokens("access-new", "refresh-2", 300, 1800));
            assertThat(service.resolve(edge, true)).get().extracting(ResolvedSession::accessToken).isEqualTo("access-new");
        }

        @Test
        @DisplayName("resolve refreshes near expiry, keeps the absolute deadline and stores the rotated refresh token")
        void resolve_WhenNearExpiry_ShouldRefreshAndKeepAbsoluteDeadline() {
            String sid = login("access-1", 30);
            when(oidc.refresh("refresh-1")).thenReturn(tokens("access-2", "refresh-2", 300, 1800));

            assertThat(service.resolve(sid, true)).get().extracting(ResolvedSession::accessToken).isEqualTo("access-2");
            StoredSession stored = store.sessions.get(SessionCrypto.sha256Hex(sid));
            assertThat(stored.absoluteExpiresAt()).isEqualTo(NOW.plus(Duration.ofHours(12)));
            assertThat(stored.idToken()).isEqualTo("id-token");
            assertThat(store.locks).isEmpty();
        }

        @Test
        @DisplayName("resolve does not resurrect a session logged out while Keycloak was refreshing and revokes the new token")
        void resolve_WhenLoggedOutDuringRefresh_ShouldDiscardTokensAndRevoke() {
            String sid = login("access-1", 10);
            String hash = SessionCrypto.sha256Hex(sid);
            when(oidc.refresh("refresh-1")).thenAnswer(invocation -> {
                // The user logs out exactly while Keycloak issues the new tokens.
                store.deleteSession(hash, SUBJECT);
                return tokens("access-2", "refresh-2", 300, 1800);
            });

            assertThat(service.resolve(sid, true)).isEmpty();
            assertThat(store.sessions).doesNotContainKey(hash);
            verify(oidc).logout("refresh-2");
        }

        @Test
        @DisplayName("resolve deletes the session when Keycloak rejects the refresh token (SESSION_EXPIRED)")
        void resolve_WhenKeycloakRejectsRefreshToken_ShouldDeleteSession() {
            String sid = login("access-1", 10);
            when(oidc.refresh(anyString())).thenThrow(new WebSessionException(Reason.SESSION_EXPIRED, "invalid_grant"));

            assertThat(service.resolve(sid, true)).isEmpty();
            assertThat(store.sessions).isEmpty();
            assertThat(store.userIndex.get(SUBJECT)).isEmpty();
        }

        @Test
        @DisplayName("resolve propagates UNAVAILABLE and keeps the session when Keycloak is down")
        void resolve_WhenKeycloakDown_ShouldThrowUnavailableAndKeepSession() {
            String sid = login("access-1", 10);
            when(oidc.refresh(anyString())).thenThrow(new WebSessionException(Reason.UNAVAILABLE, "down"));

            assertThatThrownBy(() -> service.resolve(sid, true))
                    .isInstanceOf(WebSessionException.class)
                    .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.UNAVAILABLE));
            assertThat(store.sessions).hasSize(1);
            assertThat(store.locks).isEmpty();
        }

        @Test
        @DisplayName("resolve deletes the session when the stored refresh token cannot be decrypted (key rotated)")
        void resolve_WhenRefreshTokenUndecryptable_ShouldDeleteSession() {
            String sid = login("access-1", 10);
            String hash = SessionCrypto.sha256Hex(sid);
            StoredSession current = store.sessions.get(hash);
            store.sessions.put(hash, withRefreshToken(current, "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"));

            assertThat(service.resolve(sid, true)).isEmpty();
            assertThat(store.sessions).doesNotContainKey(hash);
            verify(oidc, never()).refresh(anyString());
        }

        @Test
        @DisplayName("resolve waits for a concurrent refresh instead of reusing the rotated refresh token")
        void resolve_WhenAnotherRequestRefreshes_ShouldReturnItsResult() {
            String sid = login("access-1", 10);
            String hash = SessionCrypto.sha256Hex(sid);
            store.locks.add(hash);
            StoredSession current = store.sessions.get(hash);
            store.onSecondRead = () -> store.sessions.put(hash, new StoredSession(current.subject(), "access-by-other",
                    NOW.plusSeconds(300).getEpochSecond(), current.encryptedRefreshToken(),
                    current.refreshExpiresAtEpochSecond(), current.idToken(), current.createdAtEpochSecond(),
                    current.absoluteExpiresAtEpochSecond(), current.idleSeconds()));

            assertThat(service.resolve(sid, true)).get().extracting(ResolvedSession::accessToken).isEqualTo("access-by-other");
            verify(oidc, never()).refresh(anyString());
        }

        @Test
        @DisplayName("resolve returns the current still-valid token when the other refresh does not finish within 2 s")
        void resolve_WhenLockNeverReleasedAndTokenStillValid_ShouldReturnCurrentToken() {
            String sid = login("access-1", 30);
            store.locks.add(SessionCrypto.sha256Hex(sid));

            assertThat(service.resolve(sid, true)).get().extracting(ResolvedSession::accessToken).isEqualTo("access-1");
            verify(oidc, never()).refresh(anyString());
        }

        @Test
        @DisplayName("resolve throws UNAVAILABLE when the other refresh does not finish and the token already expired")
        void resolve_WhenLockNeverReleasedAndTokenExpired_ShouldThrowUnavailable() {
            String sid = login("access-1", 10);
            store.locks.add(SessionCrypto.sha256Hex(sid));
            clock.advance(Duration.ofSeconds(11));

            assertThatThrownBy(() -> service.resolve(sid, true))
                    .hasMessage("Session refresh is still in progress")
                    .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.UNAVAILABLE));
        }

        @Test
        @DisplayName("resolve returns empty for a null, too short or unknown SID")
        void resolve_WhenSidMalformedOrUnknown_ShouldReturnEmpty() {
            assertThat(service.resolve(null, true)).isEmpty();
            assertThat(service.resolve("short", true)).isEmpty();
            assertThat(service.resolve("x".repeat(31), true)).isEmpty();
            assertThat(service.resolve("x".repeat(129), true)).isEmpty();
            assertThat(service.resolve("x".repeat(43), true)).isEmpty();
        }

        @Test
        @DisplayName("resolve is rejected with DISABLED when the feature is off")
        void resolve_WhenDisabled_ShouldThrowDisabled() {
            assertThatThrownBy(() -> disabledService().resolve("x".repeat(43), true))
                    .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.DISABLED));
        }
    }

    @Nested
    @DisplayName("forceRefresh tests")
    class ForceRefreshTests {

        @Test
        @DisplayName("forceRefresh refreshes even a fresh token and keeps the refresh token when Keycloak does not rotate it")
        void forceRefresh_WhenTokenFresh_ShouldStillRefresh() {
            String sid = login("access-1", 300);
            when(oidc.refresh("refresh-1"))
                    .thenReturn(tokens("access-3", null, 300, 1800))
                    .thenReturn(tokens("access-4", null, 300, 1800));

            assertThat(service.forceRefresh(sid)).get().extracting(ResolvedSession::accessToken).isEqualTo("access-3");
            assertThat(service.forceRefresh(sid)).get().extracting(ResolvedSession::accessToken).isEqualTo("access-4");
            assertThat(store.locks).isEmpty();
        }

        @Test
        @DisplayName("forceRefresh returns empty for an unknown SID without calling Keycloak")
        void forceRefresh_WhenSidUnknown_ShouldReturnEmpty() {
            assertThat(service.forceRefresh("x".repeat(43))).isEmpty();
            verify(oidc, never()).refresh(anyString());
        }

        @Test
        @DisplayName("forceRefresh returns empty when the session disappears after the lock is taken")
        void forceRefresh_WhenSessionDeletedBeforeRefresh_ShouldReturnEmpty() {
            String sid = login("access-1", 300);
            String hash = SessionCrypto.sha256Hex(sid);
            store.onSecondRead = () -> store.sessions.remove(hash);
            store.returnLiveOnRead = true;

            assertThat(service.forceRefresh(sid)).isEmpty();
            verify(oidc, never()).refresh(anyString());
        }
    }

    @Nested
    @DisplayName("sessionExpiry tests")
    class SessionExpiryTests {

        @Test
        @DisplayName("sessionExpiry returns now + idle timeout and counts as activity")
        void sessionExpiry_WhenActive_ShouldReturnIdleDeadline() {
            String sid = login("access-1", 300);
            store.touches.clear();

            assertThat(service.sessionExpiry(sid)).contains(NOW.plus(Duration.ofMinutes(30)));
            assertThat(store.touches).hasSize(1);
        }

        @Test
        @DisplayName("sessionExpiry returns the absolute deadline when it comes before the idle deadline")
        void sessionExpiry_WhenAbsoluteDeadlineCloser_ShouldReturnAbsoluteDeadline() {
            String sid = login("access-1", 300);
            clock.advance(Duration.ofHours(11).plusMinutes(50));

            assertThat(service.sessionExpiry(sid)).contains(NOW.plus(Duration.ofHours(12)));
        }

        @Test
        @DisplayName("sessionExpiry returns empty for an unknown session")
        void sessionExpiry_WhenUnknown_ShouldReturnEmpty() {
            assertThat(service.sessionExpiry("x".repeat(43))).isEmpty();
        }
    }

    @Nested
    @DisplayName("csrfToken tests")
    class CsrfTokenTests {

        @Test
        @DisplayName("csrfToken returns the same value as the iam-be / gateway formula")
        void csrfToken_WhenSessionId_ShouldMatchIamFormula() {
            String sid = "s".repeat(43);

            assertThat(service.csrfToken(sid)).isEqualTo(new CsrfTokens(List.of(AuthTestFixtures.CSRF_KEY)).issue(sid))
                    .isEqualTo("ZTlPAYtq4_BX4lTjHerPUdUUfrk1g5GuSEYjT_zxodk");
        }

        @Test
        @DisplayName("csrfToken is rejected with DISABLED when the feature is off")
        void csrfToken_WhenDisabled_ShouldThrowDisabled() {
            assertThatThrownBy(() -> disabledService().csrfToken("s".repeat(43)))
                    .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.DISABLED));
        }
    }

    @Nested
    @DisplayName("verifyCsrf tests")
    class VerifyCsrfTests {

        @Test
        @DisplayName("verifyCsrf accepts the token of a well-formed SID")
        void verifyCsrf_WhenTokenMatches_ShouldReturnTrue() {
            String sid = "s".repeat(43);

            assertThat(service.verifyCsrf(sid, service.csrfToken(sid))).isTrue();
        }

        @Test
        @DisplayName("verifyCsrf rejects a malformed SID even with a matching token")
        void verifyCsrf_WhenSidMalformed_ShouldReturnFalse() {
            String malformed = "s".repeat(10);

            assertThat(service.verifyCsrf(malformed, service.csrfToken(malformed))).isFalse();
            assertThat(service.verifyCsrf(null, "token")).isFalse();
        }
    }

    @Nested
    @DisplayName("logout tests")
    class LogoutTests {

        @Test
        @DisplayName("logout deletes the session, ends the Keycloak SSO session and returns the subject once")
        void logout_WhenSessionActive_ShouldDeleteAndEndKeycloakSession() {
            String sid = login("access-1", 300);

            assertThat(service.logout(sid)).contains(SUBJECT);

            assertThat(store.sessions).isEmpty();
            verify(oidc).logout("refresh-1");
            assertThat(service.sessionExpiry(sid)).isEmpty();
            assertThat(service.logout(sid)).isEmpty();
        }

        @Test
        @DisplayName("logout returns empty for a malformed or unknown SID without calling Keycloak")
        void logout_WhenSidMalformedOrUnknown_ShouldReturnEmpty() {
            assertThat(service.logout("bad")).isEmpty();
            assertThat(service.logout("x".repeat(43))).isEmpty();
            verify(oidc, never()).logout(any());
        }

        @Test
        @DisplayName("logout still deletes the session when the refresh token cannot be decrypted")
        void logout_WhenRefreshTokenUndecryptable_ShouldDeleteAndSendNullToKeycloak() {
            String sid = login("access-1", 300);
            String hash = SessionCrypto.sha256Hex(sid);
            store.sessions.put(hash, withRefreshToken(store.sessions.get(hash), "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"));

            assertThat(service.logout(sid)).contains(SUBJECT);
            assertThat(store.sessions).isEmpty();
            verify(oidc).logout(null);
        }
    }

    @Nested
    @DisplayName("logoutAllForUser tests")
    class LogoutAllForUserTests {

        @Test
        @DisplayName("logoutAllForUser removes every web session and the index of the user")
        void logoutAllForUser_WhenUserHasTwoSessions_ShouldRemoveAll() {
            login("access-1", 300);
            login("access-2", 300);

            service.logoutAllForUser(SUBJECT);

            assertThat(store.sessions).isEmpty();
            assertThat(store.userIndex).doesNotContainKey(SUBJECT);
        }

        @Test
        @DisplayName("logoutAllForUser is a no-op for a blank subject or when the feature is off")
        void logoutAllForUser_WhenBlankOrDisabled_ShouldDoNothing() {
            String sid = login("access-1", 300);

            service.logoutAllForUser(" ");
            disabledService().logoutAllForUser(SUBJECT);

            assertThat(store.sessions).containsKey(SessionCrypto.sha256Hex(sid));
        }

        @Test
        @DisplayName("logoutAllForUser never throws into the account flow when Redis fails")
        void logoutAllForUser_WhenStoreFails_ShouldSwallowException() {
            FakeStore failing = new FakeStore() {
                @Override
                public Set<String> sessionHashesOf(String subject) {
                    throw new WebSessionException(Reason.UNAVAILABLE, "Session store unavailable: RedisConnectionFailureException");
                }
            };
            WebSessionService withFailingStore = new WebSessionService(AuthTestFixtures.enabledProperties(), failing,
                    oidc, idTokenValidator, clock);

            assertThatCode(() -> withFailingStore.logoutAllForUser(SUBJECT)).doesNotThrowAnyException();
        }
    }

    @Nested
    @DisplayName("shortHash tests")
    class ShortHashTests {

        @Test
        @DisplayName("shortHash keeps only the first 8 characters of a session hash for logs")
        void shortHash_WhenLongHash_ShouldReturnFirst8Characters() {
            assertThat(WebSessionService.shortHash("9f86d081884c7d65")).isEqualTo("9f86d081");
            assertThat(WebSessionService.shortHash("abc")).isEqualTo("abc");
        }
    }

    private static StoredSession withRefreshToken(StoredSession current, String encryptedRefreshToken) {
        return new StoredSession(current.subject(), current.accessToken(), current.accessExpiresAtEpochSecond(),
                encryptedRefreshToken, current.refreshExpiresAtEpochSecond(), current.idToken(),
                current.createdAtEpochSecond(), current.absoluteExpiresAtEpochSecond(), current.idleSeconds());
    }

    private String startAndGetState() {
        String url = service.startLogin("/home");
        return UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst("state");
    }

    private String login(String accessToken, long expiresIn) {
        String state = startAndGetState();
        when(oidc.exchangeCode(anyString(), anyString())).thenReturn(tokens(accessToken, "refresh-1", expiresIn, 86400));
        when(idTokenValidator.validate(any(), anyString())).thenReturn(SUBJECT);
        return service.completeLogin("code", state).sessionId();
    }

    private static OidcTokenSet tokens(String access, String refresh, long expiresIn, long refreshExpiresIn) {
        return new OidcTokenSet(access, refresh, "id-token", expiresIn, refreshExpiresIn);
    }

    static class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    /** In-memory store replacing Redis. */
    static class FakeStore extends WebSessionStore {
        final Map<String, LoginState> states = new HashMap<>();
        final Map<String, StoredSession> sessions = new HashMap<>();
        final Map<String, Duration> ttls = new HashMap<>();
        final Map<String, Set<String>> userIndex = new HashMap<>();
        final Set<String> locks = new HashSet<>();
        final List<String> touches = new ArrayList<>();
        Runnable onSecondRead;
        /** When true, a read that triggers {@code onSecondRead} returns the state after the action ran. */
        boolean returnLiveOnRead;
        private int reads;

        FakeStore() {
            super(null, null);
        }

        @Override
        public void saveLoginState(String state, LoginState loginState, Duration ttl) {
            states.put(state, loginState);
        }

        @Override
        public LoginState takeLoginState(String state) {
            return states.remove(state);
        }

        @Override
        public void saveSession(String sessionHash, StoredSession session, Duration ttl) {
            sessions.put(sessionHash, session);
            ttls.put(sessionHash, ttl);
            userIndex.computeIfAbsent(session.subject(), key -> new HashSet<>()).add(sessionHash);
        }

        @Override
        public boolean saveSessionIfPresent(String sessionHash, StoredSession session, Duration ttl) {
            if (!sessions.containsKey(sessionHash)) {
                return false;
            }
            sessions.put(sessionHash, session);
            ttls.put(sessionHash, ttl);
            return true;
        }

        @Override
        public void touch(String sessionHash, Duration ttl) {
            if (sessions.containsKey(sessionHash)) {
                touches.add(sessionHash);
                ttls.put(sessionHash, ttl);
            }
        }

        @Override
        public StoredSession findSession(String sessionHash) {
            StoredSession current = sessions.get(sessionHash);
            reads++;
            if (onSecondRead != null && reads >= 2) {
                Runnable action = onSecondRead;
                onSecondRead = null;
                action.run();
                if (returnLiveOnRead) {
                    return sessions.get(sessionHash);
                }
            }
            return current;
        }

        @Override
        public void deleteSession(String sessionHash, String subject) {
            sessions.remove(sessionHash);
            if (subject != null) {
                userIndex.getOrDefault(subject, new HashSet<>()).remove(sessionHash);
            }
        }

        @Override
        public Set<String> sessionHashesOf(String subject) {
            return new HashSet<>(userIndex.getOrDefault(subject, Set.of()));
        }

        @Override
        public void deleteUserIndex(String subject) {
            userIndex.remove(subject);
        }

        @Override
        public boolean tryLock(String sessionHash, Duration ttl) {
            return locks.add(sessionHash);
        }

        @Override
        public void unlock(String sessionHash) {
            locks.remove(sessionHash);
        }
    }
}
