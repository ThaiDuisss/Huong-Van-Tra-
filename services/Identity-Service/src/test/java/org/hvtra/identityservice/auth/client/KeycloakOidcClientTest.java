package org.hvtra.identityservice.auth.client;

import org.hvtra.identityservice.auth.AuthTestFixtures;
import org.hvtra.identityservice.auth.model.WebSessionModels.OidcTokenSet;
import org.hvtra.identityservice.auth.service.WebSessionException;
import org.hvtra.identityservice.auth.service.WebSessionException.Reason;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.net.ConnectException;
import java.net.SocketTimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.ExpectedCount.never;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@DisplayName("KeycloakOidcClient Unit Tests")
class KeycloakOidcClientTest {

    private static final String REALM = "http://keycloak.internal:8080/realms/hvt/protocol/openid-connect";
    private static final String TOKEN_URL = REALM + "/token";
    private static final String LOGOUT_URL = REALM + "/logout";
    private static final String TOKEN_BODY = "{\"access_token\":\"access-1\",\"refresh_token\":\"refresh-1\","
            + "\"id_token\":\"id-1\",\"expires_in\":300,\"refresh_expires_in\":1800,\"token_type\":\"Bearer\"}";

    private MockRestServiceServer server;
    private KeycloakOidcClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new KeycloakOidcClient(builder.build(), AuthTestFixtures.enabledProperties());
    }

    private static Reason reasonOf(Throwable ex) {
        return ((WebSessionException) ex).reason();
    }

    @Nested
    @DisplayName("exchangeCode tests")
    class ExchangeCodeTests {

        @Test
        @DisplayName("exchangeCode posts the authorization_code grant with PKCE verifier and redirect URI")
        void exchangeCode_WhenKeycloakAccepts_ShouldReturnTokenSet() {
            server.expect(requestTo(TOKEN_URL))
                    .andExpect(method(HttpMethod.POST))
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED))
                    .andExpect(content().string(allOf(
                            containsString("grant_type=authorization_code"),
                            containsString("code=code-1"),
                            containsString("code_verifier=verifier-1"),
                            containsString("client_id=hvtra-web"),
                            containsString("client_secret=test-client-secret"),
                            containsString("redirect_uri=https%3A%2F%2Fpos.example.test%2Fapi%2Fauth%2Fcallback"))))
                    .andRespond(withSuccess(TOKEN_BODY, MediaType.APPLICATION_JSON));

            OidcTokenSet tokens = client.exchangeCode("code-1", "verifier-1");

            assertThat(tokens).isEqualTo(new OidcTokenSet("access-1", "refresh-1", "id-1", 300, 1800));
            assertThat(tokens.toString()).doesNotContain("access-1").doesNotContain("refresh-1");
            server.verify();
        }

        @Test
        @DisplayName("exchangeCode maps a 400 invalid_grant to INVALID_LOGIN with only the OAuth error code")
        void exchangeCode_WhenKeycloakRejects_ShouldThrowInvalidLogin() {
            server.expect(requestTo(TOKEN_URL)).andRespond(withStatus(HttpStatus.BAD_REQUEST)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"error\":\"invalid_grant\",\"error_description\":\"Code not valid for user lan\"}"));

            assertThatThrownBy(() -> client.exchangeCode("used-code", "verifier-1"))
                    .isInstanceOf(WebSessionException.class)
                    .hasMessage("Keycloak rejected authorization_code: invalid_grant")
                    .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.INVALID_LOGIN));
        }

        @Test
        @DisplayName("exchangeCode reports unknown when the error body has no OAuth error field")
        void exchangeCode_WhenErrorBodyNotOauth_ShouldUseUnknownCode() {
            server.expect(requestTo(TOKEN_URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("Unauthorized"));

            assertThatThrownBy(() -> client.exchangeCode("code-1", "verifier-1"))
                    .hasMessage("Keycloak rejected authorization_code: unknown");
        }

        @Test
        @DisplayName("exchangeCode reports unknown when the OAuth error code is longer than 64 characters")
        void exchangeCode_WhenErrorCodeTooLong_ShouldUseUnknownCode() {
            server.expect(requestTo(TOKEN_URL)).andRespond(withStatus(HttpStatus.BAD_REQUEST)
                    .body("{\"error\":\"" + "x".repeat(65) + "\"}"));

            assertThatThrownBy(() -> client.exchangeCode("code-1", "verifier-1"))
                    .hasMessage("Keycloak rejected authorization_code: unknown");
        }

        @Test
        @DisplayName("exchangeCode maps a 503 from Keycloak to UNAVAILABLE")
        void exchangeCode_WhenKeycloak5xx_ShouldThrowUnavailable() {
            server.expect(requestTo(TOKEN_URL)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

            assertThatThrownBy(() -> client.exchangeCode("code-1", "verifier-1"))
                    .hasMessage("Keycloak token endpoint returned 503")
                    .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.UNAVAILABLE));
        }

        @Test
        @DisplayName("exchangeCode maps a connection failure to UNAVAILABLE")
        void exchangeCode_WhenUnreachable_ShouldThrowUnavailable() {
            server.expect(requestTo(TOKEN_URL)).andRespond(withException(new ConnectException("refused")));

            assertThatThrownBy(() -> client.exchangeCode("code-1", "verifier-1"))
                    .hasMessage("Keycloak token endpoint unreachable")
                    .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.UNAVAILABLE));
        }

        @Test
        @DisplayName("exchangeCode rejects a 200 response without access_token")
        void exchangeCode_WhenNoAccessToken_ShouldThrowUnavailable() {
            server.expect(requestTo(TOKEN_URL)).andRespond(withSuccess("{\"token_type\":\"Bearer\"}", MediaType.APPLICATION_JSON));

            assertThatThrownBy(() -> client.exchangeCode("code-1", "verifier-1"))
                    .hasMessage("Keycloak token response has no access_token")
                    .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.UNAVAILABLE));
        }

        @Test
        @DisplayName("exchangeCode defaults expires_in to 60 s and refresh_expires_in to 0 when absent")
        void exchangeCode_WhenExpiryFieldsMissing_ShouldUseDefaults() {
            server.expect(requestTo(TOKEN_URL)).andRespond(withSuccess("{\"access_token\":\"access-1\"}", MediaType.APPLICATION_JSON));

            assertThat(client.exchangeCode("code-1", "verifier-1"))
                    .isEqualTo(new OidcTokenSet("access-1", null, null, 60, 0));
        }
    }

    @Nested
    @DisplayName("refresh tests")
    class RefreshTests {

        @Test
        @DisplayName("refresh posts the refresh_token grant and returns the rotated tokens")
        void refresh_WhenKeycloakAccepts_ShouldReturnTokenSet() {
            server.expect(requestTo(TOKEN_URL))
                    .andExpect(content().string(allOf(containsString("grant_type=refresh_token"),
                            containsString("refresh_token=refresh-1"))))
                    .andRespond(withSuccess(TOKEN_BODY, MediaType.APPLICATION_JSON));

            assertThat(client.refresh("refresh-1").accessToken()).isEqualTo("access-1");
            server.verify();
        }

        @Test
        @DisplayName("refresh maps a 400 invalid_grant to SESSION_EXPIRED (SSO session ended)")
        void refresh_WhenKeycloakRejects_ShouldThrowSessionExpired() {
            server.expect(requestTo(TOKEN_URL)).andRespond(withStatus(HttpStatus.BAD_REQUEST)
                    .body("{\"error\" : \"invalid_grant\",\"error_description\":\"Session not active\"}"));

            assertThatThrownBy(() -> client.refresh("refresh-1"))
                    .hasMessage("Keycloak rejected refresh_token: invalid_grant")
                    .satisfies(ex -> assertThat(reasonOf(ex)).isEqualTo(Reason.SESSION_EXPIRED));
        }
    }

    @Nested
    @DisplayName("logout tests")
    class LogoutTests {

        @Test
        @DisplayName("logout posts the refresh token to the Keycloak logout endpoint")
        void logout_WhenRefreshTokenPresent_ShouldCallLogoutEndpoint() {
            server.expect(requestTo(LOGOUT_URL))
                    .andExpect(method(HttpMethod.POST))
                    .andExpect(content().string(allOf(containsString("refresh_token=refresh-1"),
                            containsString("client_id=hvtra-web"))))
                    .andRespond(withStatus(HttpStatus.NO_CONTENT));

            client.logout("refresh-1");

            server.verify();
        }

        @Test
        @DisplayName("logout skips the call for a null or blank refresh token")
        void logout_WhenRefreshTokenBlank_ShouldNotCallKeycloak() {
            server.expect(never(), requestTo(LOGOUT_URL));

            client.logout(null);
            client.logout("  ");

            server.verify();
        }

        @Test
        @DisplayName("logout only logs a warning when Keycloak fails")
        void logout_WhenKeycloakFails_ShouldNotThrow() {
            server.expect(requestTo(LOGOUT_URL)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

            assertThatCode(() -> client.logout("refresh-1")).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("logout only logs a warning when Keycloak is unreachable")
        void logout_WhenUnreachable_ShouldNotThrow() {
            server.expect(requestTo(LOGOUT_URL)).andRespond(withException(new SocketTimeoutException("timeout")));

            assertThatCode(() -> client.logout("refresh-1")).doesNotThrowAnyException();
        }
    }
}
