package org.hvtra.identityservice.application.service;

import lombok.extern.slf4j.Slf4j;
import org.hvtra.commonservice.common_core.domain.constants.Role;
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
import org.hvtra.identityservice.application.dto.ApplicationDtos.ConnectionInfo;
import org.hvtra.identityservice.application.dto.ApplicationDtos.CreateApplicationRequest;
import org.hvtra.identityservice.application.dto.ApplicationDtos.PortalApplicationItem;
import org.hvtra.identityservice.application.dto.ApplicationDtos.PortalSettings;
import org.hvtra.identityservice.application.dto.ApplicationDtos.PortalView;
import org.hvtra.identityservice.application.dto.ApplicationDtos.UpdateApplicationRequest;
import org.hvtra.identityservice.application.entity.ApplicationStatus;
import org.hvtra.identityservice.application.entity.ApplicationType;
import org.hvtra.identityservice.application.entity.RegisteredApplication;
import org.hvtra.identityservice.application.repository.RegisteredApplicationRepository;
import org.hvtra.identityservice.permission.model.PermissionCatalog;
import org.hvtra.identityservice.permission.model.PermissionName;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Quản lý phân hệ (tài chính, kế toán, ...) như một IAM: quản trị viên đăng ký phân hệ trên HVTra, Identity tự tạo
 * client confidential trên Keycloak (Keycloak vẫn ký token và công bố JWKS, nhưng không ai phải vào Keycloak).
 *
 * <p>Quy tắc an toàn:
 * <ul>
 *   <li>Chỉ sửa client do chính Identity tạo (có trong bảng và mang attribute {@code hvtra.managed=true}).</li>
 *   <li>Không cấp mã trùng client hệ thống: tiền tố {@code hvtra-}, hậu tố {@code -service} (danh sách service nội bộ
 *       được tin là SYSTEM), client mặc định của Keycloak, client đang có trên Keycloak và mã đã từng dùng.</li>
 *   <li>Phân hệ chỉ nhận client role (permission) của {@code hvtra-pos}, không bao giờ nhận realm role; các quyền quản
 *       trị tài khoản/quyền/vai trò bị chặn.</li>
 *   <li>Secret chỉ trả về một lần (khi tạo hoặc đổi) và không bao giờ được log.</li>
 * </ul>
 */
@Slf4j
@Service
public class ApplicationService {

    private static final Pattern CODE_PATTERN = Pattern.compile("^[a-z][a-z0-9-]{1,48}[a-z0-9]$");
    private static final Set<String> RESERVED_CODES = Set.of(
            "account", "account-console", "admin-cli", "broker", "realm-management", "security-admin-console");
    private static final String RESERVED_PREFIX = "hvtra-";
    private static final String RESERVED_SUFFIX = "-service";
    private static final Set<String> BLOCKED_PERMISSIONS = Set.of(
            PermissionCatalog.PERMISSION_MANAGE, PermissionCatalog.ROLE_MANAGE, PermissionCatalog.USER_MANAGE);
    private static final int MAX_REDIRECT_URIS = 20;
    /** Phân hệ quản trị: chỉ SUPER_ADMIN (API tài khoản, nhật ký, phân hệ đều chỉ cho SUPER_ADMIN). */
    public static final String ADMIN_APPLICATION_CODE = "quan-tri-he-thong";

    private final RegisteredApplicationRepository repository;
    private final KeycloakAdminClient keycloak;
    private final KeycloakAdminProperties properties;
    private final String issuer;
    private final String loginClientId;
    private final Clock clock;

    @Autowired
    public ApplicationService(RegisteredApplicationRepository repository,
                              KeycloakAdminClient keycloak,
                              KeycloakAdminProperties properties,
                              @Value("${idp.public-issuer:${KEYCLOAK_ISSUER_URI:https://auth.hvtra.id.vn/realms/hvt}}") String issuer,
                              @Value("${idp.client-id:}") String loginClientId) {
        this(repository, keycloak, properties, issuer, loginClientId, Clock.systemUTC());
    }

    ApplicationService(RegisteredApplicationRepository repository, KeycloakAdminClient keycloak,
                       KeycloakAdminProperties properties, String issuer, String loginClientId, Clock clock) {
        this.repository = repository;
        this.keycloak = keycloak;
        this.properties = properties;
        this.issuer = trimTrailingSlash(issuer);
        this.loginClientId = loginClientId == null ? "" : loginClientId.trim();
        this.clock = clock;
    }

    // ===== đọc =====

    @Transactional(readOnly = true)
    public List<ApplicationResponse> list(String keyword) {
        String needle = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        return repository.findAllByOrderByCreatedAtDesc().stream()
                .filter(app -> needle.isEmpty()
                        || app.getCode().contains(needle)
                        || app.getName().toLowerCase(Locale.ROOT).contains(needle))
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public ApplicationResponse get(UUID id) {
        return toResponse(find(id));
    }

    // ===== tạo / sửa =====

    /**
     * Tạo client trên Keycloak trước rồi mới lưu bảng; lưu lỗi thì xóa client vừa tạo để không để lại client mồ côi.
     */
    @Transactional
    public ApplicationSecretResponse create(CreateApplicationRequest request) {
        String code = validateCode(request.code());
        ApplicationType type = request.type();
        if (type == ApplicationType.INTERNAL) {
            throw new BusinessException("APPLICATION_TYPE_INVALID",
                    "Không tạo được phân hệ nội bộ; phân hệ nội bộ do hệ thống khởi tạo");
        }
        PortalSettings portal = request.portal();
        if (portal != null && type == ApplicationType.WEB) {
            // Kiểm tra trước khi tạo client trên Keycloak để dữ liệu sai không để lại client mồ côi.
            validatePortalFields(portal, false);
        }
        boolean serviceAccount = type == ApplicationType.SERVICE || Boolean.TRUE.equals(request.serviceAccount());
        List<String> redirectUris = type == ApplicationType.WEB ? validateRedirectUris(request.redirectUris()) : List.of();
        String name = request.name().trim();
        String description = trimToNull(request.description());

        if (repository.countByCodeIncludingDeleted(code) > 0) {
            throw new BusinessException("APPLICATION_CODE_USED", "Mã phân hệ " + code + " đã được sử dụng",
                    HttpStatus.CONFLICT);
        }
        String clientUuid = withKeycloak(() -> {
            if (keycloak.findClientByClientId(code) != null) {
                throw new BusinessException("APPLICATION_CODE_USED",
                        "Mã phân hệ " + code + " trùng một client đã có trên hệ thống đăng nhập", HttpStatus.CONFLICT);
            }
            return keycloak.createClient(ApplicationClientRepresentations.newClient(
                    code, name, description, type, serviceAccount, redirectUris));
        });

        try {
            String secret = withKeycloak(() -> keycloak.getClientSecret(clientUuid));
            RegisteredApplication app = new RegisteredApplication();
            app.setCode(code);
            app.setName(name);
            app.setDescription(description);
            app.setType(type);
            app.setServiceAccountEnabled(serviceAccount);
            app.replaceRedirectUris(redirectUris);
            app.setKeycloakClientUuid(clientUuid);
            app.setStatus(ApplicationStatus.ACTIVE);
            app.setSecretRotatedAt(clock.instant());
            applyPortal(app, portal);
            RegisteredApplication saved = repository.saveAndFlush(app);
            log.info("Registered application code={} type={} serviceAccount={}", code, type, serviceAccount);
            return new ApplicationSecretResponse(toResponse(saved), secret);
        } catch (RuntimeException ex) {
            compensateCreatedClient(code, clientUuid);
            throw ex;
        }
    }

    @Transactional
    public ApplicationResponse update(UUID id, UpdateApplicationRequest request) {
        RegisteredApplication app = find(id);
        String name = request.name().trim();
        String description = trimToNull(request.description());
        if (app.isInternal()) {
            app.setName(name);
            app.setDescription(description);
            applyPortal(app, request.portal());
            return toResponse(app);
        }
        List<String> redirectUris = app.getType() == ApplicationType.WEB
                ? validateRedirectUris(request.redirectUris())
                : List.of();
        PortalSettings portal = request.portal();
        if (portal != null) {
            // Kiểm tra trước khi sửa Keycloak để dữ liệu sai không để lại thay đổi nửa vời.
            validatePortal(app, portal);
        }
        withKeycloak(() -> {
            Map<String, Object> client = managedClient(app);
            client.put("name", name);
            client.put("description", description == null ? "" : description);
            if (app.getType() == ApplicationType.WEB) {
                client.put("redirectUris", redirectUris);
            }
            keycloak.updateClient(app.getKeycloakClientUuid(), client);
            return null;
        });
        app.setName(name);
        app.setDescription(description);
        app.replaceRedirectUris(redirectUris);
        applyPortal(app, portal);
        return toResponse(app);
    }

    /** Tắt: Keycloak ngừng cấp token mới. Access token đã cấp vẫn dùng được tới khi hết hạn (vài phút). */
    @Transactional
    public ApplicationResponse changeStatus(UUID id, boolean enabled) {
        RegisteredApplication app = find(id);
        requireExternal(app, "tạm khóa hoặc kích hoạt");
        withKeycloak(() -> {
            Map<String, Object> client = managedClient(app);
            client.put("enabled", enabled);
            keycloak.updateClient(app.getKeycloakClientUuid(), client);
            return null;
        });
        app.setStatus(enabled ? ApplicationStatus.ACTIVE : ApplicationStatus.DISABLED);
        log.info("Application code={} status={}", app.getCode(), app.getStatus());
        return toResponse(app);
    }

    /** Secret cũ mất hiệu lực ngay; phân hệ phải cập nhật secret mới. */
    @Transactional
    public ApplicationSecretResponse rotateSecret(UUID id) {
        RegisteredApplication app = find(id);
        requireExternal(app, "đổi secret");
        String secret = withKeycloak(() -> {
            managedClient(app);
            return keycloak.regenerateClientSecret(app.getKeycloakClientUuid());
        });
        app.setSecretRotatedAt(clock.instant());
        log.info("Rotated client secret of application code={}", app.getCode());
        return new ApplicationSecretResponse(toResponse(app), secret);
    }

    /** Xóa client trên Keycloak (token mới không cấp được nữa) và xóa mềm bản ghi; mã không được dùng lại. */
    @Transactional
    public void delete(UUID id) {
        RegisteredApplication app = find(id);
        requireExternal(app, "xóa");
        withKeycloak(() -> {
            try {
                managedClient(app);
                keycloak.deleteClient(app.getKeycloakClientUuid());
            } catch (KeycloakAdminException ex) {
                if (ex.getStatus() != 404) {
                    throw ex;
                }
                log.warn("Keycloak client of application code={} already missing, removing record only", app.getCode());
            }
            return null;
        });
        app.setIsDeleted(true);
        log.info("Deleted application code={}", app.getCode());
    }

    // ===== quyền gọi API HVTra =====

    @Transactional(readOnly = true)
    public ApplicationPermissionsResponse getPermissions(UUID id) {
        RegisteredApplication app = find(id);
        if (!Boolean.TRUE.equals(app.getServiceAccountEnabled())) {
            return new ApplicationPermissionsResponse(app.getId(), app.getCode(), List.of());
        }
        return withKeycloak(() -> {
            KeycloakUser serviceAccount = keycloak.getServiceAccountUser(app.getKeycloakClientUuid());
            return new ApplicationPermissionsResponse(app.getId(), app.getCode(),
                    names(keycloak.getUserClientRoles(serviceAccount.getId(), permissionClientUuid())));
        });
    }

    /**
     * Đồng bộ quyền của service account về đúng danh sách yêu cầu (client role của hvtra-pos). Có ít nhất một quyền
     * thì token của phân hệ được thêm audience hvtra-pos để gateway/service HVTra chấp nhận; không còn quyền nào thì gỡ.
     */
    @Transactional(readOnly = true)
    public ApplicationPermissionsResponse updatePermissions(UUID id, List<String> rawPermissions) {
        RegisteredApplication app = find(id);
        requireExternal(app, "gán quyền gọi API");
        if (!Boolean.TRUE.equals(app.getServiceAccountEnabled())) {
            throw new BusinessException("APPLICATION_NO_SERVICE_ACCOUNT",
                    "Phân hệ này không có service account nên không gán được quyền gọi API");
        }
        Set<String> desired = new TreeSet<>();
        for (String raw : rawPermissions) {
            String name = PermissionName.normalize(raw);
            if (BLOCKED_PERMISSIONS.contains(name)) {
                throw new BusinessException("PERMISSION_NOT_ALLOWED",
                        "Không được cấp quyền quản trị " + name + " cho phân hệ", HttpStatus.FORBIDDEN);
            }
            desired.add(name);
        }
        return withKeycloak(() -> {
            Map<String, Object> client = managedClient(app);
            String posUuid = permissionClientUuid();
            Map<String, KeycloakRole> available = new LinkedHashMap<>();
            keycloak.listClientRoles(posUuid).forEach(role -> available.put(role.name(), role));
            List<String> unknown = desired.stream().filter(name -> !available.containsKey(name)).toList();
            if (!unknown.isEmpty()) {
                throw new BusinessException("PERMISSION_NOT_FOUND", "Quyền không tồn tại: " + String.join(", ", unknown));
            }

            String userId = keycloak.getServiceAccountUser(app.getKeycloakClientUuid()).getId();
            List<KeycloakRole> current = keycloak.getUserClientRoles(userId, posUuid);
            Set<String> currentNames = new TreeSet<>(names(current));
            List<KeycloakRole> toAdd = desired.stream()
                    .filter(name -> !currentNames.contains(name))
                    .map(available::get)
                    .map(role -> new KeycloakRole(role.id(), role.name()))
                    .toList();
            List<KeycloakRole> toRemove = current.stream()
                    .filter(role -> !desired.contains(role.name()))
                    .map(role -> new KeycloakRole(role.id(), role.name()))
                    .toList();

            keycloak.addUserClientRoles(userId, posUuid, toAdd);
            keycloak.removeUserClientRoles(userId, posUuid, toRemove);
            syncApiAudience(app, client, !desired.isEmpty());
            log.info("Application code={} permissions added={} removed={}", app.getCode(), names(toAdd), names(toRemove));
            return new ApplicationPermissionsResponse(app.getId(), app.getCode(),
                    names(keycloak.getUserClientRoles(userId, posUuid)));
        });
    }

    // ===== màn chọn phân hệ =====

    /**
     * Phân hệ người dùng hiện tại được thấy: đang hoạt động, bật hiển thị, có đường dẫn mở, không phải SERVICE; và
     * SUPER_ADMIN hoặc có ít nhất một realm role được gán cho phân hệ. Chỉ là hiển thị: quyền thật vẫn do route guard
     * và API của từng phân hệ quyết định.
     */
    @Transactional(readOnly = true)
    public List<PortalApplicationItem> portalApplications(Collection<String> rawRoles, boolean superAdmin) {
        Set<String> userRoles = new TreeSet<>();
        if (rawRoles != null) {
            rawRoles.forEach(raw -> Role.fromName(raw).ifPresent(role -> userRoles.add(role.name())));
        }
        return repository.findAllByStatusAndShowInPortalTrue(ApplicationStatus.ACTIVE).stream()
                .filter(app -> app.getType() != ApplicationType.SERVICE)
                .filter(app -> StringUtils.hasText(app.getHomeUrl()))
                .filter(app -> superAdmin || (!isAdminApplication(app)
                        && app.getRoles().stream().anyMatch(userRoles::contains)))
                .sorted(Comparator.comparingInt((RegisteredApplication app) -> orderOf(app))
                        .thenComparing(RegisteredApplication::getName, String.CASE_INSENSITIVE_ORDER))
                .map(app -> new PortalApplicationItem(app.getId(), app.getCode(), app.getName(), app.getDescription(),
                        app.getHomeUrl(), iconOf(app), colorOf(app), orderOf(app), app.isInternal()))
                .toList();
    }

    private void applyPortal(RegisteredApplication app, PortalSettings portal) {
        if (app.getType() == ApplicationType.SERVICE) {
            // SERVICE không có giao diện: không bao giờ hiện trên màn chọn phân hệ.
            app.setShowInPortal(false);
            app.setHomeUrl(null);
            app.replaceRoles(Set.of());
            return;
        }
        if (portal == null) {
            return;
        }
        validatePortal(app, portal);
        app.setHomeUrl(validateHomeUrl(portal.homeUrl(), app.isInternal()));
        app.setIcon(validatePreset(portal.icon(), PortalPresets.ICONS, "icon"));
        app.setColor(validatePreset(portal.color(), PortalPresets.COLORS, "màu"));
        app.setDisplayOrder(portal.displayOrder() == null ? 0 : portal.displayOrder());
        if (portal.showInPortal() != null) {
            app.setShowInPortal(portal.showInPortal());
        }
        if (!isAdminApplication(app)) {
            app.replaceRoles(validateRoles(portal.roles()));
        }
    }

    private void validatePortalFields(PortalSettings portal, boolean internal) {
        validateHomeUrl(portal.homeUrl(), internal);
        validatePreset(portal.icon(), PortalPresets.ICONS, "icon");
        validatePreset(portal.color(), PortalPresets.COLORS, "màu");
        validateRoles(portal.roles());
    }

    private void validatePortal(RegisteredApplication app, PortalSettings portal) {
        validateHomeUrl(portal.homeUrl(), app.isInternal());
        validatePreset(portal.icon(), PortalPresets.ICONS, "icon");
        validatePreset(portal.color(), PortalPresets.COLORS, "màu");
        if (isAdminApplication(app)) {
            if (portal.roles() != null && !portal.roles().isEmpty()) {
                throw new BusinessException("APPLICATION_ROLES_LOCKED",
                        "Phân hệ Quản trị hệ thống chỉ dành cho quản trị hệ thống, không gán thêm vai trò");
            }
            if (Boolean.FALSE.equals(portal.showInPortal())) {
                throw new BusinessException("APPLICATION_INTERNAL",
                        "Không ẩn được phân hệ Quản trị hệ thống");
            }
        } else {
            validateRoles(portal.roles());
        }
    }

    /**
     * Đường dẫn mở phân hệ: https tuyệt đối (http chỉ cho localhost), hoặc đường dẫn tương đối bắt đầu bằng "/" (không
     * "//", không "\"). Phân hệ nội bộ chỉ nhận đường dẫn tương đối.
     */
    String validateHomeUrl(String raw, boolean internal) {
        String value = trimToNull(raw);
        if (value == null) {
            if (internal) {
                throw new BusinessException("HOME_URL_REQUIRED", "Phân hệ nội bộ phải có đường dẫn mở phân hệ");
            }
            return null;
        }
        if (value.length() > 2000 || value.chars().anyMatch(ch -> ch < 0x20 || ch == 0x7f) || value.contains("\\")) {
            throw new BusinessException("HOME_URL_INVALID", "Đường dẫn mở phân hệ không hợp lệ");
        }
        if (value.startsWith("/")) {
            if (value.startsWith("//")) {
                throw new BusinessException("HOME_URL_INVALID", "Đường dẫn mở phân hệ không hợp lệ: " + value);
            }
            return value;
        }
        if (internal) {
            throw new BusinessException("HOME_URL_INVALID", "Phân hệ nội bộ chỉ dùng đường dẫn tương đối, vd. /admin");
        }
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException ex) {
            throw new BusinessException("HOME_URL_INVALID", "Đường dẫn mở phân hệ không hợp lệ: " + value);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        boolean local = host.equals("localhost") || host.equals("127.0.0.1");
        boolean schemeOk = scheme.equals("https") || (scheme.equals("http") && local);
        if (!uri.isAbsolute() || host.isEmpty() || !schemeOk || uri.getUserInfo() != null) {
            throw new BusinessException("HOME_URL_INVALID",
                    "Đường dẫn mở phân hệ phải là https (http chỉ cho localhost) hoặc đường dẫn bắt đầu bằng /: " + value);
        }
        return value;
    }

    /** Realm role theo enum {@link Role}; SUPER_ADMIN không gán (luôn thấy mọi phân hệ). */
    Set<String> validateRoles(List<String> rawRoles) {
        Set<String> roles = new TreeSet<>();
        if (rawRoles == null) {
            return roles;
        }
        for (String raw : rawRoles) {
            Optional<Role> role = Role.fromName(raw);
            if (role.isEmpty() || !role.get().isAssignable()) {
                throw new BusinessException("APPLICATION_ROLE_INVALID", "Vai trò không hợp lệ: " + raw);
            }
            roles.add(role.get().name());
        }
        return roles;
    }

    private static String validatePreset(String raw, Set<String> allowed, String label) {
        String value = trimToNull(raw);
        if (value == null) {
            return null;
        }
        if (!allowed.contains(value)) {
            throw new BusinessException("APPLICATION_APPEARANCE_INVALID", "Giá trị " + label + " không hợp lệ: " + value);
        }
        return value;
    }

    private void requireExternal(RegisteredApplication app, String action) {
        if (app.isInternal()) {
            throw new BusinessException("APPLICATION_INTERNAL", "Không " + action + " được phân hệ nội bộ");
        }
    }

    private static boolean isAdminApplication(RegisteredApplication app) {
        return app.isInternal() && ADMIN_APPLICATION_CODE.equals(app.getCode());
    }

    private static int orderOf(RegisteredApplication app) {
        return app.getDisplayOrder() == null ? 0 : app.getDisplayOrder();
    }

    private static String iconOf(RegisteredApplication app) {
        return app.getIcon() == null ? PortalPresets.DEFAULT_ICON : app.getIcon();
    }

    private static String colorOf(RegisteredApplication app) {
        return app.getColor() == null ? PortalPresets.DEFAULT_COLOR : app.getColor();
    }

    // ===== helpers =====

    private void syncApiAudience(RegisteredApplication app, Map<String, Object> client, boolean wanted) {
        String mapperId = ApplicationClientRepresentations.mapperId(client,
                ApplicationClientRepresentations.MAPPER_API_AUDIENCE);
        if (wanted && mapperId == null) {
            keycloak.addProtocolMapper(app.getKeycloakClientUuid(), ApplicationClientRepresentations.audienceMapper(
                    ApplicationClientRepresentations.MAPPER_API_AUDIENCE, properties.getPermissionClientId()));
        } else if (!wanted && mapperId != null) {
            keycloak.deleteProtocolMapper(app.getKeycloakClientUuid(), mapperId);
        }
    }

    private RegisteredApplication find(UUID id) {
        return repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phân hệ"));
    }

    /** Client trên Keycloak của phân hệ; từ chối nếu client không mang dấu do Identity quản lý. */
    private Map<String, Object> managedClient(RegisteredApplication app) {
        Map<String, Object> client = keycloak.getClientRepresentation(app.getKeycloakClientUuid());
        if (!ApplicationClientRepresentations.isManaged(client)
                || !app.getCode().equals(client.get("clientId"))) {
            log.error("Refusing to modify Keycloak client {}: not managed by Identity", app.getKeycloakClientUuid());
            throw new BusinessException("APPLICATION_NOT_MANAGED",
                    "Client trên hệ thống đăng nhập không do Identity quản lý, từ chối thao tác", HttpStatus.CONFLICT);
        }
        return client;
    }

    private void compensateCreatedClient(String code, String clientUuid) {
        try {
            keycloak.deleteClient(clientUuid);
            log.warn("Rolled back Keycloak client of application code={} after failed registration", code);
        } catch (RuntimeException cleanupEx) {
            log.error("Failed to roll back Keycloak client {} of application code={}: {}",
                    clientUuid, code, cleanupEx.getClass().getSimpleName());
        }
    }

    private String permissionClientUuid() {
        KeycloakClient client = keycloak.findClientByClientId(properties.getPermissionClientId());
        if (client == null || !StringUtils.hasText(client.id())) {
            throw new BusinessException("PERMISSION_CLIENT_NOT_FOUND",
                    "Client " + properties.getPermissionClientId() + " chưa tồn tại trên Keycloak",
                    HttpStatus.SERVICE_UNAVAILABLE);
        }
        return client.id();
    }

    String validateCode(String rawCode) {
        String code = rawCode == null ? "" : rawCode.trim().toLowerCase(Locale.ROOT);
        if (!CODE_PATTERN.matcher(code).matches()) {
            throw new BusinessException("APPLICATION_CODE_INVALID",
                    "Mã phân hệ dài 3-50 ký tự, chỉ gồm chữ thường, số và dấu gạch ngang, bắt đầu bằng chữ (vd. ke-toan)");
        }
        boolean reserved = RESERVED_CODES.contains(code)
                || code.startsWith(RESERVED_PREFIX)
                || code.endsWith(RESERVED_SUFFIX)
                || code.equals(properties.getClientId())
                || code.equals(properties.getPermissionClientId())
                || code.equals(loginClientId);
        if (reserved) {
            throw new BusinessException("APPLICATION_CODE_RESERVED",
                    "Mã " + code + " dành cho hệ thống (không dùng tiền tố hvtra- hoặc hậu tố -service)");
        }
        return code;
    }

    /** Chỉ chấp nhận URI tuyệt đối, không wildcard, không fragment; http chỉ cho localhost (môi trường dev). */
    List<String> validateRedirectUris(List<String> rawUris) {
        if (rawUris == null || rawUris.isEmpty()) {
            throw new BusinessException("REDIRECT_URI_REQUIRED", "Phân hệ có giao diện phải khai báo ít nhất một redirect URI");
        }
        Set<String> result = new LinkedHashSet<>();
        for (String raw : rawUris) {
            String value = raw == null ? "" : raw.trim();
            if (value.contains("*")) {
                throw new BusinessException("REDIRECT_URI_INVALID", "Redirect URI không được chứa ký tự *: " + value);
            }
            URI uri;
            try {
                uri = new URI(value);
            } catch (URISyntaxException ex) {
                throw new BusinessException("REDIRECT_URI_INVALID", "Redirect URI không hợp lệ: " + value);
            }
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            boolean local = host.equals("localhost") || host.equals("127.0.0.1");
            boolean schemeOk = scheme.equals("https") || (scheme.equals("http") && local);
            if (!uri.isAbsolute() || host.isEmpty() || !schemeOk || uri.getFragment() != null || uri.getUserInfo() != null) {
                throw new BusinessException("REDIRECT_URI_INVALID",
                        "Redirect URI phải là https (http chỉ cho localhost), không có #fragment: " + value);
            }
            result.add(value);
        }
        if (result.size() > MAX_REDIRECT_URIS) {
            throw new BusinessException("REDIRECT_URI_INVALID", "Tối đa " + MAX_REDIRECT_URIS + " redirect URI");
        }
        return new ArrayList<>(result);
    }

    private ApplicationResponse toResponse(RegisteredApplication app) {
        boolean web = app.getType() == ApplicationType.WEB;
        PortalView portal = new PortalView(app.getHomeUrl(), iconOf(app), colorOf(app), orderOf(app),
                Boolean.TRUE.equals(app.getShowInPortal()), List.copyOf(app.getRoles()), !isAdminApplication(app));
        ConnectionInfo connection = app.isInternal() ? null : new ConnectionInfo(
                app.getCode(),
                app.getCode(),
                issuer,
                issuer + "/.well-known/openid-configuration",
                issuer + "/protocol/openid-connect/certs",
                issuer + "/protocol/openid-connect/token",
                web ? issuer + "/protocol/openid-connect/auth" : null,
                Boolean.TRUE.equals(app.getServiceAccountEnabled()) ? properties.getPermissionClientId() : null);
        return new ApplicationResponse(app.getId(), app.getCode(), app.getName(), app.getDescription(), app.getType(),
                Boolean.TRUE.equals(app.getServiceAccountEnabled()), app.redirectUriList(), app.getStatus(),
                app.getSecretRotatedAt(), app.getCreatedAt(), connection, portal);
    }

    private static List<String> names(List<KeycloakRole> roles) {
        Set<String> names = new TreeSet<>();
        roles.forEach(role -> names.add(role.name()));
        return new ArrayList<>(names);
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String trimTrailingSlash(String value) {
        String trimmed = value == null ? "" : value.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private <T> T withKeycloak(Supplier<T> action) {
        try {
            return action.get();
        } catch (KeycloakAdminException ex) {
            throw translate(ex);
        }
    }

    private RuntimeException translate(KeycloakAdminException ex) {
        return switch (ex.getStatus()) {
            case 404 -> new ResourceNotFoundException("Không tìm thấy client của phân hệ trên hệ thống đăng nhập");
            case 409 -> new BusinessException("APPLICATION_CODE_USED", "Mã phân hệ đã tồn tại", HttpStatus.CONFLICT);
            case 400 -> new BusinessException("APPLICATION_INVALID", "Hệ thống đăng nhập từ chối dữ liệu: " + ex.getMessage());
            case 401, 403 -> {
                log.error("Keycloak admin API rejected the service account for application management: status={}",
                        ex.getStatus());
                yield new BusinessException("KEYCLOAK_ADMIN_FORBIDDEN",
                        "Service account của Identity-Service chưa đủ quyền (cần manage-clients, view-clients, "
                                + "manage-users)", HttpStatus.BAD_GATEWAY);
            }
            case KeycloakAdminException.STATUS_NOT_CONFIGURED -> new BusinessException("KEYCLOAK_ADMIN_NOT_CONFIGURED",
                    "Chức năng quản lý phân hệ chưa được cấu hình kết nối Keycloak", HttpStatus.SERVICE_UNAVAILABLE);
            case KeycloakAdminException.STATUS_UNREACHABLE -> new BusinessException("KEYCLOAK_UNAVAILABLE",
                    "Không kết nối được hệ thống đăng nhập, vui lòng thử lại sau", HttpStatus.SERVICE_UNAVAILABLE);
            default -> {
                log.error("Keycloak admin API error: status={}", ex.getStatus());
                yield new BusinessException("KEYCLOAK_ERROR", "Hệ thống đăng nhập gặp lỗi khi xử lý yêu cầu",
                        HttpStatus.BAD_GATEWAY);
            }
        };
    }
}
