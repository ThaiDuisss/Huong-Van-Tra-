package org.hvtra.identityservice.auth.controller;

import jakarta.servlet.http.Cookie;
import org.hvtra.identityservice.auth.AuthTestFixtures;
import org.hvtra.identityservice.auth.model.WebSessionModels.CompletedLogin;
import org.hvtra.identityservice.auth.model.WebSessionModels.ResolvedSession;
import org.hvtra.identityservice.auth.service.WebAuthAuditor;
import org.hvtra.identityservice.auth.service.WebSessionException;
import org.hvtra.identityservice.auth.service.WebSessionException.Reason;
import org.hvtra.identityservice.auth.service.WebSessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.everyItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("WebAuthController Unit Tests")
class WebAuthControllerTest {

    private static final String BASE = "/api/identity/public/auth";
    private static final String SID = "s".repeat(43);
    private static final String SUBJECT = "550e8400-e29b-41d4-a716-446655440000";
    private static final Cookie SID_COOKIE = new Cookie("__Host-HVT_SID", SID);

    private WebSessionService sessions;
    private WebAuthAuditor auditor;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        sessions = mock(WebSessionService.class);
        auditor = mock(WebAuthAuditor.class);
        mvc = MockMvcBuilders.standaloneSetup(
                new WebAuthController(sessions, AuthTestFixtures.enabledProperties(), auditor)).build();
    }

    @Nested
    @DisplayName("login tests")
    class LoginTests {

        @Test
        @DisplayName("login redirects (302, no-store) to the Keycloak authorize URL")
        void login_WhenEnabled_ShouldRedirectToKeycloak() throws Exception {
            when(sessions.startLogin("/pos")).thenReturn("https://auth.example.test/authorize?x=1");

            mvc.perform(get(BASE + "/login").param("returnUrl", "/pos"))
                    .andExpect(status().isFound())
                    .andExpect(header().string("Location", "https://auth.example.test/authorize?x=1"))
                    .andExpect(header().string("Cache-Control", "no-store"));
        }

        @Test
        @DisplayName("login returns 404 WEB_SESSION_DISABLED when the feature is off")
        void login_WhenDisabled_ShouldReturn404() throws Exception {
            when(sessions.startLogin(any())).thenThrow(new WebSessionException(Reason.DISABLED, "Web session is disabled"));

            mvc.perform(get(BASE + "/login"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("WEB_SESSION_DISABLED"));
        }
    }

    @Nested
    @DisplayName("callback tests")
    class CallbackTests {

        @Test
        @DisplayName("callback sets the HttpOnly session cookie without Max-Age plus a readable XSRF cookie and audits")
        void callback_WhenLoginCompletes_ShouldSetCookiesAndAudit() throws Exception {
            when(sessions.completeLogin("c", "st")).thenReturn(new CompletedLogin(SID, "csrf-1", SUBJECT, "/orders"));

            MvcResult result = mvc.perform(get(BASE + "/callback").param("code", "c").param("state", "st"))
                    .andExpect(status().isFound())
                    .andExpect(header().string("Location", "/orders"))
                    .andReturn();

            List<String> cookies = result.getResponse().getHeaders("Set-Cookie");
            assertThat(cookies).anySatisfy(cookie -> assertThat(cookie)
                    .startsWith("__Host-HVT_SID=" + SID)
                    .contains("HttpOnly").contains("Secure").contains("SameSite=Lax").contains("Path=/")
                    .doesNotContain("Max-Age"));
            assertThat(cookies).anySatisfy(cookie -> assertThat(cookie)
                    .startsWith("XSRF-TOKEN=csrf-1").doesNotContain("HttpOnly").contains("SameSite=Lax"));
            verify(auditor).loginSucceeded(eq(SUBJECT), any());
        }

        @Test
        @DisplayName("callback redirects with SSO_LOGIN_FAILED and sets no cookie when the login is invalid")
        void callback_WhenInvalidLogin_ShouldRedirectWithLoginFailed() throws Exception {
            when(sessions.completeLogin(any(), any())).thenThrow(new WebSessionException(Reason.INVALID_LOGIN, "bad"));

            MvcResult result = mvc.perform(get(BASE + "/callback").param("code", "c").param("state", "st"))
                    .andExpect(status().isFound())
                    .andExpect(header().string("Location", "/?authError=SSO_LOGIN_FAILED"))
                    .andReturn();
            assertThat(result.getResponse().getHeaders("Set-Cookie")).isEmpty();
            verify(auditor).loginFailed(eq("SSO_LOGIN_FAILED"), any());
        }

        @Test
        @DisplayName("callback redirects with IAM_UNAVAILABLE when Keycloak or Redis is down")
        void callback_WhenUnavailable_ShouldRedirectWithIamUnavailable() throws Exception {
            when(sessions.completeLogin(any(), any())).thenThrow(new WebSessionException(Reason.UNAVAILABLE, "down"));

            mvc.perform(get(BASE + "/callback").param("code", "c").param("state", "st"))
                    .andExpect(status().isFound())
                    .andExpect(header().string("Location", "/?authError=IAM_UNAVAILABLE"));
            verify(auditor).loginFailed(eq("IAM_UNAVAILABLE"), any());
        }

        @Test
        @DisplayName("callback with error=access_denied redirects with SSO_CANCELLED without calling Keycloak")
        void callback_WhenUserCancelled_ShouldNotCompleteLogin() throws Exception {
            mvc.perform(get(BASE + "/callback").param("error", "access_denied"))
                    .andExpect(status().isFound())
                    .andExpect(header().string("Location", "/?authError=SSO_CANCELLED"));
            verify(sessions, never()).completeLogin(any(), any());
            verify(auditor).loginFailed(eq("SSO_CANCELLED"), any());
        }

        @Test
        @DisplayName("callback treats a 65-character error value the same way (no reflection of long input)")
        void callback_WhenErrorTooLong_ShouldStillRedirectCancelled() throws Exception {
            mvc.perform(get(BASE + "/callback").param("error", "e".repeat(65)))
                    .andExpect(status().isFound())
                    .andExpect(header().string("Location", "/?authError=SSO_CANCELLED"));
        }
    }

    @Nested
    @DisplayName("session tests")
    class SessionTests {

        @Test
        @DisplayName("session reports authenticated with expiry and re-issues XSRF but never returns a token")
        void session_WhenActive_ShouldReissueXsrfWithoutToken() throws Exception {
            when(sessions.sessionExpiry(SID)).thenReturn(Optional.of(Instant.parse("2026-11-26T04:00:00Z")));
            when(sessions.csrfToken(SID)).thenReturn("csrf-1");

            MvcResult result = mvc.perform(get(BASE + "/session").cookie(SID_COOKIE))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.authenticated").value(true))
                    .andExpect(jsonPath("$.expiresAt").value("2026-11-26T04:00:00Z"))
                    .andExpect(jsonPath("$.loginUrl").value("/api/auth/login"))
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andReturn();
            assertThat(result.getResponse().getContentAsString()).doesNotContain("access");
            assertThat(result.getResponse().getHeader("Set-Cookie")).startsWith("XSRF-TOKEN=csrf-1");
        }

        @Test
        @DisplayName("session with a stale cookie reports unauthenticated and clears both cookies")
        void session_WhenCookieStale_ShouldClearCookies() throws Exception {
            when(sessions.sessionExpiry(SID)).thenReturn(Optional.empty());

            MvcResult result = mvc.perform(get(BASE + "/session").cookie(SID_COOKIE))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.authenticated").value(false))
                    .andExpect(jsonPath("$.expiresAt").doesNotExist())
                    .andReturn();
            assertThat(result.getResponse().getHeaders("Set-Cookie")).hasSize(2)
                    .allSatisfy(cookie -> assertThat(cookie).contains("Max-Age=0"));
        }

        @Test
        @DisplayName("session without cookie reports unauthenticated and sets no cookie")
        void session_WhenNoCookie_ShouldNotSetCookies() throws Exception {
            when(sessions.sessionExpiry(null)).thenReturn(Optional.empty());

            MvcResult result = mvc.perform(get(BASE + "/session"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.authenticated").value(false))
                    .andReturn();
            assertThat(result.getResponse().getHeaders("Set-Cookie")).isEmpty();
        }

        @Test
        @DisplayName("session maps UNAVAILABLE to 503 IAM_UNAVAILABLE")
        void session_WhenUnavailable_ShouldReturn503() throws Exception {
            when(sessions.sessionExpiry(any())).thenThrow(new WebSessionException(Reason.UNAVAILABLE, "redis down"));

            mvc.perform(get(BASE + "/session"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("IAM_UNAVAILABLE"))
                    .andExpect(jsonPath("$.message").exists());
        }
    }

    @Nested
    @DisplayName("refresh tests")
    class RefreshTests {

        @Test
        @DisplayName("refresh without session cookie returns 401 NO_SESSION with WWW-Authenticate")
        void refresh_WhenNoCookie_ShouldReturn401NoSession() throws Exception {
            mvc.perform(post(BASE + "/refresh"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("NO_SESSION"))
                    .andExpect(header().string("WWW-Authenticate", "Bearer error=\"invalid_session\""));
        }

        @Test
        @DisplayName("refresh with a wrong CSRF header returns 403 CSRF_INVALID")
        void refresh_WhenCsrfInvalid_ShouldReturn403() throws Exception {
            mvc.perform(post(BASE + "/refresh").cookie(SID_COOKIE).header("X-CSRF-Token", "bad"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
            verify(sessions, never()).forceRefresh(any());
        }

        @Test
        @DisplayName("refresh of an expired session returns 401 SESSION_EXPIRED and clears the cookie")
        void refresh_WhenSessionExpired_ShouldReturn401AndClearCookie() throws Exception {
            when(sessions.verifyCsrf(SID, "good")).thenReturn(true);
            when(sessions.forceRefresh(SID)).thenReturn(Optional.empty());

            mvc.perform(post(BASE + "/refresh").cookie(SID_COOKIE).header("X-CSRF-Token", "good"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("SESSION_EXPIRED"))
                    .andExpect(header().string("Set-Cookie", containsString("Max-Age=0")));
        }

        @Test
        @DisplayName("refresh with valid cookie and CSRF returns 200 authenticated=true")
        void refresh_WhenValid_ShouldReturn200() throws Exception {
            when(sessions.verifyCsrf(SID, "good")).thenReturn(true);
            when(sessions.forceRefresh(SID)).thenReturn(Optional.of(
                    new ResolvedSession(SUBJECT, "access-2",
                            Instant.parse("2026-11-26T03:05:00Z"))));

            MvcResult result = mvc.perform(post(BASE + "/refresh").cookie(SID_COOKIE).header("X-CSRF-Token", "good"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.authenticated").value(true))
                    .andReturn();
            assertThat(result.getResponse().getContentAsString()).doesNotContain("access-2");
        }

        @Test
        @DisplayName("refresh maps SESSION_EXPIRED and INVALID_LOGIN exceptions to 401 and 400")
        void refresh_WhenServiceThrows_ShouldMapReason() throws Exception {
            when(sessions.verifyCsrf(SID, "good")).thenReturn(true);
            when(sessions.forceRefresh(SID))
                    .thenThrow(new WebSessionException(Reason.SESSION_EXPIRED, "invalid_grant"))
                    .thenThrow(new WebSessionException(Reason.INVALID_LOGIN, "bad"));

            mvc.perform(post(BASE + "/refresh").cookie(SID_COOKIE).header("X-CSRF-Token", "good"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("SESSION_EXPIRED"));
            mvc.perform(post(BASE + "/refresh").cookie(SID_COOKIE).header("X-CSRF-Token", "good"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("SSO_LOGIN_FAILED"));
        }
    }

    @Nested
    @DisplayName("logout tests")
    class LogoutTests {

        @Test
        @DisplayName("logout of an active session rejects a wrong CSRF header with 403 and keeps the session")
        void logout_WhenCsrfInvalid_ShouldReturn403() throws Exception {
            when(sessions.sessionExpiry(SID)).thenReturn(Optional.of(Instant.now().plusSeconds(600)));
            when(sessions.verifyCsrf(SID, "good")).thenReturn(true);

            mvc.perform(post(BASE + "/logout").cookie(SID_COOKIE).header("X-CSRF-Token", "bad"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
            verify(sessions, never()).logout(any());
        }

        @Test
        @DisplayName("logout with a valid CSRF header ends the session, clears cookies and audits")
        void logout_WhenCsrfValid_ShouldEndSessionAndClearCookies() throws Exception {
            when(sessions.sessionExpiry(SID)).thenReturn(Optional.of(Instant.now().plusSeconds(600)));
            when(sessions.verifyCsrf(SID, "good")).thenReturn(true);
            when(sessions.logout(SID)).thenReturn(Optional.of(SUBJECT));

            mvc.perform(post(BASE + "/logout").cookie(SID_COOKIE).header("X-CSRF-Token", "good"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.redirectUrl").value("/api/auth/login?returnUrl=/"))
                    .andExpect(header().stringValues("Set-Cookie", everyItem(containsString("Max-Age=0"))));
            verify(sessions).logout(SID);
            verify(auditor).loggedOut(eq(SUBJECT), any());
        }

        @Test
        @DisplayName("logout without session is idempotent: 200 and cookies cleared")
        void logout_WhenNoSession_ShouldReturn200() throws Exception {
            mvc.perform(post(BASE + "/logout"))
                    .andExpect(status().isOk())
                    .andExpect(header().stringValues("Set-Cookie", everyItem(containsString("Max-Age=0"))));
            verify(sessions, never()).logout(any());
        }

        @Test
        @DisplayName("logout with a stale cookie skips CSRF and audit and returns 200")
        void logout_WhenCookieStale_ShouldReturn200WithoutAudit() throws Exception {
            when(sessions.sessionExpiry(SID)).thenReturn(Optional.empty());

            mvc.perform(post(BASE + "/logout").cookie(SID_COOKIE))
                    .andExpect(status().isOk());
            verify(sessions, never()).logout(any());
            verify(auditor, never()).loggedOut(any(), any());
        }
    }

    @Nested
    @DisplayName("readCookie tests")
    class ReadCookieTests {

        @Test
        @DisplayName("readCookie returns the named non-blank cookie value")
        void readCookie_WhenCookiePresent_ShouldReturnValue() {
            MockHttpServletRequest request = new MockHttpServletRequest();
            request.setCookies(new Cookie("other", "x"), new Cookie("__Host-HVT_SID", SID));

            assertThat(WebAuthController.readCookie(request, "__Host-HVT_SID")).isEqualTo(SID);
        }

        @Test
        @DisplayName("readCookie returns null when there are no cookies or the value is blank")
        void readCookie_WhenMissingOrBlank_ShouldReturnNull() {
            MockHttpServletRequest none = new MockHttpServletRequest();
            MockHttpServletRequest blank = new MockHttpServletRequest();
            blank.setCookies(new Cookie("__Host-HVT_SID", " "));

            assertThat(WebAuthController.readCookie(none, "__Host-HVT_SID")).isNull();
            assertThat(WebAuthController.readCookie(blank, "__Host-HVT_SID")).isNull();
        }
    }
}
