package org.hvtra.apigateway.session;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("CsrfTokenVerifier Unit Tests")
class CsrfTokenVerifierTest {

    private static final String KEY = "test-csrf-key-0123456789abcdef0123456789";
    private static final String NEW_KEY = "new-csrf-key-0123456789abcdef0123456789";
    private static final String SID = "s".repeat(43);
    /** Computed independently with Python hmac + hashlib; Identity-Service (CsrfTokens) checks the same value. */
    static final String EXPECTED_CSRF_FOR_FIXTURE = "ZTlPAYtq4_BX4lTjHerPUdUUfrk1g5GuSEYjT_zxodk";

    @Nested
    @DisplayName("compute tests")
    class ComputeTests {

        @Test
        @DisplayName("compute returns base64url(HMAC-SHA256(key, sha256hex(SID))) shared with Identity and iam-be")
        void compute_WhenFixtureKeyAndSid_ShouldMatchCrossServiceValue() {
            assertThat(CsrfTokenVerifier.compute(KEY, SID)).isEqualTo(EXPECTED_CSRF_FOR_FIXTURE);
        }

        @Test
        @DisplayName("compute produces a 43-character unpadded base64url token that differs per session")
        void compute_WhenDifferentSessions_ShouldDiffer() {
            String first = CsrfTokenVerifier.compute(KEY, SID);
            String second = CsrfTokenVerifier.compute(KEY, "o".repeat(43));

            assertThat(first).matches("^[A-Za-z0-9_-]{43}$");
            assertThat(second).isNotEqualTo(first);
        }
    }

    @Nested
    @DisplayName("verify tests")
    class VerifyTests {

        @Test
        @DisplayName("verify accepts the token of the same session")
        void verify_WhenTokenMatchesSession_ShouldReturnTrue() {
            assertThat(new CsrfTokenVerifier(List.of(KEY)).verify(SID, EXPECTED_CSRF_FOR_FIXTURE)).isTrue();
        }

        @Test
        @DisplayName("verify trims surrounding whitespace of the presented token")
        void verify_WhenTokenHasWhitespace_ShouldReturnTrue() {
            assertThat(new CsrfTokenVerifier(List.of(KEY)).verify(SID, "  " + EXPECTED_CSRF_FOR_FIXTURE + " ")).isTrue();
        }

        @Test
        @DisplayName("verify accepts tokens issued with an older key still in the rotation list")
        void verify_WhenKeyRotated_ShouldAcceptOldAndNewTokens() {
            CsrfTokenVerifier verifier = new CsrfTokenVerifier(List.of(NEW_KEY, KEY));

            assertThat(verifier.verify(SID, EXPECTED_CSRF_FOR_FIXTURE)).isTrue();
            assertThat(verifier.verify(SID, CsrfTokenVerifier.compute(NEW_KEY, SID))).isTrue();
        }

        @Test
        @DisplayName("verify rejects a token after its key was removed from the list")
        void verify_WhenKeyRetired_ShouldReturnFalse() {
            assertThat(new CsrfTokenVerifier(List.of(NEW_KEY)).verify(SID, EXPECTED_CSRF_FOR_FIXTURE)).isFalse();
        }

        @Test
        @DisplayName("verify rejects a token of another session and a forged value")
        void verify_WhenTokenOfAnotherSessionOrForged_ShouldReturnFalse() {
            CsrfTokenVerifier verifier = new CsrfTokenVerifier(List.of(KEY));

            assertThat(verifier.verify(SID, CsrfTokenVerifier.compute(KEY, "o".repeat(43)))).isFalse();
            assertThat(verifier.verify(SID, "forged")).isFalse();
        }

        @Test
        @DisplayName("verify rejects null session, null/blank token and an empty key list")
        void verify_WhenMissingInputOrNoKeys_ShouldReturnFalse() {
            CsrfTokenVerifier verifier = new CsrfTokenVerifier(List.of(KEY));

            assertThat(verifier.verify(null, EXPECTED_CSRF_FOR_FIXTURE)).isFalse();
            assertThat(verifier.verify(SID, null)).isFalse();
            assertThat(verifier.verify(SID, "   ")).isFalse();
            assertThat(new CsrfTokenVerifier(List.of()).verify(SID, EXPECTED_CSRF_FOR_FIXTURE)).isFalse();
        }
    }
}
