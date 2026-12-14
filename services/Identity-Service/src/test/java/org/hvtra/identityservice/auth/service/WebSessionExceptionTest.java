package org.hvtra.identityservice.auth.service;

import org.hvtra.identityservice.auth.service.WebSessionException.Reason;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("WebSessionException Unit Tests")
class WebSessionExceptionTest {

    @Nested
    @DisplayName("reason tests")
    class ReasonTests {

        @Test
        @DisplayName("reason returns the reason and message given to the constructor")
        void reason_WhenCreatedWithoutCause_ShouldKeepReasonAndMessage() {
            WebSessionException ex = new WebSessionException(Reason.INVALID_LOGIN, "Unknown, expired or reused login state");

            assertThat(ex.reason()).isEqualTo(Reason.INVALID_LOGIN);
            assertThat(ex.getMessage()).isEqualTo("Unknown, expired or reused login state");
            assertThat(ex.getCause()).isNull();
        }

        @Test
        @DisplayName("reason is kept together with the cause")
        void reason_WhenCreatedWithCause_ShouldKeepCause() {
            IOException cause = new IOException("Connection refused");
            WebSessionException ex = new WebSessionException(Reason.UNAVAILABLE, "Keycloak token endpoint unreachable", cause);

            assertThat(ex.reason()).isEqualTo(Reason.UNAVAILABLE);
            assertThat(ex.getCause()).isSameAs(cause);
        }

        @Test
        @DisplayName("Reason lists exactly the four outcomes mapped to HTTP statuses")
        void reason_WhenListingValues_ShouldHaveFourOutcomes() {
            assertThat(Reason.values()).containsExactly(
                    Reason.DISABLED, Reason.INVALID_LOGIN, Reason.SESSION_EXPIRED, Reason.UNAVAILABLE);
        }
    }
}
