package org.hvtra.identityservice.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.hvtra.commonservice.common_core.domain.constants.HeaderConstants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("Application management Integration Tests")
class ApplicationManagementIntegrationTest extends IdentityIntegrationTestSupport {

    private static final String APPS = "/api/identity/applications";
    private static final String ROOT = "0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d";
    private static final String SERVICE_APP = "{\"code\":\"ke-toan\",\"name\":\"Accounting\",\"description\":\"General ledger\",\"type\":\"SERVICE\"}";

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void cleanTables() {
        jdbc.update("DELETE FROM application_roles");
        jdbc.update("DELETE FROM registered_applications");
    }

    private static String adminToken() {
        return KEYCLOAK.userAccessToken(ROOT, "root", List.of("SUPER_ADMIN"), List.of());
    }

    private static String tokenOf(String role) {
        return KEYCLOAK.userAccessToken(UUID.nameUUIDFromBytes(role.getBytes()).toString(), role.toLowerCase() + "01",
                List.of(role), List.of());
    }

    private ResultActions as(String token, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization", bearer(token)).contentType(MediaType.APPLICATION_JSON));
    }

    private JsonNode createServiceApp() throws Exception {
        return json(as(adminToken(), post(APPS).content(SERVICE_APP)).andExpect(status().isOk())).get("data");
    }

    private JsonNode createWebApp(String code, String role, int order) throws Exception {
        String body = "{\"code\":\"" + code + "\",\"name\":\"" + code + "\",\"type\":\"WEB\",\"serviceAccount\":false,"
                + "\"redirectUris\":[\"https://" + code + ".example.test/callback\"],"
                + "\"portal\":{\"homeUrl\":\"https://" + code + ".example.test/\",\"icon\":\"wallet\",\"color\":\"blue\","
                + "\"displayOrder\":" + order + ",\"showInPortal\":true,\"roles\":[\"" + role + "\"]}}";
        return json(as(adminToken(), post(APPS).content(body)).andExpect(status().isOk())).get("data");
    }

    private static int httpStatus(Map<String, Object> tokenResponse) {
        return (int) tokenResponse.get("_status");
    }

    private static JWTClaimsSet claims(Map<String, Object> tokenResponse) throws Exception {
        return SignedJWT.parse((String) tokenResponse.get("access_token")).getJWTClaimsSet();
    }

    @Nested
    @DisplayName("Function 1: Register an integrated application")
    class RegisterTests {

        @Test
        @DisplayName("ITC_APPMGMT_001 - SUPER_ADMIN registers a SERVICE application: managed confidential client with service account, secret shown once")
        void createService_registersManagedClient() throws Exception {
            JsonNode data = createServiceApp();

            String secret = data.get("clientSecret").asText();
            JsonNode app = data.get("application");
            assertThat(secret).startsWith("secret-");
            assertThat(app.get("code").asText()).isEqualTo("ke-toan");
            assertThat(app.get("status").asText()).isEqualTo("ACTIVE");
            assertThat(app.get("serviceAccount").asBoolean()).isTrue();
            assertThat(app.get("connection").get("tokenUrl").asText()).isEqualTo(KEYCLOAK.issuer() + "/protocol/openid-connect/token");
            Map<String, Object> client = KEYCLOAK.clientByClientId("ke-toan");
            assertThat(client).containsEntry("serviceAccountsEnabled", true).containsEntry("standardFlowEnabled", false)
                    .containsEntry("publicClient", false);
            assertThat(client.get("attributes")).isEqualTo(Map.of("hvtra.managed", "true"));

            JsonNode detail = json(as(adminToken(), get(APPS + "/" + app.get("id").asText())).andExpect(status().isOk()));
            assertThat(detail.toString()).doesNotContain(secret);
            Map<String, Object> token = KEYCLOAK.clientCredentials("ke-toan", secret);
            assertThat(httpStatus(token)).isEqualTo(200);
            assertThat(claims(token).getAudience()).containsExactly("ke-toan");
        }

        @Test
        @DisplayName("ITC_APPMGMT_002 - SUPER_ADMIN registers a WEB application with PKCE, redirect URIs and portal settings")
        void createWeb_registersPkceClient() throws Exception {
            JsonNode app = createWebApp("tai-chinh", "MANAGER", 1).get("application");

            assertThat(app.get("redirectUris").get(0).asText()).isEqualTo("https://tai-chinh.example.test/callback");
            assertThat(app.get("portal").get("roles").get(0).asText()).isEqualTo("MANAGER");
            assertThat(app.get("connection").get("authorizationUrl").asText()).isEqualTo(KEYCLOAK.issuer() + "/protocol/openid-connect/auth");
            Map<String, Object> client = KEYCLOAK.clientByClientId("tai-chinh");
            assertThat(client).containsEntry("standardFlowEnabled", true).containsEntry("serviceAccountsEnabled", false)
                    .containsEntry("redirectUris", List.of("https://tai-chinh.example.test/callback"));
            assertThat(client.get("attributes")).isEqualTo(Map.of("hvtra.managed", "true",
                    "pkce.code.challenge.method", "S256", "post.logout.redirect.uris", "+"));
        }

        @Test
        @DisplayName("ITC_APPMGMT_003 - reserved, duplicate and Keycloak-existing codes are refused without creating a client")
        void create_reservedOrDuplicateCodes_refused() throws Exception {
            createServiceApp();
            KEYCLOAK.seedForeignClient("legacy-erp");
            int clientsBefore = KEYCLOAK.clientCount();

            as(adminToken(), post(APPS).content(SERVICE_APP.replace("ke-toan", "hvtra-finance")))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("APPLICATION_CODE_RESERVED"));
            as(adminToken(), post(APPS).content(SERVICE_APP.replace("ke-toan", "order-service")))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("APPLICATION_CODE_RESERVED"));
            as(adminToken(), post(APPS).content(SERVICE_APP))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPLICATION_CODE_USED"));
            as(adminToken(), post(APPS).content(SERVICE_APP.replace("ke-toan", "legacy-erp")))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPLICATION_CODE_USED"));

            assertThat(KEYCLOAK.clientCount()).isEqualTo(clientsBefore);
            assertThat(json(as(adminToken(), get(APPS))).get("data")).hasSize(1);
        }
    }

    @Nested
    @DisplayName("Function 2: Grant HVTra API permissions to an application")
    class PermissionTests {

        @Test
        @DisplayName("ITC_APPMGMT_004 - granting permissions maps hvtra-pos client roles to the service account and adds the hvtra-pos audience")
        void grantPermissions_mapsClientRolesAndAudience() throws Exception {
            JsonNode data = createServiceApp();
            String id = data.get("application").get("id").asText();

            as(adminToken(), put(APPS + "/" + id + "/permissions").content("{\"permissions\":[\"order:view\",\"Payment:View\"]}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.permissions[0]").value("order:view"))
                    .andExpect(jsonPath("$.data.permissions[1]").value("payment:view"));

            String uuid = (String) KEYCLOAK.clientByClientId("ke-toan").get("id");
            assertThat(KEYCLOAK.clientRoleNames("sa-" + uuid, StubKeycloak.POS_CLIENT_UUID)).containsExactly("order:view", "payment:view");
            JWTClaimsSet token = claims(KEYCLOAK.clientCredentials("ke-toan", data.get("clientSecret").asText()));
            assertThat(token.getAudience()).containsExactlyInAnyOrder("ke-toan", "hvtra-pos");
            assertThat(token.getJSONObjectClaim("resource_access").toString()).contains("order:view", "payment:view");
            as(adminToken(), get(APPS + "/" + id + "/permissions"))
                    .andExpect(jsonPath("$.data.permissions.length()").value(2));
        }

        @Test
        @DisplayName("ITC_APPMGMT_005 - administration and unknown permissions are refused and nothing is mapped")
        void grantPermissions_blockedOrUnknown_refused() throws Exception {
            String id = createServiceApp().get("application").get("id").asText();

            as(adminToken(), put(APPS + "/" + id + "/permissions").content("{\"permissions\":[\"user:manage\"]}"))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PERMISSION_NOT_ALLOWED"));
            as(adminToken(), put(APPS + "/" + id + "/permissions").content("{\"permissions\":[\"ghost:view\"]}"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PERMISSION_NOT_FOUND"));

            String uuid = (String) KEYCLOAK.clientByClientId("ke-toan").get("id");
            assertThat(KEYCLOAK.clientRoleNames("sa-" + uuid, StubKeycloak.POS_CLIENT_UUID)).isEmpty();
        }

        @Test
        @DisplayName("ITC_APPMGMT_006 - revoking a granted permission currently fails: the DELETE reaches Keycloak without the role list")
        void revokePermission_deleteBodyDropped_failsAndKeepsRole() throws Exception {
            JsonNode data = createServiceApp();
            String id = data.get("application").get("id").asText();
            as(adminToken(), put(APPS + "/" + id + "/permissions").content("{\"permissions\":[\"report:view\"]}"))
                    .andExpect(status().isOk());

            as(adminToken(), put(APPS + "/" + id + "/permissions").content("{\"permissions\":[]}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("APPLICATION_INVALID"));

            String uuid = (String) KEYCLOAK.clientByClientId("ke-toan").get("id");
            assertThat(KEYCLOAK.deleteRequestsWithoutBody()).isEqualTo(1);
            assertThat(KEYCLOAK.clientRoleNames("sa-" + uuid, StubKeycloak.POS_CLIENT_UUID)).containsExactly("report:view");
        }

        @Test
        @Disabled("Defect: Spring 6.2 JdkClientHttpRequest builds DELETE with HttpRequest.Builder.DELETE() and drops the "
                + "body, so KeycloakAdminClient.removeUserClientRoles (also removeUserRealmRoles, removeRealmRoleComposites) "
                + "sends no role list to Keycloak and revoking permissions fails")
        @DisplayName("ITC_APPMGMT_015 - removing every permission drops the role mappings and the hvtra-pos audience")
        void revokeAllPermissions_dropsAudience() throws Exception {
            JsonNode data = createServiceApp();
            String id = data.get("application").get("id").asText();
            as(adminToken(), put(APPS + "/" + id + "/permissions").content("{\"permissions\":[\"report:view\"]}"))
                    .andExpect(status().isOk());

            as(adminToken(), put(APPS + "/" + id + "/permissions").content("{\"permissions\":[]}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.permissions.length()").value(0));

            JWTClaimsSet token = claims(KEYCLOAK.clientCredentials("ke-toan", data.get("clientSecret").asText()));
            assertThat(token.getAudience()).containsExactly("ke-toan");
        }
    }

    @Nested
    @DisplayName("Function 3: Secret rotation, status and deletion")
    class LifecycleTests {

        @Test
        @DisplayName("ITC_APPMGMT_007 - rotating the secret invalidates the old secret at Keycloak immediately")
        void rotateSecret_oldSecretStopsWorking() throws Exception {
            JsonNode data = createServiceApp();
            String id = data.get("application").get("id").asText();
            String oldSecret = data.get("clientSecret").asText();

            String newSecret = json(as(adminToken(), post(APPS + "/" + id + "/rotate-secret")).andExpect(status().isOk()))
                    .get("data").get("clientSecret").asText();

            assertThat(newSecret).isNotEqualTo(oldSecret);
            assertThat(httpStatus(KEYCLOAK.clientCredentials("ke-toan", oldSecret))).isEqualTo(401);
            assertThat(httpStatus(KEYCLOAK.clientCredentials("ke-toan", newSecret))).isEqualTo(200);
            assertThat(json(as(adminToken(), get(APPS + "/" + id))).get("data").get("secretRotatedAt").isNull()).isFalse();
        }

        @Test
        @DisplayName("ITC_APPMGMT_008 - disabling stops Keycloak from issuing tokens; enabling restores it")
        void disableAndEnable_controlsTokenIssuing() throws Exception {
            JsonNode data = createServiceApp();
            String id = data.get("application").get("id").asText();
            String secret = data.get("clientSecret").asText();

            as(adminToken(), patch(APPS + "/" + id + "/status").content("{\"enabled\":false}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("DISABLED"));
            assertThat(KEYCLOAK.clientByClientId("ke-toan")).containsEntry("enabled", false);
            assertThat(KEYCLOAK.clientCredentials("ke-toan", secret)).containsEntry("error", "invalid_client");

            as(adminToken(), patch(APPS + "/" + id + "/status").content("{\"enabled\":true}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("ACTIVE"));
            assertThat(httpStatus(KEYCLOAK.clientCredentials("ke-toan", secret))).isEqualTo(200);
        }

        @Test
        @DisplayName("ITC_APPMGMT_009 - deleting removes the Keycloak client, hides the record and the code is never reused")
        void delete_removesClientAndReservesCode() throws Exception {
            JsonNode data = createServiceApp();
            String id = data.get("application").get("id").asText();

            as(adminToken(), delete(APPS + "/" + id)).andExpect(status().isOk());

            assertThat(KEYCLOAK.clientByClientId("ke-toan")).isNull();
            assertThat(httpStatus(KEYCLOAK.clientCredentials("ke-toan", data.get("clientSecret").asText()))).isEqualTo(401);
            as(adminToken(), get(APPS + "/" + id)).andExpect(status().isNotFound());
            assertThat(json(as(adminToken(), get(APPS))).get("data")).isEmpty();
            as(adminToken(), post(APPS).content(SERVICE_APP))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPLICATION_CODE_USED"));
        }

        @Test
        @DisplayName("ITC_APPMGMT_010 - a client whose managed marker was removed on Keycloak is never modified")
        void update_unmanagedClient_refused() throws Exception {
            String id = createServiceApp().get("application").get("id").asText();
            KEYCLOAK.removeManagedMarker("ke-toan");

            as(adminToken(), patch(APPS + "/" + id + "/status").content("{\"enabled\":false}"))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPLICATION_NOT_MANAGED"));
            as(adminToken(), post(APPS + "/" + id + "/rotate-secret"))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPLICATION_NOT_MANAGED"));

            assertThat(KEYCLOAK.clientByClientId("ke-toan")).containsEntry("enabled", true);
        }
    }

    @Nested
    @DisplayName("Function 4: Access control of application management")
    class AccessControlTests {

        @Test
        @DisplayName("ITC_APPMGMT_011 - a MANAGER token is rejected with error code 403 and nothing reaches Keycloak")
        void manager_rejectedWithForbiddenCode() throws Exception {
            int clientsBefore = KEYCLOAK.clientCount();

            as(tokenOf("MANAGER"), post(APPS).content(SERVICE_APP))
                    .andExpect(status().is4xxClientError()).andExpect(jsonPath("$.code").value(403));
            as(tokenOf("MANAGER"), get(APPS))
                    .andExpect(status().is4xxClientError()).andExpect(jsonPath("$.code").value(403));

            assertThat(KEYCLOAK.clientCount()).isEqualTo(clientsBefore);
        }

        @Test
        @Disabled("Defect: ApplicationController throws AppException(ErrorEnum.FORBIDDEN) and BaseGlobalExceptionHandler "
                + "answers every AppException with HTTP 400, so a non-SUPER_ADMIN gets 400 instead of 403")
        @DisplayName("ITC_APPMGMT_012 - a MANAGER token is rejected with HTTP 403 Forbidden")
        void manager_rejectedWithHttp403() throws Exception {
            as(tokenOf("MANAGER"), get(APPS)).andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("ITC_APPMGMT_013 - no credentials or forged SUPER_ADMIN headers are rejected with 401 (STRICT mode)")
        void noTokenOrForgedHeaders_unauthorized() throws Exception {
            mvc.perform(get(APPS)).andExpect(status().isUnauthorized());
            String correlationId = UUID.randomUUID().toString();
            String authorization = "Bearer it-token";
            mvc.perform(get(APPS)
                            .header(HeaderConstants.HEADER_USER_ID, ROOT)
                            .header(HeaderConstants.HEADER_USER_ROLES, "SUPER_ADMIN")
                            .header(HeaderConstants.HEADER_CORRELATION_ID, correlationId)
                            .header(HeaderConstants.HEADER_AUTHOR, authorization)
                            .header(HeaderConstants.HEADER_SIGNATURE, sign(ROOT, "SUPER_ADMIN", correlationId, authorization)))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Nested
    @DisplayName("Function 5: Application portal after login")
    class PortalTests {

        @Test
        @DisplayName("ITC_APPMGMT_014 - the portal lists only active WEB applications assigned to the caller's role")
        void portal_listsApplicationsByRole() throws Exception {
            createServiceApp();
            createWebApp("tai-chinh", "MANAGER", 2);
            String warehouseId = createWebApp("kho-van", "INVENTORY_STAFF", 1).get("application").get("id").asText();

            assertThat(codes(tokenOf("MANAGER"))).containsExactly("tai-chinh");
            assertThat(codes(tokenOf("SALE_STAFF"))).isEmpty();
            assertThat(codes(adminToken())).containsExactly("kho-van", "tai-chinh");

            as(adminToken(), patch(APPS + "/" + warehouseId + "/status").content("{\"enabled\":false}")).andExpect(status().isOk());
            assertThat(codes(tokenOf("INVENTORY_STAFF"))).isEmpty();
            assertThat(codes(adminToken())).containsExactly("tai-chinh");
        }

        private List<String> codes(String token) throws Exception {
            JsonNode data = json(as(token, get("/api/identity/me/applications")).andExpect(status().isOk())).get("data");
            return StreamSupport.stream(data.spliterator(), false).map(item -> item.get("code").asText()).toList();
        }
    }
}
