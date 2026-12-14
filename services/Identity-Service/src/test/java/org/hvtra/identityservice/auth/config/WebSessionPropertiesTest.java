package org.hvtra.identityservice.auth.config;

import org.hvtra.identityservice.auth.AuthTestFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("WebSessionProperties Unit Tests")
class WebSessionPropertiesTest {

    private static final String CSRF_KEY = AuthTestFixtures.CSRF_KEY;

    /** Builds properties overriding only the fields a test cares about. */
    private static WebSessionProperties props(String backchannel, String clientId, String clientSecret,
                                              String encryptionKey, String csrfKeys, Duration idle, Duration absolute) {
        return new WebSessionProperties(true, "https://pos.example.test///", " https://auth.example.test/realms/hvt/ ",
                backchannel, "hvt", clientId, clientSecret, "__Host-HVT_SID", true, encryptionKey,
                Duration.ofMinutes(10), Duration.ofSeconds(60), Duration.ofHours(12), idle, absolute, csrfKeys);
    }

    private static WebSessionProperties valid() {
        return props("http://keycloak.internal:8080/", " hvtra-web ", "test-client-secret", AuthTestFixtures.TEST_KEY,
                CSRF_KEY, Duration.ofMinutes(30), Duration.ofHours(12));
    }

    @Nested
    @DisplayName("constructor tests")
    class ConstructorTests {

        @Test
        @DisplayName("constructor trims trailing slashes, the client id and splits csrf keys on commas")
        void constructor_WhenValuesHaveSpacesAndSlashes_ShouldNormalize() {
            WebSessionProperties properties = props("http://keycloak.internal:8080//", " hvtra-web ", "s",
                    AuthTestFixtures.TEST_KEY, " " + CSRF_KEY + " , ,old-csrf-key-0123456789abcdef012345 ",
                    Duration.ofMinutes(30), Duration.ofHours(12));

            assertThat(properties.getPublicBaseUrl()).isEqualTo("https://pos.example.test");
            assertThat(properties.getPublicIssuer()).isEqualTo("https://auth.example.test/realms/hvt");
            assertThat(properties.getBackchannelBaseUrl()).isEqualTo("http://keycloak.internal:8080");
            assertThat(properties.getClientId()).isEqualTo("hvtra-web");
            assertThat(properties.getCsrfKeys()).containsExactly(CSRF_KEY, "old-csrf-key-0123456789abcdef012345");
        }

        @Test
        @DisplayName("constructor turns null strings into empty values")
        void constructor_WhenNullStrings_ShouldUseEmptyValues() {
            WebSessionProperties properties = new WebSessionProperties(false, null, null, null, "hvt", null, null,
                    "__Host-HVT_SID", true, null, Duration.ofMinutes(10), Duration.ofSeconds(60), Duration.ofHours(12),
                    Duration.ofMinutes(30), Duration.ofHours(12), null);

            assertThat(properties.getPublicBaseUrl()).isEmpty();
            assertThat(properties.getClientId()).isEmpty();
            assertThat(properties.getClientSecret()).isEmpty();
            assertThat(properties.getEncryptionKey()).isEmpty();
            assertThat(properties.getCsrfKeys()).isEmpty();
        }
    }

    @Nested
    @DisplayName("endpoint tests")
    class EndpointTests {

        @Test
        @DisplayName("redirectUri and authorizationEndpoint use the public URLs seen by the browser")
        void endpoints_WhenPublicUrlsSet_ShouldBuildBrowserUrls() {
            assertThat(valid().redirectUri()).isEqualTo("https://pos.example.test/api/auth/callback");
            assertThat(valid().authorizationEndpoint())
                    .isEqualTo("https://auth.example.test/realms/hvt/protocol/openid-connect/auth");
        }

        @Test
        @DisplayName("token, logout and JWKS endpoints use the back-channel Keycloak URL and realm")
        void endpoints_WhenBackchannelSet_ShouldUseBackchannelRealm() {
            WebSessionProperties properties = valid();

            assertThat(properties.tokenEndpoint())
                    .isEqualTo("http://keycloak.internal:8080/realms/hvt/protocol/openid-connect/token");
            assertThat(properties.logoutEndpoint())
                    .isEqualTo("http://keycloak.internal:8080/realms/hvt/protocol/openid-connect/logout");
            assertThat(properties.jwksEndpoint())
                    .isEqualTo("http://keycloak.internal:8080/realms/hvt/protocol/openid-connect/certs");
        }

        @Test
        @DisplayName("back-channel endpoints fall back to the public issuer when idp.url is empty")
        void endpoints_WhenBackchannelEmpty_ShouldFallBackToPublicIssuer() {
            WebSessionProperties properties = props("", "hvtra-web", "s", AuthTestFixtures.TEST_KEY, CSRF_KEY,
                    Duration.ofMinutes(30), Duration.ofHours(12));

            assertThat(properties.tokenEndpoint())
                    .isEqualTo("https://auth.example.test/realms/hvt/protocol/openid-connect/token");
        }
    }

    @Nested
    @DisplayName("missingConfiguration tests")
    class MissingConfigurationTests {

        @Test
        @DisplayName("missingConfiguration returns null when every required value is present")
        void missingConfiguration_WhenComplete_ShouldReturnNull() {
            assertThat(valid().missingConfiguration()).isNull();
        }

        @Test
        @DisplayName("missingConfiguration names the first missing setting without printing secrets")
        void missingConfiguration_WhenValuesMissing_ShouldNameSetting() {
            Duration idle = Duration.ofMinutes(30);
            Duration absolute = Duration.ofHours(12);
            String key = AuthTestFixtures.TEST_KEY;

            assertThat(props("http://kc", " ", "s", key, CSRF_KEY, idle, absolute).missingConfiguration())
                    .isEqualTo("idp.client-id (KEYCLOAK_CLIENT_ID)");
            assertThat(props("http://kc", "hvtra-web", "", key, CSRF_KEY, idle, absolute).missingConfiguration())
                    .isEqualTo("idp.clientSecret (KEYCLOAK_CLIENT_SECRET)");
            assertThat(props("http://kc", "hvtra-web", "s", "", CSRF_KEY, idle, absolute).missingConfiguration())
                    .isEqualTo("hvtra.web-session.encryption-key (SESSION_ENCRYPTION_KEY)");
            assertThat(props("", "hvtra-web", "s", key, CSRF_KEY, idle, absolute).missingConfiguration())
                    .isEqualTo("idp.url (KEYCLOAK_URL)");
            assertThat(props("http://kc", "hvtra-web", "s", key, "", idle, absolute).missingConfiguration())
                    .startsWith("hvtra.web-session.csrf-keys");
        }

        @Test
        @DisplayName("missingConfiguration rejects a 31-character CSRF key and accepts a 32-character one")
        void missingConfiguration_WhenCsrfKeyAtLengthBoundary_ShouldApplyMinimum32() {
            Duration idle = Duration.ofMinutes(30);
            Duration absolute = Duration.ofHours(12);
            String key = AuthTestFixtures.TEST_KEY;

            assertThat(props("http://kc", "hvtra-web", "s", key, "k".repeat(31), idle, absolute).missingConfiguration())
                    .startsWith("hvtra.web-session.csrf-keys");
            assertThat(props("http://kc", "hvtra-web", "s", key, "k".repeat(32), idle, absolute).missingConfiguration())
                    .isNull();
            assertThat(props("http://kc", "hvtra-web", "s", key, "k".repeat(32) + ",short", idle, absolute)
                    .missingConfiguration()).startsWith("hvtra.web-session.csrf-keys");
        }

        @Test
        @DisplayName("missingConfiguration requires idle > 0 and absolute >= idle (equal is allowed)")
        void missingConfiguration_WhenTimeoutsAtBoundary_ShouldValidateOrder() {
            String key = AuthTestFixtures.TEST_KEY;

            assertThat(props("http://kc", "hvtra-web", "s", key, CSRF_KEY, Duration.ZERO, Duration.ofHours(12))
                    .missingConfiguration()).startsWith("hvtra.web-session.idle-timeout/absolute-timeout");
            assertThat(props("http://kc", "hvtra-web", "s", key, CSRF_KEY, Duration.ofMinutes(-1), Duration.ofHours(12))
                    .missingConfiguration()).startsWith("hvtra.web-session.idle-timeout");
            assertThat(props("http://kc", "hvtra-web", "s", key, CSRF_KEY, Duration.ofHours(2), Duration.ofHours(1))
                    .missingConfiguration()).startsWith("hvtra.web-session.idle-timeout");
            assertThat(props("http://kc", "hvtra-web", "s", key, CSRF_KEY, Duration.ofHours(1), Duration.ofHours(1))
                    .missingConfiguration()).isNull();
        }
    }

    @Nested
    @DisplayName("toString tests")
    class ToStringTests {

        @Test
        @DisplayName("toString never prints the client secret, encryption key or CSRF keys")
        void toString_WhenCalled_ShouldNotExposeSecrets() {
            String text = valid().toString();

            assertThat(text).contains("enabled=true", "clientId=hvtra-web")
                    .doesNotContain("test-client-secret")
                    .doesNotContain(AuthTestFixtures.TEST_KEY)
                    .doesNotContain(CSRF_KEY);
        }
    }
}
