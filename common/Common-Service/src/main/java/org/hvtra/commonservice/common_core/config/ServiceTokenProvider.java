package org.hvtra.commonservice.common_core.config;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Lấy và cache access token {@code client_credentials} của chính service này từ Keycloak, dùng cho lời gọi
 * service-to-service chạy nền (Kafka, @Scheduled, @Async), thay cho header HMAC tự ký.
 * <p>
 * Chưa cấu hình client secret thì {@link #isConfigured()} = false và {@link FeignConfig} giữ cách ký HMAC cũ,
 * để chuyển từng service một. Secret chỉ đọc từ env, không bao giờ log.
 */
@Slf4j
public class ServiceTokenProvider {

    /** Làm mới sớm hơn hạn thật để token không hết hạn giữa đường. */
    static final Duration REFRESH_SKEW = Duration.ofSeconds(30);

    private final String tokenUri;
    private final String clientId;
    private final String clientSecret;
    private final RestClient restClient;
    private final Clock clock;

    private String cachedToken;
    private Instant cachedUntil = Instant.EPOCH;

    public ServiceTokenProvider(String tokenUri, String clientId, String clientSecret) {
        this(tokenUri, clientId, clientSecret, RestClient.create(), Clock.systemUTC());
    }

    ServiceTokenProvider(String tokenUri, String clientId, String clientSecret, RestClient restClient, Clock clock) {
        this.tokenUri = tokenUri;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.restClient = restClient;
        this.clock = clock;
    }

    public boolean isConfigured() {
        return notBlank(tokenUri) && notBlank(clientId) && notBlank(clientSecret);
    }

    public String clientId() {
        return clientId;
    }

    /** Token còn hạn (lấy mới nếu cần). Lỗi lấy token ném {@link IllegalStateException} để lời gọi Feign thất bại rõ ràng. */
    public synchronized String getToken() {
        if (!isConfigured()) {
            throw new IllegalStateException("Service client credentials are not configured");
        }
        Instant now = clock.instant();
        if (cachedToken != null && now.isBefore(cachedUntil)) {
            return cachedToken;
        }
        TokenResponse response = requestToken();
        if (response == null || !notBlank(response.accessToken())) {
            throw new IllegalStateException("Token endpoint returned no access_token for client " + clientId);
        }
        long lifetime = response.expiresIn() == null ? 60 : response.expiresIn();
        cachedToken = response.accessToken();
        cachedUntil = now.plusSeconds(lifetime).minus(REFRESH_SKEW);
        log.debug("Service token refreshed: client={}, expiresInSeconds={}", clientId, lifetime);
        return cachedToken;
    }

    private TokenResponse requestToken() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        try {
            return restClient.post()
                    .uri(tokenUri)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(form)
                    .retrieve()
                    .body(TokenResponse.class);
        } catch (RestClientException ex) {
            // Không log body/secret; chỉ loại lỗi.
            log.error("Service token request failed: client={}, tokenUri={}, error={}",
                    clientId, tokenUri, ex.getClass().getSimpleName());
            throw new IllegalStateException("Cannot obtain service token for client " + clientId, ex);
        }
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    record TokenResponse(
            @JsonProperty("access_token") String accessToken,
            @JsonProperty("expires_in") Long expiresIn) {
    }
}
