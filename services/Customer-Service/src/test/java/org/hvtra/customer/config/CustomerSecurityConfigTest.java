package org.hvtra.customer.config;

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
 * Luật URL của {@link CustomerSecurityConfig}: chỉ dựng security filter chain thật + một controller nhận mọi đường dẫn
 * (không DB, không Flyway). Danh tính đi qua header HMAC như gateway ký (auth-mode=hmac).
 */
@SpringJUnitWebConfig(CustomerSecurityConfigTest.TestConfig.class)
@TestPropertySource(properties = {
        "security.internal.header-secret=" + CustomerSecurityConfigTest.SECRET,
        "security.internal.auth-mode=hmac",
        "spring.application.name=customer-service"
})
class CustomerSecurityConfigTest {

    static final String SECRET = "customer-security-config-test-secret";
    private static final String ID = "550e8400-e29b-41d4-a716-446655440000";

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({CustomerSecurityConfig.class, EchoController.class})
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
    void saleStaffCanReadAndQuickCreateCustomers() throws Exception {
        call(HttpMethod.GET, "/api/customer", "SALE_STAFF").andExpect(status().isOk());
        call(HttpMethod.GET, "/api/customer/lookup", "SALE_STAFF").andExpect(status().isOk());
        call(HttpMethod.GET, "/api/customer/" + ID, "SALE_STAFF").andExpect(status().isOk());
        call(HttpMethod.GET, "/api/customer/tiers", "SALE_STAFF").andExpect(status().isOk());
        call(HttpMethod.GET, "/api/customer/" + ID + "/loyalty-transactions", "SALE_STAFF")
                .andExpect(status().isOk());
        call(HttpMethod.POST, "/api/customer", "SALE_STAFF").andExpect(status().isOk());
        // Legacy alias CASHIER maps to SALE_STAFF
        call(HttpMethod.POST, "/api/customer", "CASHIER").andExpect(status().isOk());
    }

    @Test
    void saleStaffCannotManageCustomersOrTiers() throws Exception {
        call(HttpMethod.PUT, "/api/customer/" + ID, "SALE_STAFF").andExpect(status().isForbidden());
        call(HttpMethod.PATCH, "/api/customer/" + ID + "/status", "SALE_STAFF").andExpect(status().isForbidden());
        call(HttpMethod.DELETE, "/api/customer/" + ID, "SALE_STAFF").andExpect(status().isForbidden());
        call(HttpMethod.POST, "/api/customer/import", "SALE_STAFF").andExpect(status().isForbidden());
        call(HttpMethod.POST, "/api/customer/" + ID + "/loyalty-adjustments", "SALE_STAFF")
                .andExpect(status().isForbidden());
        call(HttpMethod.POST, "/api/customer/tiers", "SALE_STAFF").andExpect(status().isForbidden());
        call(HttpMethod.PUT, "/api/customer/tiers/" + ID, "SALE_STAFF").andExpect(status().isForbidden());
        call(HttpMethod.PATCH, "/api/customer/tiers/" + ID + "/status", "SALE_STAFF")
                .andExpect(status().isForbidden());
        call(HttpMethod.POST, "/api/customer", "INVENTORY_STAFF").andExpect(status().isForbidden());
    }

    @Test
    void managerCanManageCustomersAndTiers() throws Exception {
        call(HttpMethod.PUT, "/api/customer/" + ID, "MANAGER").andExpect(status().isOk());
        call(HttpMethod.POST, "/api/customer/import", "MANAGER").andExpect(status().isOk());
        call(HttpMethod.POST, "/api/customer/" + ID + "/loyalty-adjustments", "MANAGER").andExpect(status().isOk());
        call(HttpMethod.POST, "/api/customer/tiers", "SUPER_ADMIN").andExpect(status().isOk());
        call(HttpMethod.PATCH, "/api/customer/tiers/" + ID + "/status", "MANAGER").andExpect(status().isOk());
    }

    @Test
    void tasteSurveysAreLeftToTheService() throws Exception {
        call(HttpMethod.POST, "/api/customer/taste-surveys", "SALE_STAFF").andExpect(status().isOk());
        call(HttpMethod.PATCH, "/api/customer/taste-surveys/" + ID, "SALE_STAFF").andExpect(status().isOk());
        call(HttpMethod.POST, "/api/customer/taste-surveys/" + ID + "/submit", "SALE_STAFF")
                .andExpect(status().isOk());
    }

    @Test
    void orderServiceReadsStayOpen() throws Exception {
        call(HttpMethod.GET, "/api/customer/lookup", "service:order-service", "SYSTEM").andExpect(status().isOk());
        call(HttpMethod.GET, "/api/customer/" + ID, "service:order-service", "SYSTEM").andExpect(status().isOk());
    }

    @Test
    void unauthenticatedWriteIsRejected() throws Exception {
        mvc.perform(request(HttpMethod.POST, "/api/customer")).andExpect(status().isUnauthorized());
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
