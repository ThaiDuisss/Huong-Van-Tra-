package org.hvtra.identityservice.application.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.hvtra.identityservice.application.entity.ApplicationStatus;
import org.hvtra.identityservice.application.entity.ApplicationType;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ApplicationDtos {

    private ApplicationDtos() {
    }

    /**
     * @param code           clientId trên Keycloak, không đổi được sau khi tạo (vd. {@code ke-toan})
     * @param serviceAccount chỉ có nghĩa với WEB: backend của phân hệ có cần tự gọi API HVTra không.
     *                       SERVICE luôn có service account.
     * @param redirectUris   bắt buộc với WEB, bỏ qua với SERVICE
     * @param portal         cách hiển thị trên màn chọn phân hệ; null = mặc định (không có URL nên chưa hiện)
     */
    public record CreateApplicationRequest(
            @NotBlank @Size(max = 50) String code,
            @NotBlank @Size(max = 255) String name,
            @Size(max = 1000) String description,
            @NotNull ApplicationType type,
            Boolean serviceAccount,
            @Size(max = 20) List<@NotBlank @Size(max = 500) String> redirectUris,
            @Valid PortalSettings portal
    ) {
        public CreateApplicationRequest(String code, String name, String description, ApplicationType type,
                                        Boolean serviceAccount, List<String> redirectUris) {
            this(code, name, description, type, serviceAccount, redirectUris, null);
        }
    }

    /** {@code portal} null = giữ nguyên cách hiển thị hiện tại. */
    public record UpdateApplicationRequest(
            @NotBlank @Size(max = 255) String name,
            @Size(max = 1000) String description,
            @Size(max = 20) List<@NotBlank @Size(max = 500) String> redirectUris,
            @Valid PortalSettings portal
    ) {
        public UpdateApplicationRequest(String name, String description, List<String> redirectUris) {
            this(name, description, redirectUris, null);
        }
    }

    /**
     * Hiển thị trên màn chọn phân hệ.
     *
     * @param homeUrl      https tuyệt đối (http chỉ cho localhost) hoặc đường dẫn tương đối trong HVTra (vd. /admin)
     * @param icon         khóa icon trong {@code PortalPresets.ICONS}
     * @param color        khóa màu trong {@code PortalPresets.COLORS}
     * @param roles        realm role được thấy phân hệ (không gồm SUPER_ADMIN: SUPER_ADMIN luôn thấy)
     */
    public record PortalSettings(
            @Size(max = 2000) String homeUrl,
            @Size(max = 40) String icon,
            @Size(max = 20) String color,
            @Min(0) @Max(9999) Integer displayOrder,
            Boolean showInPortal,
            @Size(max = 20) List<@NotBlank @Size(max = 50) String> roles
    ) {
    }

    public record ChangeApplicationStatusRequest(@NotNull Boolean enabled) {
    }

    public record UpdateApplicationPermissionsRequest(@NotNull @Size(max = 200) List<String> permissions) {
    }

    /** Thông tin phân hệ cần để tích hợp: chỉ cần issuer, còn lại là để tiện cấu hình. */
    public record ConnectionInfo(
            String clientId,
            String audience,
            String issuer,
            String discoveryUrl,
            String jwksUrl,
            String tokenUrl,
            String authorizationUrl,
            String apiAudience
    ) {
    }

    public record ApplicationResponse(
            UUID id,
            String code,
            String name,
            String description,
            ApplicationType type,
            boolean serviceAccount,
            List<String> redirectUris,
            ApplicationStatus status,
            Instant secretRotatedAt,
            Instant createdAt,
            ConnectionInfo connection,
            PortalView portal
    ) {
    }

    /** Cách hiển thị hiện tại; {@code rolesEditable=false} với Quản trị hệ thống (chỉ SUPER_ADMIN). */
    public record PortalView(
            String homeUrl,
            String icon,
            String color,
            int displayOrder,
            boolean showInPortal,
            List<String> roles,
            boolean rolesEditable
    ) {
    }

    /** Một ô trên màn chọn phân hệ của người dùng hiện tại. */
    public record PortalApplicationItem(
            UUID id,
            String code,
            String name,
            String description,
            String homeUrl,
            String icon,
            String color,
            int displayOrder,
            boolean internal
    ) {
    }

    /** Chỉ trả về khi tạo mới hoặc đổi secret; không bao giờ đọc lại được secret cũ qua API. */
    public record ApplicationSecretResponse(ApplicationResponse application, String clientSecret) {
        @Override
        public String toString() {
            return "ApplicationSecretResponse{application=" + (application == null ? null : application.code())
                    + ", clientSecret=***}";
        }
    }

    public record ApplicationPermissionsResponse(UUID id, String code, List<String> permissions) {
    }
}
