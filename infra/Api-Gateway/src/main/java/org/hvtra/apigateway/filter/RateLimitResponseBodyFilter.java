package org.hvtra.apigateway.filter;

import org.hvtra.apigateway.utils.GatewayConstants;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.http.server.reactive.ServerHttpResponseDecorator;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;

/**
 * RequestRateLimiter chỉ đặt status 429 rồi đóng response với body rỗng, nên web không có gì để hiển thị
 * (NFR-P12, NFR-SEC14). Filter này bọc response: khi bị đóng với 429 mà chưa ghi gì thì ghi body JSON theo format
 * lỗi chung {code, message, status}, kèm số giây chờ lấy từ header X-RateLimit-Reset-Seconds.
 */
@Component
public class RateLimitResponseBodyFilter implements GlobalFilter, Ordered {

    static final String RESET_SECONDS_HEADER = "X-RateLimit-Reset-Seconds";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpResponse decorated = new ServerHttpResponseDecorator(exchange.getResponse()) {
            @Override
            public Mono<Void> setComplete() {
                if (getStatusCode() != HttpStatus.TOO_MANY_REQUESTS || isCommitted()) {
                    return super.setComplete();
                }
                byte[] body = rateLimitBody(getHeaders().getFirst(RESET_SECONDS_HEADER));
                getHeaders().setContentType(MediaType.APPLICATION_JSON);
                getHeaders().setContentLength(body.length);
                DataBuffer buffer = bufferFactory().wrap(body);
                return writeWith(Mono.just(buffer));
            }
        };
        return chain.filter(exchange.mutate().response(decorated).build());
    }

    static byte[] rateLimitBody(String resetSeconds) {
        String wait = resetSeconds != null && resetSeconds.matches("\\d+") && !"0".equals(resetSeconds)
                ? "sau " + resetSeconds + " giây"
                : "sau ít phút";
        String json = "{\"code\":\"RATE_LIMITED\",\"message\":\"Bạn thao tác quá nhanh, hệ thống tạm ngừng nhận yêu cầu. "
                + "Vui lòng thử lại " + wait + ".\",\"status\":429}";
        return json.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public int getOrder() {
        return GatewayConstants.ORDER_CORRELATION_FILTER - 10;
    }
}
