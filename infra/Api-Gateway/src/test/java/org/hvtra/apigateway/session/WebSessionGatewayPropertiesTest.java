package org.hvtra.apigateway.session;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("WebSessionGatewayProperties Unit Tests")
class WebSessionGatewayPropertiesTest {

    private static final String KEY = "test-csrf-key-0123456789abcdef0123456789";

    private static WebSessionGatewayProperties properties(boolean enabled, String identityUrl, String origins, String keys) {
        return new WebSessionGatewayProperties(enabled, "__Host-HVT_SID", identityUrl, origins,
                Duration.ofSeconds(30), Duration.ofSeconds(3), keys);
    }

    @Nested
    @DisplayName("constructor tests")
    class ConstructorTests {

        @Test
        @DisplayName("constructor trims the identity URL, origins and CSRF keys and drops empty/duplicate entries")
        void constructor_WhenListsHaveSpacesAndDuplicates_ShouldNormalize() {
            WebSessionGatewayProperties properties = properties(true, "http://identity-service:8183//",
                    " https://pos.hvtra.id.vn , ,https://pos.hvtra.id.vn,http://localhost:*",
                    " " + KEY + " ,, new-csrf-key-0123456789abcdef0123456789");

            assertThat(properties.getIdentityUrl()).isEqualTo("http://identity-service:8183");
            assertThat(properties.getAllowedOrigins()).containsExactly("https://pos.hvtra.id.vn", "http://localhost:*");
            assertThat(properties.getCsrfKeys()).containsExactly(KEY, "new-csrf-key-0123456789abcdef0123456789");
            assertThat(properties.isEnabled()).isTrue();
            assertThat(properties.getCookieName()).isEqualTo("__Host-HVT_SID");
        }

        @Test
        @DisplayName("constructor fails fast when enabled without WEB_CSRF_KEYS")
        void constructor_WhenEnabledWithoutCsrfKeys_ShouldThrowIllegalStateException() {
            assertThatThrownBy(() -> properties(true, "http://identity", "https://pos.example.test", ""))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("security.web-session.enabled=true requires WEB_CSRF_KEYS (each key >= 32 characters)");
        }

        @Test
        @DisplayName("constructor rejects a 31-character CSRF key and accepts a 32-character one (boundary)")
        void constructor_WhenCsrfKeyLengthAtBoundary_ShouldEnforceMinimum() {
            assertThatThrownBy(() -> properties(true, "http://identity", "https://pos.example.test", "k".repeat(31)))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(properties(true, "http://identity", "https://pos.example.test", "k".repeat(32)).getCsrfKeys())
                    .containsExactly("k".repeat(32));
        }

        @Test
        @DisplayName("constructor rejects the list when any rotated key is too short")
        void constructor_WhenOneOfKeysTooShort_ShouldThrowIllegalStateException() {
            assertThatThrownBy(() -> properties(true, "http://identity", "https://pos.example.test", KEY + ",short"))
                    .isInstanceOf(IllegalStateException.class);
        }

        @Test
        @DisplayName("constructor accepts missing keys and null lists while disabled")
        void constructor_WhenDisabledWithoutKeys_ShouldStartWithEmptyLists() {
            WebSessionGatewayProperties properties = properties(false, null, null, null);

            assertThat(properties.isEnabled()).isFalse();
            assertThat(properties.getIdentityUrl()).isEmpty();
            assertThat(properties.getAllowedOrigins()).isEqualTo(List.of());
            assertThat(properties.getCsrfKeys()).isEqualTo(List.of());
        }
    }

    @Nested
    @DisplayName("isAllowedOrigin tests")
    class IsAllowedOriginTests {

        private final WebSessionGatewayProperties properties =
                properties(true, "http://identity", "http://localhost:*, https://pos.example.test", KEY);

        @Test
        @DisplayName("isAllowedOrigin matches exact origins case-insensitively and ignores a trailing slash")
        void isAllowedOrigin_WhenExactOrigin_ShouldReturnTrue() {
            assertThat(properties.isAllowedOrigin("https://pos.example.test")).isTrue();
            assertThat(properties.isAllowedOrigin("https://pos.example.test/")).isTrue();
            assertThat(properties.isAllowedOrigin("HTTPS://POS.EXAMPLE.TEST")).isTrue();
        }

        @Test
        @DisplayName("isAllowedOrigin matches a port wildcard only for 1 to 5 digit ports")
        void isAllowedOrigin_WhenPortWildcard_ShouldMatchDigitsOnly() {
            assertThat(properties.isAllowedOrigin("http://localhost:5173")).isTrue();
            assertThat(properties.isAllowedOrigin("http://localhost:1")).isTrue();
            assertThat(properties.isAllowedOrigin("http://localhost:65535")).isTrue();
            assertThat(properties.isAllowedOrigin("http://localhost:123456")).isFalse();
            assertThat(properties.isAllowedOrigin("http://localhost:")).isFalse();
            assertThat(properties.isAllowedOrigin("http://localhost")).isFalse();
        }

        @Test
        @DisplayName("isAllowedOrigin rejects look-alike hosts and null")
        void isAllowedOrigin_WhenLookAlikeOrNull_ShouldReturnFalse() {
            assertThat(properties.isAllowedOrigin("http://localhost:5173.evil.test")).isFalse();
            assertThat(properties.isAllowedOrigin("https://pos.example.test.evil")).isFalse();
            assertThat(properties.isAllowedOrigin("http://pos.example.test")).isFalse();
            assertThat(properties.isAllowedOrigin(null)).isFalse();
        }
    }
}
