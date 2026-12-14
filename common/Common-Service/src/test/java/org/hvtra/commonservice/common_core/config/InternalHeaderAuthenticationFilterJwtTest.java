package org.hvtra.commonservice.common_core.config;

import jakarta.servlet.FilterChain;
import org.hvtra.commonservice.common_core.domain.constants.HeaderConstants;
import org.hvtra.commonservice.common_core.domain.entity.InternalUserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoderInitializationException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Service tự verify JWT Keycloak; header HMAC chỉ còn cho danh tính nền service:* ở mode STRICT. */
class InternalHeaderAuthenticationFilterJwtTest {

    private static final String SECRET = "test-internal-secret";
    private static final String TOKEN = "header.payload.signature";
    private static final String REQUEST_ID = "req-1";

    private final JwtDecoder decoder = mock(JwtDecoder.class);

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void validJwtBuildsPrincipalFromClaimsAndIgnoresForgedHeaders() throws Exception {
        when(decoder.decode(TOKEN)).thenReturn(jwt("user-123"));
        MockHttpServletRequest request = request();
        request.addHeader(HeaderConstants.HEADER_AUTHOR, "Bearer " + TOKEN);
        request.addHeader(HeaderConstants.HEADER_CORRELATION_ID, REQUEST_ID);
        // Header giả mạo phải bị bỏ qua khi có JWT
        request.addHeader(HeaderConstants.HEADER_USER_ID, "attacker");
        request.addHeader(HeaderConstants.HEADER_USER_ROLES, "SUPER_ADMIN");
        request.addHeader(HeaderConstants.HEADER_SIGNATURE, "whatever");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter(InternalAuthMode.STRICT).doFilter(request, response, chain);

        assertEquals(200, response.getStatus());
        verify(chain).doFilter(request, response);
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        InternalUserPrincipal principal = (InternalUserPrincipal) authentication.getPrincipal();
        assertEquals("user-123", principal.userId());
        assertEquals("sale01", principal.username());
        assertEquals("https://auth.example/realms/hvt", principal.issuer());
        assertEquals(REQUEST_ID, principal.correlationId());
        // CASHIER là alias của SALE_STAFF; role ngoài hệ thống giữ nguyên tên.
        assertEquals(Set.of("SALE_STAFF", "offline_access"), principal.roles());
        assertTrue(principal.permissionsKnown());
        assertEquals(Set.of("order:create", "order:view"), principal.permissions());
        Set<String> authorities = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
        assertEquals(Set.of("ROLE_SALE_STAFF", "ROLE_offline_access", "order:create", "order:view"), authorities);
    }

    @Test
    void invalidJwtIsRejectedWith401() throws Exception {
        when(decoder.decode(anyString())).thenThrow(new BadJwtException("expired"));
        MockHttpServletRequest request = request();
        request.addHeader(HeaderConstants.HEADER_AUTHOR, "Bearer " + TOKEN);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter(InternalAuthMode.STRICT).doFilter(request, response, chain);

        assertEquals(401, response.getStatus());
        verify(chain, never()).doFilter(request, response);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void unreachableIssuerIsReportedAs503() throws Exception {
        when(decoder.decode(anyString()))
                .thenThrow(new JwtDecoderInitializationException("issuer down", new RuntimeException()));
        MockHttpServletRequest request = request();
        request.addHeader(HeaderConstants.HEADER_AUTHOR, "Bearer " + TOKEN);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter(InternalAuthMode.STRICT).doFilter(request, response, mock(FilterChain.class));

        assertEquals(503, response.getStatus());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void strictModeRejectsSignedUserHeadersWithoutJwt() throws Exception {
        MockHttpServletRequest request = signed(request(), "user-1", "SUPER_ADMIN", "Bearer not-a-jwt");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter(InternalAuthMode.STRICT).doFilter(request, response, chain);

        assertEquals(401, response.getStatus());
        verify(chain, never()).doFilter(request, response);
        verifyNoInteractions(decoder);
    }

    @Test
    void strictModeAcceptsSignedServiceIdentity() throws Exception {
        MockHttpServletRequest request = signed(request(), "service:order-service", "SYSTEM", "Bearer service:order-service");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter(InternalAuthMode.STRICT).doFilter(request, response, chain);

        assertEquals(200, response.getStatus());
        verify(chain).doFilter(request, response);
        InternalUserPrincipal principal =
                (InternalUserPrincipal) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        assertEquals("service:order-service", principal.userId());
        assertTrue(principal.hasRole("SYSTEM"));
        verifyNoInteractions(decoder);
    }

    @Test
    void strictModeRejectsServiceIdentityWithBadSignature() throws Exception {
        MockHttpServletRequest request = request();
        request.addHeader(HeaderConstants.HEADER_USER_ID, "service:order-service");
        request.addHeader(HeaderConstants.HEADER_USER_ROLES, "SYSTEM");
        request.addHeader(HeaderConstants.HEADER_CORRELATION_ID, REQUEST_ID);
        request.addHeader(HeaderConstants.HEADER_AUTHOR, "Bearer service:order-service");
        request.addHeader(HeaderConstants.HEADER_SIGNATURE, "bad");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter(InternalAuthMode.STRICT).doFilter(request, response, mock(FilterChain.class));

        assertEquals(401, response.getStatus());
    }

    @Test
    void dualModeStillAcceptsSignedUserHeaders() throws Exception {
        MockHttpServletRequest request = signed(request(), "user-1", "SALE_STAFF", "Bearer not-a-jwt");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter(InternalAuthMode.DUAL).doFilter(request, response, chain);

        assertEquals(200, response.getStatus());
        verify(chain).doFilter(request, response);
        InternalUserPrincipal principal =
                (InternalUserPrincipal) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        assertEquals("user-1", principal.userId());
    }

    @Test
    void hmacModeNeverCallsDecoder() throws Exception {
        String authorization = "Bearer " + TOKEN;
        MockHttpServletRequest request = signed(request(), "user-1", "SALE_STAFF", authorization);
        MockHttpServletResponse response = new MockHttpServletResponse();

        new InternalHeaderAuthenticationFilter(SECRET, "order-service")
                .doFilter(request, response, mock(FilterChain.class));

        assertEquals(200, response.getStatus());
        verifyNoInteractions(decoder);
    }

    @Test
    void publicPathSkipsAuthentication() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/health");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter(InternalAuthMode.STRICT).doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verifyNoInteractions(decoder);
    }

    @Test
    void trustedServiceAccountTokenBecomesSystemServiceIdentity() throws Exception {
        when(decoder.decode(TOKEN)).thenReturn(serviceJwt("order-service", "service-account-order-service"));
        MockHttpServletRequest request = request();
        request.addHeader(HeaderConstants.HEADER_AUTHOR, "Bearer " + TOKEN);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter(InternalAuthMode.STRICT, false).doFilter(request, response, mock(FilterChain.class));

        assertEquals(200, response.getStatus());
        InternalUserPrincipal principal =
                (InternalUserPrincipal) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        assertEquals("service:order-service", principal.userId());
        assertEquals(Set.of("SYSTEM"), principal.roles());
        assertNull(principal.permissions());
        Set<String> authorities = SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
        assertEquals(Set.of("ROLE_SYSTEM"), authorities);
    }

    @Test
    void untrustedClientTokenIsTreatedAsOrdinaryUserWithoutSystemRole() throws Exception {
        when(decoder.decode(TOKEN)).thenReturn(serviceJwt("rogue-client", "service-account-rogue-client"));
        MockHttpServletRequest request = request();
        request.addHeader(HeaderConstants.HEADER_AUTHOR, "Bearer " + TOKEN);

        filter(InternalAuthMode.STRICT, false).doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class));

        InternalUserPrincipal principal =
                (InternalUserPrincipal) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        assertEquals("svc-sub", principal.userId());
        // Không phải service nội bộ (không SYSTEM): là phân hệ tích hợp, chỉ đi theo permission.
        assertEquals(Set.of(KeycloakJwtPrincipalMapper.APPLICATION_ROLE), principal.roles());
    }

    @Test
    void trustedAzpWithNonServiceAccountUsernameIsNotSystem() throws Exception {
        // Token của một user đăng nhập qua chính client đó (không phải service account) không được thành SYSTEM.
        when(decoder.decode(TOKEN)).thenReturn(serviceJwt("order-service", "alice"));
        MockHttpServletRequest request = request();
        request.addHeader(HeaderConstants.HEADER_AUTHOR, "Bearer " + TOKEN);

        filter(InternalAuthMode.STRICT, false).doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class));

        InternalUserPrincipal principal =
                (InternalUserPrincipal) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        assertEquals("svc-sub", principal.userId());
    }

    @Test
    void strictModeWithHmacDisabledRejectsSignedServiceIdentity() throws Exception {
        MockHttpServletRequest request = signed(request(), "service:order-service", "SYSTEM", "Bearer service:order-service");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter(InternalAuthMode.STRICT, false).doFilter(request, response, chain);

        assertEquals(401, response.getStatus());
        verify(chain, never()).doFilter(request, response);
    }

    @Test
    void bearerJwtDetection() {
        assertEquals(TOKEN, InternalHeaderAuthenticationFilter.extractBearerJwt("Bearer " + TOKEN));
        assertEquals(TOKEN, InternalHeaderAuthenticationFilter.extractBearerJwt("bearer " + TOKEN));
        assertNull(InternalHeaderAuthenticationFilter.extractBearerJwt("Bearer service:order-service"));
        assertNull(InternalHeaderAuthenticationFilter.extractBearerJwt("Bearer a.b"));
        assertNull(InternalHeaderAuthenticationFilter.extractBearerJwt("Bearer a.b.c.d"));
        assertNull(InternalHeaderAuthenticationFilter.extractBearerJwt("Bearer .b.c"));
        assertNull(InternalHeaderAuthenticationFilter.extractBearerJwt("Basic " + TOKEN));
        assertNull(InternalHeaderAuthenticationFilter.extractBearerJwt(null));
    }

    private InternalHeaderAuthenticationFilter filter(InternalAuthMode mode) {
        return filter(mode, true);
    }

    private InternalHeaderAuthenticationFilter filter(InternalAuthMode mode, boolean allowHmacServiceCalls) {
        return new InternalHeaderAuthenticationFilter(
                SECRET, "order-service", decoder,
                new KeycloakJwtPrincipalMapper("hvtra-pos", Set.of("order-service", "payment-service")),
                mode, allowHmacServiceCalls);
    }

    private static Jwt serviceJwt(String azp, String preferredUsername) {
        return Jwt.withTokenValue(TOKEN)
                .header("alg", "RS256")
                .subject("svc-sub")
                .issuer("https://auth.example/realms/hvt")
                .claim("azp", azp)
                .claim("preferred_username", preferredUsername)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
    }

    private static MockHttpServletRequest request() {
        return new MockHttpServletRequest("POST", "/api/orders/pos/checkout");
    }

    private static Jwt jwt(String subject) {
        return Jwt.withTokenValue(TOKEN)
                .header("alg", "RS256")
                .subject(subject)
                .issuer("https://auth.example/realms/hvt")
                .claim("preferred_username", "sale01")
                .claim("realm_access", Map.of("roles", List.of("CASHIER", "offline_access")))
                .claim("resource_access", Map.of(
                        "hvtra-pos", Map.of("roles", List.of("order:create", "order:view", "bad,perm")),
                        "other-client", Map.of("roles", List.of("permission:manage"))))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
    }

    private static MockHttpServletRequest signed(MockHttpServletRequest request, String userId, String roles,
                                                 String authorization) throws Exception {
        request.addHeader(HeaderConstants.HEADER_USER_ID, userId);
        request.addHeader(HeaderConstants.HEADER_USER_ROLES, roles);
        request.addHeader(HeaderConstants.HEADER_CORRELATION_ID, REQUEST_ID);
        request.addHeader(HeaderConstants.HEADER_AUTHOR, authorization);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String raw = String.join("\n", userId, roles, REQUEST_ID, authorization);
        request.addHeader(HeaderConstants.HEADER_SIGNATURE,
                HexFormat.of().formatHex(mac.doFinal(raw.getBytes(StandardCharsets.UTF_8))));
        return request;
    }
}
