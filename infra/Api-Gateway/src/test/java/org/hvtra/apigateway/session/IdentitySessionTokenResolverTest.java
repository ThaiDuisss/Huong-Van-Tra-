package org.hvtra.apigateway.session;

import org.hvtra.apigateway.session.SessionTokenResolver.SessionUnavailableException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("IdentitySessionTokenResolver Unit Tests")
class IdentitySessionTokenResolverTest {

    private static final String SECRET = "test-gateway-relay-secret-0123456789";
    private static final String CSRF_KEY = "test-csrf-key-0123456789abcdef0123456789";
    private static final Instant NOW = Instant.parse("2026-11-26T03:00:00Z");
    private static final String SID = "sid-1";

    private final List<ClientRequest> requests = new ArrayList<>();

    private static WebSessionGatewayProperties properties(Duration cacheTtl, Duration timeout) {
        return new WebSessionGatewayProperties(true, "__Host-HVT_SID", "http://identity", "https://pos.example.test",
                cacheTtl, timeout, CSRF_KEY);
    }

    private IdentitySessionTokenResolver resolver(ExchangeFunction exchange, Duration cacheTtl, Duration timeout) {
        return new IdentitySessionTokenResolver(
                WebClient.builder().baseUrl("http://identity").exchangeFunction(request -> {
                    requests.add(request);
                    return exchange.exchange(request);
                }).build(),
                properties(cacheTtl, timeout), SECRET, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private IdentitySessionTokenResolver resolver(HttpStatus status, String body) {
        return resolver(request -> Mono.just(response(status, body)), Duration.ofSeconds(30), Duration.ofSeconds(3));
    }

    private static ClientResponse response(HttpStatus status, String body) {
        return ClientResponse.create(status)
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .body(body)
                .build();
    }

    private static String active(String token, long expiresAt) {
        return "{\"active\":true,\"subject\":\"user-1\",\"accessToken\":\"" + token + "\",\"expiresAt\":" + expiresAt + "}";
    }

    @Nested
    @DisplayName("resolve tests")
    class ResolveTests {

        @Test
        @DisplayName("resolve returns the token of an active session, signs as service:api-gateway and caches it")
        void resolve_WhenActiveSession_ShouldReturnTokenSignAndCache() {
            IdentitySessionTokenResolver resolver = resolver(HttpStatus.OK, active("access-1", NOW.plusSeconds(300).getEpochSecond()));

            assertThat(resolver.resolve(SID, true).block()).isEqualTo("access-1");
            assertThat(resolver.resolve(SID, true).block()).isEqualTo("access-1");

            assertThat(requests).hasSize(1);
            assertThat(resolver.cacheSize()).isEqualTo(1);
            ClientRequest request = requests.get(0);
            assertThat(request.method().name()).isEqualTo("POST");
            assertThat(request.url().getPath()).isEqualTo("/internal/identity/sessions/resolve");
            assertThat(request.headers().getFirst("X-User-ID")).isEqualTo("service:api-gateway");
            assertThat(request.headers().getFirst("X-User_Roles")).isEqualTo("SYSTEM");
            assertThat(request.headers().getFirst("Authorization")).isEqualTo("Bearer service:api-gateway");
            assertThat(request.headers().getFirst("X-Request-ID"))
                    .matches("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-4[0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}$");
            String expected = InternalHeaderSigner.signContext(SECRET, "service:api-gateway", "SYSTEM",
                    request.headers().getFirst("X-Request-ID"), "Bearer service:api-gateway");
            assertThat(request.headers().getFirst("X-Signature")).isEqualTo(expected);
        }

        @Test
        @DisplayName("resolve calls Identity only once for concurrent lookups of the same session")
        void resolve_WhenConcurrentLookups_ShouldCallIdentityOnce() {
            long exp = NOW.plusSeconds(300).getEpochSecond();
            IdentitySessionTokenResolver resolver = resolver(request -> Mono.delay(Duration.ofMillis(100))
                    .map(ignored -> response(HttpStatus.OK, active("access-1", exp))), Duration.ofSeconds(30), Duration.ofSeconds(3));

            List<String> tokens = Mono.zip(resolver.resolve(SID, true), resolver.resolve(SID, true),
                    resolver.resolve(SID, true)).map(t -> List.of(t.getT1(), t.getT2(), t.getT3())).block();

            assertThat(tokens).containsOnly("access-1");
            assertThat(requests).hasSize(1);
        }

        @Test
        @DisplayName("resolve does not cache a token that expires within the 30 s safety margin")
        void resolve_WhenTokenAboutToExpire_ShouldNotCache() {
            IdentitySessionTokenResolver resolver = resolver(HttpStatus.OK, active("access-1", NOW.plusSeconds(20).getEpochSecond()));

            resolver.resolve(SID, true).block();
            resolver.resolve(SID, true).block();

            assertThat(requests).hasSize(2);
            assertThat(resolver.cacheSize()).isZero();
        }

        @Test
        @DisplayName("resolve does not cache when expiresAt is exactly now + 30 s (boundary)")
        void resolve_WhenTokenExpiresAtMarginBoundary_ShouldNotCache() {
            IdentitySessionTokenResolver resolver = resolver(HttpStatus.OK, active("access-1", NOW.plusSeconds(30).getEpochSecond()));

            assertThat(resolver.resolve(SID, true).block()).isEqualTo("access-1");

            assertThat(resolver.cacheSize()).isZero();
        }

        @Test
        @DisplayName("resolve caches a token that expires at now + 31 s (one second past the margin)")
        void resolve_WhenTokenExpiresJustAfterMargin_ShouldCache() {
            IdentitySessionTokenResolver resolver = resolver(HttpStatus.OK, active("access-1", NOW.plusSeconds(31).getEpochSecond()));

            resolver.resolve(SID, true).block();

            assertThat(resolver.cacheSize()).isEqualTo(1);
        }

        @Test
        @DisplayName("resolve does not cache when cache-ttl is zero")
        void resolve_WhenCacheTtlZero_ShouldCallIdentityEveryTime() {
            IdentitySessionTokenResolver resolver = resolver(
                    request -> Mono.just(response(HttpStatus.OK, active("access-1", NOW.plusSeconds(300).getEpochSecond()))),
                    Duration.ZERO, Duration.ofSeconds(3));

            resolver.resolve(SID, true).block();
            resolver.resolve(SID, true).block();

            assertThat(requests).hasSize(2);
        }

        @Test
        @DisplayName("resolve keeps sessions separate: another SID triggers its own Identity call")
        void resolve_WhenDifferentSessions_ShouldCacheEachSeparately() {
            IdentitySessionTokenResolver resolver = resolver(HttpStatus.OK, active("access-1", NOW.plusSeconds(300).getEpochSecond()));

            resolver.resolve("sid-1", true).block();
            resolver.resolve("sid-2", false).block();

            assertThat(requests).hasSize(2);
            assertThat(resolver.cacheSize()).isEqualTo(2);
        }

        @Test
        @DisplayName("resolve returns empty for an inactive session")
        void resolve_WhenInactiveSession_ShouldReturnEmpty() {
            IdentitySessionTokenResolver resolver = resolver(HttpStatus.OK, "{\"active\":false}");

            assertThat(resolver.resolve(SID, true).block()).isNull();
            assertThat(resolver.cacheSize()).isZero();
        }

        @Test
        @DisplayName("resolve returns empty when Identity says active but omits the access token")
        void resolve_WhenActiveWithoutToken_ShouldReturnEmpty() {
            IdentitySessionTokenResolver resolver = resolver(HttpStatus.OK, "{\"active\":true,\"accessToken\":null}");

            assertThat(resolver.resolve(SID, true).block()).isNull();
        }

        @Test
        @DisplayName("resolve maps an Identity 5xx response to SessionUnavailableException")
        void resolve_WhenIdentityReturns503_ShouldThrowSessionUnavailable() {
            IdentitySessionTokenResolver resolver = resolver(HttpStatus.SERVICE_UNAVAILABLE, "{\"code\":\"IAM_UNAVAILABLE\"}");

            assertThatThrownBy(() -> resolver.resolve(SID, true).block())
                    .isInstanceOf(SessionUnavailableException.class)
                    .hasMessage("Identity session resolve failed");
        }

        @Test
        @DisplayName("resolve maps a 403 from Identity (gateway signature rejected) to SessionUnavailableException")
        void resolve_WhenIdentityReturns403_ShouldThrowSessionUnavailable() {
            IdentitySessionTokenResolver resolver = resolver(HttpStatus.FORBIDDEN, "{\"code\":\"FORBIDDEN\"}");

            assertThatThrownBy(() -> resolver.resolve(SID, true).block())
                    .isInstanceOf(SessionUnavailableException.class);
        }

        @Test
        @DisplayName("resolve maps a slow Identity (beyond resolve-timeout) to SessionUnavailableException")
        void resolve_WhenIdentityTimesOut_ShouldThrowSessionUnavailable() {
            IdentitySessionTokenResolver resolver = resolver(request -> Mono.delay(Duration.ofMillis(500))
                    .map(ignored -> response(HttpStatus.OK, active("access-1", NOW.plusSeconds(300).getEpochSecond()))),
                    Duration.ofSeconds(30), Duration.ofMillis(50));

            assertThatThrownBy(() -> resolver.resolve(SID, true).block())
                    .isInstanceOf(SessionUnavailableException.class);
        }

        @Test
        @DisplayName("resolve maps a connection error to SessionUnavailableException and does not cache the failure")
        void resolve_WhenConnectionFails_ShouldThrowAndRetryNextTime() {
            IdentitySessionTokenResolver resolver = resolver(
                    request -> Mono.error(new IllegalStateException("Connection refused")),
                    Duration.ofSeconds(30), Duration.ofSeconds(3));

            assertThatThrownBy(() -> resolver.resolve(SID, true).block()).isInstanceOf(SessionUnavailableException.class);
            assertThatThrownBy(() -> resolver.resolve(SID, true).block()).isInstanceOf(SessionUnavailableException.class);
            assertThat(requests).hasSize(2);
        }
    }

    @Nested
    @DisplayName("evict tests")
    class EvictTests {

        @Test
        @DisplayName("evict drops the cached token so the next lookup calls Identity again")
        void evict_WhenCached_ShouldForceNextLookup() {
            IdentitySessionTokenResolver resolver = resolver(HttpStatus.OK, active("access-1", NOW.plusSeconds(300).getEpochSecond()));

            resolver.resolve(SID, true).block();
            resolver.evict(SID);
            resolver.resolve(SID, true).block();

            assertThat(requests).hasSize(2);
        }

        @Test
        @DisplayName("evict ignores a null session id and unknown sessions")
        void evict_WhenNullOrUnknown_ShouldBeNoop() {
            IdentitySessionTokenResolver resolver = resolver(HttpStatus.OK, active("access-1", NOW.plusSeconds(300).getEpochSecond()));
            resolver.resolve(SID, true).block();

            resolver.evict(null);
            resolver.evict("sid-unknown");

            assertThat(resolver.cacheSize()).isEqualTo(1);
        }
    }
}
