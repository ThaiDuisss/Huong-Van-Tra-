package org.hvtra.identityservice.auth.service;

import org.hvtra.identityservice.auth.AuthTestFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("CsrfTokens Unit Tests")
class CsrfTokensTest {

    private static final String SID = "s".repeat(43);
    private static final String NEW_KEY = "new-csrf-key-0123456789abcdef0123456789";

    private final CsrfTokens tokens = new CsrfTokens(List.of(AuthTestFixtures.CSRF_KEY));

    @Nested
    @DisplayName("constructor tests")
    class ConstructorTests {

        @Test
        @DisplayName("constructor rejects an empty or null key list")
        void constructor_WhenNoKeys_ShouldThrowIllegalStateException() {
            assertThatThrownBy(() -> new CsrfTokens(List.of()))
                    .isInstanceOf(IllegalStateException.class).hasMessage("CSRF keys are required");
            assertThatThrownBy(() -> new CsrfTokens(null)).isInstanceOf(IllegalStateException.class);
        }

        @Test
        @DisplayName("constructor copies the key list so later changes to the caller list have no effect")
        void constructor_WhenCallerListChangesLater_ShouldKeepOriginalKeys() {
            List<String> keys = new ArrayList<>(List.of(AuthTestFixtures.CSRF_KEY));
            CsrfTokens copy = new CsrfTokens(keys);
            keys.set(0, NEW_KEY);

            assertThat(copy.issue(SID)).isEqualTo(tokens.issue(SID));
        }
    }

    @Nested
    @DisplayName("issue tests")
    class IssueTests {

        @Test
        @DisplayName("issue returns base64url(HMAC-SHA256(key, sha256hex(SID))), the same value as iam-be and the gateway")
        void issue_WhenFixedSidAndKey_ShouldReturnIamFormulaValue() {
            // Value computed independently (Python hmac/hashlib); Api-Gateway CsrfTokenVerifier checks the same value.
            assertThat(tokens.issue(SID)).isEqualTo("ZTlPAYtq4_BX4lTjHerPUdUUfrk1g5GuSEYjT_zxodk");
        }

        @Test
        @DisplayName("issue signs with the first key only")
        void issue_WhenSeveralKeys_ShouldUseFirstKey() {
            CsrfTokens rotated = new CsrfTokens(List.of(NEW_KEY, AuthTestFixtures.CSRF_KEY));

            assertThat(rotated.issue(SID)).isNotEqualTo(tokens.issue(SID))
                    .isEqualTo(new CsrfTokens(List.of(NEW_KEY)).issue(SID));
        }

        @Test
        @DisplayName("issue gives different tokens for different sessions")
        void issue_WhenDifferentSessions_ShouldReturnDifferentTokens() {
            assertThat(tokens.issue(SID)).isNotEqualTo(tokens.issue("t".repeat(43)));
        }
    }

    @Nested
    @DisplayName("verify tests")
    class VerifyTests {

        @Test
        @DisplayName("verify accepts the token issued for the same session, also with surrounding spaces")
        void verify_WhenTokenOfSameSession_ShouldReturnTrue() {
            String token = tokens.issue(SID);

            assertThat(tokens.verify(SID, token)).isTrue();
            assertThat(tokens.verify(SID, " " + token + " ")).isTrue();
        }

        @Test
        @DisplayName("verify still accepts a token of the old key while it stays in the rotation list")
        void verify_WhenOldKeyStillListed_ShouldReturnTrue() {
            CsrfTokens rotated = new CsrfTokens(List.of(NEW_KEY, AuthTestFixtures.CSRF_KEY));

            assertThat(rotated.verify(SID, tokens.issue(SID))).isTrue();
        }

        @Test
        @DisplayName("verify rejects a token of another session, a forged token and a token of a removed key")
        void verify_WhenTokenDoesNotMatch_ShouldReturnFalse() {
            assertThat(tokens.verify("t".repeat(43), tokens.issue(SID))).isFalse();
            assertThat(tokens.verify(SID, "forged")).isFalse();
            assertThat(new CsrfTokens(List.of(NEW_KEY)).verify(SID, tokens.issue(SID))).isFalse();
        }

        @Test
        @DisplayName("verify rejects a null session, a null token and a blank token")
        void verify_WhenNullOrBlank_ShouldReturnFalse() {
            assertThat(tokens.verify(null, tokens.issue(SID))).isFalse();
            assertThat(tokens.verify(SID, null)).isFalse();
            assertThat(tokens.verify(SID, "   ")).isFalse();
        }
    }
}
