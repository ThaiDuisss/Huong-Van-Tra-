package org.hvtra.apigateway.config;

import org.hvtra.apigateway.filter.InternalUserContextRelayFilter;
import org.hvtra.apigateway.session.InternalHeaderSigner;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** The relay filter now signs through InternalHeaderSigner; services verify the same formula. */
@DisplayName("InternalUserContextRelayFilter signing Unit Tests")
class InternalUserContextRelaySignerTest {

    private static final String SECRET = "test-gateway-relay-secret-0123456789";
    private static final String USER_ID = "550e8400-e29b-41d4-a716-446655440000";
    private static final String REQUEST_ID = "7c9e6679-7425-40de-944b-e07fc1f90ae7";

    private static ServerWebExchange relay(MockServerHttpRequest request, List<String> roles) {
        InternalUserContextRelayFilter filter = new InternalUserContextRelayFilter();
        ReflectionTestUtils.setField(filter, "headerSecret", SECRET);
        ReflectionTestUtils.setField(filter, "permissionClientId", "hvtra-pos");
        Jwt jwt = Jwt.withTokenValue("jwt").header("alg", "RS256").subject(USER_ID)
                .claim("realm_access", Map.of("roles", roles)).build();
        JwtAuthenticationToken auth = new JwtAuthenticationToken(jwt,
                roles.stream().map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList());
        AtomicReference<ServerWebExchange> received = new AtomicReference<>();
        filter.filter(MockServerWebExchange.builder(request).principal(auth).build(),
                forwarded -> {
                    received.set(forwarded);
                    return Mono.empty();
                }).block();
        return received.get();
    }

    @Nested
    @DisplayName("filter tests")
    class FilterTests {

        @Test
        @DisplayName("filter signs X-Signature with InternalHeaderSigner.signContext over the relayed context")
        void filter_WhenJwtPrincipal_ShouldSignWithSharedSigner() {
            ServerWebExchange forwarded = relay(MockServerHttpRequest.get("/api/orders")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer jwt")
                    .header("X-Request-ID", REQUEST_ID)
                    .build(), List.of("SALE_STAFF", "MANAGER"));

            HttpHeaders headers = forwarded.getRequest().getHeaders();
            assertThat(headers.getFirst("X-User-ID")).isEqualTo(USER_ID);
            assertThat(headers.getFirst("X-User_Roles")).isEqualTo("MANAGER,SALE_STAFF");
            assertThat(headers.getFirst("X-Signature")).isEqualTo(InternalHeaderSigner.signContext(
                    SECRET, USER_ID, "MANAGER,SALE_STAFF", REQUEST_ID, "Bearer jwt"));
        }

        @Test
        @DisplayName("filter generates a UUID X-Request-ID when absent and signs with it")
        void filter_WhenNoRequestId_ShouldGenerateAndSignCorrelationId() {
            ServerWebExchange forwarded = relay(MockServerHttpRequest.get("/api/orders")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer jwt")
                    .header("X-Signature", "forged")
                    .build(), List.of("MANAGER"));

            HttpHeaders headers = forwarded.getRequest().getHeaders();
            String correlationId = headers.getFirst("X-Request-ID");
            assertThat(correlationId).matches("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-4[0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}$");
            assertThat(headers.get("X-Signature")).containsExactly(InternalHeaderSigner.signContext(
                    SECRET, USER_ID, "MANAGER", correlationId, "Bearer jwt"));
        }
    }
}
