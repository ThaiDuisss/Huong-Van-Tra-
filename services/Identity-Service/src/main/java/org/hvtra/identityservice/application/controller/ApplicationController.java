package org.hvtra.identityservice.application.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.hvtra.commonservice.common_core.domain.constants.ErrorEnum;
import org.hvtra.commonservice.common_core.domain.response.ApiResponse;
import org.hvtra.commonservice.common_core.exception.AppException;
import org.hvtra.commonservice.common_core.logging.action.UserAction;
import org.hvtra.commonservice.common_core.utils.SecurityUtils;
import org.hvtra.identityservice.application.dto.ApplicationDtos.ApplicationPermissionsResponse;
import org.hvtra.identityservice.application.dto.ApplicationDtos.ApplicationResponse;
import org.hvtra.identityservice.application.dto.ApplicationDtos.ApplicationSecretResponse;
import org.hvtra.identityservice.application.dto.ApplicationDtos.ChangeApplicationStatusRequest;
import org.hvtra.identityservice.application.dto.ApplicationDtos.CreateApplicationRequest;
import org.hvtra.identityservice.application.dto.ApplicationDtos.UpdateApplicationPermissionsRequest;
import org.hvtra.identityservice.application.dto.ApplicationDtos.UpdateApplicationRequest;
import org.hvtra.identityservice.application.service.ApplicationService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Quản lý phân hệ tích hợp (tài chính, kế toán, ...): đăng ký, đổi secret, bật/tắt, gán quyền gọi API HVTra.
 * Chỉ SUPER_ADMIN. Secret chỉ xuất hiện trong response của tạo mới / đổi secret và không được ghi vào action log.
 */
@RestController
@RequestMapping("/api/identity/applications")
@RequiredArgsConstructor
public class ApplicationController {

    private final ApplicationService applicationService;

    @GetMapping
    public ApiResponse<List<ApplicationResponse>> list(@RequestParam(value = "keyword", required = false) String keyword) {
        requireSuperAdmin();
        return ApiResponse.success(applicationService.list(keyword));
    }

    @GetMapping("/{id}")
    public ApiResponse<ApplicationResponse> detail(@PathVariable("id") UUID id) {
        requireSuperAdmin();
        return ApiResponse.success(applicationService.get(id));
    }

    @PostMapping
    @UserAction(value = "APPLICATION_CREATE", entityType = "Application", entityId = "#result.data.application.id",
            detail = "'code=' + #request.code + ', type=' + #request.type")
    public ApiResponse<ApplicationSecretResponse> create(@Valid @RequestBody CreateApplicationRequest request) {
        requireSuperAdmin();
        return ApiResponse.created("Đăng ký phân hệ thành công. Lưu client secret ngay, hệ thống không hiển thị lại.",
                applicationService.create(request));
    }

    @PutMapping("/{id}")
    @UserAction(value = "APPLICATION_UPDATE", entityType = "Application", entityId = "#id")
    public ApiResponse<ApplicationResponse> update(@PathVariable("id") UUID id,
                                                   @Valid @RequestBody UpdateApplicationRequest request) {
        requireSuperAdmin();
        return ApiResponse.updated("Cập nhật phân hệ thành công", applicationService.update(id, request));
    }

    @PatchMapping("/{id}/status")
    @UserAction(value = "APPLICATION_STATUS_CHANGE", entityType = "Application", entityId = "#id",
            detail = "'enabled=' + #request.enabled")
    public ApiResponse<ApplicationResponse> changeStatus(@PathVariable("id") UUID id,
                                                         @Valid @RequestBody ChangeApplicationStatusRequest request) {
        requireSuperAdmin();
        return ApiResponse.updated(request.enabled() ? "Đã kích hoạt phân hệ" : "Đã tạm khóa phân hệ",
                applicationService.changeStatus(id, request.enabled()));
    }

    @PostMapping("/{id}/rotate-secret")
    @UserAction(value = "APPLICATION_SECRET_ROTATE", entityType = "Application", entityId = "#id")
    public ApiResponse<ApplicationSecretResponse> rotateSecret(@PathVariable("id") UUID id) {
        requireSuperAdmin();
        return ApiResponse.updated("Đã cấp secret mới, secret cũ hết hiệu lực. Lưu secret ngay, hệ thống không hiển thị lại.",
                applicationService.rotateSecret(id));
    }

    @DeleteMapping("/{id}")
    @UserAction(value = "APPLICATION_DELETE", entityType = "Application", entityId = "#id")
    public ApiResponse<Void> delete(@PathVariable("id") UUID id) {
        requireSuperAdmin();
        applicationService.delete(id);
        return ApiResponse.deleted("Đã xóa phân hệ");
    }

    @GetMapping("/{id}/permissions")
    public ApiResponse<ApplicationPermissionsResponse> permissions(@PathVariable("id") UUID id) {
        requireSuperAdmin();
        return ApiResponse.success(applicationService.getPermissions(id));
    }

    @PutMapping("/{id}/permissions")
    @UserAction(value = "APPLICATION_PERMISSIONS_UPDATE", entityType = "Application", entityId = "#id",
            detail = "'permissions=' + #request.permissions")
    public ApiResponse<ApplicationPermissionsResponse> updatePermissions(
            @PathVariable("id") UUID id,
            @Valid @RequestBody UpdateApplicationPermissionsRequest request) {
        requireSuperAdmin();
        return ApiResponse.updated("Cập nhật quyền của phân hệ thành công",
                applicationService.updatePermissions(id, request.permissions()));
    }

    private void requireSuperAdmin() {
        if (!SecurityUtils.isSuperAdmin()) {
            throw new AppException(ErrorEnum.FORBIDDEN);
        }
    }
}
