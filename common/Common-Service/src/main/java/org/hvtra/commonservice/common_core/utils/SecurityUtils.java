package org.hvtra.commonservice.common_core.utils;

import org.hvtra.commonservice.common_core.config.KeycloakJwtPrincipalMapper;
import org.hvtra.commonservice.common_core.domain.constants.Role;
import org.hvtra.commonservice.common_core.domain.entity.InternalUserPrincipal;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Set;
public final class SecurityUtils {

    private SecurityUtils() {
    }

    public static Authentication authentication() {
        Authentication authentication =
                SecurityContextHolder.getContext().getAuthentication();

        if (authentication == null || !authentication.isAuthenticated()) {
            throw new AccessDeniedException("Unauthenticated");
        }

        return authentication;
    }

    public static InternalUserPrincipal currentUser() {
        Object principal = authentication().getPrincipal();

        if (!(principal instanceof InternalUserPrincipal internalUser)) {
            throw new AccessDeniedException("Invalid internal user principal");
        }

        return internalUser;
    }

    public static String currentUserId() {
        return currentUser().userId();
    }

    public static String currentUsername() {
        return currentUser().username();
    }


    public static Set<String> currentRoles() {
        return currentUser().roles();
    }



    public static String currentCorrelationId() {
        return currentUser().correlationId();
    }

    public static boolean hasRole(Role role) {
        String authorityName = role.authority();
        return authentication().getAuthorities()
                .stream()
                .anyMatch(authority -> authority.getAuthority().equals(authorityName));
    }

    public static boolean hasAnyRole(Role... roles) {
        for (Role role : roles) {
            if (hasRole(role)) {
                return true;
            }
        }
        return false;
    }

    /** Permission hiệu lực (client role Keycloak, vd. order:create) có trong authorities. */
    public static boolean hasPermission(String permission) {
        if (permission == null || permission.isBlank()) {
            return false;
        }
        return authentication().getAuthorities()
                .stream()
                .anyMatch(authority -> authority.getAuthority().equals(permission));
    }

    /**
     * Bắt buộc có permission. Nếu gateway chưa relay permission (triển khai cũ hoặc Keycloak chưa cấu hình
     * client role) thì chấp nhận một trong {@code fallbackRoles} để không khóa chức năng đang chạy; khi
     * gateway đã relay (kể cả danh sách rỗng) thì chỉ permission mới được tính.
     */
    public static void requirePermission(String permission, Role... fallbackRoles) {
        if (hasPermission(permission)) {
            return;
        }
        Object principal = authentication().getPrincipal();
        boolean permissionsKnown = principal instanceof InternalUserPrincipal internalUser
                && internalUser.permissionsKnown();
        if (!permissionsKnown && fallbackRoles != null) {
            for (Role role : fallbackRoles) {
                if (hasRole(role)) {
                    return;
                }
            }
        }
        throw new AccessDeniedException("Thiếu quyền " + permission);
    }

    /**
     * Bắt buộc có ít nhất một trong các permission (vd. một API vừa cho phép order:view vừa cho phép
     * order:return xem). Khi gateway chưa relay permission (permissionsKnown() == false) thì chấp nhận một
     * trong {@code fallbackRoles} như {@link #requirePermission(String, Role...)}.
     */
    public static void requireAnyPermission(Role[] fallbackRoles, String... permissions) {
        if (permissions != null) {
            for (String permission : permissions) {
                if (hasPermission(permission)) {
                    return;
                }
            }
        }
        Object principal = authentication().getPrincipal();
        boolean permissionsKnown = principal instanceof InternalUserPrincipal internalUser
                && internalUser.permissionsKnown();
        if (!permissionsKnown && fallbackRoles != null) {
            for (Role role : fallbackRoles) {
                if (hasRole(role)) {
                    return;
                }
            }
        }
        throw new AccessDeniedException(
                "Thiếu quyền " + (permissions == null ? "" : String.join(" hoặc ", permissions))
        );
    }

    public static boolean isSuperAdmin() {
        return hasRole(Role.SUPER_ADMIN);
    }

    /**
     * Lời gọi của phân hệ tích hợp bên ngoài (token client_credentials đã verify, có danh sách permission). Phân hệ
     * không có vai trò nghiệp vụ nên chỗ nào kiểm "vai trò + permission" thì với phân hệ chỉ xét permission.
     */
    public static boolean isApplicationClient() {
        InternalUserPrincipal user = currentUser();
        return user.hasRole(KeycloakJwtPrincipalMapper.APPLICATION_ROLE) && user.permissionsKnown();
    }
}