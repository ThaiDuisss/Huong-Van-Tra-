package org.hvtra.identityservice.application.controller;

import lombok.RequiredArgsConstructor;
import org.hvtra.commonservice.common_core.domain.response.ApiResponse;
import org.hvtra.commonservice.common_core.utils.SecurityUtils;
import org.hvtra.identityservice.application.dto.ApplicationDtos.PortalApplicationItem;
import org.hvtra.identityservice.application.service.ApplicationService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Màn chọn phân hệ sau đăng nhập: các phân hệ người dùng hiện tại được thấy (theo realm role). */
@RestController
@RequestMapping("/api/identity/me")
@RequiredArgsConstructor
public class PortalController {

    private final ApplicationService applicationService;

    @GetMapping("/applications")
    public ApiResponse<List<PortalApplicationItem>> myApplications() {
        return ApiResponse.success(applicationService.portalApplications(
                SecurityUtils.currentRoles(), SecurityUtils.isSuperAdmin()));
    }
}
