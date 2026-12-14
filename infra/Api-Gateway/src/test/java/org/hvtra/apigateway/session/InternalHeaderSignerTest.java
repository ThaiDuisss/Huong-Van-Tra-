package org.hvtra.apigateway.session;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("InternalHeaderSigner Unit Tests")
class InternalHeaderSignerTest {

    @Nested
    @DisplayName("hmacHex tests")
    class HmacHexTests {

        @Test
        @DisplayName("hmacHex returns the RFC 4231 HMAC-SHA256 test vector as lowercase hex")
        void hmacHex_WhenRfcVector_ShouldMatchKnownDigest() {
            assertThat(InternalHeaderSigner.hmacHex("Jefe", "what do ya want for nothing?"))
                    .isEqualTo("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843");
        }

        @Test
        @DisplayName("hmacHex signs an empty payload with a 64-character digest")
        void hmacHex_WhenEmptyPayload_ShouldReturn64HexChars() {
            assertThat(InternalHeaderSigner.hmacHex("test-internal-secret", "")).matches("^[0-9a-f]{64}$");
        }

        @Test
        @DisplayName("hmacHex fails with IllegalStateException when the secret is empty")
        void hmacHex_WhenSecretEmpty_ShouldThrowIllegalStateException() {
            assertThatThrownBy(() -> InternalHeaderSigner.hmacHex("", "payload"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Cannot sign internal request context");
        }
    }

    @Nested
    @DisplayName("signContext tests")
    class SignContextTests {

        @Test
        @DisplayName("signContext signs userId, roles, correlationId and Authorization joined by newlines")
        void signContext_WhenGatewayIdentity_ShouldMatchRelayFormula() {
            String correlationId = "7c9e6679-7425-40de-944b-e07fc1f90ae7";

            assertThat(InternalHeaderSigner.signContext("k", "u", "r", "c", "a"))
                    .isEqualTo(InternalHeaderSigner.hmacHex("k", "u\nr\nc\na"));
            assertThat(InternalHeaderSigner.signContext("test-internal-secret", "service:api-gateway", "SYSTEM",
                    correlationId, "Bearer service:api-gateway"))
                    .isEqualTo(InternalHeaderSigner.hmacHex("test-internal-secret",
                            "service:api-gateway\nSYSTEM\n" + correlationId + "\nBearer service:api-gateway"));
        }

        @Test
        @DisplayName("signContext changes when any signed field changes (tampered roles)")
        void signContext_WhenRolesTampered_ShouldDiffer() {
            String original = InternalHeaderSigner.signContext("test-internal-secret", "service:api-gateway", "SYSTEM",
                    "req-1", "Bearer service:api-gateway");
            String tampered = InternalHeaderSigner.signContext("test-internal-secret", "service:api-gateway", "ADMIN",
                    "req-1", "Bearer service:api-gateway");

            assertThat(tampered).isNotEqualTo(original);
        }
    }
}
