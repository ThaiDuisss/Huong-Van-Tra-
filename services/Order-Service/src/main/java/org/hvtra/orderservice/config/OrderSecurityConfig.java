package org.hvtra.orderservice.config;

import org.hvtra.commonservice.common_core.config.BaseSecurityConfig;
import org.hvtra.commonservice.common_core.domain.constants.Role;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class OrderSecurityConfig extends BaseSecurityConfig {

    /** Báo cáo doanh thu, nhân viên, sản phẩm, hoàn hàng: chỉ ADMIN và MANAGER (khớp REPORT_ROLES ở FE). */
    private static final String[] REPORT_ROLES = Role.names(Role.SUPER_ADMIN, Role.MANAGER);

    @Bean
    protected SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return super.securityFilterChain(http);
    }

    @Override
    protected void authorizeRequests(
            AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry auth) {
        auth.requestMatchers(HttpMethod.GET, "/api/orders/reports", "/api/orders/reports/**")
                .hasAnyRole(REPORT_ROLES);
    }
}
