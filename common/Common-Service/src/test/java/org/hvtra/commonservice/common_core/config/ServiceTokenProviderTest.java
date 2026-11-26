package org.hvtra.commonservice.common_core.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@DisplayName("ServiceTokenProvider Unit Tests")
class ServiceTokenProviderTest {

    private static final String TOKEN_URI = "https://auth.hvtra.id.vn/realms/hvt/protocol/openid-connect/token";
    private static final String CLIENT_ID = "order-service";
    private static final String CLIENT_SECRET = "s3cr3t-order-service";

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-11-25T08:00:00Z"));
    private final Clock clock = new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    };

    @Nested
    @DisplayName("isConfigured tests")
    class IsConfiguredTests {

        @Test
        @DisplayName("isConfigured is true when token URI, client id and secret are all set")
        void isConfigured_WhenAllCredentialsSet_ShouldReturnTrue() {
            assertTrue(provider(TOKEN_URI, CLIENT_ID, CLIENT_SECRET).isConfigured());
        }

        @Test
        @DisplayName("isConfigured is false when the client secret is empty")
        void isConfigured_WhenSecretEmpty_ShouldReturnFalse() {
            assertFalse(provider(TOKEN_URI, CLIENT_ID, "").isConfigured());
        }

        @Test
        @DisplayName("isConfigured is false when the token URI or client id is blank or null")
        void isConfigured_WhenTokenUriOrClientIdBlank_ShouldReturnFalse() {
            assertFalse(provider("  ", CLIENT_ID, CLIENT_SECRET).isConfigured());
            assertFalse(provider(TOKEN_URI, null, CLIENT_SECRET).isConfigured());
        }
    }

    @Nested
    @DisplayName("clientId tests")
    class ClientIdTests {

        @Test
        @DisplayName("clientId returns the configured Keycloak client id")
        void clientId_WhenCreated_ShouldReturnConfiguredClientId() {
            assertEquals(CLIENT_ID, provider(TOKEN_URI, CLIENT_ID, CLIENT_SECRET).clientId());
        }
    }

    @Nested
    @DisplayName("getToken tests")
    class GetTokenTests {

        @Test
        @DisplayName("getToken requests a client_credentials token and caches it until 30 seconds before expiry")
        void getToken_WhenCalledRepeatedly_ShouldCacheUntilRefreshSkew() {
            server.expect(once(), requestTo(TOKEN_URI))
                    .andExpect(method(HttpMethod.POST))
                    .andExpect(content().formDataContains(Map.of(
                            "grant_type", "client_credentials",
                            "client_id", CLIENT_ID,
                            "client_secret", CLIENT_SECRET)))
                    .andRespond(withSuccess("{\"access_token\":\"token-1\",\"expires_in\":300}",
                            MediaType.APPLICATION_JSON));
            server.expect(once(), requestTo(TOKEN_URI))
                    .andRespond(withSuccess("{\"access_token\":\"token-2\",\"expires_in\":300}",
                            MediaType.APPLICATION_JSON));
            ServiceTokenProvider provider = provider(TOKEN_URI, CLIENT_ID, CLIENT_SECRET);

            assertEquals("token-1", provider.getToken());
            now.set(now.get().plusSeconds(269));
            assertEquals("token-1", provider.getToken());
            now.set(now.get().plusSeconds(1));
            assertEquals("token-2", provider.getToken());
            server.verify();
        }

        @Test
        @DisplayName("getToken uses a 60 second lifetime when expires_in is missing")
        void getToken_WhenExpiresInMissing_ShouldUseSixtySecondLifetime() {
            server.expect(once(), requestTo(TOKEN_URI))
                    .andRespond(withSuccess("{\"access_token\":\"token-1\"}", MediaType.APPLICATION_JSON));
            server.expect(once(), requestTo(TOKEN_URI))
                    .andRespond(withSuccess("{\"access_token\":\"token-2\"}", MediaType.APPLICATION_JSON));
            ServiceTokenProvider provider = provider(TOKEN_URI, CLIENT_ID, CLIENT_SECRET);

            assertEquals("token-1", provider.getToken());
            now.set(now.get().plusSeconds(29));
            assertEquals("token-1", provider.getToken());
            now.set(now.get().plusSeconds(1));
            assertEquals("token-2", provider.getToken());
            server.verify();
        }

        @Test
        @DisplayName("getToken throws IllegalStateException when the token endpoint fails")
        void getToken_WhenTokenEndpointFails_ShouldThrowIllegalStateException() {
            server.expect(once(), requestTo(TOKEN_URI)).andRespond(withServerError());

            IllegalStateException ex = assertThrows(IllegalStateException.class,
                    () -> provider(TOKEN_URI, CLIENT_ID, CLIENT_SECRET).getToken());

            assertEquals("Cannot obtain service token for client order-service", ex.getMessage());
        }

        @Test
        @DisplayName("getToken throws IllegalStateException when the response has no access_token")
        void getToken_WhenResponseHasNoAccessToken_ShouldThrowIllegalStateException() {
            server.expect(once(), requestTo(TOKEN_URI))
                    .andRespond(withSuccess("{\"expires_in\":300}", MediaType.APPLICATION_JSON));

            IllegalStateException ex = assertThrows(IllegalStateException.class,
                    () -> provider(TOKEN_URI, CLIENT_ID, CLIENT_SECRET).getToken());

            assertEquals("Token endpoint returned no access_token for client order-service", ex.getMessage());
        }

        @Test
        @DisplayName("getToken throws IllegalStateException without calling Keycloak when credentials are missing")
        void getToken_WhenNotConfigured_ShouldThrowIllegalStateException() {
            ServiceTokenProvider provider = provider(TOKEN_URI, CLIENT_ID, "");

            IllegalStateException ex = assertThrows(IllegalStateException.class, provider::getToken);

            assertEquals("Service client credentials are not configured", ex.getMessage());
            server.verify();
        }
    }

    private ServiceTokenProvider provider(String tokenUri, String clientId, String secret) {
        return new ServiceTokenProvider(tokenUri, clientId, secret, builder.build(), clock);
    }
}
