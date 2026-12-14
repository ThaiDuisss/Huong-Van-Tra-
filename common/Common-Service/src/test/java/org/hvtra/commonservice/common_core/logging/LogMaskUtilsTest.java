package org.hvtra.commonservice.common_core.logging;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("LogMaskUtils Unit Tests")
class LogMaskUtilsTest {

    @Nested
    @DisplayName("mask tests")
    class MaskTests {

        @Test
        @DisplayName("mask hides session ids and secrets in logged bodies and keeps other fields")
        void mask_WhenBodyHasSessionIdAndSecrets_ShouldMaskOnlySensitiveFields() {
            String masked = LogMaskUtils.mask(
                    "{\"touch\":true,\"sessionId\":\"PALszqceklQ\",\"clientSecret\":\"s3\",\"password\":\"p\",\"name\":\"x\"}");

            assertThat(masked)
                    .contains("\"sessionId\":\"***\"", "\"clientSecret\":\"***\"", "\"password\":\"***\"",
                            "\"name\":\"x\"", "\"touch\":true")
                    .doesNotContain("PALszqceklQ");
        }

        @ParameterizedTest(name = "field {0} is masked")
        @ValueSource(strings = {"sid", "idToken", "codeVerifier", "accessToken", "refreshToken", "clientSecret",
                "SESSIONID"})
        @DisplayName("mask covers every web-session and OIDC field, case-insensitive")
        void mask_WhenWebSessionField_ShouldMaskValue(String field) {
            String masked = LogMaskUtils.mask("{\"" + field + "\" : \"eyJhbGciOiJSUzI1NiJ9.payload.sig\"}");

            assertThat(masked).isEqualTo("{\"" + field + "\" : \"***\"}");
        }

        @Test
        @DisplayName("mask leaves fields whose names only contain a sensitive word untouched")
        void mask_WhenFieldNameOnlyContainsSensitiveWord_ShouldNotMask() {
            String body = "{\"sidebar\":\"open\",\"tokenType\":\"Bearer\"}";

            assertThat(LogMaskUtils.mask(body)).isEqualTo(body);
        }

        @Test
        @DisplayName("mask returns null and empty input unchanged")
        void mask_WhenNullOrEmpty_ShouldReturnInput() {
            assertThat(LogMaskUtils.mask(null)).isNull();
            assertThat(LogMaskUtils.mask("")).isEmpty();
        }

        @Test
        @DisplayName("mask replaces an empty sensitive value with the mask")
        void mask_WhenSensitiveValueEmpty_ShouldStillMask() {
            assertThat(LogMaskUtils.mask("{\"sessionId\":\"\"}")).isEqualTo("{\"sessionId\":\"***\"}");
        }
    }

    @Nested
    @DisplayName("truncate tests")
    class TruncateTests {

        @Test
        @DisplayName("truncate cuts a long value and reports how many characters were dropped")
        void truncate_WhenLongerThanMax_ShouldCutAndReport() {
            assertThat(LogMaskUtils.truncate("abcdefghij", 4)).isEqualTo("abcd...(truncated 6 chars)");
        }

        @Test
        @DisplayName("truncate keeps a value whose length equals the limit")
        void truncate_WhenLengthEqualsMax_ShouldKeepValue() {
            assertThat(LogMaskUtils.truncate("abcd", 4)).isEqualTo("abcd");
            assertThat(LogMaskUtils.truncate(null, 4)).isNull();
        }
    }

    @Nested
    @DisplayName("maskAndTruncate tests")
    class MaskAndTruncateTests {

        @Test
        @DisplayName("maskAndTruncate masks before truncating so a secret never leaks in the kept prefix")
        void maskAndTruncate_WhenSecretInPrefix_ShouldMaskThenTruncate() {
            String result = LogMaskUtils.maskAndTruncate("{\"sessionId\":\"PALszqceklQ\",\"name\":\"x\"}", 18);

            assertThat(result).startsWith("{\"sessionId\":\"***\"").doesNotContain("PALszqceklQ");
        }
    }
}
