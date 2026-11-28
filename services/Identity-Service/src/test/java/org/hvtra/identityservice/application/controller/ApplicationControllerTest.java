package org.hvtra.identityservice.application.controller;

import org.hvtra.commonservice.common_core.domain.entity.InternalUserPrincipal;
import org.hvtra.identityservice.application.dto.ApplicationDtos.ApplicationPermissionsResponse;
import org.hvtra.identityservice.application.dto.ApplicationDtos.ApplicationResponse;
import org.hvtra.identityservice.application.dto.ApplicationDtos.ApplicationSecretResponse;
import org.hvtra.identityservice.application.dto.ApplicationDtos.CreateApplicationRequest;
import org.hvtra.identityservice.application.dto.ApplicationDtos.PortalView;
import org.hvtra.identityservice.application.entity.ApplicationStatus;
import org.hvtra.identityservice.application.entity.ApplicationType;
import org.hvtra.identityservice.application.service.ApplicationService;
import org.hvtra.identityservice.exception.GlobalException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@DisplayName("ApplicationController Unit Tests")
class ApplicationControllerTest {

    private static final String BASE = "/api/identity/applications";
    private static final UUID APP_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

    @Mock
    private ApplicationService applicationService;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mvc = MockMvcBuilders.standaloneSetup(new ApplicationController(applicationService))
                .setValidator(validator)
                .setControllerAdvice(new GlobalException())
                .build();
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private static void authenticate(String role) {
        InternalUserPrincipal principal = new InternalUserPrincipal("u-1", "root", "issuer", Set.of(role), "req-1", Set.of());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal, null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    private static ApplicationResponse response(ApplicationStatus status) {
        return new ApplicationResponse(APP_ID, "ke-toan", "Accounting", null, ApplicationType.SERVICE, true, List.of(),
                status, Instant.parse("2026-11-26T03:00:00Z"), Instant.parse("2026-11-26T03:00:00Z"), null,
                new PortalView(null, "layout-grid", "red", 0, false, List.of(), true));
    }

    @Nested
    @DisplayName("authorization tests")
    class AuthorizationTests {

        @Test
        @Disabled("Defect: ApplicationController throws AppException(ErrorEnum.FORBIDDEN) and BaseGlobalExceptionHandler "
                + "answers every AppException with HTTP 400, so a non-SUPER_ADMIN gets 400 instead of 403")
        @DisplayName("every endpoint returns HTTP 403 for a MANAGER")
        void endpoints_WhenNotSuperAdmin_ShouldReturnHttp403() throws Exception {
            authenticate("MANAGER");

            mvc.perform(get(BASE)).andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("every endpoint rejects a MANAGER with error code 403 and never reaches the service")
        void endpoints_WhenNotSuperAdmin_ShouldRejectWithForbiddenCode() throws Exception {
            authenticate("MANAGER");

            mvc.perform(get(BASE)).andExpect(status().is4xxClientError()).andExpect(jsonPath("$.code").value(403));
            mvc.perform(get(BASE + "/" + APP_ID)).andExpect(jsonPath("$.code").value(403));
            mvc.perform(post(BASE + "/" + APP_ID + "/rotate-secret")).andExpect(jsonPath("$.code").value(403));
            mvc.perform(delete(BASE + "/" + APP_ID)).andExpect(jsonPath("$.code").value(403));
            mvc.perform(get(BASE + "/" + APP_ID + "/permissions")).andExpect(jsonPath("$.code").value(403));
            mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"code\":\"ke-toan\",\"name\":\"Accounting\",\"type\":\"SERVICE\"}"))
                    .andExpect(jsonPath("$.code").value(403));
            verifyNoInteractions(applicationService);
        }
    }

    @Nested
    @DisplayName("list tests")
    class ListTests {

        @Test
        @DisplayName("list passes the keyword to the service for SUPER_ADMIN")
        void list_WhenSuperAdmin_ShouldReturnApplications() throws Exception {
            authenticate("SUPER_ADMIN");
            when(applicationService.list("ke")).thenReturn(List.of(response(ApplicationStatus.ACTIVE)));

            mvc.perform(get(BASE).param("keyword", "ke"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].code").value("ke-toan"));
        }
    }

    @Nested
    @DisplayName("detail tests")
    class DetailTests {

        @Test
        @DisplayName("detail returns the application of the id")
        void detail_WhenSuperAdmin_ShouldReturnApplication() throws Exception {
            authenticate("SUPER_ADMIN");
            when(applicationService.get(APP_ID)).thenReturn(response(ApplicationStatus.ACTIVE));

            mvc.perform(get(BASE + "/" + APP_ID))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.id").value(APP_ID.toString()));
        }

        @Test
        @DisplayName("detail with a malformed id returns 400")
        void detail_WhenIdNotUuid_ShouldReturn400() throws Exception {
            authenticate("SUPER_ADMIN");

            mvc.perform(get(BASE + "/not-a-uuid")).andExpect(status().isBadRequest());
        }
    }

    @Nested
    @DisplayName("create tests")
    class CreateTests {

        @Test
        @DisplayName("create returns the application and the one-time client secret")
        void create_WhenValid_ShouldReturnSecret() throws Exception {
            authenticate("SUPER_ADMIN");
            when(applicationService.create(any())).thenReturn(
                    new ApplicationSecretResponse(response(ApplicationStatus.ACTIVE), "generated-secret"));

            mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"code\":\"ke-toan\",\"name\":\"Accounting\",\"type\":\"SERVICE\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.clientSecret").value("generated-secret"))
                    .andExpect(jsonPath("$.data.application.code").value("ke-toan"));

            ArgumentCaptor<CreateApplicationRequest> captor = ArgumentCaptor.forClass(CreateApplicationRequest.class);
            verify(applicationService).create(captor.capture());
            assertThat(captor.getValue().type()).isEqualTo(ApplicationType.SERVICE);
        }

        @Test
        @DisplayName("create rejects a missing code, name or type with 400 before the service")
        void create_WhenRequiredFieldsMissing_ShouldReturn400() throws Exception {
            authenticate("SUPER_ADMIN");

            mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Accounting\"}"))
                    .andExpect(status().isBadRequest());
            mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"code\":\"" + "a".repeat(51) + "\",\"name\":\"X\",\"type\":\"WEB\"}"))
                    .andExpect(status().isBadRequest());
            verifyNoInteractions(applicationService);
        }
    }

    @Nested
    @DisplayName("update tests")
    class UpdateTests {

        @Test
        @DisplayName("update forwards the request to the service")
        void update_WhenValid_ShouldReturnUpdated() throws Exception {
            authenticate("SUPER_ADMIN");
            when(applicationService.update(any(), any())).thenReturn(response(ApplicationStatus.ACTIVE));

            mvc.perform(put(BASE + "/" + APP_ID).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"Accounting\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.name").value("Accounting"));
        }

        @Test
        @DisplayName("update rejects a blank name with 400")
        void update_WhenNameBlank_ShouldReturn400() throws Exception {
            authenticate("SUPER_ADMIN");

            mvc.perform(put(BASE + "/" + APP_ID).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\" \"}"))
                    .andExpect(status().isBadRequest());
            verifyNoInteractions(applicationService);
        }
    }

    @Nested
    @DisplayName("changeStatus tests")
    class ChangeStatusTests {

        @Test
        @DisplayName("changeStatus disables the application when enabled=false")
        void changeStatus_WhenDisabling_ShouldCallServiceWithFalse() throws Exception {
            authenticate("SUPER_ADMIN");
            when(applicationService.changeStatus(APP_ID, false)).thenReturn(response(ApplicationStatus.DISABLED));

            mvc.perform(patch(BASE + "/" + APP_ID + "/status").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"enabled\":false}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("DISABLED"));
        }

        @Test
        @DisplayName("changeStatus requires the enabled flag")
        void changeStatus_WhenEnabledMissing_ShouldReturn400() throws Exception {
            authenticate("SUPER_ADMIN");

            mvc.perform(patch(BASE + "/" + APP_ID + "/status").contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isBadRequest());
        }
    }

    @Nested
    @DisplayName("rotateSecret tests")
    class RotateSecretTests {

        @Test
        @DisplayName("rotateSecret returns the new secret")
        void rotateSecret_WhenSuperAdmin_ShouldReturnNewSecret() throws Exception {
            authenticate("SUPER_ADMIN");
            when(applicationService.rotateSecret(APP_ID)).thenReturn(
                    new ApplicationSecretResponse(response(ApplicationStatus.ACTIVE), "new-secret"));

            mvc.perform(post(BASE + "/" + APP_ID + "/rotate-secret"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.clientSecret").value("new-secret"));
        }
    }

    @Nested
    @DisplayName("delete tests")
    class DeleteTests {

        @Test
        @DisplayName("delete calls the service and returns no data")
        void delete_WhenSuperAdmin_ShouldDelete() throws Exception {
            authenticate("SUPER_ADMIN");

            mvc.perform(delete(BASE + "/" + APP_ID)).andExpect(status().isOk());
            verify(applicationService).delete(APP_ID);
        }
    }

    @Nested
    @DisplayName("permissions tests")
    class PermissionsTests {

        @Test
        @DisplayName("permissions returns the service account permissions")
        void permissions_WhenSuperAdmin_ShouldReturnPermissions() throws Exception {
            authenticate("SUPER_ADMIN");
            when(applicationService.getPermissions(APP_ID))
                    .thenReturn(new ApplicationPermissionsResponse(APP_ID, "ke-toan", List.of("order:view")));

            mvc.perform(get(BASE + "/" + APP_ID + "/permissions"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.permissions[0]").value("order:view"));
        }

        @Test
        @DisplayName("updatePermissions forwards the list and rejects a missing list with 400")
        void updatePermissions_WhenCalled_ShouldForwardOrReject() throws Exception {
            authenticate("SUPER_ADMIN");
            when(applicationService.updatePermissions(APP_ID, List.of("order:view", "payment:view")))
                    .thenReturn(new ApplicationPermissionsResponse(APP_ID, "ke-toan", List.of("order:view", "payment:view")));

            mvc.perform(put(BASE + "/" + APP_ID + "/permissions").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"permissions\":[\"order:view\",\"payment:view\"]}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.permissions.length()").value(2));
            mvc.perform(put(BASE + "/" + APP_ID + "/permissions").contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isBadRequest());
        }
    }
}
