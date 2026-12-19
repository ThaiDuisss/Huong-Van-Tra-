package org.hvtra.promotionservice.config;

import jakarta.servlet.Filter;
import org.hvtra.commonservice.common_core.domain.constants.HeaderConstants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Luật URL của {@link PromotionSecurityConfig}: chỉ dựng security filter chain thật + một controller nhận mọi đường dẫn
 * (không DB, không Flyway). Danh tính đi qua header HMAC như gateway ký (auth-mode=hmac).
 */
@SpringJUnitWebConfig(PromotionSecurityConfigTest.TestConfig.class)
@TestPropertySource(properties = {
        "security.internal.header-secret=" + PromotionSecurityConfigTest.SECRET,
        "security.internal.auth-mode=hmac",
        "spring.application.name=promotion-service"
})
class PromotionSecurityConfigTest {

    static final String SECRET = "promotion-security-config-test-secret";
    private static final String ID = "550e8400-e29b-41d4-a716-446655440000";

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({PromotionSecurityConfig.class, EchoController.class})
    static class TestConfig {
    }

    @RestController
    static class EchoController {
        @RequestMapping("/**")
        String any() {
            return "ok";
        }
    }

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @Test
    void saleStaffCannotManagePromotions() throws Exception {
        call(HttpMethod.POST, "/api/promotions", "SALE_STAFF").andExpect(status().isForbidden());
        call(HttpMethod.PUT, "/api/promotions/" + ID, "SALE_STAFF").andExpect(status().isForbidden());
        call(HttpMethod.POST, "/api/promotions/" + ID + "/activate", "SALE_STAFF").andExpect(status().isForbidden());
        call(HttpMethod.POST, "/api/promotions/" + ID + "/benefits", "SALE_STAFF").andExpect(status().isForbidden());
        call(HttpMethod.DELETE, "/api/promotions/" + ID + "/conditions/" + ID, "SALE_STAFF")
                .andExpect(status().isForbidden());
        call(HttpMethod.POST, "/api/promotions/events", "SALE_STAFF").andExpect(status().isForbidden());
        call(HttpMethod.PATCH, "/api/promotions/events/" + ID + "/extend", "SALE_STAFF")
                .andExpect(status().isForbidden());
        call(HttpMethod.POST, "/api/promotions/coupons", "SALE_STAFF").andExpect(status().isForbidden());
        call(HttpMethod.PATCH, "/api/promotions/coupons/" + ID + "/status", "SALE_STAFF")
                .andExpect(status().isForbidden());
        call(HttpMethod.POST, "/api/promotions/promotions/" + ID + "/coupons/bulk-generate", "SALE_STAFF")
                .andExpect(status().isForbidden());
        call(HttpMethod.POST, "/api/promotions/" + ID + "/activate", "INVENTORY_STAFF")
                .andExpect(status().isForbidden());
    }

    @Test
    void managerCanManagePromotions() throws Exception {
        call(HttpMethod.POST, "/api/promotions", "MANAGER").andExpect(status().isOk());
        call(HttpMethod.POST, "/api/promotions/events/" + ID + "/promotions", "MANAGER").andExpect(status().isOk());
        call(HttpMethod.PUT, "/api/promotions/" + ID + "/targets/" + ID, "MANAGER").andExpect(status().isOk());
        call(HttpMethod.DELETE, "/api/promotions/coupons/" + ID, "MANAGER").andExpect(status().isOk());
        call(HttpMethod.POST, "/api/promotions/coupons/" + ID + "/archive", "SUPER_ADMIN").andExpect(status().isOk());
    }

    @Test
    void couponUsageHistoryRequiresManager() throws Exception {
        call(HttpMethod.GET, "/api/promotions/coupon-usages", "SALE_STAFF").andExpect(status().isForbidden());
        call(HttpMethod.GET, "/api/promotions/coupons/" + ID + "/usages", "SALE_STAFF")
                .andExpect(status().isForbidden());
        call(HttpMethod.GET, "/api/promotions/customers/" + ID + "/coupon-usages", "SALE_STAFF")
                .andExpect(status().isForbidden());
        call(HttpMethod.GET, "/api/promotions/coupon-usages", "MANAGER").andExpect(status().isOk());
    }

    @Test
    void posCheckoutEndpointsStayOpenForSaleStaff() throws Exception {
        call(HttpMethod.POST, "/api/promotions/preview", "SALE_STAFF").andExpect(status().isOk());
        call(HttpMethod.POST, "/api/promotions/coupon-usages/reserve", "SALE_STAFF").andExpect(status().isOk());
        for (String action : new String[]{"apply", "release", "cancel", "expire"}) {
            call(HttpMethod.POST, "/api/promotions/coupon-usages/" + ID + "/" + action, "SALE_STAFF")
                    .andExpect(status().isOk());
        }
        call(HttpMethod.GET, "/api/promotions/events/active", "SALE_STAFF").andExpect(status().isOk());
        call(HttpMethod.GET, "/api/promotions", "SALE_STAFF").andExpect(status().isOk());
        call(HttpMethod.GET, "/api/promotions/coupons/" + ID, "SALE_STAFF").andExpect(status().isOk());
    }

    @Test
    void internalServiceCallsToCheckoutEndpointsStayOpen() throws Exception {
        call(HttpMethod.POST, "/api/promotions/preview", "service:order-service", "SYSTEM")
                .andExpect(status().isOk());
        call(HttpMethod.POST, "/api/promotions/coupon-usages/" + ID + "/release", "service:order-service", "SYSTEM")
                .andExpect(status().isOk());
    }

    @Test
    void unauthenticatedWriteIsRejected() throws Exception {
        mvc.perform(request(HttpMethod.POST, "/api/promotions")).andExpect(status().isUnauthorized());
    }

    private ResultActions call(HttpMethod method, String path, String roles) throws Exception {
        return call(method, path, UUID.randomUUID().toString(), roles);
    }

    private ResultActions call(HttpMethod method, String path, String userId, String roles) throws Exception {
        String correlationId = UUID.randomUUID().toString();
        String authorization = "Bearer test-token";
        return mvc.perform(request(method, path)
                .header(HeaderConstants.HEADER_USER_ID, userId)
                .header(HeaderConstants.HEADER_USER_ROLES, roles)
                .header(HeaderConstants.HEADER_CORRELATION_ID, correlationId)
                .header(HeaderConstants.HEADER_AUTHOR, authorization)
                .header(HeaderConstants.HEADER_SIGNATURE, sign(userId, roles, correlationId, authorization)));
    }

    private static String sign(String... parts) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(String.join("\n", parts).getBytes(StandardCharsets.UTF_8)));
    }
}
