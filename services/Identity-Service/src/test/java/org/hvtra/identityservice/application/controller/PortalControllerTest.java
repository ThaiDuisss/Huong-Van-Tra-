package org.hvtra.identityservice.application.controller;

import org.hvtra.commonservice.common_core.domain.entity.InternalUserPrincipal;
import org.hvtra.identityservice.application.dto.ApplicationDtos.PortalApplicationItem;
import org.hvtra.identityservice.application.service.ApplicationService;
import org.hvtra.identityservice.exception.GlobalException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@DisplayName("PortalController Unit Tests")
class PortalControllerTest {

    @Mock
    private ApplicationService applicationService;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new PortalController(applicationService))
                .setControllerAdvice(new GlobalException())
                .build();
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private static void authenticate(String role) {
        InternalUserPrincipal principal = new InternalUserPrincipal("u-1", "sale01", "issuer", Set.of(role), "req-1", Set.of());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal, null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    @Nested
    @DisplayName("myApplications tests")
    class MyApplicationsTests {

        @Test
        @DisplayName("myApplications passes the caller roles and superAdmin=false for a SALE_STAFF")
        void myApplications_WhenSaleStaff_ShouldReturnVisibleApplications() throws Exception {
            authenticate("SALE_STAFF");
            when(applicationService.portalApplications(Set.of("SALE_STAFF"), false)).thenReturn(List.of(
                    new PortalApplicationItem(UUID.fromString("550e8400-e29b-41d4-a716-446655440000"), "hvtra-ban-hang",
                            "HVTra POS", null, "/workspace", "store", "green", 1, true)));

            mvc.perform(get("/api/identity/me/applications"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].code").value("hvtra-ban-hang"))
                    .andExpect(jsonPath("$.data[0].homeUrl").value("/workspace"));
        }

        @Test
        @DisplayName("myApplications passes superAdmin=true for a SUPER_ADMIN")
        void myApplications_WhenSuperAdmin_ShouldPassSuperAdminFlag() throws Exception {
            authenticate("SUPER_ADMIN");
            when(applicationService.portalApplications(Set.of("SUPER_ADMIN"), true)).thenReturn(List.of());

            mvc.perform(get("/api/identity/me/applications"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(0));
        }

        @Test
        @DisplayName("myApplications without authentication returns 403 and never calls the service")
        void myApplications_WhenUnauthenticated_ShouldReturn403() throws Exception {
            mvc.perform(get("/api/identity/me/applications")).andExpect(status().isForbidden());
            verifyNoInteractions(applicationService);
        }
    }
}
