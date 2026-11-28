package org.hvtra.identityservice.application;

import org.hvtra.commonservice.common_core.exception.BusinessException;
import org.hvtra.commonservice.common_core.exception.ResourceNotFoundException;
import org.hvtra.identityservice.account.client.KeycloakAdminClient;
import org.hvtra.identityservice.account.client.KeycloakAdminException;
import org.hvtra.identityservice.account.client.KeycloakClient;
import org.hvtra.identityservice.account.client.KeycloakRole;
import org.hvtra.identityservice.account.client.KeycloakUser;
import org.hvtra.identityservice.account.config.KeycloakAdminProperties;
import org.hvtra.identityservice.application.dto.ApplicationDtos.ApplicationPermissionsResponse;
import org.hvtra.identityservice.application.dto.ApplicationDtos.ApplicationResponse;
import org.hvtra.identityservice.application.dto.ApplicationDtos.ApplicationSecretResponse;
import org.hvtra.identityservice.application.dto.ApplicationDtos.CreateApplicationRequest;
import org.hvtra.identityservice.application.dto.ApplicationDtos.PortalApplicationItem;
import org.hvtra.identityservice.application.dto.ApplicationDtos.PortalSettings;
import org.hvtra.identityservice.application.dto.ApplicationDtos.UpdateApplicationRequest;
import org.hvtra.identityservice.application.entity.ApplicationStatus;
import org.hvtra.identityservice.application.entity.ApplicationType;
import org.hvtra.identityservice.application.entity.RegisteredApplication;
import org.hvtra.identityservice.application.repository.RegisteredApplicationRepository;
import org.hvtra.identityservice.application.service.ApplicationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("ApplicationService Unit Tests")
class ApplicationServiceTest {

    private static final String CLIENT_UUID = "kc-uuid";
    private static final String POS_UUID = "pos-uuid";
    private static final String SA_USER = "sa-user";
    private static final UUID UNKNOWN_ID = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Mock
    private RegisteredApplicationRepository repository;
    @Mock
    private KeycloakAdminClient keycloak;

    private ApplicationService service;

    @BeforeEach
    void setUp() {
        service = new ApplicationService(repository, keycloak,
                new KeycloakAdminProperties("http://kc", "hvt", "hvtra-identity-admin", "s", "hvtra-pos"),
                "https://auth.example/realms/hvt/", "pos-web");
        when(repository.saveAndFlush(any())).thenAnswer(invocation -> {
            RegisteredApplication app = invocation.getArgument(0);
            app.setId(UUID.randomUUID());
            return app;
        });
        when(repository.findById(UNKNOWN_ID)).thenReturn(Optional.empty());
        when(keycloak.createClient(any())).thenReturn(CLIENT_UUID);
        when(keycloak.getClientSecret(CLIENT_UUID)).thenReturn("generated-secret");
        when(keycloak.findClientByClientId("hvtra-pos")).thenReturn(new KeycloakClient(POS_UUID, "hvtra-pos"));
    }

    private static String codeOf(Throwable ex) {
        return ((BusinessException) ex).getCode();
    }

    @Nested
    @DisplayName("list tests")
    class ListTests {

        @Test
        @DisplayName("list without keyword returns every application in repository order")
        void list_WhenNoKeyword_ShouldReturnAll() {
            RegisteredApplication finance = existing("tai-chinh", ApplicationType.WEB, false);
            RegisteredApplication accounting = existing("ke-toan", ApplicationType.SERVICE, true);
            when(repository.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(finance, accounting));

            assertThat(service.list(null)).extracting(ApplicationResponse::code).containsExactly("tai-chinh", "ke-toan");
            assertThat(service.list("  ")).hasSize(2);
        }

        @Test
        @DisplayName("list filters by code or case-insensitive name")
        void list_WhenKeyword_ShouldFilterByCodeOrName() {
            RegisteredApplication finance = existing("tai-chinh", ApplicationType.WEB, false);
            finance.setName("Finance Portal");
            RegisteredApplication accounting = existing("ke-toan", ApplicationType.SERVICE, true);
            when(repository.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(finance, accounting));

            assertThat(service.list(" KE-TO ")).extracting(ApplicationResponse::code).containsExactly("ke-toan");
            assertThat(service.list("FINANCE")).extracting(ApplicationResponse::code).containsExactly("tai-chinh");
            assertThat(service.list("payroll")).isEmpty();
        }
    }

    @Nested
    @DisplayName("get tests")
    class GetTests {

        @Test
        @DisplayName("get returns connection info derived from the issuer for an external SERVICE application")
        void get_WhenServiceApplication_ShouldReturnConnectionInfo() {
            RegisteredApplication app = existing("ke-toan", ApplicationType.SERVICE, true);

            ApplicationResponse response = service.get(app.getId());

            assertThat(response.connection().clientId()).isEqualTo("ke-toan");
            assertThat(response.connection().discoveryUrl())
                    .isEqualTo("https://auth.example/realms/hvt/.well-known/openid-configuration");
            assertThat(response.connection().tokenUrl())
                    .isEqualTo("https://auth.example/realms/hvt/protocol/openid-connect/token");
            assertThat(response.connection().authorizationUrl()).isNull();
            assertThat(response.portal().icon()).isEqualTo("layout-grid");
            assertThat(response.portal().color()).isEqualTo("red");
        }

        @Test
        @DisplayName("get of a WEB application without service account has an authorization URL and no API audience")
        void get_WhenWebApplication_ShouldHaveAuthorizationUrl() {
            RegisteredApplication app = existing("tai-chinh", ApplicationType.WEB, false);

            ApplicationResponse response = service.get(app.getId());

            assertThat(response.connection().authorizationUrl())
                    .isEqualTo("https://auth.example/realms/hvt/protocol/openid-connect/auth");
            assertThat(response.connection().apiAudience()).isNull();
        }

        @Test
        @DisplayName("get of an unknown id throws ResourceNotFoundException")
        void get_WhenUnknownId_ShouldThrowResourceNotFoundException() {
            assertThatThrownBy(() -> service.get(UNKNOWN_ID)).isInstanceOf(ResourceNotFoundException.class);
        }
    }

    @Nested
    @DisplayName("create tests")
    class CreateTests {

        @Test
        @DisplayName("create SERVICE registers a confidential client with service account, self audience and managed marker")
        @SuppressWarnings("unchecked")
        void create_WhenServiceType_ShouldCreateManagedClientAndReturnSecretOnce() {
            ApplicationSecretResponse response = service.create(new CreateApplicationRequest(
                    " Ke-Toan ", "Kế toán", null, ApplicationType.SERVICE, null, List.of("https://ignored")));

            ArgumentCaptor<Map<String, Object>> rep = ArgumentCaptor.forClass(Map.class);
            verify(keycloak).createClient(rep.capture());
            Map<String, Object> client = rep.getValue();
            assertThat(client).containsEntry("clientId", "ke-toan")
                    .containsEntry("publicClient", false)
                    .containsEntry("serviceAccountsEnabled", true)
                    .containsEntry("standardFlowEnabled", false)
                    .containsEntry("directAccessGrantsEnabled", false)
                    .containsEntry("redirectUris", List.of());
            assertThat((Map<String, String>) client.get("attributes")).containsEntry("hvtra.managed", "true");
            List<Map<String, Object>> mappers = (List<Map<String, Object>>) client.get("protocolMappers");
            assertThat(mappers).singleElement().satisfies(mapper -> {
                assertThat(mapper).containsEntry("protocolMapper", "oidc-audience-mapper");
                assertThat((Map<String, String>) mapper.get("config")).containsEntry("included.client.audience", "ke-toan");
            });

            assertThat(response.clientSecret()).isEqualTo("generated-secret");
            assertThat(response.toString()).doesNotContain("generated-secret");
            assertThat(response.application().code()).isEqualTo("ke-toan");
            assertThat(response.application().serviceAccount()).isTrue();
            assertThat(response.application().status()).isEqualTo(ApplicationStatus.ACTIVE);
            assertThat(response.application().secretRotatedAt()).isNotNull();
            assertThat(response.application().portal().showInPortal()).isFalse();
            assertThat(response.application().connection().issuer()).isEqualTo("https://auth.example/realms/hvt");
            assertThat(response.application().connection().jwksUrl())
                    .isEqualTo("https://auth.example/realms/hvt/protocol/openid-connect/certs");
            assertThat(response.application().connection().apiAudience()).isEqualTo("hvtra-pos");
        }

        @Test
        @DisplayName("create WEB enables the standard flow with PKCE S256 and keeps the validated redirect URIs")
        @SuppressWarnings("unchecked")
        void create_WhenWebType_ShouldEnablePkceAndRedirects() {
            service.create(new CreateApplicationRequest("tai-chinh", "Tài chính", "", ApplicationType.WEB, false,
                    List.of("https://taichinh.example/callback", "http://localhost:4200/callback")));

            ArgumentCaptor<Map<String, Object>> rep = ArgumentCaptor.forClass(Map.class);
            verify(keycloak).createClient(rep.capture());
            assertThat(rep.getValue()).containsEntry("standardFlowEnabled", true)
                    .containsEntry("serviceAccountsEnabled", false)
                    .containsEntry("redirectUris", List.of("https://taichinh.example/callback", "http://localhost:4200/callback"));
            assertThat((Map<String, String>) rep.getValue().get("attributes"))
                    .containsEntry("pkce.code.challenge.method", "S256");
        }

        @Test
        @DisplayName("create WEB with serviceAccount=true also enables the service account")
        @SuppressWarnings("unchecked")
        void create_WhenWebWithServiceAccount_ShouldEnableServiceAccount() {
            ApplicationSecretResponse response = service.create(new CreateApplicationRequest("tai-chinh", "Tài chính",
                    null, ApplicationType.WEB, true, List.of("https://tc.example/callback")));

            ArgumentCaptor<Map<String, Object>> rep = ArgumentCaptor.forClass(Map.class);
            verify(keycloak).createClient(rep.capture());
            assertThat(rep.getValue()).containsEntry("serviceAccountsEnabled", true);
            assertThat(response.application().connection().apiAudience()).isEqualTo("hvtra-pos");
        }

        @ParameterizedTest
        @ValueSource(strings = {"hvtra-finance", "order-service", "payment-service", "hvtra-identity-admin",
                "account", "admin-cli", "realm-management", "pos-web", "hvtra-pos", "ab", "1abc", "Ke_Toan", "ke-toan-"})
        @DisplayName("create rejects reserved or malformed codes without calling Keycloak")
        void create_WhenCodeReservedOrInvalid_ShouldThrowWithoutKeycloak(String code) {
            assertThatThrownBy(() -> service.create(new CreateApplicationRequest(code, "X", null,
                    ApplicationType.SERVICE, null, null)))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(codeOf(ex)).isIn("APPLICATION_CODE_INVALID", "APPLICATION_CODE_RESERVED"));
            verify(keycloak, never()).createClient(any());
        }

        @Test
        @DisplayName("create accepts codes of exactly 3 and 50 characters and rejects 51 characters")
        void create_WhenCodeAtLengthBoundary_ShouldApplyThreeToFifty() {
            service.create(serviceRequest("abc"));
            service.create(serviceRequest("a" + "b".repeat(49)));

            assertThatThrownBy(() -> service.create(serviceRequest("a" + "b".repeat(50))))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("APPLICATION_CODE_INVALID"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"https://*.example.com/cb", "http://taichinh.example/cb", "https://x.example/cb#frag",
                "/relative", "javascript:alert(1)", "https://user:pw@x.example/cb", "https://x.example/a b"})
        @DisplayName("create rejects unsafe redirect URIs without calling Keycloak")
        void create_WhenRedirectUriUnsafe_ShouldThrowRedirectUriInvalid(String uri) {
            assertThatThrownBy(() -> service.create(new CreateApplicationRequest("tai-chinh", "Tài chính", null,
                    ApplicationType.WEB, null, List.of(uri))))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("REDIRECT_URI_INVALID"));
            verify(keycloak, never()).createClient(any());
        }

        @Test
        @DisplayName("create WEB requires at least one redirect URI")
        void create_WhenWebWithoutRedirectUri_ShouldThrowRedirectUriRequired() {
            assertThatThrownBy(() -> service.create(new CreateApplicationRequest("tai-chinh", "Tài chính", null,
                    ApplicationType.WEB, null, List.of())))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("REDIRECT_URI_REQUIRED"));
            assertThatThrownBy(() -> service.create(new CreateApplicationRequest("tai-chinh", "Tài chính", null,
                    ApplicationType.WEB, null, null)))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("REDIRECT_URI_REQUIRED"));
        }

        @Test
        @DisplayName("create accepts 20 distinct redirect URIs (duplicates collapse) and rejects 21")
        @SuppressWarnings("unchecked")
        void create_WhenRedirectUriCountAtLimit_ShouldAllowTwenty() {
            List<String> twenty = new ArrayList<>(IntStream.rangeClosed(1, 20)
                    .mapToObj(i -> "https://tc.example/cb" + i).toList());
            twenty.add("https://tc.example/cb1");
            service.create(new CreateApplicationRequest("tai-chinh", "Tài chính", null, ApplicationType.WEB, false, twenty));
            ArgumentCaptor<Map<String, Object>> rep = ArgumentCaptor.forClass(Map.class);
            verify(keycloak).createClient(rep.capture());
            assertThat((List<String>) rep.getValue().get("redirectUris")).hasSize(20);

            List<String> twentyOne = IntStream.rangeClosed(1, 21).mapToObj(i -> "https://tc.example/cb" + i).toList();
            assertThatThrownBy(() -> service.create(new CreateApplicationRequest("ke-toan", "Kế toán", null,
                    ApplicationType.WEB, false, twentyOne)))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("REDIRECT_URI_INVALID"));
        }

        @Test
        @DisplayName("create rejects a code used before (even soft-deleted) or already existing on Keycloak with 409")
        void create_WhenCodeUsedOrExistsOnKeycloak_ShouldThrowConflict() {
            when(repository.countByCodeIncludingDeleted("ke-toan")).thenReturn(1L);
            assertThatThrownBy(() -> service.create(serviceRequest("ke-toan")))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("APPLICATION_CODE_USED"));

            when(keycloak.findClientByClientId("tai-chinh")).thenReturn(new KeycloakClient("x", "tai-chinh"));
            assertThatThrownBy(() -> service.create(serviceRequest("tai-chinh")))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("APPLICATION_CODE_USED"));

            verify(keycloak, never()).createClient(any());
        }

        @Test
        @DisplayName("create deletes the just-created Keycloak client when saving the record fails")
        void create_WhenSaveFails_ShouldCompensateKeycloakClient() {
            doThrow(new IllegalStateException("db down")).when(repository).saveAndFlush(any());

            assertThatThrownBy(() -> service.create(serviceRequest("ke-toan"))).isInstanceOf(IllegalStateException.class);

            verify(keycloak).deleteClient(CLIENT_UUID);
        }

        @Test
        @DisplayName("create compensates when reading the secret fails and rethrows the original error even if cleanup fails")
        void create_WhenSecretReadAndCleanupFail_ShouldRethrowOriginal() {
            when(keycloak.getClientSecret(CLIENT_UUID)).thenThrow(new KeycloakAdminException(502, "Keycloak returned no client secret"));
            doThrow(new KeycloakAdminException(KeycloakAdminException.STATUS_UNREACHABLE, "down"))
                    .when(keycloak).deleteClient(CLIENT_UUID);

            assertThatThrownBy(() -> service.create(serviceRequest("ke-toan")))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("KEYCLOAK_ERROR"));
            verify(keycloak).deleteClient(CLIENT_UUID);
            verify(repository, never()).saveAndFlush(any());
        }

        @ParameterizedTest
        @CsvSource({
                "403, KEYCLOAK_ADMIN_FORBIDDEN, BAD_GATEWAY",
                "401, KEYCLOAK_ADMIN_FORBIDDEN, BAD_GATEWAY",
                "409, APPLICATION_CODE_USED, CONFLICT",
                "400, APPLICATION_INVALID, BAD_REQUEST",
                "500, KEYCLOAK_ERROR, BAD_GATEWAY",
                "-1, KEYCLOAK_ADMIN_NOT_CONFIGURED, SERVICE_UNAVAILABLE",
                "-2, KEYCLOAK_UNAVAILABLE, SERVICE_UNAVAILABLE"})
        @DisplayName("create translates Keycloak admin errors into business errors")
        void create_WhenKeycloakFails_ShouldTranslateError(int keycloakStatus, String code, HttpStatus status) {
            int mapped = keycloakStatus == -1 ? KeycloakAdminException.STATUS_NOT_CONFIGURED
                    : keycloakStatus == -2 ? KeycloakAdminException.STATUS_UNREACHABLE : keycloakStatus;
            when(keycloak.createClient(any())).thenThrow(new KeycloakAdminException(mapped, "Keycloak error"));

            assertThatThrownBy(() -> service.create(serviceRequest("ke-toan")))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo(code))
                    .satisfies(ex -> assertThat(((BusinessException) ex).getStatus()).isEqualTo(status));
        }

        @Test
        @DisplayName("create maps a Keycloak 404 to ResourceNotFoundException")
        void create_WhenKeycloak404_ShouldThrowResourceNotFound() {
            when(keycloak.createClient(any())).thenThrow(new KeycloakAdminException(404, "not found"));

            assertThatThrownBy(() -> service.create(serviceRequest("ke-toan"))).isInstanceOf(ResourceNotFoundException.class);
        }

        @Test
        @DisplayName("create rejects the INTERNAL type; internal applications are seeded by migration")
        void create_WhenInternalType_ShouldThrowTypeInvalid() {
            assertThatThrownBy(() -> service.create(new CreateApplicationRequest("noi-bo", "X", null,
                    ApplicationType.INTERNAL, false, null)))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("APPLICATION_TYPE_INVALID"));
            verify(keycloak, never()).createClient(any());
        }

        @Test
        @DisplayName("create WEB stores the portal settings and canonical role names")
        void create_WhenWebWithPortal_ShouldStorePortalSettings() {
            ApplicationSecretResponse response = service.create(new CreateApplicationRequest("tai-chinh", "Tài chính", null,
                    ApplicationType.WEB, false, List.of("https://tc.example/callback"),
                    new PortalSettings("https://tc.example/", "wallet", "blue", 3, true, List.of("manager", "ROLE_QC"))));

            assertThat(response.application().portal().homeUrl()).isEqualTo("https://tc.example/");
            assertThat(response.application().portal().icon()).isEqualTo("wallet");
            assertThat(response.application().portal().color()).isEqualTo("blue");
            assertThat(response.application().portal().displayOrder()).isEqualTo(3);
            assertThat(response.application().portal().roles()).containsExactly("MANAGER", "QC");
            assertThat(response.application().portal().rolesEditable()).isTrue();
        }

        @Test
        @DisplayName("create SERVICE ignores portal settings: never shown on the portal")
        void create_WhenServiceWithPortal_ShouldHideFromPortal() {
            ApplicationSecretResponse response = service.create(new CreateApplicationRequest("ke-toan", "Kế toán", null,
                    ApplicationType.SERVICE, null, null,
                    new PortalSettings("https://kt.example/", "wallet", "blue", 1, true, List.of("MANAGER"))));

            assertThat(response.application().portal().showInPortal()).isFalse();
            assertThat(response.application().portal().homeUrl()).isNull();
            assertThat(response.application().portal().roles()).isEmpty();
        }

        @ParameterizedTest
        @ValueSource(strings = {"javascript:alert(1)", "//evil.example", "http://evil.example", "ftp://x.example",
                "https://user@evil.example", "/a\\b"})
        @DisplayName("create rejects unsafe portal home URLs before creating the Keycloak client")
        void create_WhenHomeUrlUnsafe_ShouldThrowHomeUrlInvalid(String url) {
            assertThatThrownBy(() -> service.create(webWithPortal(new PortalSettings(url, null, null, null, true, List.of()))))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("HOME_URL_INVALID"));
            verify(keycloak, never()).createClient(any());
        }

        @Test
        @DisplayName("create accepts http://localhost and relative home URLs")
        void create_WhenHomeUrlLocalOrRelative_ShouldAccept() {
            assertThat(service.create(webWithPortal(new PortalSettings("http://localhost:4200/", null, null, null,
                    true, List.of()))).application().portal().homeUrl()).isEqualTo("http://localhost:4200/");
            assertThat(service.create(new CreateApplicationRequest("ke-toan", "Kế toán", null, ApplicationType.WEB,
                    false, List.of("https://kt.example/callback"),
                    new PortalSettings(" /finance ", null, null, null, true, List.of())))
                    .application().portal().homeUrl()).isEqualTo("/finance");
        }

        @Test
        @DisplayName("create rejects SUPER_ADMIN, unknown roles and unknown icons in portal settings")
        void create_WhenPortalRoleOrIconInvalid_ShouldThrow() {
            assertThatThrownBy(() -> service.create(webWithPortal(new PortalSettings(
                    "/x", null, null, null, true, List.of("SUPER_ADMIN")))))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("APPLICATION_ROLE_INVALID"));
            assertThatThrownBy(() -> service.create(webWithPortal(new PortalSettings(
                    "/x", null, null, null, true, List.of("offline_access")))))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("APPLICATION_ROLE_INVALID"));
            assertThatThrownBy(() -> service.create(webWithPortal(new PortalSettings(
                    "/x", "<svg>", null, null, true, List.of()))))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("APPLICATION_APPEARANCE_INVALID"));
            assertThatThrownBy(() -> service.create(webWithPortal(new PortalSettings(
                    "/x", null, "magenta", null, true, List.of()))))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("APPLICATION_APPEARANCE_INVALID"));
            verify(keycloak, never()).createClient(any());
        }
    }

    @Nested
    @DisplayName("update tests")
    class UpdateTests {

        @Test
        @DisplayName("update WEB sends the new name, description and redirect URIs to the managed Keycloak client")
        @SuppressWarnings("unchecked")
        void update_WhenWebManaged_ShouldUpdateKeycloakAndRecord() {
            RegisteredApplication app = existing("ke-toan", ApplicationType.WEB, false);
            when(keycloak.getClientRepresentation(CLIENT_UUID)).thenReturn(managedClient(List.of()));

            ApplicationResponse response = service.update(app.getId(), new UpdateApplicationRequest(" Kế toán mới ",
                    " Sổ cái ", List.of("https://kt.example/callback")));

            ArgumentCaptor<Map<String, Object>> rep = ArgumentCaptor.forClass(Map.class);
            verify(keycloak).updateClient(eq(CLIENT_UUID), rep.capture());
            assertThat(rep.getValue()).containsEntry("name", "Kế toán mới").containsEntry("description", "Sổ cái")
                    .containsEntry("redirectUris", List.of("https://kt.example/callback"));
            assertThat(response.name()).isEqualTo("Kế toán mới");
            assertThat(response.redirectUris()).containsExactly("https://kt.example/callback");
        }

        @Test
        @DisplayName("update SERVICE does not touch redirect URIs and sends an empty description for null")
        @SuppressWarnings("unchecked")
        void update_WhenServiceManaged_ShouldNotSendRedirectUris() {
            RegisteredApplication app = existing("ke-toan", ApplicationType.SERVICE, true);
            when(keycloak.getClientRepresentation(CLIENT_UUID)).thenReturn(managedClient(List.of()));

            service.update(app.getId(), new UpdateApplicationRequest("Kế toán", null, List.of("https://ignored")));

            ArgumentCaptor<Map<String, Object>> rep = ArgumentCaptor.forClass(Map.class);
            verify(keycloak).updateClient(eq(CLIENT_UUID), rep.capture());
            assertThat(rep.getValue()).containsEntry("description", "").doesNotContainKey("redirectUris");
            assertThat(app.redirectUriList()).isEmpty();
        }

        @Test
        @DisplayName("update refuses a Keycloak client without the managed marker (409 APPLICATION_NOT_MANAGED)")
        void update_WhenClientNotManaged_ShouldThrowNotManaged() {
            RegisteredApplication app = existing("ke-toan", ApplicationType.SERVICE, true);
            when(keycloak.getClientRepresentation(CLIENT_UUID)).thenReturn(new HashMap<>(Map.of(
                    "clientId", "ke-toan", "attributes", Map.of())));

            assertThatThrownBy(() -> service.update(app.getId(), new UpdateApplicationRequest("Mới", null, null)))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("APPLICATION_NOT_MANAGED"))
                    .satisfies(ex -> assertThat(((BusinessException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT));
            verify(keycloak, never()).updateClient(anyString(), any());
        }

        @Test
        @DisplayName("update refuses a managed client whose clientId differs from the application code")
        void update_WhenClientIdDiffers_ShouldThrowNotManaged() {
            RegisteredApplication app = existing("ke-toan", ApplicationType.SERVICE, true);
            Map<String, Object> other = managedClient(List.of());
            other.put("clientId", "order-service");
            when(keycloak.getClientRepresentation(CLIENT_UUID)).thenReturn(other);

            assertThatThrownBy(() -> service.update(app.getId(), new UpdateApplicationRequest("Mới", null, null)))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("APPLICATION_NOT_MANAGED"));
        }

        @Test
        @DisplayName("update validates portal settings before changing Keycloak")
        void update_WhenPortalInvalid_ShouldNotCallKeycloak() {
            RegisteredApplication app = existing("tai-chinh", ApplicationType.WEB, false);

            assertThatThrownBy(() -> service.update(app.getId(), new UpdateApplicationRequest("Tài chính", null,
                    List.of("https://tc.example/callback"),
                    new PortalSettings("http://evil.example", null, null, null, true, List.of()))))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("HOME_URL_INVALID"));
            verify(keycloak, never()).getClientRepresentation(anyString());
        }

        @Test
        @DisplayName("update of an unknown id throws ResourceNotFoundException")
        void update_WhenUnknownId_ShouldThrowResourceNotFound() {
            assertThatThrownBy(() -> service.update(UNKNOWN_ID, new UpdateApplicationRequest("X", null, null)))
                    .isInstanceOf(ResourceNotFoundException.class);
        }

        @Test
        @DisplayName("update of an INTERNAL application changes name and portal settings without Keycloak")
        void update_WhenInternal_ShouldSkipKeycloak() {
            RegisteredApplication pos = internal("hvtra-ban-hang", "HVTra POS", "/workspace", 1, Set.of("SALE_STAFF"));

            service.update(pos.getId(), new UpdateApplicationRequest("HVTra Bán hàng", null, null,
                    new PortalSettings("/workspace", "store", "green", 2, true, List.of("SALE_STAFF", "MANAGER"))));

            assertThat(pos.getName()).isEqualTo("HVTra Bán hàng");
            assertThat(pos.getRoles()).containsExactlyInAnyOrder("SALE_STAFF", "MANAGER");
            assertThat(pos.getDisplayOrder()).isEqualTo(2);
            assertThat(service.get(pos.getId()).connection()).isNull();
            verifyNoInteractions(keycloak);
        }

        @Test
        @DisplayName("update of an INTERNAL application requires a relative home URL")
        void update_WhenInternalWithAbsoluteHomeUrl_ShouldThrowHomeUrlInvalid() {
            RegisteredApplication pos = internal("hvtra-ban-hang", "HVTra POS", "/workspace", 1, Set.of());

            assertThatThrownBy(() -> service.update(pos.getId(), new UpdateApplicationRequest("X", null, null,
                    new PortalSettings("https://elsewhere.example", null, null, null, true, List.of()))))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("HOME_URL_INVALID"));
            assertThatThrownBy(() -> service.update(pos.getId(), new UpdateApplicationRequest("X", null, null,
                    new PortalSettings(" ", null, null, null, true, List.of()))))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("HOME_URL_REQUIRED"));
        }

        @Test
        @DisplayName("update of the system administration application cannot add roles or hide it")
        void update_WhenAdminApplication_ShouldLockRolesAndVisibility() {
            RegisteredApplication admin = internal(ApplicationService.ADMIN_APPLICATION_CODE, "Quản trị hệ thống",
                    "/admin", 0, Set.of());

            assertThatThrownBy(() -> service.update(admin.getId(), new UpdateApplicationRequest("Quản trị", null, null,
                    new PortalSettings("/admin", null, null, 0, true, List.of("MANAGER")))))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("APPLICATION_ROLES_LOCKED"));
            assertThatThrownBy(() -> service.update(admin.getId(), new UpdateApplicationRequest("Quản trị", null, null,
                    new PortalSettings("/admin", null, null, 0, false, List.of()))))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("APPLICATION_INTERNAL"));
            assertThat(service.get(admin.getId()).portal().rolesEditable()).isFalse();
        }
    }

    @Nested
    @DisplayName("changeStatus tests")
    class ChangeStatusTests {

        @Test
        @DisplayName("changeStatus(false) disables the Keycloak client and marks the application DISABLED")
        void changeStatus_WhenDisabling_ShouldSetEnabledFalse() {
            RegisteredApplication app = existing("ke-toan", ApplicationType.SERVICE, true);
            when(keycloak.getClientRepresentation(CLIENT_UUID)).thenReturn(managedClient(List.of()));

            assertThat(service.changeStatus(app.getId(), false).status()).isEqualTo(ApplicationStatus.DISABLED);

            @SuppressWarnings("unchecked")
            ArgumentCaptor<Map<String, Object>> rep = ArgumentCaptor.forClass(Map.class);
            verify(keycloak).updateClient(eq(CLIENT_UUID), rep.capture());
            assertThat(rep.getValue()).containsEntry("enabled", false).containsEntry("clientId", "ke-toan");
        }

        @Test
        @DisplayName("changeStatus(true) re-enables the client and marks the application ACTIVE")
        void changeStatus_WhenEnabling_ShouldSetActive() {
            RegisteredApplication app = existing("ke-toan", ApplicationType.SERVICE, true);
            app.setStatus(ApplicationStatus.DISABLED);
            when(keycloak.getClientRepresentation(CLIENT_UUID)).thenReturn(managedClient(List.of()));

            assertThat(service.changeStatus(app.getId(), true).status()).isEqualTo(ApplicationStatus.ACTIVE);
        }

        @Test
        @DisplayName("changeStatus is rejected for INTERNAL applications")
        void changeStatus_WhenInternal_ShouldThrowApplicationInternal() {
            RegisteredApplication pos = internal("hvtra-ban-hang", "HVTra POS", "/workspace", 1, Set.of());

            assertThatThrownBy(() -> service.changeStatus(pos.getId(), false))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("APPLICATION_INTERNAL"));
            verifyNoInteractions(keycloak);
        }
    }

    @Nested
    @DisplayName("rotateSecret tests")
    class RotateSecretTests {

        @Test
        @DisplayName("rotateSecret returns the regenerated secret once and stamps secretRotatedAt")
        void rotateSecret_WhenManaged_ShouldReturnNewSecret() {
            RegisteredApplication app = existing("ke-toan", ApplicationType.SERVICE, true);
            when(keycloak.getClientRepresentation(CLIENT_UUID)).thenReturn(managedClient(List.of()));
            when(keycloak.regenerateClientSecret(CLIENT_UUID)).thenReturn("new-secret");

            ApplicationSecretResponse response = service.rotateSecret(app.getId());

            assertThat(response.clientSecret()).isEqualTo("new-secret");
            assertThat(response.toString()).contains("clientSecret=***").doesNotContain("new-secret");
            assertThat(app.getSecretRotatedAt()).isNotNull();
        }

        @Test
        @DisplayName("rotateSecret does not regenerate the secret of an unmanaged client")
        void rotateSecret_WhenNotManaged_ShouldNotRegenerate() {
            RegisteredApplication app = existing("ke-toan", ApplicationType.SERVICE, true);
            when(keycloak.getClientRepresentation(CLIENT_UUID)).thenReturn(new HashMap<>(Map.of("clientId", "ke-toan")));

            assertThatThrownBy(() -> service.rotateSecret(app.getId()))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("APPLICATION_NOT_MANAGED"));
            verify(keycloak, never()).regenerateClientSecret(anyString());
            assertThat(app.getSecretRotatedAt()).isNull();
        }

        @Test
        @DisplayName("rotateSecret is rejected for INTERNAL applications")
        void rotateSecret_WhenInternal_ShouldThrowApplicationInternal() {
            RegisteredApplication pos = internal("hvtra-ban-hang", "HVTra POS", "/workspace", 1, Set.of());

            assertThatThrownBy(() -> service.rotateSecret(pos.getId()))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("APPLICATION_INTERNAL"));
        }
    }

    @Nested
    @DisplayName("delete tests")
    class DeleteTests {

        @Test
        @DisplayName("delete removes the managed Keycloak client and soft-deletes the record")
        void delete_WhenManaged_ShouldDeleteClientAndSoftDelete() {
            RegisteredApplication app = existing("ke-toan", ApplicationType.SERVICE, true);
            when(keycloak.getClientRepresentation(CLIENT_UUID)).thenReturn(managedClient(List.of()));

            service.delete(app.getId());

            verify(keycloak).deleteClient(CLIENT_UUID);
            assertThat(app.getIsDeleted()).isTrue();
        }

        @Test
        @DisplayName("delete tolerates a client already missing on Keycloak (404)")
        void delete_WhenClientAlreadyMissing_ShouldSoftDeleteRecord() {
            RegisteredApplication app = existing("ke-toan", ApplicationType.SERVICE, true);
            when(keycloak.getClientRepresentation(CLIENT_UUID)).thenThrow(new KeycloakAdminException(404, "not found"));

            service.delete(app.getId());

            assertThat(app.getIsDeleted()).isTrue();
        }

        @Test
        @DisplayName("delete keeps the record when Keycloak fails with 500")
        void delete_WhenKeycloak500_ShouldThrowAndKeepRecord() {
            RegisteredApplication app = existing("ke-toan", ApplicationType.SERVICE, true);
            when(keycloak.getClientRepresentation(CLIENT_UUID)).thenThrow(new KeycloakAdminException(500, "boom"));

            assertThatThrownBy(() -> service.delete(app.getId()))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("KEYCLOAK_ERROR"));
            assertThat(app.getIsDeleted()).isNotEqualTo(Boolean.TRUE);
        }

        @Test
        @DisplayName("delete is rejected for INTERNAL applications")
        void delete_WhenInternal_ShouldThrowApplicationInternal() {
            RegisteredApplication pos = internal("hvtra-ban-hang", "HVTra POS", "/workspace", 1, Set.of());

            assertThatThrownBy(() -> service.delete(pos.getId()))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("APPLICATION_INTERNAL"));
        }
    }

    @Nested
    @DisplayName("getPermissions tests")
    class GetPermissionsTests {

        @Test
        @DisplayName("getPermissions returns the sorted hvtra-pos client roles of the service account")
        void getPermissions_WhenServiceAccount_ShouldReturnSortedRoles() {
            RegisteredApplication app = existing("ke-toan", ApplicationType.SERVICE, true);
            when(keycloak.getServiceAccountUser(CLIENT_UUID)).thenReturn(serviceAccount());
            when(keycloak.getUserClientRoles(SA_USER, POS_UUID)).thenReturn(List.of(
                    new KeycloakRole("r2", "payment:view"), new KeycloakRole("r1", "order:view")));

            ApplicationPermissionsResponse response = service.getPermissions(app.getId());

            assertThat(response.code()).isEqualTo("ke-toan");
            assertThat(response.permissions()).containsExactly("order:view", "payment:view");
        }

        @Test
        @DisplayName("getPermissions of an application without service account returns an empty list without Keycloak")
        void getPermissions_WhenNoServiceAccount_ShouldReturnEmpty() {
            RegisteredApplication web = existing("tai-chinh", ApplicationType.WEB, false);

            assertThat(service.getPermissions(web.getId()).permissions()).isEmpty();
            verify(keycloak, never()).getServiceAccountUser(anyString());
        }

        @Test
        @DisplayName("getPermissions fails with 503 PERMISSION_CLIENT_NOT_FOUND when hvtra-pos is missing on Keycloak")
        void getPermissions_WhenPermissionClientMissing_ShouldThrow503() {
            RegisteredApplication app = existing("ke-toan", ApplicationType.SERVICE, true);
            when(keycloak.getServiceAccountUser(CLIENT_UUID)).thenReturn(serviceAccount());
            when(keycloak.findClientByClientId("hvtra-pos")).thenReturn(null);

            assertThatThrownBy(() -> service.getPermissions(app.getId()))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("PERMISSION_CLIENT_NOT_FOUND"))
                    .satisfies(ex -> assertThat(((BusinessException) ex).getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        }
    }

    @Nested
    @DisplayName("updatePermissions tests")
    class UpdatePermissionsTests {

        @Test
        @DisplayName("updatePermissions syncs hvtra-pos client roles (never realm roles) and adds the API audience")
        void updatePermissions_WhenPermissionsGranted_ShouldSyncRolesAndAddAudience() {
            RegisteredApplication app = existing("ke-toan", ApplicationType.SERVICE, true);
            when(keycloak.getClientRepresentation(CLIENT_UUID)).thenReturn(managedClient(List.of()));
            when(keycloak.listClientRoles(POS_UUID)).thenReturn(List.of(
                    new KeycloakRole("r1", "order:view"), new KeycloakRole("r2", "payment:view"),
                    new KeycloakRole("r3", "report:view")));
            when(keycloak.getServiceAccountUser(CLIENT_UUID)).thenReturn(serviceAccount());
            when(keycloak.getUserClientRoles(SA_USER, POS_UUID))
                    .thenReturn(List.of(new KeycloakRole("r3", "report:view")))
                    .thenReturn(List.of(new KeycloakRole("r1", "order:view"), new KeycloakRole("r2", "payment:view")));

            ApplicationPermissionsResponse response = service.updatePermissions(app.getId(),
                    List.of("Order:View", "payment:view"));

            verify(keycloak).addUserClientRoles(SA_USER, POS_UUID,
                    List.of(new KeycloakRole("r1", "order:view"), new KeycloakRole("r2", "payment:view")));
            verify(keycloak).removeUserClientRoles(SA_USER, POS_UUID, List.of(new KeycloakRole("r3", "report:view")));
            @SuppressWarnings("unchecked")
            ArgumentCaptor<Map<String, Object>> mapper = ArgumentCaptor.forClass(Map.class);
            verify(keycloak).addProtocolMapper(eq(CLIENT_UUID), mapper.capture());
            assertThat(mapper.getValue()).containsEntry("name", "hvtra-audience-api");
            assertThat(response.permissions()).containsExactly("order:view", "payment:view");
            verify(keycloak, never()).addUserRealmRoles(anyString(), anyList());
        }

        @Test
        @DisplayName("updatePermissions does not add a second API audience mapper when one exists")
        void updatePermissions_WhenAudienceMapperExists_ShouldNotAddAgain() {
            RegisteredApplication app = existing("ke-toan", ApplicationType.SERVICE, true);
            when(keycloak.getClientRepresentation(CLIENT_UUID)).thenReturn(managedClient(List.of(
                    Map.of("id", "m-api", "name", "hvtra-audience-api"))));
            when(keycloak.listClientRoles(POS_UUID)).thenReturn(List.of(new KeycloakRole("r1", "order:view")));
            when(keycloak.getServiceAccountUser(CLIENT_UUID)).thenReturn(serviceAccount());
            when(keycloak.getUserClientRoles(SA_USER, POS_UUID)).thenReturn(List.of(new KeycloakRole("r1", "order:view")));

            service.updatePermissions(app.getId(), List.of("order:view"));

            verify(keycloak, never()).addProtocolMapper(anyString(), any());
            verify(keycloak, never()).deleteProtocolMapper(anyString(), anyString());
        }

        @Test
        @DisplayName("updatePermissions with an empty list removes every role and drops the API audience")
        void updatePermissions_WhenEmptyList_ShouldDropAudience() {
            RegisteredApplication app = existing("ke-toan", ApplicationType.SERVICE, true);
            when(keycloak.getClientRepresentation(CLIENT_UUID)).thenReturn(managedClient(List.of(
                    Map.of("id", "m-api", "name", "hvtra-audience-api"))));
            when(keycloak.getServiceAccountUser(CLIENT_UUID)).thenReturn(serviceAccount());
            when(keycloak.getUserClientRoles(SA_USER, POS_UUID)).thenReturn(List.of(new KeycloakRole("r1", "order:view")));

            service.updatePermissions(app.getId(), List.of());

            verify(keycloak).removeUserClientRoles(SA_USER, POS_UUID, List.of(new KeycloakRole("r1", "order:view")));
            verify(keycloak).deleteProtocolMapper(CLIENT_UUID, "m-api");
        }

        @Test
        @DisplayName("updatePermissions rejects admin permissions with 403 PERMISSION_NOT_ALLOWED")
        void updatePermissions_WhenAdminPermission_ShouldThrowNotAllowed() {
            RegisteredApplication app = existing("ke-toan", ApplicationType.SERVICE, true);

            for (String blocked : List.of("user:manage", "role:manage", "permission:manage")) {
                assertThatThrownBy(() -> service.updatePermissions(app.getId(), List.of(blocked)))
                        .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("PERMISSION_NOT_ALLOWED"))
                        .satisfies(ex -> assertThat(((BusinessException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
            }
            verify(keycloak, never()).getClientRepresentation(anyString());
        }

        @Test
        @DisplayName("updatePermissions rejects a permission that does not exist on hvtra-pos")
        void updatePermissions_WhenUnknownPermission_ShouldThrowNotFound() {
            RegisteredApplication app = existing("ke-toan", ApplicationType.SERVICE, true);
            when(keycloak.getClientRepresentation(CLIENT_UUID)).thenReturn(managedClient(List.of()));
            when(keycloak.listClientRoles(POS_UUID)).thenReturn(List.of(new KeycloakRole("r1", "order:view")));

            assertThatThrownBy(() -> service.updatePermissions(app.getId(), List.of("ghost:view")))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("PERMISSION_NOT_FOUND"));
            verify(keycloak, never()).addUserClientRoles(anyString(), anyString(), anyList());
        }

        @Test
        @DisplayName("updatePermissions rejects a malformed permission name")
        void updatePermissions_WhenPermissionMalformed_ShouldThrowNameInvalid() {
            RegisteredApplication app = existing("ke-toan", ApplicationType.SERVICE, true);

            assertThatThrownBy(() -> service.updatePermissions(app.getId(), List.of("order view")))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("PERMISSION_NAME_INVALID"));
        }

        @Test
        @DisplayName("updatePermissions rejects an application without service account")
        void updatePermissions_WhenNoServiceAccount_ShouldThrowNoServiceAccount() {
            RegisteredApplication web = existing("tai-chinh", ApplicationType.WEB, false);

            assertThatThrownBy(() -> service.updatePermissions(web.getId(), List.of("order:view")))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("APPLICATION_NO_SERVICE_ACCOUNT"));
            verify(keycloak, never()).addUserClientRoles(anyString(), anyString(), anyList());
        }

        @Test
        @DisplayName("updatePermissions is rejected for INTERNAL applications")
        void updatePermissions_WhenInternal_ShouldThrowApplicationInternal() {
            RegisteredApplication pos = internal("hvtra-ban-hang", "HVTra POS", "/workspace", 1, Set.of());

            assertThatThrownBy(() -> service.updatePermissions(pos.getId(), List.of("order:view")))
                    .satisfies(ex -> assertThat(codeOf(ex)).isEqualTo("APPLICATION_INTERNAL"));
        }
    }

    @Nested
    @DisplayName("portalApplications tests")
    class PortalApplicationsTests {

        @Test
        @DisplayName("portalApplications shows only applications matching the user roles, sorted by order then name")
        void portalApplications_WhenRolesGiven_ShouldFilterAndSort() {
            RegisteredApplication admin = internal(ApplicationService.ADMIN_APPLICATION_CODE, "Quản trị hệ thống",
                    "/admin", 0, Set.of());
            RegisteredApplication pos = internal("hvtra-ban-hang", "HVTra POS", "/workspace", 1,
                    Set.of("SALE_STAFF", "MANAGER"));
            RegisteredApplication finance = portalApp("tai-chinh", ApplicationType.WEB, "https://tc.example", 1,
                    Set.of("MANAGER"));
            RegisteredApplication noUrl = portalApp("khong-url", ApplicationType.WEB, null, 0, Set.of("SALE_STAFF"));
            RegisteredApplication backend = portalApp("backend", ApplicationType.SERVICE, "https://b.example", 0,
                    Set.of("SALE_STAFF"));
            when(repository.findAllByStatusAndShowInPortalTrue(ApplicationStatus.ACTIVE))
                    .thenReturn(List.of(finance, backend, noUrl, pos, admin));

            assertThat(codes(service.portalApplications(List.of("ROLE_SALE_STAFF", "default-roles-hvt"), false)))
                    .containsExactly("hvtra-ban-hang");
            assertThat(codes(service.portalApplications(List.of("MANAGER"), false)))
                    .containsExactly("hvtra-ban-hang", "tai-chinh");
            assertThat(codes(service.portalApplications(List.of("SUPER_ADMIN"), true)))
                    .containsExactly("quan-tri-he-thong", "hvtra-ban-hang", "tai-chinh");
        }

        @Test
        @DisplayName("portalApplications maps legacy role aliases (CASHIER) and fills default icon and color")
        void portalApplications_WhenLegacyAlias_ShouldNormalizeAndUseDefaults() {
            RegisteredApplication pos = internal("hvtra-ban-hang", "HVTra POS", "/workspace", 1, Set.of("SALE_STAFF"));
            when(repository.findAllByStatusAndShowInPortalTrue(ApplicationStatus.ACTIVE)).thenReturn(List.of(pos));

            List<PortalApplicationItem> items = service.portalApplications(List.of("CASHIER"), false);

            assertThat(items).singleElement().satisfies(item -> {
                assertThat(item.icon()).isEqualTo("layout-grid");
                assertThat(item.color()).isEqualTo("red");
                assertThat(item.internal()).isTrue();
                assertThat(item.homeUrl()).isEqualTo("/workspace");
            });
        }

        @Test
        @DisplayName("portalApplications with null or empty roles shows nothing to a non-admin")
        void portalApplications_WhenNoRoles_ShouldReturnEmpty() {
            RegisteredApplication pos = internal("hvtra-ban-hang", "HVTra POS", "/workspace", 1, Set.of("SALE_STAFF"));
            when(repository.findAllByStatusAndShowInPortalTrue(ApplicationStatus.ACTIVE)).thenReturn(List.of(pos));

            assertThat(service.portalApplications(List.of(), false)).isEmpty();
            assertThat(service.portalApplications(null, false)).isEmpty();
        }

        @Test
        @DisplayName("portalApplications orders applications with the same display order by name, ignoring case")
        void portalApplications_WhenSameOrder_ShouldSortByNameIgnoringCase() {
            RegisteredApplication beta = portalApp("beta-app", ApplicationType.WEB, "https://b.example", 5, Set.of("QC"));
            beta.setName("beta");
            RegisteredApplication alpha = portalApp("alpha-app", ApplicationType.WEB, "https://a.example", 5, Set.of("QC"));
            alpha.setName("Alpha");
            when(repository.findAllByStatusAndShowInPortalTrue(ApplicationStatus.ACTIVE)).thenReturn(List.of(beta, alpha));

            assertThat(codes(service.portalApplications(List.of("QC"), false))).containsExactly("alpha-app", "beta-app");
        }
    }

    private static KeycloakUser serviceAccount() {
        KeycloakUser serviceAccount = new KeycloakUser();
        serviceAccount.setId(SA_USER);
        return serviceAccount;
    }

    private static List<String> codes(List<PortalApplicationItem> items) {
        return items.stream().map(PortalApplicationItem::code).toList();
    }

    private static CreateApplicationRequest webWithPortal(PortalSettings portal) {
        return new CreateApplicationRequest("tai-chinh", "Tài chính", null, ApplicationType.WEB, false,
                List.of("https://tc.example/callback"), portal);
    }

    private RegisteredApplication internal(String code, String name, String homeUrl, int order, Set<String> roles) {
        RegisteredApplication app = portalApp(code, ApplicationType.INTERNAL, homeUrl, order, roles);
        app.setName(name);
        app.setKeycloakClientUuid(null);
        return app;
    }

    private RegisteredApplication portalApp(String code, ApplicationType type, String homeUrl, int order,
                                            Set<String> roles) {
        RegisteredApplication app = new RegisteredApplication();
        app.setId(UUID.randomUUID());
        app.setCode(code);
        app.setName(code);
        app.setType(type);
        app.setServiceAccountEnabled(false);
        app.setKeycloakClientUuid(CLIENT_UUID);
        app.setStatus(ApplicationStatus.ACTIVE);
        app.setHomeUrl(homeUrl);
        app.setDisplayOrder(order);
        app.replaceRoles(roles);
        when(repository.findById(app.getId())).thenReturn(Optional.of(app));
        return app;
    }

    private static CreateApplicationRequest serviceRequest(String code) {
        return new CreateApplicationRequest(code, "Phân hệ", null, ApplicationType.SERVICE, null, null);
    }

    private RegisteredApplication existing(String code, ApplicationType type, boolean serviceAccount) {
        RegisteredApplication app = new RegisteredApplication();
        app.setId(UUID.randomUUID());
        app.setCode(code);
        app.setName("Kế toán");
        app.setType(type);
        app.setServiceAccountEnabled(serviceAccount);
        app.setKeycloakClientUuid(CLIENT_UUID);
        app.setStatus(ApplicationStatus.ACTIVE);
        when(repository.findById(app.getId())).thenReturn(Optional.of(app));
        return app;
    }

    private static Map<String, Object> managedClient(List<Map<String, Object>> mappers) {
        Map<String, Object> client = new HashMap<>();
        client.put("clientId", "ke-toan");
        client.put("enabled", true);
        client.put("attributes", Map.of("hvtra.managed", "true"));
        client.put("protocolMappers", new ArrayList<>(mappers));
        return client;
    }
}
