package org.hvtra.identityservice.application.entity;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.SQLRestriction;
import org.hvtra.commonservice.common_core.domain.entity.BaseEntity;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Phân hệ hiển thị trên màn chọn phân hệ và/hoặc đăng ký qua Identity-Service. Với WEB/SERVICE, {@code code} trùng
 * clientId của client tương ứng trên Keycloak; INTERNAL không có client Keycloak.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "registered_applications")
@SQLRestriction("is_deleted = false")
public class RegisteredApplication extends BaseEntity {

    @Column(nullable = false, length = 50, updatable = false)
    private String code;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(length = 1000)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "app_type", nullable = false, length = 20, updatable = false)
    private ApplicationType type;

    @Column(name = "service_account_enabled", nullable = false, updatable = false)
    private Boolean serviceAccountEnabled = false;

    /** Mỗi dòng một URI. */
    @Column(name = "redirect_uris", columnDefinition = "TEXT")
    private String redirectUris;

    /** Null với phân hệ INTERNAL. */
    @Column(name = "keycloak_client_uuid", length = 64, updatable = false)
    private String keycloakClientUuid;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ApplicationStatus status = ApplicationStatus.ACTIVE;

    @Column(name = "secret_rotated_at")
    private Instant secretRotatedAt;

    /** Đường dẫn mở phân hệ từ màn chọn phân hệ: https tuyệt đối hoặc đường dẫn tương đối trong HVTra. */
    @Column(name = "home_url", length = 2000)
    private String homeUrl;

    /** Khóa icon trong danh sách cố định của FE (vd. {@code settings}, {@code store}). */
    @Column(length = 40)
    private String icon;

    /** Khóa màu trong bảng màu preset của FE (vd. {@code red}, {@code blue}). */
    @Column(length = 20)
    private String color;

    @Column(name = "display_order", nullable = false)
    private Integer displayOrder = 0;

    @Column(name = "show_in_portal", nullable = false)
    private Boolean showInPortal = true;

    /** Realm role được thấy phân hệ trên màn chọn phân hệ (SUPER_ADMIN luôn thấy, không lưu ở đây). */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "application_roles", joinColumns = @JoinColumn(name = "application_id"))
    @Column(name = "role_name", length = 50, nullable = false)
    private Set<String> roles = new TreeSet<>();

    public boolean isInternal() {
        return type == ApplicationType.INTERNAL;
    }

    public void replaceRoles(Set<String> newRoles) {
        roles.clear();
        if (newRoles != null) {
            roles.addAll(newRoles);
        }
    }

    public List<String> redirectUriList() {
        if (redirectUris == null || redirectUris.isBlank()) {
            return List.of();
        }
        return Arrays.stream(redirectUris.split("\n")).filter(uri -> !uri.isBlank()).toList();
    }

    public void replaceRedirectUris(List<String> uris) {
        this.redirectUris = uris == null || uris.isEmpty() ? null : String.join("\n", uris);
    }
}
