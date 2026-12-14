package org.hvtra.commonservice.common_core.config;


import jakarta.servlet.http.HttpServletResponse;
import org.hvtra.commonservice.common_core.exception.ErrorResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoders;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.SupplierJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;


public abstract class BaseSecurityConfig {
    @Value("${security.internal.header-secret}")
    private String headerSecret;

    @Value("${spring.application.name:unknown-service}")
    private String applicationName;

    /** Issuer realm Keycloak; cùng env với Api-Gateway ({@code KEYCLOAK_ISSUER_URI}). */
    @Value("${security.jwt.issuer-uri:${KEYCLOAK_ISSUER_URI:https://auth.hvtra.id.vn/realms/hvt}}")
    private String jwtIssuerUri;

    /** Audience bắt buộc trong claim {@code aud}; cùng env với Api-Gateway ({@code KEYCLOAK_AUDIENCE}). */
    @Value("${security.jwt.audience:${KEYCLOAK_AUDIENCE:hvtra-pos}}")
    private String jwtAudience;

    /** Client Keycloak chứa client role dùng làm permission (giống {@code security.permission-client-id} ở gateway). */
    @Value("${security.permission-client-id:${KEYCLOAK_PERMISSION_CLIENT_ID:hvtra-pos}}")
    private String permissionClientId;

    /** strict (mặc định) | dual | hmac — xem {@link InternalAuthMode}. */
    @Value("${security.internal.auth-mode:${INTERNAL_AUTH_MODE:strict}}")
    private String authMode;

    /**
     * Client Keycloak (service account) được tin là service nội bộ, phân tách bằng dấu phẩy. Token
     * {@code client_credentials} của các client này thành danh tính {@code service:<clientId>} + role SYSTEM.
     */
    @Value("${security.internal.trusted-service-clients:${INTERNAL_TRUSTED_SERVICE_CLIENTS:"
            + "order-service,payment-service,inventory-service,catalog-service,customer-service,identity-service,"
            + "promotion-service,notification-service,file-service,delivery-service,organization-service,"
            + "recommendation-service}}")
    private String trustedServiceClients;

    /** true (mặc định, giai đoạn chuyển đổi): vẫn nhận HMAC cho service:*. false: chỉ nhận token. */
    @Value("${security.internal.allow-hmac-service-calls:${INTERNAL_ALLOW_HMAC_SERVICE_CALLS:true}}")
    private boolean allowHmacServiceCalls;

    @Bean
    public InternalHeaderAuthenticationFilter internalHeaderAuthenticationFilter() {
        InternalAuthMode mode = InternalAuthMode.from(authMode);
        if (!mode.verifiesJwt()) {
            return new InternalHeaderAuthenticationFilter(headerSecret, applicationName);
        }
        return new InternalHeaderAuthenticationFilter(
                headerSecret,
                applicationName,
                lazyJwtDecoder(jwtIssuerUri, jwtAudience),
                new KeycloakJwtPrincipalMapper(permissionClientId, parseCsv(trustedServiceClients)),
                mode,
                allowHmacServiceCalls
        );
    }

    static Set<String> parseCsv(String raw) {
        if (raw == null || raw.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Decoder tạo khi có request JWT đầu tiên (không gọi Keycloak lúc khởi động — test slice và môi trường offline
     * vẫn chạy). Validator: chữ ký JWKS của issuer, exp/nbf, iss và aud phải chứa {@code audience}.
     */
    static JwtDecoder lazyJwtDecoder(String issuerUri, String audience) {
        return new SupplierJwtDecoder(() -> {
            NimbusJwtDecoder decoder = JwtDecoders.fromIssuerLocation(issuerUri);
            OAuth2TokenValidator<Jwt> audienceValidator = new JwtClaimValidator<List<String>>(
                    JwtClaimNames.AUD,
                    aud -> aud != null && aud.contains(audience));
            decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                    JwtValidators.createDefaultWithIssuer(issuerUri),
                    audienceValidator));
            return decoder;
        });
    }

    protected String[] publicMatchers() {
        return new String[]{
                "/actuator/health",
                "/actuator/**",
                "/v3/api-docs/**",
                "/swagger-ui/**",
                "/swagger-ui.html"
        };
    }

    /**
     * Phân quyền theo URL tập trung của từng service (vd. {@code .hasAnyRole(Role.names(Role.SUPER_ADMIN, Role.MANAGER))}), khai báo trước
     * luật mặc định {@code anyRequest().permitAll()}. Mặc định không thêm luật nào.
     */
    protected void authorizeRequests(
            AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry auth) {
    }

    protected SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return securityFilterChain(http, internalHeaderAuthenticationFilter());
    }

    protected SecurityFilterChain securityFilterChain(HttpSecurity http, InternalHeaderAuthenticationFilter internalAuthFilter) throws Exception {

        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> {
                    auth.requestMatchers(publicMatchers()).permitAll();
                    authorizeRequests(auth);
                    auth.anyRequest().permitAll();
                })
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, exception) ->
                                writeError(response, HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Chưa đăng nhập"))
                        .accessDeniedHandler((request, response, exception) ->
                                writeError(response, HttpStatus.FORBIDDEN, "FORBIDDEN", "Bạn không có quyền thực hiện thao tác này"))
                )
                .addFilterBefore(
                        internalAuthFilter,
                        UsernamePasswordAuthenticationFilter.class
                )
                .build();
    }

    /** Body lỗi cùng dạng {@link ErrorResponse} với GlobalExceptionHandler để FE đọc message thống nhất. */
    private static void writeError(HttpServletResponse response, HttpStatus status, String code, String message)
            throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"code\":\"" + code + "\",\"message\":\"" + message + "\",\"status\":" + status.value() + "}");
    }
}
