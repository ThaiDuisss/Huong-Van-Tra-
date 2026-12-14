package org.hvtra.identityservice.permission;

import org.hvtra.commonservice.common_core.domain.constants.Role;
import org.hvtra.identityservice.permission.model.PermissionCatalog;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("PermissionCatalog Unit Tests")
class PermissionCatalogTest {

    @Nested
    @DisplayName("DEFAULT_PERMISSIONS tests")
    class DefaultPermissionsTests {

        @Test
        @DisplayName("default permissions include file:upload, file:view and file:delete for integrated applications")
        void defaultPermissions_WhenListed_ShouldContainFilePermissions() {
            assertThat(PermissionCatalog.DEFAULT_PERMISSIONS)
                    .extracting(permission -> permission.name())
                    .contains("file:upload", "file:view", "file:delete")
                    .doesNotHaveDuplicates();
        }

        @Test
        @DisplayName("file permissions are granted to no staff role by default (applications only)")
        void defaultRolePermissions_WhenListed_ShouldNotGrantFilePermissionsToStaff() {
            for (Role role : PermissionCatalog.DEFAULT_ROLE_PERMISSIONS.keySet()) {
                assertThat(PermissionCatalog.DEFAULT_ROLE_PERMISSIONS.get(role))
                        .as("role %s", role)
                        .doesNotContain("file:upload", "file:view", "file:delete");
            }
        }
    }
}
