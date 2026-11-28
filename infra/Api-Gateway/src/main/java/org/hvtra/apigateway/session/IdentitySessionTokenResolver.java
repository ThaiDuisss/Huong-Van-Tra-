package org.hvtra.apigateway.session;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Hỏi Identity-Service ({@code POST /internal/identity/sessions/resolve}) để đổi SID → access token, ký header
 * nội bộ với danh tính {@code service:api-gateway}. Kết quả cache ngắn trong bộ nhớ theo SHA-256 của SID.
 * Không bao giờ log SID hay token.
 */
@Slf4j
@Component
public class IdentitySessionTokenResolver implements SessionTokenResolver {

    static final String GATEWAY_IDENTITY = "service:api-gateway";
    static final String RESOLVE_PATH = "/internal/identity/sessions/resolve";
    private static final Duration EXPIRY_MARGIN = Duration.ofSeconds(30);
    private static final int MAX_CACHE_ENTRIES = 10_000;

    private final WebClient webClient;
    private final WebSessionGatewayProperties properties;
    private final String headerSecret;
    private final Clock clock;
    private final Map<String, CachedToken> cache = new ConcurrentHashMap<>();
    /** Lời gọi Identity đang chạy theo SID: trang mở ra bắn nhiều request cùng lúc chỉ resolve một lần. */
    private final Map<String, Mono<String>> inFlight = new ConcurrentHashMap<>();

    @Autowired
    public IdentitySessionTokenResolver(WebClient.Builder webClientBuilder,
                                        WebSessionGatewayProperties properties,
                                        @Value("${security.internal.header-secret}") String headerSecret) {
        this(webClientBuilder.baseUrl(properties.getIdentityUrl()).build(), properties, headerSecret, Clock.systemUTC());
    }

    IdentitySessionTokenResolver(WebClient webClient, WebSessionGatewayProperties properties,
                                 String headerSecret, Clock clock) {
        this.webClient = webClient;
        this.properties = properties;
        this.headerSecret = headerSecret;
        this.clock = clock;
    }

    @Override
    public Mono<String> resolve(String sessionId, boolean touch) {
        String key = hash(sessionId);
        CachedToken cached = cache.get(key);
        Instant now = clock.instant();
        if (cached != null) {
            if (cached.cachedUntil().isAfter(now)) {
                return Mono.just(cached.accessToken());
            }
            cache.remove(key, cached);
        }
        // Cache trúng thì không gọi Identity, nên idle chỉ được gia hạn mỗi lần cache hết (<= cache-ttl).
        return inFlight.computeIfAbsent(key, ignored -> callIdentity(sessionId, touch)
                .flatMap(body -> {
                    if (!body.path("active").asBoolean(false) || !body.hasNonNull("accessToken")) {
                        return Mono.<String>empty();
                    }
                    String token = body.path("accessToken").asText();
                    Instant expiresAt = Instant.ofEpochSecond(body.path("expiresAt").asLong(0));
                    remember(key, token, expiresAt);
                    return Mono.just(token);
                })
                .doFinally(signal -> inFlight.remove(key))
                .cache());
    }

    @Override
    public void evict(String sessionId) {
        if (sessionId != null) {
            cache.remove(hash(sessionId));
        }
    }

    int cacheSize() {
        return cache.size();
    }

    private Mono<JsonNode> callIdentity(String sessionId, boolean touch) {
        String correlationId = UUID.randomUUID().toString();
        String authorization = "Bearer " + GATEWAY_IDENTITY;
        String roles = "SYSTEM";
        return webClient.post()
                .uri(RESOLVE_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-User-ID", GATEWAY_IDENTITY)
                .header("X-User_Roles", roles)
                .header("X-Request-ID", correlationId)
                .header("Authorization", authorization)
                .header("X-Signature", InternalHeaderSigner.signContext(
                        headerSecret, GATEWAY_IDENTITY, roles, correlationId, authorization))
                .bodyValue(Map.of("sessionId", sessionId, "touch", touch))
                .retrieve()
                .bodyToMono(JsonNode.class)
                .timeout(properties.getResolveTimeout())
                .onErrorMap(ex -> !(ex instanceof SessionUnavailableException), ex -> {
                    int status = ex instanceof WebClientResponseException response ? response.getStatusCode().value() : 0;
                    log.warn("Session resolve failed: status={}, error={}, requestId={}",
                            status, ex.getClass().getSimpleName(), correlationId);
                    return new SessionUnavailableException("Identity session resolve failed");
                });
    }

    private void remember(String key, String token, Instant expiresAt) {
        Instant now = clock.instant();
        Instant byTtl = now.plus(properties.getCacheTtl());
        Instant byExpiry = expiresAt.minus(EXPIRY_MARGIN);
        Instant until = byTtl.isBefore(byExpiry) ? byTtl : byExpiry;
        if (!until.isAfter(now)) {
            return;
        }
        if (cache.size() >= MAX_CACHE_ENTRIES) {
            cache.entrySet().removeIf(entry -> !entry.getValue().cachedUntil().isAfter(now));
            if (cache.size() >= MAX_CACHE_ENTRIES) {
                cache.clear();
            }
        }
        cache.put(key, new CachedToken(token, until));
    }

    private static String hash(String sessionId) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(sessionId.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private record CachedToken(String accessToken, Instant cachedUntil) {
        @Override
        public String toString() {
            return "CachedToken{cachedUntil=" + cachedUntil + "}";
        }
    }
}
