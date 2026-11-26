package org.hvtra.customer.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.hvtra.commonservice.common_core.domain.constants.HeaderConstants;
import org.hvtra.customer.integration.event.OrderCompletedEvent;
import org.hvtra.customer.integration.event.OrderRefundedEvent;
import org.hvtra.customer.service.CustomerPurchaseService;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Base class for Customer-Service integration tests: starts the full Spring context
 * (controller -> service -> repository -> H2) and calls the API through MockMvc. Kafka is off in profile "it".
 * Every test starts with a clean database and 3 tiers MEMBER (0 VND / 0 orders), SILVER (1,000,000 VND / 3 orders)
 * and GOLD (5,000,000 VND / 10 orders).
 * <p>
 * Authentication runs exactly as in production ({@code security.internal.auth-mode=strict}): each request carries
 * {@code Authorization: Bearer <JWT>} issued by {@link LocalKeycloakRealm}, and the service verifies the signature
 * against the realm JWKS, the issuer and the {@code hvtra-pos} audience.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("it")
public abstract class CustomerIntegrationTestSupport {

    protected static final String BASE = "/api/customer";
    protected static final String TIERS = BASE + "/tiers";
    protected static final String NOT_FOUND_ID = "00000000-0000-0000-0000-000000000000";

    private static final List<String> TABLES = List.of(
            "loyalty_transactions", "inbox_events", "customers", "customer_tiers", "business_sequences");

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /** Luồng thật mà consumer Kafka gọi; test gọi trực tiếp vì Kafka tắt trong profile "it". */
    @Autowired
    protected CustomerPurchaseService customerPurchaseService;

    protected static final LocalKeycloakRealm KEYCLOAK = LocalKeycloakRealm.shared();

    @Value("${security.internal.header-secret}")
    protected String headerSecret;

    /** Default actor: a store manager (realm role MANAGER) logged in to the POS web app. */
    protected String actorId = "11111111-1111-1111-1111-111111111111";
    protected String actorUsername = "manager01";
    protected String actorRoles = "MANAGER";
    protected boolean authenticated = true;

    @DynamicPropertySource
    static void keycloakRealm(DynamicPropertyRegistry registry) {
        registry.add("security.jwt.issuer-uri", KEYCLOAK::issuer);
        registry.add("security.jwt.audience", () -> LocalKeycloakRealm.AUDIENCE);
        registry.add("security.permission-client-id", () -> LocalKeycloakRealm.PERMISSION_CLIENT);
    }

    protected UUID memberId;
    protected UUID silverId;
    protected UUID goldId;

    @BeforeEach
    void resetDatabase() throws Exception {
        authenticated = true;
        actorRoles = "MANAGER";
        jdbcTemplate.execute("SET REFERENTIAL_INTEGRITY FALSE");
        for (String table : TABLES) {
            jdbcTemplate.execute("TRUNCATE TABLE " + table);
        }
        jdbcTemplate.execute("SET REFERENTIAL_INTEGRITY TRUE");
        memberId = createTier("MEMBER", "Thành viên", 0, 0);
        silverId = createTier("SILVER", "Bạc", 1_000_000, 3);
        goldId = createTier("GOLD", "Vàng", 5_000_000, 10);
    }

    // ------------------------------------------------------------------ HTTP helpers

    protected ResultActions perform(MockHttpServletRequestBuilder builder, Object body) throws Exception {
        if (body != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body));
        }
        if (authenticated) {
            builder.header(HeaderConstants.HEADER_AUTHOR, "Bearer " + accessToken(actorId, actorUsername, actorRoles));
        }
        return mockMvc.perform(builder);
    }

    /** Keycloak access token of a staff member; {@code roles} is a comma-separated list of realm roles. */
    protected static String accessToken(String userId, String username, String roles) {
        return KEYCLOAK.userToken(userId, username, List.of(roles.split(",")), List.of());
    }

    /**
     * Legacy internal headers signed the way the Api-Gateway InternalUserContextRelayFilter does (HMAC-SHA256),
     * without a JWT. In STRICT mode only background service identities ({@code service:<name>}) may use them.
     */
    protected static void signAsGateway(MockHttpServletRequestBuilder builder, String userId, String roles, String secret)
            throws Exception {
        signAsGateway(builder, userId, roles, roles, secret);
    }

    /** Signs {@code signedRoles} but sends {@code sentRoles} (simulates a header edited after signing). */
    protected static void signAsGateway(MockHttpServletRequestBuilder builder, String userId, String signedRoles,
                                        String sentRoles, String secret) throws Exception {
        String correlationId = UUID.randomUUID().toString();
        String authorization = "Bearer it-token";
        String raw = String.join("\n", userId, signedRoles, correlationId, authorization);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String signature = HexFormat.of().formatHex(mac.doFinal(raw.getBytes(StandardCharsets.UTF_8)));
        builder.header(HeaderConstants.HEADER_USER_ID, userId)
                .header(HeaderConstants.HEADER_USER_ROLES, sentRoles)
                .header(HeaderConstants.HEADER_CORRELATION_ID, correlationId)
                .header(HeaderConstants.HEADER_AUTHOR, authorization)
                .header(HeaderConstants.HEADER_SIGNATURE, signature);
    }

    protected ResultActions doGet(String url) throws Exception {
        return perform(get(url), null);
    }

    protected ResultActions doPost(String url, Object body) throws Exception {
        return perform(post(url), body);
    }

    protected ResultActions doPut(String url, Object body) throws Exception {
        return perform(put(url), body);
    }

    protected ResultActions doPatch(String url, Object body) throws Exception {
        return perform(patch(url), body);
    }

    protected ResultActions doDelete(String url) throws Exception {
        return perform(delete(url), null);
    }

    protected JsonNode json(ResultActions actions) throws Exception {
        MvcResult result = actions.andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        return body.isBlank() ? objectMapper.nullNode() : objectMapper.readTree(body);
    }

    // ------------------------------------------------------------------ Fixtures

    protected UUID createTier(String code, String name, long minSpending, int minOrderCount) throws Exception {
        JsonNode tier = json(doPost(TIERS, Map.of(
                "code", code,
                "name", name,
                "minSpending", minSpending,
                "minOrderCount", minOrderCount,
                "status", "ACTIVE",
                "colorCode", "#6B7280"))
                .andExpect(status().isCreated()));
        return UUID.fromString(tier.get("id").asText());
    }

    protected Map<String, Object> customerBody(String fullName, String phone, String email) {
        Map<String, Object> body = new HashMap<>();
        body.put("fullName", fullName);
        body.put("phone", phone);
        if (email != null) {
            body.put("email", email);
        }
        return body;
    }

    protected JsonNode createCustomer(String fullName, String phone, String email) throws Exception {
        return json(doPost(BASE, customerBody(fullName, phone, email)).andExpect(status().isCreated()));
    }

    protected UUID createCustomerId(String fullName, String phone) throws Exception {
        return UUID.fromString(createCustomer(fullName, phone, null).get("id").asText());
    }

    // ------------------------------------------------------------------ Order events

    /** Giả lập Order-Service phát ORDER_COMPLETED cho khách; trả về orderId. */
    protected UUID completeOrder(UUID customerId, long finalAmount) {
        UUID orderId = UUID.randomUUID();
        OrderCompletedEvent event = new OrderCompletedEvent();
        event.setEventId(UUID.randomUUID().toString());
        event.setEventType("ORDER_COMPLETED");
        event.setOrderId(orderId);
        event.setOrderCode("DH-" + orderId.toString().substring(0, 8).toUpperCase());
        event.setCustomerId(customerId);
        event.setFinalAmount(BigDecimal.valueOf(finalAmount));
        event.setCompletedAt(Instant.now());
        customerPurchaseService.onOrderCompleted(event);
        return orderId;
    }

    /** Giả lập Order-Service phát ORDER_REFUNDED cho một phiếu hoàn của đơn. */
    protected void refundOrder(UUID customerId, UUID orderId, long refundAmount, long orderAmount, boolean fullRefund) {
        OrderRefundedEvent event = new OrderRefundedEvent();
        event.setEventId(UUID.randomUUID().toString());
        event.setEventType("ORDER_REFUNDED");
        event.setOrderId(orderId);
        event.setCustomerId(customerId);
        event.setRefundId(UUID.randomUUID());
        event.setRefundCode("TH-" + orderId.toString().substring(0, 8).toUpperCase());
        event.setRefundAmount(BigDecimal.valueOf(refundAmount));
        event.setOrderFinalAmount(BigDecimal.valueOf(orderAmount));
        event.setFullRefund(fullRefund);
        event.setRefundedAt(Instant.now());
        customerPurchaseService.onOrderRefunded(event);
    }
}
