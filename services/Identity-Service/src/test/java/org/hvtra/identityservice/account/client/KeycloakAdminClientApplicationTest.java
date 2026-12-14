package org.hvtra.identityservice.account.client;

import org.hvtra.identityservice.account.config.KeycloakAdminProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** Keycloak Admin endpoints used by application management: client, secret, service account, protocol mapper. */
@DisplayName("KeycloakAdminClient application management Unit Tests")
class KeycloakAdminClientApplicationTest {

    private static final String BASE = "http://keycloak.test";
    private static final String TOKEN_URL = BASE + "/realms/hvt/protocol/openid-connect/token";
    private static final String ADMIN = BASE + "/admin/realms/hvt";

    private MockRestServiceServer server;
    private KeycloakAdminClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new KeycloakAdminClient(builder.build(),
                new KeycloakAdminProperties(BASE, "hvt", "identity-admin", "test-secret", "hvtra-pos"),
                Clock.systemUTC());
        server.expect(ExpectedCount.between(0, 10), requestTo(TOKEN_URL))
                .andRespond(withSuccess("{\"access_token\":\"t\",\"expires_in\":300}", MediaType.APPLICATION_JSON));
    }

    private static int statusOf(Throwable ex) {
        return ((KeycloakAdminException) ex).getStatus();
    }

    @Nested
    @DisplayName("createClient tests")
    class CreateClientTests {

        @Test
        @DisplayName("createClient posts the representation and returns the UUID from the Location header")
        void createClient_WhenCreated_ShouldReturnUuidFromLocation() {
            HttpHeaders headers = new HttpHeaders();
            headers.setLocation(URI.create(ADMIN + "/clients/new-uuid"));
            server.expect(requestTo(ADMIN + "/clients"))
                    .andExpect(method(HttpMethod.POST))
                    .andExpect(header("Authorization", "Bearer t"))
                    .andExpect(content().string(containsString("\"clientId\":\"ke-toan\"")))
                    .andRespond(withStatus(HttpStatus.CREATED).headers(headers));

            assertThat(client.createClient(Map.of("clientId", "ke-toan"))).isEqualTo("new-uuid");
            server.verify();
        }

        @Test
        @DisplayName("createClient fails with 502 when Keycloak returns no Location header")
        void createClient_WhenNoLocation_ShouldThrow502() {
            server.expect(requestTo(ADMIN + "/clients")).andRespond(withStatus(HttpStatus.CREATED));

            assertThatThrownBy(() -> client.createClient(Map.of("clientId", "ke-toan")))
                    .isInstanceOf(KeycloakAdminException.class)
                    .satisfies(ex -> assertThat(statusOf(ex)).isEqualTo(502));
        }

        @Test
        @DisplayName("createClient keeps the Keycloak 409 status and errorMessage for a duplicate clientId")
        void createClient_WhenDuplicate_ShouldThrow409() {
            server.expect(requestTo(ADMIN + "/clients")).andRespond(withStatus(HttpStatus.CONFLICT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"errorMessage\":\"Client ke-toan already exists\"}"));

            assertThatThrownBy(() -> client.createClient(Map.of("clientId", "ke-toan")))
                    .hasMessage("Client ke-toan already exists")
                    .satisfies(ex -> assertThat(statusOf(ex)).isEqualTo(409));
        }
    }

    @Nested
    @DisplayName("getClientRepresentation tests")
    class GetClientRepresentationTests {

        @Test
        @DisplayName("getClientRepresentation returns the full client map")
        void getClientRepresentation_WhenFound_ShouldReturnMap() {
            server.expect(requestTo(ADMIN + "/clients/c-uuid"))
                    .andExpect(method(HttpMethod.GET))
                    .andRespond(withSuccess("{\"clientId\":\"ke-toan\",\"attributes\":{\"hvtra.managed\":\"true\"}}",
                            MediaType.APPLICATION_JSON));

            assertThat(client.getClientRepresentation("c-uuid"))
                    .containsEntry("clientId", "ke-toan")
                    .containsEntry("attributes", Map.of("hvtra.managed", "true"));
        }

        @Test
        @DisplayName("getClientRepresentation keeps a Keycloak 404 status")
        void getClientRepresentation_WhenMissing_ShouldThrow404() {
            server.expect(requestTo(ADMIN + "/clients/c-uuid")).andRespond(withStatus(HttpStatus.NOT_FOUND)
                    .contentType(MediaType.APPLICATION_JSON).body("{\"error\":\"Could not find client\"}"));

            assertThatThrownBy(() -> client.getClientRepresentation("c-uuid"))
                    .satisfies(ex -> assertThat(statusOf(ex)).isEqualTo(404));
        }
    }

    @Nested
    @DisplayName("updateClient tests")
    class UpdateClientTests {

        @Test
        @DisplayName("updateClient sends a PUT with the representation")
        void updateClient_WhenCalled_ShouldPut() {
            server.expect(requestTo(ADMIN + "/clients/c-uuid"))
                    .andExpect(method(HttpMethod.PUT))
                    .andExpect(content().string(containsString("\"enabled\":false")))
                    .andRespond(withStatus(HttpStatus.NO_CONTENT));

            client.updateClient("c-uuid", Map.of("clientId", "ke-toan", "enabled", false));
            server.verify();
        }
    }

    @Nested
    @DisplayName("deleteClient tests")
    class DeleteClientTests {

        @Test
        @DisplayName("deleteClient sends a DELETE for the client UUID")
        void deleteClient_WhenCalled_ShouldDelete() {
            server.expect(requestTo(ADMIN + "/clients/c-uuid"))
                    .andExpect(method(HttpMethod.DELETE))
                    .andRespond(withStatus(HttpStatus.NO_CONTENT));

            client.deleteClient("c-uuid");
            server.verify();
        }
    }

    @Nested
    @DisplayName("client secret tests")
    class ClientSecretTests {

        @Test
        @DisplayName("getClientSecret reads and regenerateClientSecret rotates the secret value")
        void clientSecret_WhenKeycloakReturnsValue_ShouldReturnIt() {
            server.expect(requestTo(ADMIN + "/clients/c-uuid/client-secret"))
                    .andExpect(method(HttpMethod.GET))
                    .andRespond(withSuccess("{\"type\":\"secret\",\"value\":\"s1\"}", MediaType.APPLICATION_JSON));
            server.expect(requestTo(ADMIN + "/clients/c-uuid/client-secret"))
                    .andExpect(method(HttpMethod.POST))
                    .andRespond(withSuccess("{\"type\":\"secret\",\"value\":\"s2\"}", MediaType.APPLICATION_JSON));

            assertThat(client.getClientSecret("c-uuid")).isEqualTo("s1");
            assertThat(client.regenerateClientSecret("c-uuid")).isEqualTo("s2");
            server.verify();
        }

        @Test
        @DisplayName("getClientSecret fails with 502 when the credential has no value")
        void getClientSecret_WhenValueMissing_ShouldThrow502() {
            server.expect(requestTo(ADMIN + "/clients/c-uuid/client-secret"))
                    .andRespond(withSuccess("{\"type\":\"secret\"}", MediaType.APPLICATION_JSON));

            assertThatThrownBy(() -> client.getClientSecret("c-uuid"))
                    .isInstanceOf(KeycloakAdminException.class)
                    .satisfies(ex -> assertThat(statusOf(ex)).isEqualTo(502));
        }

        @Test
        @DisplayName("regenerateClientSecret fails with 502 when the value is blank")
        void regenerateClientSecret_WhenValueBlank_ShouldThrow502() {
            server.expect(requestTo(ADMIN + "/clients/c-uuid/client-secret"))
                    .andRespond(withSuccess("{\"type\":\"secret\",\"value\":\" \"}", MediaType.APPLICATION_JSON));

            assertThatThrownBy(() -> client.regenerateClientSecret("c-uuid"))
                    .satisfies(ex -> assertThat(statusOf(ex)).isEqualTo(502));
        }
    }

    @Nested
    @DisplayName("service account and client role tests")
    class ServiceAccountTests {

        @Test
        @DisplayName("getServiceAccountUser returns the service-account user of the client")
        void getServiceAccountUser_WhenEnabled_ShouldReturnUser() {
            server.expect(requestTo(ADMIN + "/clients/c-uuid/service-account-user"))
                    .andRespond(withSuccess("{\"id\":\"sa\",\"username\":\"service-account-ke-toan\"}", MediaType.APPLICATION_JSON));

            KeycloakUser user = client.getServiceAccountUser("c-uuid");

            assertThat(user.getId()).isEqualTo("sa");
            assertThat(user.getUsername()).isEqualTo("service-account-ke-toan");
        }

        @Test
        @DisplayName("getUserClientRoles returns the directly mapped client roles, or empty for a null body")
        void getUserClientRoles_WhenMapped_ShouldReturnRoles() {
            server.expect(requestTo(ADMIN + "/users/sa/role-mappings/clients/pos-uuid"))
                    .andRespond(withSuccess("[{\"id\":\"r1\",\"name\":\"order:view\"}]", MediaType.APPLICATION_JSON));
            server.expect(requestTo(ADMIN + "/users/sa/role-mappings/clients/pos-uuid"))
                    .andRespond(withSuccess("null", MediaType.APPLICATION_JSON));

            assertThat(client.getUserClientRoles("sa", "pos-uuid")).containsExactly(new KeycloakRole("r1", "order:view"));
            assertThat(client.getUserClientRoles("sa", "pos-uuid")).isEmpty();
        }

        @Test
        @DisplayName("addUserClientRoles posts and removeUserClientRoles deletes the role list")
        void userClientRoles_WhenNonEmpty_ShouldPostAndDelete() {
            server.expect(requestTo(ADMIN + "/users/sa/role-mappings/clients/pos-uuid"))
                    .andExpect(method(HttpMethod.POST))
                    .andExpect(content().string(containsString("\"name\":\"order:view\"")))
                    .andRespond(withStatus(HttpStatus.NO_CONTENT));
            server.expect(requestTo(ADMIN + "/users/sa/role-mappings/clients/pos-uuid"))
                    .andExpect(method(HttpMethod.DELETE))
                    .andExpect(content().string(containsString("\"name\":\"report:view\"")))
                    .andRespond(withStatus(HttpStatus.NO_CONTENT));

            client.addUserClientRoles("sa", "pos-uuid", List.of(new KeycloakRole("r1", "order:view")));
            client.removeUserClientRoles("sa", "pos-uuid", List.of(new KeycloakRole("r3", "report:view")));
            server.verify();
        }

        @Test
        @DisplayName("addUserClientRoles and removeUserClientRoles skip the HTTP call for an empty list")
        void userClientRoles_WhenEmpty_ShouldNotCallKeycloak() {
            client.addUserClientRoles("sa", "pos-uuid", List.of());
            client.removeUserClientRoles("sa", "pos-uuid", List.of());

            server.verify();
        }
    }

    @Nested
    @DisplayName("protocol mapper tests")
    class ProtocolMapperTests {

        @Test
        @DisplayName("addProtocolMapper posts the mapper and deleteProtocolMapper deletes it by id")
        void protocolMapper_WhenAddedAndDeleted_ShouldCallModelsEndpoint() {
            server.expect(requestTo(ADMIN + "/clients/c-uuid/protocol-mappers/models"))
                    .andExpect(method(HttpMethod.POST))
                    .andExpect(content().string(containsString("oidc-audience-mapper")))
                    .andRespond(withStatus(HttpStatus.CREATED));
            server.expect(requestTo(ADMIN + "/clients/c-uuid/protocol-mappers/models/m-1"))
                    .andExpect(method(HttpMethod.DELETE))
                    .andRespond(withStatus(HttpStatus.NO_CONTENT));

            client.addProtocolMapper("c-uuid", Map.of("protocolMapper", "oidc-audience-mapper"));
            client.deleteProtocolMapper("c-uuid", "m-1");
            server.verify();
        }
    }
}
