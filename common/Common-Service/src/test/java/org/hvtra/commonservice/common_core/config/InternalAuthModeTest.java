package org.hvtra.commonservice.common_core.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("InternalAuthMode Unit Tests")
class InternalAuthModeTest {

    @Nested
    @DisplayName("from tests")
    class FromTests {

        @Test
        @DisplayName("from parses a mode name case-insensitively and ignores surrounding spaces")
        void from_WhenNameHasMixedCaseAndSpaces_ShouldReturnMatchingMode() {
            assertEquals(InternalAuthMode.STRICT, InternalAuthMode.from("strict"));
            assertEquals(InternalAuthMode.DUAL, InternalAuthMode.from("Dual"));
            assertEquals(InternalAuthMode.HMAC, InternalAuthMode.from("  HMAC  "));
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   "})
        @DisplayName("from defaults to STRICT when the property is missing or blank")
        void from_WhenValueIsNullOrBlank_ShouldReturnStrict(String raw) {
            assertEquals(InternalAuthMode.STRICT, InternalAuthMode.from(raw));
        }

        @Test
        @DisplayName("from rejects an unknown mode name")
        void from_WhenValueIsUnknown_ShouldThrowIllegalArgumentException() {
            assertThrows(IllegalArgumentException.class, () -> InternalAuthMode.from("jwt-only"));
        }
    }

    @Nested
    @DisplayName("verifiesJwt tests")
    class VerifiesJwtTests {

        @Test
        @DisplayName("verifiesJwt is true for STRICT and DUAL")
        void verifiesJwt_WhenStrictOrDual_ShouldReturnTrue() {
            assertTrue(InternalAuthMode.STRICT.verifiesJwt());
            assertTrue(InternalAuthMode.DUAL.verifiesJwt());
        }

        @Test
        @DisplayName("verifiesJwt is false for legacy HMAC mode")
        void verifiesJwt_WhenHmac_ShouldReturnFalse() {
            assertFalse(InternalAuthMode.HMAC.verifiesJwt());
        }
    }

    @Nested
    @DisplayName("acceptsSignedUserHeaders tests")
    class AcceptsSignedUserHeadersTests {

        @Test
        @DisplayName("acceptsSignedUserHeaders is true for DUAL and HMAC")
        void acceptsSignedUserHeaders_WhenDualOrHmac_ShouldReturnTrue() {
            assertTrue(InternalAuthMode.DUAL.acceptsSignedUserHeaders());
            assertTrue(InternalAuthMode.HMAC.acceptsSignedUserHeaders());
        }

        @Test
        @DisplayName("acceptsSignedUserHeaders is false for STRICT")
        void acceptsSignedUserHeaders_WhenStrict_ShouldReturnFalse() {
            assertFalse(InternalAuthMode.STRICT.acceptsSignedUserHeaders());
        }
    }
}
