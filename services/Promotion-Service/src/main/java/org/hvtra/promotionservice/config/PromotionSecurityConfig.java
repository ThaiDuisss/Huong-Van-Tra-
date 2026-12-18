package org.hvtra.promotionservice.config;

import org.hvtra.commonservice.common_core.config.BaseSecurityConfig;
import org.hvtra.commonservice.common_core.domain.constants.Role;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Phân quyền theo URL của Promotion. Chỉ quản trị khuyến mãi (sự kiện, chương trình, lợi ích / đối tượng / điều kiện,
 * coupon) và lịch sử dùng coupon bị giới hạn ADMIN / MANAGER. Các API POS dùng khi thanh toán
 * ({@code POST /api/promotions/preview}, {@code POST /api/promotions/coupon-usages/reserve} và
 * {@code /coupon-usages/{id}/apply|release|cancel|expire}) và API đọc chương trình / coupon / tùy chọn không khớp luật
 * nào nên vẫn mở cho mọi người đã xác thực, kể cả SALE_STAFF và service nội bộ.
 */
@Configuration
public class PromotionSecurityConfig extends BaseSecurityConfig {

    static final String[] PROMOTION_ADMIN_ROLES = Role.names(Role.SUPER_ADMIN, Role.MANAGER);

    private static final String BASE = "/api/promotions";
    private static final String EVENTS = BASE + "/events";
    private static final String COUPONS = BASE + "/coupons";
    private static final String PROMOTION_COUPONS = BASE + "/promotions/*/coupons";
    private static final String USAGES = BASE + "/coupon-usages";

    @Bean
    protected SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return super.securityFilterChain(http);
    }

    @Override
    protected void authorizeRequests(
            AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry auth) {
        // Sự kiện khuyến mãi
        auth.requestMatchers(HttpMethod.POST,
                        EVENTS,
                        EVENTS + "/*/schedule", EVENTS + "/*/activate", EVENTS + "/*/pause", EVENTS + "/*/resume",
                        EVENTS + "/*/cancel", EVENTS + "/*/end",
                        EVENTS + "/*/promotions")
                .hasAnyRole(PROMOTION_ADMIN_ROLES);
        auth.requestMatchers(HttpMethod.PUT, EVENTS + "/*").hasAnyRole(PROMOTION_ADMIN_ROLES);
        auth.requestMatchers(HttpMethod.PATCH, EVENTS + "/*/extend").hasAnyRole(PROMOTION_ADMIN_ROLES);
        auth.requestMatchers(HttpMethod.DELETE, EVENTS + "/*").hasAnyRole(PROMOTION_ADMIN_ROLES);

        // Coupon
        auth.requestMatchers(HttpMethod.POST,
                        COUPONS,
                        COUPONS + "/*/activate", COUPONS + "/*/pause", COUPONS + "/*/cancel",
                        COUPONS + "/*/expire", COUPONS + "/*/archive",
                        PROMOTION_COUPONS,
                        PROMOTION_COUPONS + "/generate-public", PROMOTION_COUPONS + "/generate-personal",
                        PROMOTION_COUPONS + "/bulk-generate")
                .hasAnyRole(PROMOTION_ADMIN_ROLES);
        auth.requestMatchers(HttpMethod.PUT, COUPONS + "/*").hasAnyRole(PROMOTION_ADMIN_ROLES);
        auth.requestMatchers(HttpMethod.PATCH, COUPONS + "/*/status").hasAnyRole(PROMOTION_ADMIN_ROLES);
        auth.requestMatchers(HttpMethod.DELETE, COUPONS + "/*").hasAnyRole(PROMOTION_ADMIN_ROLES);

        // Lịch sử sử dụng coupon (POS chỉ gọi reserve / apply / release / cancel / expire, không đọc lịch sử)
        auth.requestMatchers(HttpMethod.GET,
                        USAGES, USAGES + "/*",
                        COUPONS + "/*/usages",
                        BASE + "/orders/*/coupon-usages",
                        BASE + "/customers/*/coupon-usages")
                .hasAnyRole(PROMOTION_ADMIN_ROLES);

        // Chương trình khuyến mãi và lợi ích / đối tượng / điều kiện
        auth.requestMatchers(HttpMethod.POST,
                        BASE,
                        BASE + "/*/schedule", BASE + "/*/activate", BASE + "/*/pause", BASE + "/*/resume",
                        BASE + "/*/cancel", BASE + "/*/expire", BASE + "/*/end", BASE + "/*/duplicate",
                        BASE + "/*/benefits", BASE + "/*/targets", BASE + "/*/conditions")
                .hasAnyRole(PROMOTION_ADMIN_ROLES);
        auth.requestMatchers(HttpMethod.PUT,
                        BASE + "/*",
                        BASE + "/*/benefits/*", BASE + "/*/targets/*", BASE + "/*/conditions/*")
                .hasAnyRole(PROMOTION_ADMIN_ROLES);
        auth.requestMatchers(HttpMethod.DELETE,
                        BASE + "/*",
                        BASE + "/*/benefits/*", BASE + "/*/targets/*", BASE + "/*/conditions/*")
                .hasAnyRole(PROMOTION_ADMIN_ROLES);
    }
}
