package org.hvtra.apigateway.config;

import org.hvtra.apigateway.filter.RateLimitResponseBodyFilter;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimitResponseBodyFilterTest {

    private final RateLimitResponseBodyFilter filter = new RateLimitResponseBodyFilter();

    @Test
    void writesJsonBodyWhenRateLimiterCompletesWith429() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/orders"));
        // Mô phỏng RequestRateLimiter: đặt header + 429 rồi setComplete() trên response được truyền xuống
        GatewayFilterChain rateLimiter = ex -> {
            ex.getResponse().getHeaders().set("X-RateLimit-Reset-Seconds", "54");
            ex.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
            return ex.getResponse().setComplete();
        };

        filter.filter(exchange, rateLimiter).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(exchange.getResponse().getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(exchange.getResponse().getBodyAsString().block())
                .contains("\"code\":\"RATE_LIMITED\"")
                .contains("sau 54 giây")
                .contains("\"status\":429");
    }

    @Test
    void leavesOtherResponsesUntouched() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/orders"));
        GatewayFilterChain ok = ex -> {
            ex.getResponse().setStatusCode(HttpStatus.NO_CONTENT);
            return ex.getResponse().setComplete();
        };

        filter.filter(exchange, ok).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(exchange.getResponse().getHeaders().getContentType()).isNull();
    }
}
