package org.hvtra.apigateway.filter;

import org.hvtra.apigateway.utils.GatewayConstants;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;

/**
 * Chuyển IP người dùng cho service phía sau (nhật ký hoạt động, audit đăng nhập — NFR-SEC12).
 * <p>
 * Với {@code server.forward-headers-strategy: framework}, Spring đọc X-Forwarded-For vào remoteAddress rồi xóa
 * header; Spring Cloud Gateway 4.3 chỉ gắn lại X-Forwarded-* khi có {@code trusted-proxies}. Không có filter này thì
 * service chỉ thấy IP container gateway. Filter ghi đè cả hai header bằng IP đã phân giải, nên giá trị client tự gửi
 * không đi tiếp được.
 */
@Component
public class ClientIpRelayFilter implements GlobalFilter, Ordered {

    public static final String X_REAL_IP = "X-Real-IP";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String clientIp = resolveClientIp(exchange.getRequest());
        if (clientIp == null) {
            return chain.filter(exchange);
        }
        ServerHttpRequest request = exchange.getRequest().mutate()
                .headers(headers -> {
                    headers.set(GatewayConstants.X_FORWARDED_FOR, clientIp);
                    headers.set(X_REAL_IP, clientIp);
                })
                .build();
        return chain.filter(exchange.mutate().request(request).build());
    }

    static String resolveClientIp(ServerHttpRequest request) {
        String forwarded = request.getHeaders().getFirst(GatewayConstants.X_FORWARDED_FOR);
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return remoteIp(request.getRemoteAddress());
    }

    /**
     * IP của remoteAddress. ForwardedHeaderTransformer (forward-headers-strategy: framework) tạo địa chỉ
     * <em>chưa phân giải</em> từ X-Forwarded-For, nên getAddress() là null: phải lấy getHostString().
     */
    public static String remoteIp(InetSocketAddress remote) {
        if (remote == null) {
            return null;
        }
        if (remote.getAddress() != null) {
            return remote.getAddress().getHostAddress();
        }
        String host = remote.getHostString();
        return host == null || host.isBlank() ? null : host;
    }

    @Override
    public int getOrder() {
        return GatewayConstants.ORDER_CORRELATION_FILTER;
    }
}
