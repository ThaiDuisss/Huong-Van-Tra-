package org.hvtra.apigateway.session;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.authentication.BadCredentialsException;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("GatewayAuthErrors Unit Tests")
class GatewayAuthErrorsTest {

    private static MockServerWebExchange exchange() {
        return MockServerWebExchange.from(MockServerHttpRequest.get("/api/orders"));
    }

    @Nested
    @DisplayName("write tests")
    class WriteTests {

        @Test
        @DisplayName("write renders 401 as JSON {code,message} with no-store and WWW-Authenticate invalid_session")
        void write_WhenUnauthorized_ShouldAddWwwAuthenticate() {
            MockServerWebExchange exchange = exchange();

            GatewayAuthErrors.write(exchange, HttpStatus.UNAUTHORIZED, "NO_SESSION", "Not signed in").block();

            assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(exchange.getResponse().getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
            assertThat(exchange.getResponse().getHeaders().getCacheControl()).isEqualTo("no-store");
            assertThat(exchange.getResponse().getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE))
                    .isEqualTo("Bearer error=\"invalid_session\"");
            assertThat(exchange.getResponse().getHeaders().containsKey(HttpHeaders.RETRY_AFTER)).isFalse();
            assertThat(exchange.getResponse().getBodyAsString().block())
                    .isEqualTo("{\"code\":\"NO_SESSION\",\"message\":\"Not signed in\"}");
        }

        @Test
        @DisplayName("write renders 503 with Retry-After: 5 and no WWW-Authenticate")
        void write_WhenServiceUnavailable_ShouldAddRetryAfter() {
            MockServerWebExchange exchange = exchange();

            GatewayAuthErrors.write(exchange, HttpStatus.SERVICE_UNAVAILABLE, "IAM_UNAVAILABLE", "Try again").block();

            assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(exchange.getResponse().getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("5");
            assertThat(exchange.getResponse().getHeaders().containsKey(HttpHeaders.WWW_AUTHENTICATE)).isFalse();
        }

        @Test
        @DisplayName("write renders 403 without WWW-Authenticate or Retry-After")
        void write_WhenForbidden_ShouldOnlyWriteBody() {
            MockServerWebExchange exchange = exchange();

            GatewayAuthErrors.write(exchange, HttpStatus.FORBIDDEN, "CSRF_INVALID", "Bad token").block();

            assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(exchange.getResponse().getHeaders().containsKey(HttpHeaders.WWW_AUTHENTICATE)).isFalse();
            assertThat(exchange.getResponse().getHeaders().containsKey(HttpHeaders.RETRY_AFTER)).isFalse();
        }

        @Test
        @DisplayName("write replaces double quotes in the message so the JSON stays valid")
        void write_WhenMessageHasQuotes_ShouldEscapeAsSingleQuotes() {
            MockServerWebExchange exchange = exchange();

            GatewayAuthErrors.write(exchange, HttpStatus.FORBIDDEN, "ORIGIN_INVALID", "Origin \"evil\" denied").block();

            assertThat(exchange.getResponse().getBodyAsString().block())
                    .isEqualTo("{\"code\":\"ORIGIN_INVALID\",\"message\":\"Origin 'evil' denied\"}");
        }

        @Test
        @DisplayName("write does nothing when the response is already committed")
        void write_WhenResponseCommitted_ShouldNotOverwrite() {
            MockServerWebExchange exchange = exchange();
            exchange.getResponse().setStatusCode(HttpStatus.OK);
            exchange.getResponse().setComplete().block();

            GatewayAuthErrors.write(exchange, HttpStatus.UNAUTHORIZED, "NO_SESSION", "Not signed in").block();

            assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.OK);
        }
    }

    @Nested
    @DisplayName("entryPoint tests")
    class EntryPointTests {

        @Test
        @DisplayName("entryPoint reports NO_SESSION when the request carries neither session nor Bearer")
        void entryPoint_WhenNoCredentials_ShouldReturnNoSession() {
            MockServerWebExchange exchange = exchange();

            GatewayAuthErrors.entryPoint().commence(exchange, null).block();

            assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(exchange.getResponse().getBodyAsString().block()).contains("\"code\":\"NO_SESSION\"");
            assertThat(exchange.getResponse().getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).contains("invalid_session");
        }

        @Test
        @DisplayName("entryPoint reports SESSION_EXPIRED when the session filter marked the exchange")
        void entryPoint_WhenSessionExpiredAttribute_ShouldReturnSessionExpired() {
            MockServerWebExchange exchange = exchange();
            exchange.getAttributes().put(SessionTokenWebFilter.AUTH_ERROR_ATTRIBUTE, "SESSION_EXPIRED");

            GatewayAuthErrors.entryPoint().commence(exchange, null).block();

            assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(exchange.getResponse().getBodyAsString().block()).contains("\"code\":\"SESSION_EXPIRED\"");
        }

        @Test
        @DisplayName("entryPoint reports TOKEN_INVALID when a Bearer token was rejected")
        void entryPoint_WhenBearerRejected_ShouldReturnTokenInvalid() {
            MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/orders")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"));

            GatewayAuthErrors.entryPoint().commence(exchange, new BadCredentialsException("Jwt expired at 2026-11-26T02:55:00Z")).block();

            assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(exchange.getResponse().getBodyAsString().block()).contains("\"code\":\"TOKEN_INVALID\"");
        }

        @Test
        @DisplayName("entryPoint prefers SESSION_EXPIRED over TOKEN_INVALID when both apply")
        void entryPoint_WhenSessionExpiredAndBearer_ShouldReturnSessionExpired() {
            MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/orders")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"));
            exchange.getAttributes().put(SessionTokenWebFilter.AUTH_ERROR_ATTRIBUTE, "SESSION_EXPIRED");

            GatewayAuthErrors.entryPoint().commence(exchange, new BadCredentialsException("bad")).block();

            assertThat(exchange.getResponse().getBodyAsString().block()).contains("\"code\":\"SESSION_EXPIRED\"");
        }
    }
}
