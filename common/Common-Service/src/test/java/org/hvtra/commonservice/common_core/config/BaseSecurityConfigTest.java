package org.hvtra.commonservice.common_core.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.SupplierJwtDecoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("BaseSecurityConfig Unit Tests")
class BaseSecurityConfigTest {

    private static final String ISSUER = "https://auth.hvtra.id.vn/realms/hvt";

    private BaseSecurityConfig config;

    @BeforeEach
    void setUp() {
        config = new BaseSecurityConfig() {
        };
        ReflectionTestUtils.setField(config, "headerSecret", "test-internal-secret");
        ReflectionTestUtils.setField(config, "applicationName", "order-service");
        ReflectionTestUtils.setField(config, "jwtIssuerUri", ISSUER);
        ReflectionTestUtils.setField(config, "jwtAudience", "hvtra-pos");
        ReflectionTestUtils.setField(config, "permissionClientId", "hvtra-pos");
        ReflectionTestUtils.setField(config, "trustedServiceClients", "order-service,payment-service");
        ReflectionTestUtils.setField(config, "allowHmacServiceCalls", true);
    }

    @Nested
    @DisplayName("internalHeaderAuthenticationFilter tests")
    class InternalHeaderAuthenticationFilterTests {

        @Test
        @DisplayName("internalHeaderAuthenticationFilter builds a STRICT filter with a lazy JWT decoder by default")
        void internalHeaderAuthenticationFilter_WhenModeStrict_ShouldWireJwtDecoderAndMapper() {
            ReflectionTestUtils.setField(config, "authMode", "strict");
            ReflectionTestUtils.setField(config, "allowHmacServiceCalls", false);

            InternalHeaderAuthenticationFilter filter = config.internalHeaderAuthenticationFilter();

            assertEquals(InternalAuthMode.STRICT, ReflectionTestUtils.getField(filter, "mode"));
            assertInstanceOf(SupplierJwtDecoder.class, ReflectionTestUtils.getField(filter, "jwtDecoder"));
            assertNotNull(ReflectionTestUtils.getField(filter, "principalMapper"));
            assertFalse((Boolean) ReflectionTestUtils.getField(filter, "allowHmacServiceCalls"));
        }

        @Test
        @DisplayName("internalHeaderAuthenticationFilter builds a DUAL filter when auth-mode=dual")
        void internalHeaderAuthenticationFilter_WhenModeDual_ShouldUseDualMode() {
            ReflectionTestUtils.setField(config, "authMode", "dual");

            InternalHeaderAuthenticationFilter filter = config.internalHeaderAuthenticationFilter();

            assertEquals(InternalAuthMode.DUAL, ReflectionTestUtils.getField(filter, "mode"));
            assertTrue((Boolean) ReflectionTestUtils.getField(filter, "allowHmacServiceCalls"));
        }

        @Test
        @DisplayName("internalHeaderAuthenticationFilter builds a legacy HMAC filter without JWT decoder")
        void internalHeaderAuthenticationFilter_WhenModeHmac_ShouldSkipJwtDecoder() {
            ReflectionTestUtils.setField(config, "authMode", "hmac");

            InternalHeaderAuthenticationFilter filter = config.internalHeaderAuthenticationFilter();

            assertEquals(InternalAuthMode.HMAC, ReflectionTestUtils.getField(filter, "mode"));
            assertNull(ReflectionTestUtils.getField(filter, "jwtDecoder"));
            assertNull(ReflectionTestUtils.getField(filter, "principalMapper"));
        }

        @Test
        @DisplayName("internalHeaderAuthenticationFilter fails fast on an unknown auth mode")
        void internalHeaderAuthenticationFilter_WhenModeUnknown_ShouldThrowIllegalArgumentException() {
            ReflectionTestUtils.setField(config, "authMode", "jwt-only");

            assertThrows(IllegalArgumentException.class, () -> config.internalHeaderAuthenticationFilter());
        }
    }

    @Nested
    @DisplayName("parseCsv tests")
    class ParseCsvTests {

        @Test
        @DisplayName("parseCsv trims values and drops empty entries")
        void parseCsv_WhenValuesHaveSpacesAndEmptyEntries_ShouldReturnCleanSet() {
            assertEquals(Set.of("order-service", "payment-service"),
                    BaseSecurityConfig.parseCsv(" order-service, ,payment-service,,"));
        }

        @Test
        @DisplayName("parseCsv returns an empty set for null or blank input")
        void parseCsv_WhenNullOrBlank_ShouldReturnEmptySet() {
            assertTrue(BaseSecurityConfig.parseCsv(null).isEmpty());
            assertTrue(BaseSecurityConfig.parseCsv("   ").isEmpty());
        }
    }

    @Nested
    @DisplayName("lazyJwtDecoder tests")
    class LazyJwtDecoderTests {

        @Test
        @DisplayName("lazyJwtDecoder returns a decoder without contacting Keycloak at startup")
        void lazyJwtDecoder_WhenCreated_ShouldNotResolveIssuer() {
            JwtDecoder decoder = BaseSecurityConfig.lazyJwtDecoder("http://127.0.0.1:1/realms/hvt", "hvtra-pos");

            assertInstanceOf(SupplierJwtDecoder.class, decoder);
        }
    }
}
