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

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("OrderReturnAuthorization Unit Tests - integration applications")
class OrderReturnAuthorizationTest {

    private static final KeycloakJwtPrincipalMapper MAPPER = new KeycloakJwtPrincipalMapper("hvtra-pos");
    private static final String APP = KeycloakJwtPrincipalMapper.APPLICATION_ROLE;
    private static final String READ_DENIED = "Bạn không có quyền xem phiếu hoàn hàng";
    private static final String ACTION_DENIED = "Vai trò không được thực hiện thao tác trả hàng này";

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Nested
    @DisplayName("requireRead tests")
    class RequireReadTests {

        @Test
        @DisplayName("requireRead lets an application with order:view or inventory:view read returns")
        void requireRead_WhenApplicationHasOrderOrInventoryView_ShouldPass() {
            login(Set.of(APP), Set.of("order:view"));
            assertThatCode(OrderReturnAuthorization::requireRead).doesNotThrowAnyException();

            login(Set.of(APP), Set.of("inventory:view"));
            assertThatCode(OrderReturnAuthorization::requireRead).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("requireRead denies an application without a read permission")
        void requireRead_WhenApplicationWithoutReadPermission_ShouldThrowAccessDeniedException() {
            login(Set.of(APP), Set.of("report:view"));

            assertThatThrownBy(OrderReturnAuthorization::requireRead)
                    .isInstanceOf(AccessDeniedException.class).hasMessage(READ_DENIED);
        }

        @Test
        @DisplayName("requireRead denies an application with an empty permission list")
        void requireRead_WhenApplicationPermissionsEmpty_ShouldThrowAccessDeniedException() {
            login(Set.of(APP), Set.of());

            assertThatThrownBy(OrderReturnAuthorization::requireRead).isInstanceOf(AccessDeniedException.class);
        }

        @Test
        @DisplayName("requireRead keeps the role boundary for users even when they hold the permission")
        void requireRead_WhenUserWithoutRoleButWithPermission_ShouldThrowAccessDeniedException() {
            login(Set.of(), Set.of("order:view"));
            assertThatThrownBy(OrderReturnAuthorization::requireRead).isInstanceOf(AccessDeniedException.class);

            login(Set.of("SALE_STAFF"), Set.of("order:view"));
            assertThatCode(OrderReturnAuthorization::requireRead).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("requireRead does not treat the APPLICATION marker without known permissions as an application")
        void requireRead_WhenApplicationMarkerWithoutKnownPermissions_ShouldThrowAccessDeniedException() {
            login(Set.of(APP), null);

            assertThatThrownBy(OrderReturnAuthorization::requireRead).isInstanceOf(AccessDeniedException.class);
        }
    }

    @Nested
    @DisplayName("requireWarehouseRead tests")
    class RequireWarehouseReadTests {

        @Test
        @DisplayName("requireWarehouseRead lets an application with inventory:view read warehouse returns")
        void requireWarehouseRead_WhenApplicationHasInventoryView_ShouldPass() {
            login(Set.of(APP), Set.of("inventory:view"));

            assertThatCode(OrderReturnAuthorization::requireWarehouseRead).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("requireWarehouseRead denies an application without a read permission")
        void requireWarehouseRead_WhenApplicationWithoutReadPermission_ShouldThrowAccessDeniedException() {
            login(Set.of(APP), Set.of("report:view"));

            assertThatThrownBy(OrderReturnAuthorization::requireWarehouseRead).isInstanceOf(AccessDeniedException.class);
        }
    }

    @Nested
    @DisplayName("requireEvidenceRead tests")
    class RequireEvidenceReadTests {

        @Test
        @DisplayName("requireEvidenceRead lets an application with order:view read return evidence")
        void requireEvidenceRead_WhenApplicationHasOrderView_ShouldPass() {
            login(Set.of(APP), Set.of("order:view"));

            assertThatCode(OrderReturnAuthorization::requireEvidenceRead).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("requireEvidenceRead denies an application without a read permission")
        void requireEvidenceRead_WhenApplicationWithoutReadPermission_ShouldThrowAccessDeniedException() {
            login(Set.of(APP), Set.of("report:view"));

            assertThatThrownBy(OrderReturnAuthorization::requireEvidenceRead).isInstanceOf(AccessDeniedException.class);
        }
    }

    @Nested
    @DisplayName("action checks tests (requireCreate, requireRefund, requireQc, requireReceive, requireDisposition)")
    class ActionTests {

        @Test
        @DisplayName("an application never passes a write/action check even with every matching permission")
        void requireAction_WhenApplicationHasAllPermissions_ShouldThrowAccessDeniedException() {
            login(Set.of(APP), Set.of("order:view", "order:return", "order:refund", "inventory:qc", "inventory:adjust"));

            assertThatThrownBy(OrderReturnAuthorization::requireCreate)
                    .isInstanceOf(AccessDeniedException.class).hasMessage(ACTION_DENIED);
            assertThatThrownBy(OrderReturnAuthorization::requireRefund).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(OrderReturnAuthorization::requireQc).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(OrderReturnAuthorization::requireReceive).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(OrderReturnAuthorization::requireDisposition).isInstanceOf(AccessDeniedException.class);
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
