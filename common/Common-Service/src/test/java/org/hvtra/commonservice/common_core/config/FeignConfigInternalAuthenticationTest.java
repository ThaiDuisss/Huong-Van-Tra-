package org.hvtra.commonservice.common_core.config;

import feign.RequestTemplate;
import feign.Target;
import jakarta.servlet.FilterChain;
import org.hvtra.commonservice.common_core.domain.constants.HeaderConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Collection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("FeignConfig internal authentication Unit Tests")
class FeignConfigInternalAuthenticationTest {

    private static final String SECRET = "test-internal-secret";
    private static final String USER_ID = "550e8400-e29b-41d4-a716-446655440000";
    private static final String REQUEST_ID = "7c9e6679-7425-40de-944b-e07fc1f90ae7";
    private static final String USER_JWT = "Bearer eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ1c2VyIn0.c2lnbmF0dXJl";

    @Mock
    private FilterChain chain;

    private FeignConfig config;

    @BeforeEach
    void setUp() {
        config = new FeignConfig();
        ReflectionTestUtils.setField(config, "headerSecret", SECRET);
        RequestContextHolder.resetRequestAttributes();
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Nested
    @DisplayName("requestInterceptor tests")
    class RequestInterceptorTests {

        @Test
        @DisplayName("background call without client secret signs HMAC service headers accepted by the receiving filter")
        void requestInterceptor_WhenBackgroundCallWithoutSecret_ShouldSignServiceHeaders() throws Exception {
            ReflectionTestUtils.setField(config, "applicationName", "Inventory-Service");
            ReflectionTestUtils.setField(config, "serviceClientSecret", "");

            RequestTemplate template = new RequestTemplate();
            config.requestInterceptor().apply(template);

            assertEquals("service:Inventory-Service", header(template, HeaderConstants.HEADER_USER_ID));
            assertEquals("SYSTEM", header(template, HeaderConstants.HEADER_USER_ROLES));
            assertEquals("Bearer service:Inventory-Service", header(template, HeaderConstants.HEADER_AUTHOR));
            assertNotNull(header(template, HeaderConstants.HEADER_CORRELATION_ID));
            assertNotNull(header(template, HeaderConstants.HEADER_SIGNATURE));

            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/orders/returns/123");
            template.headers().forEach((name, values) -> request.addHeader(name, values.iterator().next()));
            MockHttpServletResponse response = new MockHttpServletResponse();
            new InternalHeaderAuthenticationFilter(SECRET, "order-service").doFilter(request, response, chain);

            assertEquals(200, response.getStatus());
            verify(chain).doFilter(request, response);
        }

        @Test
        @DisplayName("background call with client credentials sends the Keycloak service token instead of HMAC headers")
        void requestInterceptor_WhenBackgroundCallWithToken_ShouldSendBearerToken() {
            ReflectionTestUtils.setField(config, "applicationName", "Order-Service");
            ReflectionTestUtils.setField(config, "serviceTokenProvider",
                    new ServiceTokenProvider("https://auth.hvtra.id.vn/realms/hvt/protocol/openid-connect/token",
                            "order-service", "s3cr3t-order-service") {
                        @Override
                        public synchronized String getToken() {
                            return "service-access-token";
                        }
                    });

            RequestTemplate template = new RequestTemplate();
            config.requestInterceptor().apply(template);

            assertEquals("Bearer service-access-token", header(template, HeaderConstants.HEADER_AUTHOR));
            assertNotNull(header(template, HeaderConstants.HEADER_CORRELATION_ID));
            assertNull(header(template, HeaderConstants.HEADER_USER_ID));
            assertNull(header(template, HeaderConstants.HEADER_SIGNATURE));
        }

        @Test
        @DisplayName("call inside a user request forwards the caller's authentication headers unchanged")
        void requestInterceptor_WhenInsideUserRequest_ShouldForwardHeaders() {
            MockHttpServletRequest incoming = new MockHttpServletRequest("POST", "/api/orders/pos/checkout");
            incoming.addHeader(HeaderConstants.HEADER_AUTHOR, USER_JWT);
            incoming.addHeader(HeaderConstants.HEADER_CORRELATION_ID, REQUEST_ID);
            incoming.addHeader(HeaderConstants.HEADER_USER_ID, USER_ID);
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(incoming));

            RequestTemplate template = new RequestTemplate();
            config.requestInterceptor().apply(template);

            assertEquals(USER_JWT, header(template, HeaderConstants.HEADER_AUTHOR));
            assertEquals(REQUEST_ID, header(template, HeaderConstants.HEADER_CORRELATION_ID));
            assertEquals(USER_ID, header(template, HeaderConstants.HEADER_USER_ID));
            assertNull(header(template, HeaderConstants.HEADER_SIGNATURE));
        }

        @Test
        @DisplayName("call to an external provider (GHN) gets no internal authentication headers")
        void requestInterceptor_WhenExternalTarget_ShouldNotAddHeaders() {
            RequestTemplate template = new RequestTemplate();
            template.feignTarget(new Target.HardCodedTarget<>(Object.class, "ghn-client",
                    "https://online-gateway.ghn.vn"));

            config.requestInterceptor().apply(template);

            assertTrue(template.headers().isEmpty());
        }
    }

    @Nested
    @DisplayName("serviceTokenProvider tests")
    class ServiceTokenProviderTests {

        @Test
        @DisplayName("serviceTokenProvider defaults client id to the lowercased application name and derives the token URI")
        void serviceTokenProvider_WhenNoExplicitClient_ShouldUseDefaults() {
            ReflectionTestUtils.setField(config, "applicationName", "Order-Service");
            ReflectionTestUtils.setField(config, "jwtIssuerUri", "https://auth.hvtra.id.vn/realms/hvt/");
            ReflectionTestUtils.setField(config, "serviceClientSecret", "");

            ServiceTokenProvider provider = config.serviceTokenProvider();

            assertEquals("order-service", provider.clientId());
            assertEquals("https://auth.hvtra.id.vn/realms/hvt/protocol/openid-connect/token",
                    ReflectionTestUtils.getField(provider, "tokenUri"));
            assertFalse(provider.isConfigured());
        }

        @Test
        @DisplayName("serviceTokenProvider uses the explicit token URI and client id and is cached")
        void serviceTokenProvider_WhenExplicitClient_ShouldUseConfiguredValuesOnce() {
            ReflectionTestUtils.setField(config, "applicationName", "Order-Service");
            ReflectionTestUtils.setField(config, "serviceTokenUri", " https://sso.hvtra.id.vn/token ");
            ReflectionTestUtils.setField(config, "serviceClientId", " pos-order ");
            ReflectionTestUtils.setField(config, "serviceClientSecret", "s3cr3t-order-service");

            ServiceTokenProvider provider = config.serviceTokenProvider();

            assertEquals("pos-order", provider.clientId());
            assertEquals("https://sso.hvtra.id.vn/token", ReflectionTestUtils.getField(provider, "tokenUri"));
            assertTrue(provider.isConfigured());
            assertTrue(provider == config.serviceTokenProvider());
        }

        @Test
        @DisplayName("serviceTokenProvider is not configured when neither token URI nor issuer is set")
        void serviceTokenProvider_WhenNoTokenUriAndNoIssuer_ShouldNotBeConfigured() {
            ReflectionTestUtils.setField(config, "applicationName", "Order-Service");
            ReflectionTestUtils.setField(config, "jwtIssuerUri", "");
            ReflectionTestUtils.setField(config, "serviceClientSecret", "s3cr3t-order-service");

            ServiceTokenProvider provider = config.serviceTokenProvider();

            assertEquals("", ReflectionTestUtils.getField(provider, "tokenUri"));
            assertFalse(provider.isConfigured());
        }
    }

    private static String header(RequestTemplate template, String name) {
        Collection<String> values = template.headers().get(name);
        return values == null || values.isEmpty() ? null : values.iterator().next();
    }
}
