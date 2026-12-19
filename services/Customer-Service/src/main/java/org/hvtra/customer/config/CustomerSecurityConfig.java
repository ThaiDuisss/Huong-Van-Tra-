package org.hvtra.customer.config;

import org.hvtra.commonservice.common_core.config.BaseSecurityConfig;
import org.hvtra.commonservice.common_core.domain.constants.Role;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Phân quyền theo URL của Customer. API đọc (danh sách, lookup, chi tiết, lịch sử điểm, hạng) vẫn mở cho mọi người
 * đã xác thực (POS, Order-Service). Phiếu khảo sát khẩu vị tự kiểm tra quyền trong TasteSurveyService. Cộng / trừ
 * điểm khi bán hàng chạy qua Kafka (OrderCompleted / OrderRefunded), không qua HTTP.
 */
@Configuration
public class CustomerSecurityConfig extends BaseSecurityConfig {

    /** Tạo khách (kể cả tạo nhanh ở POS). */
    static final String[] CUSTOMER_CREATE_ROLES = Role.names(Role.SUPER_ADMIN, Role.MANAGER, Role.SALE_STAFF);
    /** Sửa / đổi trạng thái / xóa / import khách, điều chỉnh điểm thủ công, quản lý hạng. */
    static final String[] CUSTOMER_ADMIN_ROLES = Role.names(Role.SUPER_ADMIN, Role.MANAGER);

    private static final String CUSTOMERS = "/api/customer";
    private static final String TIERS = CUSTOMERS + "/tiers";

    @Bean
    protected SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return super.securityFilterChain(http);
    }

    @Override
    protected void authorizeRequests(
            AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry auth) {
        // Hạng khách hàng: tạo / sửa / bật tắt
        auth.requestMatchers(HttpMethod.POST, TIERS).hasAnyRole(CUSTOMER_ADMIN_ROLES);
        auth.requestMatchers(HttpMethod.PUT, TIERS + "/*").hasAnyRole(CUSTOMER_ADMIN_ROLES);
        auth.requestMatchers(HttpMethod.PATCH, TIERS + "/*/status").hasAnyRole(CUSTOMER_ADMIN_ROLES);

        // Khách hàng: import, sửa, đổi trạng thái, xóa, điều chỉnh điểm thủ công
        auth.requestMatchers(HttpMethod.POST, CUSTOMERS + "/import", CUSTOMERS + "/*/loyalty-adjustments")
                .hasAnyRole(CUSTOMER_ADMIN_ROLES);
        auth.requestMatchers(HttpMethod.PUT, CUSTOMERS + "/*").hasAnyRole(CUSTOMER_ADMIN_ROLES);
        auth.requestMatchers(HttpMethod.PATCH, CUSTOMERS + "/*/status").hasAnyRole(CUSTOMER_ADMIN_ROLES);
        auth.requestMatchers(HttpMethod.DELETE, CUSTOMERS + "/*").hasAnyRole(CUSTOMER_ADMIN_ROLES);

        // Khách hàng: tạo mới (màn khách hàng và tạo nhanh ở POS)
        auth.requestMatchers(HttpMethod.POST, CUSTOMERS).hasAnyRole(CUSTOMER_CREATE_ROLES);
    }
}
