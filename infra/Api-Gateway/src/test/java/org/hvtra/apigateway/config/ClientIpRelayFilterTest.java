package org.hvtra.apigateway.config;

import org.hvtra.apigateway.filter.ClientIpRelayFilter;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class ClientIpRelayFilterTest {

    private final ClientIpRelayFilter filter = new ClientIpRelayFilter();

    private ServerWebExchange relay(MockServerHttpRequest.BaseBuilder<?> request) {
        AtomicReference<ServerWebExchange> forwarded = new AtomicReference<>();
        GatewayFilterChain chain = exchange -> {
            forwarded.set(exchange);
            return Mono.empty();
        };
        filter.filter(MockServerWebExchange.from(request), chain).block();
        return forwarded.get();
    }

    @Test
    void relaysResolvedRemoteAddressWhenForwardedHeaderWasConsumed() {
        ServerWebExchange out = relay(MockServerHttpRequest.get("/api/orders")
                .remoteAddress(new InetSocketAddress("203.0.113.10", 51000)));

        assertThat(out.getRequest().getHeaders().getFirst("X-Forwarded-For")).isEqualTo("203.0.113.10");
        assertThat(out.getRequest().getHeaders().getFirst("X-Real-IP")).isEqualTo("203.0.113.10");
    }

    @Test
    void keepsOnlyTheFirstForwardedAddress() {
        ServerWebExchange out = relay(MockServerHttpRequest.get("/api/orders")
                .header("X-Forwarded-For", "198.51.100.7, 172.18.0.1")
                .header("X-Real-IP", "172.18.0.1")
                .remoteAddress(new InetSocketAddress("172.18.0.3", 51000)));

        assertThat(out.getRequest().getHeaders().get("X-Forwarded-For")).containsExactly("198.51.100.7");
        assertThat(out.getRequest().getHeaders().getFirst("X-Real-IP")).isEqualTo("198.51.100.7");
    }

    @Test
    void relaysUnresolvedRemoteAddressCreatedByForwardedHeaderTransformer() {
        ServerWebExchange out = relay(MockServerHttpRequest.get("/api/orders")
                .header("X-Real-IP", "172.18.0.1")
                .remoteAddress(InetSocketAddress.createUnresolved("203.0.113.7", 0)));

        assertThat(out.getRequest().getHeaders().getFirst("X-Forwarded-For")).isEqualTo("203.0.113.7");
        assertThat(out.getRequest().getHeaders().getFirst("X-Real-IP")).isEqualTo("203.0.113.7");
    }
}
