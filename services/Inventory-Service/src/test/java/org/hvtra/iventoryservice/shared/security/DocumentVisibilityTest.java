package org.hvtra.iventoryservice.shared.security;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import org.hvtra.commonservice.common_core.config.KeycloakJwtPrincipalMapper;
import org.hvtra.commonservice.common_core.domain.entity.InternalUserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("DocumentVisibility Unit Tests")
class DocumentVisibilityTest {

    private static final KeycloakJwtPrincipalMapper MAPPER = new KeycloakJwtPrincipalMapper("hvtra-pos");
    private static final String APP = KeycloakJwtPrincipalMapper.APPLICATION_ROLE;
    private static final String USER_ID = "550e8400-e29b-41d4-a716-446655440010";
    private static final DocumentVisibility NOTHING = new DocumentVisibility(false, false, false, null);

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Nested
    @DisplayName("current(String applicationReadPermission) tests")
    class CurrentWithPermissionTests {

        @Test
        @DisplayName("current lets an application with the document read permission see all documents")
        void current_WhenApplicationHasReadPermission_ShouldSeeAll() {
            login(Set.of(APP), Set.of("inventory:view"));

            assertThat(DocumentVisibility.current("inventory:view"))
                    .isEqualTo(new DocumentVisibility(true, false, false, null));
        }

        @Test
        @DisplayName("current gives an application without the read permission no document at all")
        void current_WhenApplicationLacksReadPermission_ShouldSeeNothing() {
            login(Set.of(APP), Set.of("order:view"));

            assertThat(DocumentVisibility.current("inventory:view")).isEqualTo(NOTHING);
        }

        @Test
        @DisplayName("current with production:view opens production orders only to an application holding it")
        void current_WhenProductionPermission_ShouldDependOnThatPermissionOnly() {
            login(Set.of(APP), Set.of("inventory:view"));
            assertThat(DocumentVisibility.current("production:view")).isEqualTo(NOTHING);

            login(Set.of(APP), Set.of("production:view"));
            assertThat(DocumentVisibility.current("production:view").seeAll()).isTrue();
        }

        @Test
        @DisplayName("current gives an application with an empty permission list no document")
        void current_WhenApplicationPermissionsEmpty_ShouldSeeNothing() {
            login(Set.of(APP), Set.of());

            assertThat(DocumentVisibility.current("inventory:view")).isEqualTo(NOTHING);
        }

        @Test
        @DisplayName("current keeps the role-based scope for users regardless of permissions")
        void current_WhenUser_ShouldKeepRoleScope() {
            login(Set.of("INVENTORY_STAFF"), Set.of("inventory:view"));
            assertThat(DocumentVisibility.current("inventory:view"))
                    .isEqualTo(new DocumentVisibility(false, false, true, UUID.fromString(USER_ID)));

            login(Set.of("MANAGER"), Set.of());
            assertThat(DocumentVisibility.current("inventory:view").seeAll()).isTrue();

            login(Set.of("QC"), Set.of("inventory:view"));
            assertThat(DocumentVisibility.current("inventory:view"))
                    .isEqualTo(new DocumentVisibility(false, true, false, UUID.fromString(USER_ID)));
        }

        @Test
        @DisplayName("current treats the APPLICATION marker without known permissions as an ordinary user (own scope)")
        void current_WhenApplicationMarkerWithoutKnownPermissions_ShouldUseOwnScope() {
            login(Set.of(APP), null);

            assertThat(DocumentVisibility.current("inventory:view"))
                    .isEqualTo(new DocumentVisibility(false, false, true, UUID.fromString(USER_ID)));
        }
    }

    @Nested
    @DisplayName("current() tests")
    class CurrentTests {

        @Test
        @DisplayName("current() does not open any document type to an application")
        void current_WhenApplicationAndNoDocumentPermission_ShouldSeeNothing() {
            login(Set.of(APP), Set.of("inventory:view", "production:view"));

            assertThat(DocumentVisibility.current()).isEqualTo(NOTHING);
        }

        @Test
        @DisplayName("current() keeps the full scope of SUPER_ADMIN")
        void current_WhenSuperAdmin_ShouldSeeAll() {
            login(Set.of("SUPER_ADMIN"), Set.of());

            assertThat(DocumentVisibility.current().seeAll()).isTrue();
        }
    }

    @Nested
    @DisplayName("toPredicate tests")
    class ToPredicateTests {

        @Test
        @DisplayName("toPredicate of an application without permission matches no row")
        void toPredicate_WhenNothingVisible_ShouldReturnDisjunction() {
            CriteriaBuilder cb = mock(CriteriaBuilder.class);
            @SuppressWarnings("unchecked")
            Expression<UUID> createdBy = mock(Expression.class);
            Predicate none = mock(Predicate.class);
            when(cb.disjunction()).thenReturn(none);

            assertThat(NOTHING.toPredicate(cb, createdBy, () -> mock(Predicate.class))).isSameAs(none);
            verify(cb, never()).equal(any(Expression.class), any(Object.class));
        }

        @Test
        @DisplayName("toPredicate of an application with permission matches every row")
        void toPredicate_WhenSeeAll_ShouldReturnConjunction() {
            CriteriaBuilder cb = mock(CriteriaBuilder.class);
            @SuppressWarnings("unchecked")
            Expression<UUID> createdBy = mock(Expression.class);
            Predicate all = mock(Predicate.class);
            when(cb.conjunction()).thenReturn(all);

            assertThat(new DocumentVisibility(true, false, false, null).toPredicate(cb, createdBy, null)).isSameAs(all);
        }
    }

    private static void login(Set<String> roles, Set<String> permissions) {
        InternalUserPrincipal principal = new InternalUserPrincipal(USER_ID, "service-account-ke-toan", "", roles,
                "7c9e6679-7425-40de-944b-e07fc1f90ae7", permissions);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, MAPPER.authorities(principal)));
    }
}
