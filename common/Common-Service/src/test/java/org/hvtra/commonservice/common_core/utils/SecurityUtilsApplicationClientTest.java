package org.hvtra.commonservice.common_core.utils;

import org.hvtra.commonservice.common_core.config.KeycloakJwtPrincipalMapper;
import org.hvtra.commonservice.common_core.domain.entity.InternalUserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("SecurityUtils Unit Tests - integration application client")
class SecurityUtilsApplicationClientTest {

    private static final KeycloakJwtPrincipalMapper MAPPER = new KeycloakJwtPrincipalMapper("hvtra-pos");
    private static final String APP = KeycloakJwtPrincipalMapper.APPLICATION_ROLE;

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Nested
    @DisplayName("isApplicationClient tests")
    class IsApplicationClientTests {

        @Test
        @DisplayName("isApplicationClient is true for the APPLICATION marker with a known permission list")
        void isApplicationClient_WhenMarkerAndPermissionsKnown_ShouldReturnTrue() {
            login(Set.of(APP), Set.of("file:upload"));

            assertThat(SecurityUtils.isApplicationClient()).isTrue();
        }

        @Test
        @DisplayName("isApplicationClient is true for the APPLICATION marker with an empty permission list")
        void isApplicationClient_WhenMarkerAndPermissionsEmpty_ShouldReturnTrue() {
            login(Set.of(APP), Set.of());

            assertThat(SecurityUtils.isApplicationClient()).isTrue();
        }

        @Test
        @DisplayName("isApplicationClient is false when the gateway did not relay permissions")
        void isApplicationClient_WhenPermissionsUnknown_ShouldReturnFalse() {
            login(Set.of(APP), null);

            assertThat(SecurityUtils.isApplicationClient()).isFalse();
        }

        @Test
        @DisplayName("isApplicationClient is false for staff users and internal services")
        void isApplicationClient_WhenUserOrSystem_ShouldReturnFalse() {
            login(Set.of("MANAGER"), Set.of("file:upload"));
            assertThat(SecurityUtils.isApplicationClient()).isFalse();

            login(Set.of("SYSTEM"), null);
            assertThat(SecurityUtils.isApplicationClient()).isFalse();
        }

        @Test
        @DisplayName("isApplicationClient is case-sensitive: a lowercase application role is not the marker")
        void isApplicationClient_WhenLowercaseRole_ShouldReturnFalse() {
            login(Set.of("application"), Set.of("file:upload"));

            assertThat(SecurityUtils.isApplicationClient()).isFalse();
        }

        @Test
        @DisplayName("isApplicationClient throws AccessDeniedException when nobody is authenticated")
        void isApplicationClient_WhenUnauthenticated_ShouldThrowAccessDeniedException() {
            assertThatThrownBy(SecurityUtils::isApplicationClient)
                    .isInstanceOf(AccessDeniedException.class).hasMessage("Unauthenticated");
        }
    }

    private static void login(Set<String> roles, Set<String> permissions) {
        InternalUserPrincipal principal = new InternalUserPrincipal(
                "550e8400-e29b-41d4-a716-446655440010", "service-account-ke-toan", "", roles,
                "7c9e6679-7425-40de-944b-e07fc1f90ae7", permissions);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, MAPPER.authorities(principal)));
    }
}
