package org.hvtra.identityservice.application.service;

import org.hvtra.identityservice.application.entity.ApplicationType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("ApplicationClientRepresentations Unit Tests")
class ApplicationClientRepresentationsTest {

    @Nested
    @DisplayName("newClient tests")
    class NewClientTests {

        @Test
        @DisplayName("newClient WEB builds a confidential standard-flow client with PKCE, redirect URIs and web origins")
        @SuppressWarnings("unchecked")
        void newClient_WhenWeb_ShouldEnableStandardFlowAndPkce() {
            Map<String, Object> client = ApplicationClientRepresentations.newClient("tai-chinh", "Finance", null,
                    ApplicationType.WEB, false, List.of("https://tc.example/callback"));

            assertThat(client).containsEntry("clientId", "tai-chinh")
                    .containsEntry("name", "Finance")
                    .containsEntry("description", "")
                    .containsEntry("enabled", true)
                    .containsEntry("protocol", "openid-connect")
                    .containsEntry("publicClient", false)
                    .containsEntry("clientAuthenticatorType", "client-secret")
                    .containsEntry("standardFlowEnabled", true)
                    .containsEntry("implicitFlowEnabled", false)
                    .containsEntry("directAccessGrantsEnabled", false)
                    .containsEntry("serviceAccountsEnabled", false)
                    .containsEntry("redirectUris", List.of("https://tc.example/callback"))
                    .containsEntry("webOrigins", List.of("+"));
            assertThat((Map<String, String>) client.get("attributes"))
                    .containsEntry("hvtra.managed", "true")
                    .containsEntry("pkce.code.challenge.method", "S256")
                    .containsEntry("post.logout.redirect.uris", "+");
            assertThat(ApplicationClientRepresentations.mapperId(client, "hvtra-audience-self")).isNull();
            assertThat((List<Map<String, Object>>) client.get("protocolMappers")).singleElement()
                    .satisfies(mapper -> assertThat(mapper).containsEntry("name", "hvtra-audience-self"));
        }

        @Test
        @DisplayName("newClient SERVICE disables the browser flow and ignores redirect URIs")
        @SuppressWarnings("unchecked")
        void newClient_WhenService_ShouldOnlyEnableServiceAccount() {
            Map<String, Object> client = ApplicationClientRepresentations.newClient("ke-toan", "Accounting",
                    "General ledger", ApplicationType.SERVICE, true, List.of("https://ignored.example/cb"));

            assertThat(client).containsEntry("standardFlowEnabled", false)
                    .containsEntry("serviceAccountsEnabled", true)
                    .containsEntry("description", "General ledger")
                    .containsEntry("redirectUris", List.of())
                    .containsEntry("webOrigins", List.of());
            assertThat((Map<String, String>) client.get("attributes"))
                    .containsOnlyKeys("hvtra.managed");
        }

        @Test
        @DisplayName("newClient returns a mutable protocol mapper list so mappers can be appended")
        @SuppressWarnings("unchecked")
        void newClient_WhenBuilt_ShouldHaveMutableMapperList() {
            Map<String, Object> client = ApplicationClientRepresentations.newClient("ke-toan", "Accounting", null,
                    ApplicationType.SERVICE, true, List.of());

            ((List<Map<String, Object>>) client.get("protocolMappers")).add(Map.of("name", "extra"));

            assertThat((List<?>) client.get("protocolMappers")).hasSize(2);
        }
    }

    @Nested
    @DisplayName("audienceMapper tests")
    class AudienceMapperTests {

        @Test
        @DisplayName("audienceMapper adds the audience to access tokens only (not id tokens)")
        @SuppressWarnings("unchecked")
        void audienceMapper_WhenBuilt_ShouldTargetAccessTokenOnly() {
            Map<String, Object> mapper = ApplicationClientRepresentations.audienceMapper("hvtra-audience-api", "hvtra-pos");

            assertThat(mapper).containsEntry("name", "hvtra-audience-api")
                    .containsEntry("protocol", "openid-connect")
                    .containsEntry("protocolMapper", "oidc-audience-mapper")
                    .containsEntry("consentRequired", false);
            assertThat((Map<String, String>) mapper.get("config"))
                    .containsEntry("included.client.audience", "hvtra-pos")
                    .containsEntry("access.token.claim", "true")
                    .containsEntry("id.token.claim", "false")
                    .containsEntry("introspection.token.claim", "true");
        }
    }

    @Nested
    @DisplayName("isManaged tests")
    class IsManagedTests {

        @Test
        @DisplayName("isManaged is true when attributes carry hvtra.managed=true")
        void isManaged_WhenMarkerTrue_ShouldReturnTrue() {
            assertThat(ApplicationClientRepresentations.isManaged(Map.of("attributes", Map.of("hvtra.managed", "true"))))
                    .isTrue();
        }

        @Test
        @DisplayName("isManaged is false without attributes, with marker false or when attributes is not a map")
        void isManaged_WhenMarkerMissingOrFalse_ShouldReturnFalse() {
            assertThat(ApplicationClientRepresentations.isManaged(Map.of())).isFalse();
            assertThat(ApplicationClientRepresentations.isManaged(Map.of("attributes", Map.of()))).isFalse();
            assertThat(ApplicationClientRepresentations.isManaged(Map.of("attributes", Map.of("hvtra.managed", "false"))))
                    .isFalse();
            assertThat(ApplicationClientRepresentations.isManaged(Map.of("attributes", "hvtra.managed=true"))).isFalse();
        }
    }

    @Nested
    @DisplayName("mapperId tests")
    class MapperIdTests {

        @Test
        @DisplayName("mapperId returns the id of the mapper with the given name")
        void mapperId_WhenMapperPresent_ShouldReturnId() {
            Map<String, Object> client = Map.of("protocolMappers", List.of(
                    Map.of("id", "m-self", "name", "hvtra-audience-self"),
                    Map.of("id", "m-api", "name", "hvtra-audience-api")));

            assertThat(ApplicationClientRepresentations.mapperId(client, "hvtra-audience-api")).isEqualTo("m-api");
        }

        @Test
        @DisplayName("mapperId returns null when the mapper is absent, has no id or the list is missing")
        void mapperId_WhenAbsent_ShouldReturnNull() {
            Map<String, Object> noId = new HashMap<>();
            noId.put("name", "hvtra-audience-api");

            assertThat(ApplicationClientRepresentations.mapperId(Map.of(), "hvtra-audience-api")).isNull();
            assertThat(ApplicationClientRepresentations.mapperId(Map.of("protocolMappers", List.of()), "hvtra-audience-api"))
                    .isNull();
            assertThat(ApplicationClientRepresentations.mapperId(Map.of("protocolMappers", List.of(noId)),
                    "hvtra-audience-api")).isNull();
            assertThat(ApplicationClientRepresentations.mapperId(Map.of("protocolMappers", "none"), "hvtra-audience-api"))
                    .isNull();
        }
    }
}
