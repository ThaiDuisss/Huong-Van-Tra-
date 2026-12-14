package org.hvtra.catalog.config;

import org.hvtra.commonservice.common_core.config.BaseSecurityConfig;
import org.hvtra.commonservice.common_core.domain.constants.Role;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class CatalogSecurityConfig extends BaseSecurityConfig {
    @Bean
    protected SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return super.securityFilterChain(http);
    }

    @Override
    protected void authorizeRequests(
            AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry auth) {
        auth.requestMatchers("/api/catalog/price-config", "/api/catalog/price-config/**")
                .hasAnyRole(Role.names(Role.SUPER_ADMIN, Role.MANAGER));
    }
}
