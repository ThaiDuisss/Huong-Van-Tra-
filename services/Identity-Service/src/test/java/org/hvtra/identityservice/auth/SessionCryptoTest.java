package org.hvtra.identityservice.auth;

import org.hvtra.identityservice.auth.service.SessionCrypto;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("SessionCrypto Unit Tests")
class SessionCryptoTest {

    private static final String REFRESH_TOKEN = "eyJhbGciOiJIUzI1NiJ9.refresh-token-value.c2ln";

    private final SessionCrypto crypto = new SessionCrypto(AuthTestFixtures.TEST_KEY);

    @Nested
    @DisplayName("constructor tests")
    class ConstructorTests {

        @Test
        @DisplayName("constructor accepts a 32-byte base64 key surrounded by spaces")
        void constructor_WhenKeyIs32BytesWithSpaces_ShouldCreateCrypto() {
            SessionCrypto padded = new SessionCrypto("  " + AuthTestFixtures.TEST_KEY + "  ");

            assertThat(padded.decrypt(crypto.encrypt(REFRESH_TOKEN))).isEqualTo(REFRESH_TOKEN);
        }

        @Test
        @DisplayName("constructor rejects a 16-byte key with the actual length in the message")
        void constructor_WhenKeyIs16Bytes_ShouldThrowIllegalStateException() {
            String shortKey = Base64.getEncoder().encodeToString(new byte[16]);

            assertThatThrownBy(() -> new SessionCrypto(shortKey))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("SESSION_ENCRYPTION_KEY")
                    .hasMessageEndingWith("16");
        }

        @Test
        @DisplayName("constructor rejects a value that is not base64")
        void constructor_WhenKeyIsNotBase64_ShouldThrowIllegalStateException() {
            assertThatThrownBy(() -> new SessionCrypto("not base64 !")).isInstanceOf(IllegalStateException.class);
        }

        @Test
        @DisplayName("constructor rejects a null key as a zero-length key")
        void constructor_WhenKeyIsNull_ShouldThrowIllegalStateException() {
            assertThatThrownBy(() -> new SessionCrypto(null))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageEndingWith("0");
        }
    }

    @Nested
    @DisplayName("encrypt tests")
    class EncryptTests {

        @Test
        @DisplayName("encrypt uses a random IV so the same plain text gives different cipher texts")
        void encrypt_WhenSamePlainTextTwice_ShouldReturnDifferentCipherTexts() {
            String first = crypto.encrypt(REFRESH_TOKEN);
            String second = crypto.encrypt(REFRESH_TOKEN);

            assertThat(first).isNotEqualTo(second).doesNotContain(REFRESH_TOKEN);
            assertThat(crypto.decrypt(first)).isEqualTo(REFRESH_TOKEN);
            assertThat(crypto.decrypt(second)).isEqualTo(REFRESH_TOKEN);
        }

        @Test
        @DisplayName("encrypt returns null for a null plain text")
        void encrypt_WhenPlainTextIsNull_ShouldReturnNull() {
            assertThat(crypto.encrypt(null)).isNull();
        }

        @Test
        @DisplayName("encrypt of an empty string round-trips to an empty string")
        void encrypt_WhenPlainTextIsEmpty_ShouldRoundTrip() {
            assertThat(crypto.decrypt(crypto.encrypt(""))).isEmpty();
        }
    }

    @Nested
    @DisplayName("decrypt tests")
    class DecryptTests {

        @Test
        @DisplayName("decrypt rejects a cipher text whose last byte was flipped (GCM tag check)")
        void decrypt_WhenCipherTextTampered_ShouldThrowIllegalStateException() {
            byte[] raw = Base64.getDecoder().decode(crypto.encrypt("value"));
            raw[raw.length - 1] ^= 0x01;

            assertThatThrownBy(() -> crypto.decrypt(Base64.getEncoder().encodeToString(raw)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Cannot decrypt session secret");
        }

        @Test
        @DisplayName("decrypt rejects a cipher text encrypted with another key")
        void decrypt_WhenEncryptedWithAnotherKey_ShouldThrowIllegalStateException() {
            byte[] otherKey = new byte[32];
            otherKey[0] = 1;
            String foreign = new SessionCrypto(Base64.getEncoder().encodeToString(otherKey)).encrypt(REFRESH_TOKEN);

            assertThatThrownBy(() -> crypto.decrypt(foreign)).isInstanceOf(IllegalStateException.class);
        }

        @Test
        @DisplayName("decrypt rejects a value no longer than the 12-byte IV")
        void decrypt_WhenValueIsOnlyTheIv_ShouldThrowIllegalStateException() {
            String ivOnly = Base64.getEncoder().encodeToString(new byte[12]);

            assertThatThrownBy(() -> crypto.decrypt(ivOnly))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Encrypted session secret is malformed");
        }

        @Test
        @DisplayName("decrypt rejects a value that is not base64")
        void decrypt_WhenValueIsNotBase64_ShouldThrowIllegalStateException() {
            assertThatThrownBy(() -> crypto.decrypt("%%%not-base64%%%"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Cannot decrypt session secret");
        }

        @Test
        @DisplayName("decrypt returns null for a null value")
        void decrypt_WhenValueIsNull_ShouldReturnNull() {
            assertThat(crypto.decrypt(null)).isNull();
        }
    }

    @Nested
    @DisplayName("randomToken tests")
    class RandomTokenTests {

        @Test
        @DisplayName("randomToken(32) returns 43 base64url characters without padding")
        void randomToken_When32Bytes_ShouldReturn43UrlSafeCharacters() {
            assertThat(SessionCrypto.randomToken(32)).matches("^[A-Za-z0-9_-]{43}$");
            assertThat(SessionCrypto.randomToken(32)).isNotEqualTo(SessionCrypto.randomToken(32));
        }

        @Test
        @DisplayName("randomToken(0) returns an empty string")
        void randomToken_WhenZeroBytes_ShouldReturnEmptyString() {
            assertThat(SessionCrypto.randomToken(0)).isEmpty();
        }
    }

    @Nested
    @DisplayName("sha256Hex tests")
    class Sha256HexTests {

        @Test
        @DisplayName("sha256Hex returns the known 64-character digest of \"abc\"")
        void sha256Hex_WhenValueIsAbc_ShouldReturnKnownDigest() {
            assertThat(SessionCrypto.sha256Hex("abc"))
                    .hasSize(64)
                    .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        }
    }

    @Nested
    @DisplayName("pkceChallenge tests")
    class PkceChallengeTests {

        @Test
        @DisplayName("pkceChallenge matches the RFC 7636 appendix B example")
        void pkceChallenge_WhenRfcVerifier_ShouldReturnRfcChallenge() {
            assertThat(SessionCrypto.pkceChallenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
                    .isEqualTo("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM");
        }
    }

    @Nested
    @DisplayName("constantTimeEquals tests")
    class ConstantTimeEqualsTests {

        @Test
        @DisplayName("constantTimeEquals is true for identical values")
        void constantTimeEquals_WhenValuesEqual_ShouldReturnTrue() {
            assertThat(SessionCrypto.constantTimeEquals("a", "a")).isTrue();
        }

        @Test
        @DisplayName("constantTimeEquals is false for different values or a null side")
        void constantTimeEquals_WhenDifferentOrNull_ShouldReturnFalse() {
            assertThat(SessionCrypto.constantTimeEquals("a", "b")).isFalse();
            assertThat(SessionCrypto.constantTimeEquals("a", null)).isFalse();
            assertThat(SessionCrypto.constantTimeEquals(null, null)).isFalse();
        }
    }
}
