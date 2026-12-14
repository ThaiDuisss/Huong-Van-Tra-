package org.hvtra.apigateway.session;

import org.hvtra.apigateway.session.SessionTokenResolver.SessionUnavailableException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpCookie;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("SessionTokenWebFilter Unit Tests")
class SessionTokenWebFilterTest {

    static final String SID_COOKIE = "__Host-HVT_SID";
    static final String SID = "s".repeat(43);
    static final String CSRF_KEY = "test-csrf-key-0123456789abcdef0123456789";
    static final String CSRF = CsrfTokenVerifier.compute(CSRF_KEY, SID);
    static final String POS_ORIGIN = "https://pos.example.test";

    private final FakeResolver resolver = new FakeResolver();

    private static WebSessionGatewayProperties properties(boolean enabled, String origins) {
        return new WebSessionGatewayProperties(enabled, SID_COOKIE, "http://identity", origins,
                Duration.ofSeconds(30), Duration.ofSeconds(3), CSRF_KEY);
    }

    private SessionTokenWebFilter filter(boolean enabled) {
        return new SessionTokenWebFilter(properties(enabled, POS_ORIGIN), resolver);
    }

    @Nested
    @DisplayName("filter tests")
    class FilterTests {

        @Test
        @DisplayName("filter adds Bearer from the session, strips only the SID cookie and slides idle")
        void filter_WhenGetWithSessionCookie_ShouldAddBearerAndStripSid() {
            resolver.token = Mono.just("access-1");
            MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/orders")
                    .cookie(new HttpCookie(SID_COOKIE, SID), new HttpCookie("theme", "dark")));

            ServerWebExchange forwarded = run(filter(true), exchange);

            assertThat(forwarded.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer access-1");
            assertThat(forwarded.getRequest().getHeaders().getFirst(HttpHeaders.COOKIE)).isEqualTo("theme=dark");
            assertThat(resolver.calls).containsExactly(SID);
            assertThat(resolver.touches).containsExactly(true);
        }

        @Test
        @DisplayName("filter removes the Cookie header entirely when the SID was the only cookie")
        void filter_WhenSidIsOnlyCookie_ShouldRemoveCookieHeader() {
            resolver.token = Mono.just("access-1");
            MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/orders")
                    .cookie(new HttpCookie(SID_COOKIE, SID)));

            ServerWebExchange forwarded = run(filter(true), exchange);

            assertThat(forwarded.getRequest().getHeaders().containsKey(HttpHeaders.COOKIE)).isFalse();
            assertThat(forwarded.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer access-1");
        }

        @Test
        @DisplayName("filter resolves a background request (X-Background-Request: 1) with touch=false")
        void filter_WhenBackgroundRequest_ShouldNotSlideIdle() {
            resolver.token = Mono.just("access-1");
            MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/notifications/unread-count")
                    .header(WebSessionGatewayProperties.BACKGROUND_HEADER, "1")
                    .cookie(new HttpCookie(SID_COOKIE, SID)));

            run(filter(true), exchange);

            assertThat(resolver.touches).containsExactly(false);
        }

        @Test
        @DisplayName("filter treats X-Background-Request values other than 1 as user activity (touch=true)")
        void filter_WhenBackgroundHeaderNotOne_ShouldSlideIdle() {
            resolver.token = Mono.just("access-1");
            MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/orders")
                    .header(WebSessionGatewayProperties.BACKGROUND_HEADER, "true")
                    .cookie(new HttpCookie(SID_COOKIE, SID)));

            run(filter(true), exchange);

            assertThat(resolver.touches).containsExactly(true);
        }

        @Test
        @DisplayName("filter leaves an existing Authorization header untouched and never resolves the cookie")
        void filter_WhenAuthorizationHeaderPresent_ShouldPassThrough() {
            MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/orders")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer legacy")
                    .cookie(new HttpCookie(SID_COOKIE, SID)));

            ServerWebExchange forwarded = run(filter(true), exchange);

            assertThat(forwarded.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer legacy");
            assertThat(resolver.calls).isEmpty();
        }

        @Test
        @DisplayName("filter does nothing when web session is disabled")
        void filter_WhenDisabled_ShouldPassThrough() {
            MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/orders")
                    .cookie(new HttpCookie(SID_COOKIE, SID)));

            ServerWebExchange forwarded = run(filter(false), exchange);

            assertThat(forwarded.getRequest().getHeaders().containsKey(HttpHeaders.AUTHORIZATION)).isFalse();
            assertThat(resolver.calls).isEmpty();
        }

        @Test
        @DisplayName("filter passes requests without a SID cookie (or with a blank one) unchanged")
        void filter_WhenNoOrBlankCookie_ShouldPassThrough() {
            MockServerWebExchange noCookie = MockServerWebExchange.from(MockServerHttpRequest.post("/api/orders"));
            MockServerWebExchange blank = MockServerWebExchange.from(MockServerHttpRequest.post("/api/orders")
                    .cookie(new HttpCookie(SID_COOKIE, " ")));

            assertThat(run(filter(true), noCookie)).isNotNull();
            assertThat(run(filter(true), blank)).isNotNull();
            assertThat(resolver.calls).isEmpty();
            assertThat(noCookie.getResponse().getStatusCode()).isNull();
        }

        @ParameterizedTest(name = "path={0}")
        @ValueSource(strings = {"/actuator/health", "/api/payments/webhooks/sepay"})
        @DisplayName("filter skips health and payment webhook paths even with a SID cookie")
        void filter_WhenExcludedPath_ShouldNotResolveSession(String path) {
            MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.post(path)
                    .cookie(new HttpCookie(SID_COOKIE, SID)));

            ServerWebExchange forwarded = run(filter(true), exchange);

            assertThat(forwarded).isNotNull();
            assertThat(resolver.calls).isEmpty();
        }

        @Test
        @DisplayName("filter rejects POST without X-CSRF-Token with 403 CSRF_INVALID before resolving")
        void filter_WhenPostWithoutCsrf_ShouldReturnCsrfInvalid() {
            MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.post("/api/orders")
                    .header(HttpHeaders.ORIGIN, POS_ORIGIN)
                    .cookie(new HttpCookie(SID_COOKIE, SID)));

            ServerWebExchange forwarded = run(filter(true), exchange);

            assertThat(forwarded).isNull();
            assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(exchange.getResponse().getBodyAsString().block()).contains("\"code\":\"CSRF_INVALID\"");
            assertThat(resolver.calls).isEmpty();
        }

        @Test
        @DisplayName("filter rejects POST carrying the CSRF token of another session")
        void filter_WhenCsrfOfAnotherSession_ShouldReturnForbidden() {
            MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.post("/api/orders")
                    .header(HttpHeaders.ORIGIN, POS_ORIGIN)
                    .header(WebSessionGatewayProperties.CSRF_HEADER, CsrfTokenVerifier.compute(CSRF_KEY, "o".repeat(43)))
                    .cookie(new HttpCookie(SID_COOKIE, SID)));

            run(filter(true), exchange);

            assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(exchange.getResponse().getBodyAsString().block()).contains("\"code\":\"CSRF_INVALID\"");
            assertThat(resolver.calls).isEmpty();
        }

        @ParameterizedTest(name = "method={0}")
        @ValueSource(strings = {"PUT", "PATCH", "DELETE"})
        @DisplayName("filter requires the CSRF token for every unsafe method")
        void filter_WhenUnsafeMethodWithoutCsrf_ShouldReturnForbidden(String method) {
            MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest
                    .method(HttpMethod.valueOf(method), "/api/orders/1")
                    .cookie(new HttpCookie(SID_COOKIE, SID)));

            run(filter(true), exchange);

            assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(resolver.calls).isEmpty();
        }

        @ParameterizedTest(name = "method={0}")
        @ValueSource(strings = {"HEAD", "OPTIONS"})
        @DisplayName("filter does not require CSRF for safe methods")
        void filter_WhenSafeMethodWithoutCsrf_ShouldResolveSession(String method) {
            resolver.token = Mono.just("access-1");
            MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest
                    .method(HttpMethod.valueOf(method), "/api/orders")
                    .header(HttpHeaders.ORIGIN, "https://evil.example.test")
                    .cookie(new HttpCookie(SID_COOKIE, SID)));

            ServerWebExchange forwarded = run(filter(true), exchange);

            assertThat(forwarded.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer access-1");
        }

        @Test
        @DisplayName("filter rejects POST from a foreign Origin with 403 ORIGIN_INVALID even with a valid CSRF token")
        void filter_WhenForeignOrigin_ShouldReturnOriginInvalid() {
            MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.post("/api/orders")
                    .header(HttpHeaders.ORIGIN, "https://evil.example.test")
                    .header(WebSessionGatewayProperties.CSRF_HEADER, CSRF)
                    .cookie(new HttpCookie(SID_COOKIE, SID)));

            run(filter(true), exchange);

            assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(exchange.getResponse().getBodyAsString().block()).contains("\"code\":\"ORIGIN_INVALID\"");
            assertThat(resolver.calls).isEmpty();
        }

        @Test
        @DisplayName("filter forwards POST with a valid CSRF token and allowed Origin with Bearer")
        void filter_WhenValidCsrfAndOrigin_ShouldForwardWithBearer() {
            resolver.token = Mono.just("access-1");
            MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.post("/api/orders")
                    .header(HttpHeaders.ORIGIN, POS_ORIGIN)
                    .header(WebSessionGatewayProperties.CSRF_HEADER, CSRF)
                    .cookie(new HttpCookie(SID_COOKIE, SID)));

            ServerWebExchange forwarded = run(filter(true), exchange);

            assertThat(forwarded.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer access-1");
            assertThat(resolver.touches).containsExactly(true);
        }

        @Test
        @DisplayName("filter forwards an expired session anonymously, marks SESSION_EXPIRED and clears the cookie")
        void filter_WhenSessionExpired_ShouldForwardWithoutAuthAndClearCookie() {
            resolver.token = Mono.empty();
            MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/orders")
                    .cookie(new HttpCookie(SID_COOKIE, SID)));

            ServerWebExchange forwarded = run(filter(true), exchange);

            assertThat(forwarded.getRequest().getHeaders().containsKey(HttpHeaders.AUTHORIZATION)).isFalse();
            assertThat(forwarded.getRequest().getHeaders().containsKey(HttpHeaders.COOKIE)).isFalse();
            assertThat((String) forwarded.getAttribute(SessionTokenWebFilter.AUTH_ERROR_ATTRIBUTE)).isEqualTo("SESSION_EXPIRED");
            ResponseCookie cleared = exchange.getResponse().getCookies().getFirst(SID_COOKIE);
            assertThat(cleared).isNotNull();
            assertThat(cleared.getValue()).isEmpty();
            assertThat(cleared.getMaxAge()).isEqualTo(Duration.ZERO);
            assertThat(cleared.isHttpOnly()).isTrue();
            assertThat(cleared.isSecure()).isTrue();
            assertThat(cleared.getPath()).isEqualTo("/");
            assertThat(cleared.getSameSite()).isEqualTo("Lax");
        }

        @Test
        @DisplayName("filter returns 503 IAM_UNAVAILABLE when Identity cannot resolve the session (fail closed)")
        void filter_WhenIdentityUnavailable_ShouldReturnServiceUnavailable() {
            resolver.token = Mono.error(new SessionUnavailableException("down"));
            MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/orders")
                    .cookie(new HttpCookie(SID_COOKIE, SID)));

            ServerWebExchange forwarded = run(filter(true), exchange);

            assertThat(forwarded).isNull();
            assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(exchange.getResponse().getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("5");
            assertThat(exchange.getResponse().getBodyAsString().block()).contains("\"code\":\"IAM_UNAVAILABLE\"");
        }

        @Test
        @DisplayName("filter evicts the cached token on POST /api/auth/logout and passes through without resolving")
        void filter_WhenAuthLogout_ShouldEvictAndPassThrough() {
            MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.post("/api/auth/logout")
                    .cookie(new HttpCookie(SID_COOKIE, SID)));

            ServerWebExchange forwarded = run(filter(true), exchange);

            assertThat(forwarded).isNotNull();
            assertThat(resolver.evicted).containsExactly(SID);
            assertThat(resolver.calls).isEmpty();
        }

        @Test
        @DisplayName("filter does not evict on GET /api/auth/session and does not require CSRF on /api/auth/**")
        void filter_WhenAuthGet_ShouldPassThroughWithoutEvict() {
            MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/auth/session")
                    .cookie(new HttpCookie(SID_COOKIE, SID)));

            ServerWebExchange forwarded = run(filter(true), exchange);

            assertThat(forwarded).isNotNull();
            assertThat(resolver.evicted).isEmpty();
            assertThat(resolver.calls).isEmpty();
        }
    }

    @Nested
    @DisplayName("passesOriginCheck tests")
    class PassesOriginCheckTests {

        private final SessionTokenWebFilter filter = filter(true);

        @Test
        @DisplayName("passesOriginCheck accepts an allowed Origin and rejects a foreign one")
        void passesOriginCheck_WhenOriginHeader_ShouldMatchAllowList() {
            assertThat(filter.passesOriginCheck(MockServerHttpRequest.post("/api/orders")
                    .header(HttpHeaders.ORIGIN, POS_ORIGIN).build())).isTrue();
            assertThat(filter.passesOriginCheck(MockServerHttpRequest.post("/api/orders")
                    .header(HttpHeaders.ORIGIN, "https://evil.example.test").build())).isFalse();
        }

        @Test
        @DisplayName("passesOriginCheck falls back to the Referer origin when Origin is absent")
        void passesOriginCheck_WhenOnlyReferer_ShouldUseRefererOrigin() {
            assertThat(filter.passesOriginCheck(MockServerHttpRequest.post("/api/orders")
                    .header(HttpHeaders.REFERER, "https://pos.example.test/pos/sale?x=1").build())).isTrue();
            assertThat(filter.passesOriginCheck(MockServerHttpRequest.post("/api/orders")
                    .header(HttpHeaders.REFERER, "https://evil.example.test/phish").build())).isFalse();
            assertThat(filter.passesOriginCheck(MockServerHttpRequest.post("/api/orders")
                    .header(HttpHeaders.REFERER, "https://pos.example.test").build())).isTrue();
        }

        @Test
        @DisplayName("passesOriginCheck accepts requests with neither Origin nor Referer (CSRF token decides)")
        void passesOriginCheck_WhenNoOriginAndNoReferer_ShouldAccept() {
            assertThat(filter.passesOriginCheck(MockServerHttpRequest.post("/api/orders").build())).isTrue();
        }

        @Test
        @DisplayName("passesOriginCheck prefers Origin over Referer")
        void passesOriginCheck_WhenOriginForeignAndRefererAllowed_ShouldReject() {
            assertThat(filter.passesOriginCheck(MockServerHttpRequest.post("/api/orders")
                    .header(HttpHeaders.ORIGIN, "https://evil.example.test")
                    .header(HttpHeaders.REFERER, "https://pos.example.test/pos").build())).isFalse();
        }
    }

    static ServerWebExchange run(SessionTokenWebFilter filter, MockServerWebExchange exchange) {
        AtomicReference<ServerWebExchange> forwarded = new AtomicReference<>();
        filter.filter(exchange, next -> {
            forwarded.set(next);
            return Mono.empty();
        }).block();
        return forwarded.get();
    }

    static class FakeResolver implements SessionTokenResolver {
        Mono<String> token = Mono.empty();
        final List<String> calls = new ArrayList<>();
        final List<Boolean> touches = new ArrayList<>();
        final List<String> evicted = new ArrayList<>();

        @Override
        public Mono<String> resolve(String sessionId, boolean touch) {
            calls.add(sessionId);
            touches.add(touch);
            return token;
        }

        @Override
        public void evict(String sessionId) {
            evicted.add(sessionId);
        }
    }
}
