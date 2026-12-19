package org.hvtra.apigateway.config;

import lombok.extern.slf4j.Slf4j;
import org.hvtra.apigateway.session.GatewayAuthErrors;
import org.hvtra.apigateway.session.SessionTokenResolver;
import org.hvtra.apigateway.session.SessionTokenWebFilter;
import org.hvtra.apigateway.session.WebSessionGatewayProperties;
import org.hvtra.apigateway.utils.GatewayConstants;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cloud.gateway.config.GlobalCorsProperties;
import org.springframework.core.convert.converter.Converter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

@Configuration
@Slf4j
@EnableWebFluxSecurity
public class GatewaySecurityConfig {
    /**
     * Thông báo KHÔNG nằm ở đây: luồng SSE xác thực bằng cookie phiên như mọi API khác. Để công khai thì phiên hết
     * hạn bị chuyển xuống notification-service dưới dạng ẩn danh, nhận 401 rỗng thay vì SESSION_EXPIRED, nên web-app
     * không biết phải đăng nhập lại và chuông kẹt ở "Đang kết nối lại".
     */
    private static final String[] PERMIT_ALL_PATHS = {
            "/actuator/**",
            "/api/auth/**",
            "/api/public/**",
            "/api/payments/webhooks/**"
    };

    @Bean
    SecurityWebFilterChain securityFilterChain(
            ServerHttpSecurity http,
            Converter<Jwt, Mono<AbstractAuthenticationToken>> jwtAuthenticationConverter,
            CorsConfigurationSource corsConfigurationSource,
            ObjectProvider<WebSessionGatewayProperties> webSessionProperties,
            ObjectProvider<SessionTokenResolver> sessionTokenResolver
    ) {
        WebSessionGatewayProperties sessionProperties = webSessionProperties.getIfAvailable();
        SessionTokenResolver resolver = sessionTokenResolver.getIfAvailable();
        if (sessionProperties != null && resolver != null) {
            // Cookie SID -> Authorization: Bearer, trước bước xác thực JWT. Tắt thì filter không làm gì.
            // CSRF của Spring vẫn tắt: request bằng cookie được kiểm double-submit + Origin trong filter này.
            http.addFilterBefore(new SessionTokenWebFilter(sessionProperties, resolver),
                    SecurityWebFiltersOrder.AUTHENTICATION);
            log.info("Web session (cookie SID) filter enabled={}", sessionProperties.isEnabled());
        }
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)

                .cors(cors -> cors.configurationSource(corsConfigurationSource))

                .authorizeExchange(exchanges -> exchanges
                        .pathMatchers("/internal/**", "/api/recommendation/internal/**").denyAll()
                        .pathMatchers(HttpMethod.POST, GatewayConstants.TASTE_PREVIEW_PATH)
                        .hasAnyRole("SALE_STAFF", "MANAGER", "SUPER_ADMIN")
                        // Refund execution accepts only the trusted Order -> Payment call after Order eligibility checks.
                        .pathMatchers(HttpMethod.POST, "/api/payments/orders/*/refunds", "/api/payments/orders/*/refunds/**").denyAll()
                        // Inspections originate from the Order disposition command, never a client-supplied inspection.
                        .pathMatchers(HttpMethod.POST, "/api/inventory/customer-returns/*/inspections", "/api/inventory/customer-returns/*/inspections/**").denyAll()
                        .pathMatchers("/api/inventory/internal/**").denyAll()
                        .pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .pathMatchers(PERMIT_ALL_PATHS).permitAll()
                        .anyExchange().authenticated()
                )

                // 401 dạng {code, message} như iam-be: NO_SESSION / SESSION_EXPIRED / TOKEN_INVALID.
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(GatewayAuthErrors.entryPoint()))

                .oauth2ResourceServer(oauth2 -> oauth2
                        .authenticationEntryPoint(GatewayAuthErrors.entryPoint())
                        .jwt(jwt -> jwt
                                .jwtAuthenticationConverter(
                                        jwtAuthenticationConverter
                                )
                        )
                )

                .build();
    }

    @Bean
    public Converter<Jwt, Mono<AbstractAuthenticationToken>>
    jwtAuthenticationConverter() {

        ReactiveJwtAuthenticationConverter converter =
                new ReactiveJwtAuthenticationConverter();

        converter.setJwtGrantedAuthoritiesConverter(
                jwt -> Flux.fromIterable(extractAuthorities(jwt))
        );

        return converter;
    }

    private Collection<GrantedAuthority> extractAuthorities(Jwt jwt) {
        Map<String, Object> realmAccess =
                jwt.getClaimAsMap("realm_access");

        if (realmAccess == null) {
            return List.of();
        }

        Object rolesValue = realmAccess.get("roles");

        if (!(rolesValue instanceof Collection<?> roles)) {
            return List.of();
        }

        return roles.stream()
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .map(this::normalizeRole)
                .distinct()
                .map(SimpleGrantedAuthority::new)
                .map(GrantedAuthority.class::cast)
                .toList();
    }

    private String normalizeRole(String role) {
        return role.startsWith("ROLE_")
                ? role
                : "ROLE_" + role;
    }
    /**
     * CORS cho filter chain của Spring Security. PHẢI dùng chung cấu hình với
     * {@code spring.cloud.gateway.server.webflux.globalcors} (CORS_ORIGIN_1/2 trong deploy/.env):
     * Spring Security chạy trước handler mapping của gateway, nên nếu bean này hardcode
     * localhost thì prod sẽ trả 403 body rỗng cho mọi POST/PUT/DELETE (trình duyệt gửi
     * header Origin cho request ghi kể cả khi cùng origin), trong khi GET vẫn chạy.
     * Fallback localhost chỉ dành cho context không có GlobalCorsProperties (test tối giản).
     */
    @Bean
    public UrlBasedCorsConfigurationSource corsConfigurationSource(
            ObjectProvider<GlobalCorsProperties> globalCorsProperties
    ) {
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();

        GlobalCorsProperties properties = globalCorsProperties.getIfAvailable();
        Map<String, CorsConfiguration> configured =
                properties == null || properties.getCorsConfigurations().isEmpty()
                        ? Map.of("/**", devCorsConfiguration())
                        : properties.getCorsConfigurations();

        configured.forEach((pattern, config) -> {
            log.info("CORS {} -> allowedOriginPatterns={}, allowedOrigins={}",
                    pattern, config.getAllowedOriginPatterns(), config.getAllowedOrigins());
            source.registerCorsConfiguration(pattern, config);
        });

        return source;
    }

    private static CorsConfiguration devCorsConfiguration() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(List.of(
                "http://localhost:*",
                "http://127.0.0.1:*"
        ));
        config.setAllowedMethods(List.of(
                "GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"
        ));
        config.setAllowedHeaders(List.of("*"));
        config.setExposedHeaders(List.of("Authorization", "Content-Disposition"));
        config.setAllowCredentials(true);
        return config;
    }

}
