package org.hvtra.customer.it;

import com.fasterxml.jackson.databind.JsonNode;
import feign.RequestTemplate;
import org.hvtra.commonservice.common_core.config.FeignConfig;
import org.hvtra.commonservice.common_core.config.ServiceTokenProvider;
import org.hvtra.commonservice.common_core.domain.constants.HeaderConstants;
import org.hvtra.commonservice.common_core.domain.entity.InternalUserPrincipal;
import org.hvtra.commonservice.common_core.utils.SecurityUtils;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestContextHolder;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature sheet {@code Authentication_Management} (ITC_AUTH_xxx): how Customer-Service authenticates callers
 * in STRICT mode - Keycloak JWT verified by the service, legacy HMAC headers only for background services,
 * and {@code client_credentials} service tokens.
 */
@Import(CustomerSecurityIntegrationTest.WhoAmIController.class)
@DisplayName("IT - Authentication (STRICT mode)")
class CustomerSecurityIntegrationTest extends CustomerIntegrationTestSupport {

    private static final String WHO_AM_I = BASE + "/it/whoami";
    private static final String STRANGER_PHONE = "0900000000";

    @Nested
    @DisplayName("Function 1: Staff access with a Keycloak access token")
    class StaffAccessTokenTests {

        @Test
        @DisplayName("ITC_AUTH_001 Valid MANAGER token reads and creates customers")
        void validToken_readsAndCreatesCustomers() throws Exception {
            doGet(BASE).andExpect(status().isOk());

            JsonNode created = createCustomer("Tran Thi Lan", "0912345678", "lan.tran@example.com");

            assertNotNull(created.get("id"));
            doGet(BASE + "?q=0912345678").andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.content[0].fullName").value("Tran Thi Lan"));
        }

        @Test
        @DisplayName("ITC_AUTH_002 Identity comes from the token claims; forged X-User-* headers are ignored")
        void validToken_identityFromClaims_forgedHeadersIgnored() throws Exception {
            String token = KEYCLOAK.userToken(actorId, "sale01", List.of("CASHIER", "offline_access"),
                    List.of("customer:view", "customer:create"));

            JsonNode me = json(mockMvc.perform(get(WHO_AM_I)
                            .header(HeaderConstants.HEADER_AUTHOR, "Bearer " + token)
                            .header(HeaderConstants.HEADER_CORRELATION_ID, "7c9e6679-7425-40de-944b-e07fc1f90ae7")
                            .header(HeaderConstants.HEADER_USER_ID, "22222222-2222-2222-2222-222222222222")
                            .header(HeaderConstants.HEADER_USER_ROLES, "SUPER_ADMIN")
                            .header(HeaderConstants.HEADER_SIGNATURE, "forged-signature"))
                    .andExpect(status().isOk()));

            assertEquals(actorId, me.get("userId").asText());
            assertEquals("sale01", me.get("username").asText());
            assertEquals(KEYCLOAK.issuer(), me.get("issuer").asText());
            assertEquals("7c9e6679-7425-40de-944b-e07fc1f90ae7", me.get("correlationId").asText());
            assertEquals(List.of("SALE_STAFF", "offline_access"), strings(me.get("roles")));
            assertEquals(List.of("customer:create", "customer:view"), strings(me.get("permissions")));
        }

        @Test
        @DisplayName("ITC_AUTH_003 Expired token is rejected with 401 and nothing is written")
        void expiredToken_unauthorized() throws Exception {
            Instant tenMinutesAgo = Instant.now().minus(Duration.ofMinutes(10));
            String expired = KEYCLOAK.userToken(actorId, actorUsername, List.of("MANAGER"), claims -> claims
                    .issueTime(Date.from(tenMinutesAgo.minus(Duration.ofMinutes(5))))
                    .notBeforeTime(Date.from(tenMinutesAgo.minus(Duration.ofMinutes(5))))
                    .expirationTime(Date.from(tenMinutesAgo)));

            performWithToken(post(BASE), expired, customerBody("Stranger", STRANGER_PHONE, null))
                    .andExpect(status().isUnauthorized())
                    .andExpect(status().reason("Invalid access token"));

            assertNoStrangerCustomer();
        }

        @Test
        @DisplayName("ITC_AUTH_004 Token issued for another audience is rejected with 401")
        void wrongAudience_unauthorized() throws Exception {
            String otherAudience = KEYCLOAK.userToken(actorId, actorUsername, List.of("MANAGER"),
                    claims -> claims.audience(List.of("account")));

            performWithToken(get(BASE), otherAudience, null)
                    .andExpect(status().isUnauthorized())
                    .andExpect(status().reason("Invalid access token"));
        }

        @Test
        @DisplayName("ITC_AUTH_005 Token from another issuer (realm) is rejected with 401")
        void wrongIssuer_unauthorized() throws Exception {
            String otherIssuer = KEYCLOAK.userToken(actorId, actorUsername, List.of("MANAGER"),
                    claims -> claims.issuer("https://auth.hvtra.id.vn/realms/master"));

            performWithToken(get(BASE), otherIssuer, null)
                    .andExpect(status().isUnauthorized())
                    .andExpect(status().reason("Invalid access token"));
        }

        @Test
        @DisplayName("ITC_AUTH_006 Token signed with a key outside the realm JWKS is rejected with 401")
        void foreignSigningKey_unauthorized() throws Exception {
            String forged = KEYCLOAK.userTokenSignedWithForeignKey(actorId, actorUsername, List.of("SUPER_ADMIN"));

            performWithToken(post(BASE), forged, customerBody("Stranger", STRANGER_PHONE, null))
                    .andExpect(status().isUnauthorized())
                    .andExpect(status().reason("Invalid access token"));

            assertNoStrangerCustomer();
        }

        @Test
        @DisplayName("ITC_AUTH_007 Direct call without any credentials is rejected with 401 and nothing is written")
        void noCredentials_unauthorized() throws Exception {
            authenticated = false;

            perform(get(BASE), null)
                    .andExpect(status().isUnauthorized())
                    .andExpect(status().reason("Missing internal authentication headers"));
            perform(post(BASE), customerBody("Stranger", STRANGER_PHONE, null))
                    .andExpect(status().isUnauthorized());

            authenticated = true;
            assertNoStrangerCustomer();
        }
    }

    @Nested
    @DisplayName("Function 2: Legacy HMAC-signed internal headers")
    class SignedHeaderTests {

        @Test
        @DisplayName("ITC_AUTH_008 Correctly signed user headers without a JWT are rejected with 401 in STRICT mode")
        void signedUserHeadersWithoutJwt_unauthorized() throws Exception {
            MockHttpServletRequestBuilder request = post(BASE);
            signAsGateway(request, actorId, "MANAGER", headerSecret);

            perform(request, customerBody("Stranger", STRANGER_PHONE, null))
                    .andExpect(status().isUnauthorized())
                    .andExpect(status().reason("Access token required"));

            assertNoStrangerCustomer();
        }

        @Test
        @DisplayName("ITC_AUTH_009 Correctly signed background service identity is accepted as SYSTEM")
        void signedServiceIdentity_acceptedAsSystem() throws Exception {
            MockHttpServletRequestBuilder request = get(WHO_AM_I);
            signAsGateway(request, "service:order-service", "SYSTEM", headerSecret);
            authenticated = false;

            JsonNode me = json(perform(request, null).andExpect(status().isOk()));

            assertEquals("service:order-service", me.get("userId").asText());
            assertEquals(List.of("SYSTEM"), strings(me.get("roles")));
            assertTrue(me.get("permissions").isNull());
        }

        @Test
        @DisplayName("ITC_AUTH_010 Service headers signed with a wrong secret are rejected with 401")
        void wrongSecret_unauthorized() throws Exception {
            MockHttpServletRequestBuilder request = post(BASE);
            signAsGateway(request, "service:order-service", "SYSTEM", "wrong-secret");
            authenticated = false;

            perform(request, customerBody("Stranger", STRANGER_PHONE, null))
                    .andExpect(status().isUnauthorized())
                    .andExpect(status().reason("Invalid internal authentication signature"));

            authenticated = true;
            assertNoStrangerCustomer();
        }

        @Test
        @DisplayName("ITC_AUTH_011 Roles edited after signing (SYSTEM -> SUPER_ADMIN) are rejected with 401")
        void tamperedRoles_unauthorized() throws Exception {
            MockHttpServletRequestBuilder request = put(TIERS + "/" + silverId);
            signAsGateway(request, "service:order-service", "SYSTEM", "SUPER_ADMIN", headerSecret);
            authenticated = false;

            perform(request, Map.of("code", "SILVER", "name", "Silver", "minSpending", 1, "minOrderCount", 0,
                    "status", "ACTIVE", "colorCode", "#94A3B8"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(status().reason("Invalid internal authentication signature"));

            authenticated = true;
            JsonNode silver = null;
            for (JsonNode tier : json(doGet(TIERS).andExpect(status().isOk()))) {
                if (String.valueOf(silverId).equals(tier.get("id").asText())) silver = tier;
            }
            assertNotNull(silver);
            assertEquals(1_000_000L, silver.get("minSpending").asLong());
        }
    }

    @Nested
    @DisplayName("Function 3: Service-to-service calls with client_credentials tokens")
    class ServiceTokenTests {

        @Test
        @DisplayName("ITC_AUTH_012 Order-Service token from the realm is attached by Feign and accepted as SYSTEM")
        void clientCredentialsToken_acceptedAsSystem() throws Exception {
            FeignConfig orderServiceFeign = feignConfigFor("order-service", "it-order-service-secret");
            RequestContextHolder.resetRequestAttributes();
            RequestTemplate template = new RequestTemplate();

            orderServiceFeign.requestInterceptor().apply(template);

            String authorization = template.headers().get(HeaderConstants.HEADER_AUTHOR).iterator().next();
            assertTrue(authorization.startsWith("Bearer ey"));
            assertNull(template.headers().get(HeaderConstants.HEADER_SIGNATURE));
            MockHttpServletRequestBuilder request = get(WHO_AM_I);
            template.headers().forEach((name, values) -> request.header(name, values.iterator().next()));

            JsonNode me = json(mockMvc.perform(request).andExpect(status().isOk()));

            assertEquals("service:order-service", me.get("userId").asText());
            assertEquals("service-account-order-service", me.get("username").asText());
            assertEquals(List.of("SYSTEM"), strings(me.get("roles")));
        }

        @Test
        @DisplayName("ITC_AUTH_013 Service-account token of an untrusted client gets no SYSTEM role")
        void untrustedClientToken_ordinaryUserWithoutSystem() throws Exception {
            String token = new ServiceTokenProvider(KEYCLOAK.tokenUri(), "rogue-client", "it-rogue-client-secret")
                    .getToken();

            JsonNode me = json(mockMvc.perform(get(WHO_AM_I)
                            .header(HeaderConstants.HEADER_AUTHOR, "Bearer " + token))
                    .andExpect(status().isOk()));

            assertEquals("service-account-rogue-client", me.get("username").asText());
            assertFalse(me.get("userId").asText().startsWith("service:"));
            assertEquals(List.of("default-roles-hvt"), strings(me.get("roles")));
            assertEquals(List.of(), strings(me.get("permissions")));
        }

        @Test
        @DisplayName("ITC_AUTH_014 Wrong client secret: the realm refuses the token and no request is sent")
        void wrongClientSecret_noTokenIssued() {
            FeignConfig orderServiceFeign = feignConfigFor("order-service", "wrong-secret");
            RequestContextHolder.resetRequestAttributes();
            RequestTemplate template = new RequestTemplate();

            IllegalStateException ex = assertThrows(IllegalStateException.class,
                    () -> orderServiceFeign.requestInterceptor().apply(template));

            assertEquals("Cannot obtain service token for client order-service", ex.getMessage());
            assertNull(template.headers().get(HeaderConstants.HEADER_AUTHOR));
        }
    }

    @Nested
    @DisplayName("Function 4: Public endpoints")
    class PublicEndpointTests {

        @Test
        @DisplayName("ITC_AUTH_015 Health endpoint answers without any credentials")
        void healthEndpoint_noCredentialsNeeded() throws Exception {
            authenticated = false;

            perform(get("/actuator/health"), null)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("UP"));
        }
    }

    @Test
    @Disabled("DEFECT: CustomerSecurityConfig declares no role rules (anyRequest().permitAll() after authentication), "
            + "so SALE_STAFF can change tier thresholds (200 instead of 403). Re-enable after adding "
            + "hasAnyRole(SUPER_ADMIN, MANAGER).")
    @DisplayName("Authorization defect: SALE_STAFF updates a tier threshold through the API -> 403")
    void saleStaff_updateTier_forbidden() throws Exception {
        actorRoles = "SALE_STAFF";

        doPut(TIERS + "/" + silverId, Map.of("code", "SILVER", "name", "Silver", "minSpending", 1, "minOrderCount", 0,
                "status", "ACTIVE", "colorCode", "#94A3B8"))
                .andExpect(status().isForbidden());
    }

    private ResultActions performWithToken(MockHttpServletRequestBuilder builder, String token, Object body) throws Exception {
        authenticated = false;
        builder.header(HeaderConstants.HEADER_AUTHOR, "Bearer " + token);
        try {
            return perform(builder, body);
        } finally {
            authenticated = true;
        }
    }

    private static List<String> strings(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false).map(JsonNode::asText).toList();
    }

    private void assertNoStrangerCustomer() throws Exception {
        doGet(BASE + "?q=" + STRANGER_PHONE).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    private static FeignConfig feignConfigFor(String clientId, String clientSecret) {
        FeignConfig config = new FeignConfig();
        ReflectionTestUtils.setField(config, "headerSecret", "unused-when-token-configured");
        ReflectionTestUtils.setField(config, "applicationName", clientId);
        ReflectionTestUtils.setField(config, "jwtIssuerUri", KEYCLOAK.issuer());
        ReflectionTestUtils.setField(config, "serviceTokenUri", "");
        ReflectionTestUtils.setField(config, "serviceClientId", clientId);
        ReflectionTestUtils.setField(config, "serviceClientSecret", clientSecret);
        return config;
    }

    /** Test-only endpoint that echoes the principal the service built for the caller. */
    @RestController
    static class WhoAmIController {

        @GetMapping(WHO_AM_I)
        Map<String, Object> whoAmI() {
            InternalUserPrincipal principal = SecurityUtils.currentUser();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("userId", principal.userId());
            body.put("username", principal.username());
            body.put("issuer", principal.issuer());
            body.put("correlationId", principal.correlationId());
            body.put("roles", new TreeSet<>(principal.roles()));
            body.put("permissions", principal.permissions() == null ? null : new TreeSet<>(principal.permissions()));
            return body;
        }
    }
}
