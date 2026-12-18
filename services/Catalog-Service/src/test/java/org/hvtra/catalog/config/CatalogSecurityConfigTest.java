package org.hvtra.catalog.config;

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
 * Luật URL của {@link CatalogSecurityConfig}: chỉ dựng security filter chain thật + một controller nhận mọi đường dẫn
 * (không DB, không Flyway). Danh tính đi qua header HMAC như gateway ký (auth-mode=hmac).
 */
@SpringJUnitWebConfig(CatalogSecurityConfigTest.TestConfig.class)
@TestPropertySource(properties = {
        "security.internal.header-secret=" + CatalogSecurityConfigTest.SECRET,
        "security.internal.auth-mode=hmac",
        "spring.application.name=catalog-service"
})
class CatalogSecurityConfigTest {

    static final String SECRET = "catalog-security-config-test-secret";
    private static final String ID = "550e8400-e29b-41d4-a716-446655440000";

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({CatalogSecurityConfig.class, EchoController.class})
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
    void saleStaffCannotWriteCatalogMasterData() throws Exception {
        call(HttpMethod.POST, "/api/catalog/categories", "SALE_STAFF").andExpect(status().isForbidden());
        call(HttpMethod.POST, "/api/catalog/products", "SALE_STAFF").andExpect(status().isForbidden());
        call(HttpMethod.PUT, "/api/catalog/product-variants/" + ID, "SALE_STAFF").andExpect(status().isForbidden());
        call(HttpMethod.PATCH, "/api/catalog/units/" + ID + "/status", "SALE_STAFF").andExpect(status().isForbidden());
        call(HttpMethod.DELETE, "/api/catalog/products/" + ID, "SALE_STAFF").andExpect(status().isForbidden());
        call(HttpMethod.GET, "/api/catalog/products/export", "SALE_STAFF").andExpect(status().isForbidden());
        call(HttpMethod.POST, "/api/catalog/suppliers", "SALE_STAFF").andExpect(status().isForbidden());
        call(HttpMethod.POST, "/api/catalog/import-batches/draft", "SALE_STAFF").andExpect(status().isForbidden());
    }

    @Test
    void catalogEditorsCanWriteProductsAndCategories() throws Exception {
        call(HttpMethod.POST, "/api/catalog/categories", "MANAGER").andExpect(status().isOk());
        call(HttpMethod.PUT, "/api/catalog/products/" + ID, "INVENTORY_STAFF").andExpect(status().isOk());
        call(HttpMethod.POST, "/api/catalog/products/" + ID + "/variants", "INVENTORY_STAFF")
                .andExpect(status().isOk());
        // Alias cũ ADMIN quy về SUPER_ADMIN
        call(HttpMethod.DELETE, "/api/catalog/units/" + ID, "ADMIN").andExpect(status().isOk());
    }

    @Test
    void qcCanWriteIngredientsAndSuppliersButNotProducts() throws Exception {
        call(HttpMethod.POST, "/api/catalog/ingredients", "QC").andExpect(status().isOk());
        call(HttpMethod.PATCH, "/api/catalog/suppliers/" + ID + "/status", "QC").andExpect(status().isOk());
        call(HttpMethod.POST, "/api/catalog/products", "QC").andExpect(status().isForbidden());
    }

    @Test
    void importBatchApprovalRequiresManager() throws Exception {
        call(HttpMethod.POST, "/api/catalog/import-batches/" + ID + "/submit", "INVENTORY_STAFF")
                .andExpect(status().isOk());
        call(HttpMethod.POST, "/api/catalog/import-batches/" + ID + "/approve", "INVENTORY_STAFF")
                .andExpect(status().isForbidden());
        call(HttpMethod.POST, "/api/catalog/import-batches/" + ID + "/reject", "MANAGER")
                .andExpect(status().isOk());
    }

    @Test
    void sellableConfigRequiresSuperAdmin() throws Exception {
        String path = "/api/catalog/product-variants/" + ID + "/sellable-config";
        call(HttpMethod.PATCH, path, "MANAGER").andExpect(status().isForbidden());
        call(HttpMethod.PATCH, path, "SUPER_ADMIN").andExpect(status().isOk());
    }

    @Test
    void readsAndPosLookupsStayOpenForSaleStaff() throws Exception {
        call(HttpMethod.GET, "/api/catalog/product-variants", "SALE_STAFF").andExpect(status().isOk());
        call(HttpMethod.GET, "/api/catalog/categories/" + ID, "SALE_STAFF").andExpect(status().isOk());
        call(HttpMethod.POST, "/api/catalog/products/batch", "SALE_STAFF").andExpect(status().isOk());
        call(HttpMethod.POST, "/api/catalog/product-variants/pricing-quote", "SALE_STAFF")
                .andExpect(status().isOk());
    }

    @Test
    void internalServiceCallsStayOpen() throws Exception {
        call(HttpMethod.PATCH, "/internal/catalog/product-variants/" + ID + "/sellable/decrement",
                "service:order-service", "SYSTEM").andExpect(status().isOk());
        call(HttpMethod.POST, "/internal/catalog/ingredients", "service:inventory-service", "SYSTEM")
                .andExpect(status().isOk());
        call(HttpMethod.GET, "/api/catalog/product-variants/" + ID, "service:order-service", "SYSTEM")
                .andExpect(status().isOk());
    }

    @Test
    void unauthenticatedWriteIsRejected() throws Exception {
        mvc.perform(request(HttpMethod.POST, "/api/catalog/categories")).andExpect(status().isUnauthorized());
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
