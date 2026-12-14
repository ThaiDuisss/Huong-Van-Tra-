package org.hvtra.commonservice.common_core.config;

import jakarta.servlet.FilterChain;
import org.hvtra.commonservice.common_core.domain.constants.HeaderConstants;
import org.hvtra.commonservice.common_core.domain.constants.Role;
import org.hvtra.commonservice.common_core.domain.entity.InternalUserPrincipal;
import org.hvtra.commonservice.common_core.utils.SecurityUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoderInitializationException;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("InternalHeaderAuthenticationFilter Unit Tests")
class InternalHeaderAuthenticationFilterTest {

    private static final String SECRET = "test-internal-secret";
    private static final String APPLICATION = "order-service";
    private static final String TOKEN = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ1c2VyIn0.c2lnbmF0dXJl";
    private static final String ISSUER = "https://auth.hvtra.id.vn/realms/hvt";
    private static final String USER_ID = "550e8400-e29b-41d4-a716-446655440000";
    private static final String SERVICE_SUBJECT = "550e8400-e29b-41d4-a716-446655440010";
    private static final String REQUEST_ID = "7c9e6679-7425-40de-944b-e07fc1f90ae7";
    private static final String SERVICE_USER_ID = "service:order-service";
    private static final String SERVICE_AUTHORIZATION = "Bearer service:order-service";
    private static final String CHECKOUT_PATH = "/api/orders/pos/checkout";

    @Mock
    private JwtDecoder decoder;

    @Mock
    private FilterChain chain;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Nested
    @DisplayName("constructor tests")
    class ConstructorTests {

        @Test
        @DisplayName("legacy two-argument constructor runs in HMAC mode")
        void constructor_WhenSecretAndNameOnly_ShouldUseHmacMode() {
            InternalHeaderAuthenticationFilter filter = new InternalHeaderAuthenticationFilter(SECRET, APPLICATION);

            assertEquals(InternalAuthMode.HMAC, ReflectionTestUtils.getField(filter, "mode"));
            assertTrue((Boolean) ReflectionTestUtils.getField(filter, "allowHmacServiceCalls"));
        }

        @Test
        @DisplayName("constructor rejects STRICT mode without a JwtDecoder")
        void constructor_WhenStrictWithoutDecoder_ShouldThrowIllegalArgumentException() {
            KeycloakJwtPrincipalMapper mapper = new KeycloakJwtPrincipalMapper("hvtra-pos");

            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> new InternalHeaderAuthenticationFilter(SECRET, APPLICATION, null, mapper,
                            InternalAuthMode.STRICT));

            assertEquals("JwtDecoder and principal mapper are required for auth mode STRICT", ex.getMessage());
        }

        @Test
        @DisplayName("constructor rejects DUAL mode without a principal mapper")
        void constructor_WhenDualWithoutMapper_ShouldThrowIllegalArgumentException() {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> new InternalHeaderAuthenticationFilter(SECRET, APPLICATION, decoder, null,
                            InternalAuthMode.DUAL));

            assertEquals("JwtDecoder and principal mapper are required for auth mode DUAL", ex.getMessage());
        }

        @Test
        @DisplayName("constructor accepts HMAC mode without a decoder or mapper")
        void constructor_WhenHmacWithoutDecoder_ShouldSucceed() {
            assertDoesNotThrow(() -> new InternalHeaderAuthenticationFilter(
                    SECRET, APPLICATION, null, null, InternalAuthMode.HMAC, false));
        }
    }

    @Nested
    @DisplayName("doFilterInternal tests - Keycloak JWT")
    class JwtAuthenticationTests {

        @Test
        @DisplayName("valid JWT builds the principal from claims and ignores forged X-User headers")
        void doFilter_WhenValidJwt_ShouldAuthenticateFromClaimsAndIgnoreHeaders() throws Exception {
            when(decoder.decode(TOKEN)).thenReturn(userJwt(USER_ID));
            MockHttpServletRequest request = request();
            request.addHeader(HeaderConstants.HEADER_AUTHOR, "Bearer " + TOKEN);
            request.addHeader(HeaderConstants.HEADER_CORRELATION_ID, REQUEST_ID);
            request.addHeader(HeaderConstants.HEADER_USER_ID, "attacker");
            request.addHeader(HeaderConstants.HEADER_USER_ROLES, "SUPER_ADMIN");
            request.addHeader(HeaderConstants.HEADER_SIGNATURE, "forged-signature");
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter(InternalAuthMode.STRICT).doFilter(request, response, chain);

            assertEquals(200, response.getStatus());
            verify(chain).doFilter(request, response);
            InternalUserPrincipal principal = principal();
            assertEquals(USER_ID, principal.userId());
            assertEquals("sale01", principal.username());
            assertEquals(ISSUER, principal.issuer());
            assertEquals(REQUEST_ID, principal.correlationId());
            assertEquals(Set.of("SALE_STAFF", "offline_access"), principal.roles());
            assertEquals(Set.of("order:create", "order:view"), principal.permissions());
            assertEquals(Set.of("ROLE_SALE_STAFF", "ROLE_offline_access", "order:create", "order:view"),
                    authorities());
        }

        @Test
        @DisplayName("valid JWT without X-Correlation-ID gets a generated UUID correlation id")
        void doFilter_WhenJwtWithoutCorrelationId_ShouldGenerateUuid() throws Exception {
            when(decoder.decode(TOKEN)).thenReturn(userJwt(USER_ID));
            MockHttpServletRequest request = request();
            request.addHeader(HeaderConstants.HEADER_AUTHOR, "Bearer " + TOKEN);

            filter(InternalAuthMode.DUAL).doFilter(request, new MockHttpServletResponse(), chain);

            String correlationId = principal().correlationId();
            assertEquals(correlationId, UUID.fromString(correlationId).toString());
        }

        @Test
        @DisplayName("invalid or expired JWT is rejected with 401")
        void doFilter_WhenJwtInvalid_ShouldReturn401() throws Exception {
            when(decoder.decode(TOKEN)).thenThrow(new BadJwtException("Jwt expired at 2026-11-25T08:05:00Z"));
            MockHttpServletRequest request = request();
            request.addHeader(HeaderConstants.HEADER_AUTHOR, "Bearer " + TOKEN);
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter(InternalAuthMode.STRICT).doFilter(request, response, chain);

            assertEquals(401, response.getStatus());
            assertEquals("Invalid access token", response.getErrorMessage());
            verify(chain, never()).doFilter(request, response);
            assertNull(SecurityContextHolder.getContext().getAuthentication());
        }

        @Test
        @DisplayName("unreachable Keycloak issuer is reported as 503")
        void doFilter_WhenIssuerUnreachable_ShouldReturn503() throws Exception {
            when(decoder.decode(TOKEN))
                    .thenThrow(new JwtDecoderInitializationException("issuer down", new RuntimeException()));
            MockHttpServletRequest request = request();
            request.addHeader(HeaderConstants.HEADER_AUTHOR, "Bearer " + TOKEN);
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter(InternalAuthMode.STRICT).doFilter(request, response, chain);

            assertEquals(503, response.getStatus());
            assertEquals("Authentication service unavailable", response.getErrorMessage());
            assertNull(SecurityContextHolder.getContext().getAuthentication());
        }

        @Test
        @DisplayName("JWKS fetch failure (generic JwtException) is reported as 503")
        void doFilter_WhenJwksUnavailable_ShouldReturn503() throws Exception {
            when(decoder.decode(TOKEN)).thenThrow(new JwtException("Couldn't retrieve remote JWK set"));
            MockHttpServletRequest request = request();
            request.addHeader(HeaderConstants.HEADER_AUTHOR, "Bearer " + TOKEN);
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter(InternalAuthMode.STRICT).doFilter(request, response, chain);

            assertEquals(503, response.getStatus());
            verify(chain, never()).doFilter(request, response);
        }

        @Test
        @DisplayName("JWT without a subject is rejected with 401")
        void doFilter_WhenJwtHasNoSubject_ShouldReturn401() throws Exception {
            when(decoder.decode(TOKEN)).thenReturn(Jwt.withTokenValue(TOKEN)
                    .header("alg", "RS256")
                    .issuer(ISSUER)
                    .claim("preferred_username", "sale01")
                    .build());
            MockHttpServletRequest request = request();
            request.addHeader(HeaderConstants.HEADER_AUTHOR, "Bearer " + TOKEN);
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter(InternalAuthMode.STRICT).doFilter(request, response, chain);

            assertEquals(401, response.getStatus());
            assertEquals("Invalid access token", response.getErrorMessage());
            verify(chain, never()).doFilter(request, response);
        }

        @Test
        @DisplayName("trusted service-account token becomes the SYSTEM service identity")
        void doFilter_WhenTrustedServiceAccountToken_ShouldAuthenticateAsSystem() throws Exception {
            when(decoder.decode(TOKEN)).thenReturn(serviceJwt("order-service", "service-account-order-service"));
            MockHttpServletRequest request = request();
            request.addHeader(HeaderConstants.HEADER_AUTHOR, "Bearer " + TOKEN);
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter(InternalAuthMode.STRICT, false).doFilter(request, response, chain);

            assertEquals(200, response.getStatus());
            InternalUserPrincipal principal = principal();
            assertEquals(SERVICE_USER_ID, principal.userId());
            assertEquals(Set.of("SYSTEM"), principal.roles());
            assertNull(principal.permissions());
            assertEquals(Set.of("ROLE_SYSTEM"), authorities());
        }

        @Test
        @DisplayName("service-account token of a registered (untrusted) client is an integration application without SYSTEM")
        void doFilter_WhenUntrustedClientToken_ShouldAuthenticateAsApplication() throws Exception {
            when(decoder.decode(TOKEN)).thenReturn(serviceJwt("rogue-client", "service-account-rogue-client"));
            MockHttpServletRequest request = request();
            request.addHeader(HeaderConstants.HEADER_AUTHOR, "Bearer " + TOKEN);

            filter(InternalAuthMode.STRICT, false).doFilter(request, new MockHttpServletResponse(), chain);

            InternalUserPrincipal principal = principal();
            assertEquals(SERVICE_SUBJECT, principal.userId());
            // Not an internal service (no SYSTEM): an integration application that is authorized by permissions only.
            assertEquals(Set.of(KeycloakJwtPrincipalMapper.APPLICATION_ROLE), principal.roles());
        }

        @Test
        @DisplayName("user token issued through a trusted client is not promoted to SYSTEM")
        void doFilter_WhenTrustedAzpButHumanUsername_ShouldNotBecomeSystem() throws Exception {
            when(decoder.decode(TOKEN)).thenReturn(serviceJwt("order-service", "alice"));
            MockHttpServletRequest request = request();
            request.addHeader(HeaderConstants.HEADER_AUTHOR, "Bearer " + TOKEN);

            filter(InternalAuthMode.STRICT, false).doFilter(request, new MockHttpServletResponse(), chain);

            assertEquals(SERVICE_SUBJECT, principal().userId());
            assertFalse(principal().hasRole("SYSTEM"));
        }
    }

    @Nested
    @DisplayName("doFilterInternal tests - signed internal headers (HMAC)")
    class HmacAuthenticationTests {

        @Test
        @DisplayName("request without JWT and without internal headers is rejected with 401")
        void doFilter_WhenNoCredentials_ShouldReturn401() throws Exception {
            MockHttpServletRequest request = request();
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter(InternalAuthMode.HMAC).doFilter(request, response, chain);

            assertEquals(401, response.getStatus());
            assertEquals("Missing internal authentication headers", response.getErrorMessage());
            verify(chain, never()).doFilter(request, response);
        }

        @Test
        @DisplayName("STRICT mode rejects signed user headers without JWT")
        void doFilter_WhenStrictAndSignedUserHeaders_ShouldReturn401() throws Exception {
            MockHttpServletRequest request = signed(request(), USER_ID, "SUPER_ADMIN", "Bearer opaque-token");
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter(InternalAuthMode.STRICT).doFilter(request, response, chain);

            assertEquals(401, response.getStatus());
            assertEquals("Access token required", response.getErrorMessage());
            verify(chain, never()).doFilter(request, response);
            verifyNoInteractions(decoder);
        }

        @Test
        @DisplayName("STRICT mode accepts a correctly signed background service identity")
        void doFilter_WhenStrictAndSignedServiceIdentity_ShouldAuthenticate() throws Exception {
            MockHttpServletRequest request = signed(request(), SERVICE_USER_ID, "SYSTEM", SERVICE_AUTHORIZATION);
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter(InternalAuthMode.STRICT).doFilter(request, response, chain);

            assertEquals(200, response.getStatus());
            verify(chain).doFilter(request, response);
            assertEquals(SERVICE_USER_ID, principal().userId());
            assertTrue(principal().hasRole("SYSTEM"));
            verifyNoInteractions(decoder);
        }

        @Test
        @DisplayName("STRICT mode rejects a service identity with a wrong signature")
        void doFilter_WhenStrictAndBadSignature_ShouldReturn401() throws Exception {
            MockHttpServletRequest request = request();
            request.addHeader(HeaderConstants.HEADER_USER_ID, SERVICE_USER_ID);
            request.addHeader(HeaderConstants.HEADER_USER_ROLES, "SYSTEM");
            request.addHeader(HeaderConstants.HEADER_CORRELATION_ID, REQUEST_ID);
            request.addHeader(HeaderConstants.HEADER_AUTHOR, SERVICE_AUTHORIZATION);
            request.addHeader(HeaderConstants.HEADER_SIGNATURE, "0000000000000000");
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter(InternalAuthMode.STRICT).doFilter(request, response, chain);

            assertEquals(401, response.getStatus());
            assertEquals("Invalid internal authentication signature", response.getErrorMessage());
            verify(chain, never()).doFilter(request, response);
        }

        @Test
        @DisplayName("STRICT mode with HMAC service calls disabled rejects a signed service identity")
        void doFilter_WhenStrictAndHmacServiceCallsDisabled_ShouldReturn401() throws Exception {
            MockHttpServletRequest request = signed(request(), SERVICE_USER_ID, "SYSTEM", SERVICE_AUTHORIZATION);
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter(InternalAuthMode.STRICT, false).doFilter(request, response, chain);

            assertEquals(401, response.getStatus());
            assertEquals("Access token required", response.getErrorMessage());
            verify(chain, never()).doFilter(request, response);
        }

        @Test
        @DisplayName("DUAL mode still accepts signed user headers without JWT")
        void doFilter_WhenDualAndSignedUserHeaders_ShouldAuthenticate() throws Exception {
            MockHttpServletRequest request = signed(request(), USER_ID, "SALE_STAFF", "Bearer opaque-token");
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter(InternalAuthMode.DUAL).doFilter(request, response, chain);

            assertEquals(200, response.getStatus());
            verify(chain).doFilter(request, response);
            assertEquals(USER_ID, principal().userId());
        }

        @Test
        @DisplayName("HMAC mode never calls the JwtDecoder even when the Authorization header holds a JWT")
        void doFilter_WhenHmacModeAndBearerJwt_ShouldUseHeadersOnly() throws Exception {
            MockHttpServletRequest request = signed(request(), USER_ID, "SALE_STAFF", "Bearer " + TOKEN);
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter(InternalAuthMode.HMAC).doFilter(request, response, chain);

            assertEquals(200, response.getStatus());
            assertEquals(USER_ID, principal().userId());
            verifyNoInteractions(decoder);
        }

        @Test
        @DisplayName("legacy role aliases in X-User-Roles are normalized and blank entries dropped")
        void doFilter_WhenLegacyRoleAliases_ShouldNormalizeRoles() throws Exception {
            MockHttpServletRequest request = signed(request(), USER_ID, "ADMIN, ,ROLE_CASHIER", "Bearer opaque-token");

            filter(InternalAuthMode.HMAC).doFilter(request, new MockHttpServletResponse(), chain);

            assertEquals(Set.of("SUPER_ADMIN", "SALE_STAFF"), principal().roles());
            assertEquals(Set.of("ROLE_SUPER_ADMIN", "ROLE_SALE_STAFF"), authorities());
        }

        @Test
        @DisplayName("APPLICATION marker relayed in X-User-Roles is dropped: only a verified token can carry it")
        void doFilter_WhenApplicationRoleInSignedHeaders_ShouldDropApplicationRole() throws Exception {
            MockHttpServletRequest request = signed(request(), USER_ID, "application,APPLICATION,SALE_STAFF",
                    "Bearer opaque-token");
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter(InternalAuthMode.HMAC).doFilter(request, response, chain);

            assertEquals(200, response.getStatus());
            assertEquals(Set.of("SALE_STAFF"), principal().roles());
            assertEquals(Set.of("ROLE_SALE_STAFF"), authorities());
        }

        @Test
        @DisplayName("X-User-Roles holding only the APPLICATION marker yields a principal without roles")
        void doFilter_WhenOnlyApplicationRoleInSignedHeaders_ShouldHaveNoRoles() throws Exception {
            MockHttpServletRequest request = signed(request(), USER_ID, "APPLICATION", "Bearer opaque-token");

            filter(InternalAuthMode.HMAC).doFilter(request, new MockHttpServletResponse(), chain);

            assertTrue(principal().roles().isEmpty());
        }
    }

    @Nested
    @DisplayName("doFilterInternal tests - relayed permissions")
    class PermissionsTests {

        @Test
        @DisplayName("signed permissions become authorities and principal permissions")
        void doFilter_WhenPermissionsSigned_ShouldExposePermissions() throws Exception {
            MockHttpServletRequest request = signed(request(), USER_ID, "SALE_STAFF", "Bearer opaque-token");
            request.addHeader(HeaderConstants.HEADER_USER_PERMISSIONS, "order:create,order:view");
            request.addHeader(HeaderConstants.HEADER_PERMISSIONS_SIGNATURE, signPermissions("order:create,order:view"));
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter(InternalAuthMode.HMAC).doFilter(request, response, chain);

            assertEquals(200, response.getStatus());
            verify(chain).doFilter(request, response);
            assertEquals(Set.of("ROLE_SALE_STAFF", "order:create", "order:view"), authorities());
            InternalUserPrincipal principal = principal();
            assertTrue(principal.permissionsKnown());
            assertTrue(principal.hasPermission("order:create"));
            assertTrue(SecurityUtils.hasPermission("order:view"));
            assertFalse(SecurityUtils.hasPermission("order:cancel"));
            assertThrows(AccessDeniedException.class,
                    () -> SecurityUtils.requirePermission("order:cancel", Role.SALE_STAFF));
        }

        @Test
        @DisplayName("tampered permissions header is rejected with 401")
        void doFilter_WhenPermissionsTampered_ShouldReturn401() throws Exception {
            MockHttpServletRequest request = signed(request(), USER_ID, "SALE_STAFF", "Bearer opaque-token");
            request.addHeader(HeaderConstants.HEADER_USER_PERMISSIONS, "permission:manage");
            request.addHeader(HeaderConstants.HEADER_PERMISSIONS_SIGNATURE, signPermissions("order:view"));
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter(InternalAuthMode.HMAC).doFilter(request, response, chain);

            assertEquals(401, response.getStatus());
            assertEquals("Invalid internal permissions signature", response.getErrorMessage());
            verify(chain, never()).doFilter(request, response);
            assertNull(SecurityContextHolder.getContext().getAuthentication());
        }

        @Test
        @DisplayName("legacy gateway without a permissions header falls back to role checks")
        void doFilter_WhenPermissionsHeaderMissing_ShouldFallBackToRoles() throws Exception {
            MockHttpServletRequest request = signed(request(), USER_ID, "SALE_STAFF", "Bearer opaque-token");

            filter(InternalAuthMode.HMAC).doFilter(request, new MockHttpServletResponse(), chain);

            assertFalse(principal().permissionsKnown());
            assertDoesNotThrow(() -> SecurityUtils.requirePermission("order:create", Role.SALE_STAFF));
            assertThrows(AccessDeniedException.class,
                    () -> SecurityUtils.requirePermission("order:create", Role.SUPER_ADMIN));
        }

        @Test
        @DisplayName("empty signed permission list is strict: no role fallback")
        void doFilter_WhenPermissionsEmpty_ShouldDenyEverything() throws Exception {
            MockHttpServletRequest request = signed(request(), USER_ID, "ADMIN", "Bearer opaque-token");
            request.addHeader(HeaderConstants.HEADER_USER_PERMISSIONS, "");
            request.addHeader(HeaderConstants.HEADER_PERMISSIONS_SIGNATURE, signPermissions(""));
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter(InternalAuthMode.HMAC).doFilter(request, response, chain);

            assertEquals(200, response.getStatus());
            assertTrue(principal().permissionsKnown());
            assertTrue(principal().permissions().isEmpty());
            assertThrows(AccessDeniedException.class,
                    () -> SecurityUtils.requirePermission("permission:manage", Role.SUPER_ADMIN));
        }
    }

    @Nested
    @DisplayName("doFilterInternal tests - public paths")
    class PublicPathTests {

        @ParameterizedTest
        @ValueSource(strings = {
                "/actuator/health",
                "/v3/api-docs/swagger-config",
                "/api/catalog/public/products",
                "/api/payments/webhooks/sepay",
                "/api/inventory/reservations/release-order"
        })
        @DisplayName("public paths skip authentication")
        void doFilter_WhenPublicPath_ShouldPassThroughWithoutAuthentication(String path) throws Exception {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter(InternalAuthMode.STRICT).doFilter(request, response, chain);

            assertEquals(200, response.getStatus());
            verify(chain).doFilter(request, response);
            assertNull(SecurityContextHolder.getContext().getAuthentication());
            verifyNoInteractions(decoder);
        }
    }

    @Nested
    @DisplayName("extractBearerJwt tests")
    class ExtractBearerJwtTests {

        @Test
        @DisplayName("extractBearerJwt returns the token of a three-part Bearer JWT, case-insensitive prefix")
        void extractBearerJwt_WhenThreePartJwt_ShouldReturnToken() {
            assertEquals(TOKEN, InternalHeaderAuthenticationFilter.extractBearerJwt("Bearer " + TOKEN));
            assertEquals(TOKEN, InternalHeaderAuthenticationFilter.extractBearerJwt("bearer " + TOKEN));
        }

        @Test
        @DisplayName("extractBearerJwt returns null for non-JWT bearer values and other schemes")
        void extractBearerJwt_WhenNotJwt_ShouldReturnNull() {
            assertNull(InternalHeaderAuthenticationFilter.extractBearerJwt(SERVICE_AUTHORIZATION));
            assertNull(InternalHeaderAuthenticationFilter.extractBearerJwt("Basic " + TOKEN));
            assertNull(InternalHeaderAuthenticationFilter.extractBearerJwt(null));
        }

        @Test
        @DisplayName("extractBearerJwt returns null for malformed segment counts and empty segments")
        void extractBearerJwt_WhenMalformedSegments_ShouldReturnNull() {
            assertNull(InternalHeaderAuthenticationFilter.extractBearerJwt("Bearer a.b"));
            assertNull(InternalHeaderAuthenticationFilter.extractBearerJwt("Bearer a.b.c.d"));
            assertNull(InternalHeaderAuthenticationFilter.extractBearerJwt("Bearer .b.c"));
            assertNull(InternalHeaderAuthenticationFilter.extractBearerJwt("Bearer a..c"));
            assertNull(InternalHeaderAuthenticationFilter.extractBearerJwt("Bearer a.b."));
            assertNull(InternalHeaderAuthenticationFilter.extractBearerJwt("Bearer    "));
        }
    }

    private InternalHeaderAuthenticationFilter filter(InternalAuthMode mode) {
        return filter(mode, true);
    }

    private InternalHeaderAuthenticationFilter filter(InternalAuthMode mode, boolean allowHmacServiceCalls) {
        return new InternalHeaderAuthenticationFilter(
                SECRET, APPLICATION, decoder,
                new KeycloakJwtPrincipalMapper("hvtra-pos", Set.of("order-service", "payment-service")),
                mode, allowHmacServiceCalls);
    }

    private static MockHttpServletRequest request() {
        return new MockHttpServletRequest("POST", CHECKOUT_PATH);
    }

    private static InternalUserPrincipal principal() {
        return (InternalUserPrincipal) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
    }

    private static Set<String> authorities() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
    }

    private static Jwt userJwt(String subject) {
        return Jwt.withTokenValue(TOKEN)
                .header("alg", "RS256")
                .subject(subject)
                .issuer(ISSUER)
                .claim("preferred_username", "sale01")
                .claim("realm_access", Map.of("roles", List.of("CASHIER", "offline_access")))
                .claim("resource_access", Map.of(
                        "hvtra-pos", Map.of("roles", List.of("order:create", "order:view", "bad,perm")),
                        "account", Map.of("roles", List.of("manage-account"))))
                .issuedAt(Instant.parse("2026-11-25T08:00:00Z"))
                .expiresAt(Instant.parse("2026-11-25T08:05:00Z"))
                .build();
    }

    private static Jwt serviceJwt(String azp, String preferredUsername) {
        return Jwt.withTokenValue(TOKEN)
                .header("alg", "RS256")
                .subject(SERVICE_SUBJECT)
                .issuer(ISSUER)
                .claim("azp", azp)
                .claim("preferred_username", preferredUsername)
                .issuedAt(Instant.parse("2026-11-25T08:00:00Z"))
                .expiresAt(Instant.parse("2026-11-25T08:05:00Z"))
                .build();
    }

    private static MockHttpServletRequest signed(MockHttpServletRequest request, String userId, String roles,
                                                 String authorization) throws Exception {
        request.addHeader(HeaderConstants.HEADER_USER_ID, userId);
        request.addHeader(HeaderConstants.HEADER_USER_ROLES, roles);
        request.addHeader(HeaderConstants.HEADER_CORRELATION_ID, REQUEST_ID);
        request.addHeader(HeaderConstants.HEADER_AUTHOR, authorization);
        request.addHeader(HeaderConstants.HEADER_SIGNATURE,
                hmac(String.join("\n", userId, roles, REQUEST_ID, authorization)));
        return request;
    }

    private static String signPermissions(String permissions) throws Exception {
        return hmac(String.join("\n", "permissions", USER_ID, permissions, REQUEST_ID));
    }

    private static String hmac(String raw) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(raw.getBytes(StandardCharsets.UTF_8)));
    }
}
