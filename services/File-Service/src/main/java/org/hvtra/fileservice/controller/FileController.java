package org.hvtra.fileservice.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.hvtra.commonservice.common_core.domain.entity.UserHeaderInformation;
import org.hvtra.commonservice.common_core.domain.response.ApiResponse;
import org.hvtra.commonservice.common_core.logging.action.UserAction;
import org.hvtra.commonservice.common_core.utils.SecurityUtils;
import org.hvtra.fileservice.model.enums.FilePurpose;
import org.hvtra.fileservice.model.enums.FileStatus;
import org.hvtra.fileservice.model.request.FileAttach;
import org.hvtra.fileservice.model.request.InitUploadRequest;
import org.hvtra.fileservice.model.response.DownloadUrlResponse;
import org.hvtra.fileservice.model.response.FileInfoResponse;
import org.hvtra.fileservice.model.response.FilePageResponse;
import org.hvtra.fileservice.model.response.InitUploadResponse;
import org.hvtra.fileservice.service.FileService;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/file")
@RequiredArgsConstructor
public class FileController {

    /** Quyền của phân hệ tích hợp (client role hvtra-pos); người dùng HVTra không bị kiểm các quyền này. */
    static final String FILE_UPLOAD = "file:upload";
    static final String FILE_VIEW = "file:view";
    static final String FILE_DELETE = "file:delete";

    private final FileService fileService;

    /**
     * Bước 1: Khởi tạo upload file.
     *
     * API này chưa upload file lên MinIO.
     * Nó chỉ:
     * - Nhận thông tin file từ frontend: tên file, content type, size...
     * - Lấy userId từ request header
     * - Tạo metadata file trong database với status = PENDING
     * - Tạo presigned upload URL để frontend upload trực tiếp lên MinIO
     *
     * Sau API này, frontend sẽ dùng uploadUrl được trả về để PUT file lên MinIO.
     */
    @PostMapping("/init-upload")
    public ApiResponse<InitUploadResponse> initUpload(
            @Valid @RequestBody InitUploadRequest request,
            HttpServletRequest servletRequest
    ) {
        // Lấy thông tin user được API Gateway truyền xuống qua header
        UserHeaderInformation userHeader = UserHeaderInformation.fromRequest(servletRequest);

        // Lấy userId từ header để biết file này thuộc về user nào
        UUID userId = extractUserId(userHeader);

        boolean application = requireApplicationPermission(FILE_UPLOAD);

        // Gọi service để tạo metadata file + tạo upload URL tạm thời
        InitUploadResponse response = fileService.initUpload(request, userId, application);

        return ApiResponse.<InitUploadResponse>builder()
                .data(response)
                .code(200)
                .message("init successfully")
                .build();
    }

    /**
     * Bước 2: Xác nhận upload hoàn tất.
     *
     * API này được gọi sau khi frontend đã upload file lên MinIO bằng uploadUrl.
     *
     * Nó sẽ:
     * - Tìm file metadata trong database bằng fileId
     * - Kiểm tra user hiện tại có phải chủ file không
     * - Gọi MinIO statObject để kiểm tra object đã tồn tại chưa
     * - So sánh size file trên MinIO với size đã khai báo ban đầu
     * - Nếu hợp lệ: đổi status từ PENDING sang ACTIVE
     * - Nếu lỗi: đổi status sang FAILED
     *
     * API này không upload file, chỉ xác nhận file đã upload thành công.
     */
    @UserAction(value = "FILE_UPLOAD_COMPLETE", entityType = "File", entityId = "#fileId")
    @PostMapping("/{fileId}/complete")
    public ApiResponse<String> completeUpload(
            @PathVariable("fileId") UUID fileId,
            HttpServletRequest servletRequest
    ) {
        // Lấy thông tin user từ header
        UserHeaderInformation userHeader = UserHeaderInformation.fromRequest(servletRequest);

        // Lấy userId để kiểm tra quyền complete file
        UUID userId = extractUserId(userHeader);
        requireApplicationPermission(FILE_UPLOAD);

        // Xác nhận file đã được upload lên MinIO và cập nhật trạng thái trong DB
        fileService.completeUpload(fileId, userId);

        return ApiResponse.<String>builder().code(200).message("success").data("Success").build();
    }

    /**
     * Bước 3: Tạo link download file.
     *
     * API này không trả trực tiếp file bytes về backend.
     * Nó chỉ tạo presigned download URL để frontend dùng link đó tải/xem file từ MinIO.
     *
     * Nó sẽ:
     * - Tìm file metadata theo fileId
     * - Kiểm tra file còn tồn tại, chưa bị xóa
     * - Kiểm tra file đang ACTIVE
     * - Kiểm tra user hiện tại có quyền download không
     * - Tạo URL tạm thời để tải file từ MinIO
     */
    @GetMapping("/{fileId}/download-url")
    public ApiResponse<DownloadUrlResponse> downloadUrl(
            @PathVariable("fileId") UUID fileId,
            HttpServletRequest servletRequest
    ) {
        // Lấy thông tin user từ header
        UserHeaderInformation userHeader = UserHeaderInformation.fromRequest(servletRequest);

        // Lấy userId để kiểm tra quyền download
        UUID userId = extractUserId(userHeader);
        requireApplicationPermission(FILE_VIEW);

        // Tạo presigned download URL từ MinIO
        DownloadUrlResponse response = fileService.createDownloadUrl(fileId, userId);

        return ApiResponse.<DownloadUrlResponse>builder().data(response).status("success").code(200).build();
    }

    @UserAction(value = "FILE_ATTACH", entityType = "File")
    @PutMapping("/attach")
    public ApiResponse<Integer> attachFile(
            @RequestBody FileAttach fileAttach,
            HttpServletRequest servletRequest
    ) {
        UserHeaderInformation userHeader = UserHeaderInformation.fromRequest(servletRequest);
        UUID userId = extractUserId(userHeader);
        requireApplicationPermission(FILE_UPLOAD);

        return ApiResponse.<Integer>builder().data(fileService.attachFile(fileAttach, userId)).build();
    }

    /** Thông tin một file: của chính người gọi, hoặc file công khai. */
    @GetMapping("/{fileId}")
    public ApiResponse<FileInfoResponse> getFile(@PathVariable("fileId") UUID fileId, HttpServletRequest servletRequest) {
        UUID userId = extractUserId(UserHeaderInformation.fromRequest(servletRequest));
        requireApplicationPermission(FILE_VIEW);
        return ApiResponse.<FileInfoResponse>builder().status("success").code(200)
                .data(fileService.getFile(fileId, userId)).build();
    }

    /** File do người gọi sở hữu (phân hệ: file chính nó upload), mới nhất trước. */
    @GetMapping
    public ApiResponse<FilePageResponse> listOwnFiles(
            @RequestParam(value = "refId", required = false) UUID refId,
            @RequestParam(value = "purpose", required = false) FilePurpose purpose,
            @RequestParam(value = "status", required = false) FileStatus status,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size,
            HttpServletRequest servletRequest
    ) {
        UUID userId = extractUserId(UserHeaderInformation.fromRequest(servletRequest));
        requireApplicationPermission(FILE_VIEW);
        return ApiResponse.<FilePageResponse>builder().status("success").code(200)
                .data(fileService.listOwnFiles(userId, refId, purpose, status, page, size)).build();
    }

    /** Xoá file của chính người gọi (không xoá được file đã gắn vào chứng từ nghiệp vụ). */
    @UserAction(value = "FILE_DELETE", entityType = "File", entityId = "#fileId")
    @DeleteMapping("/{fileId}")
    public ApiResponse<Void> deleteFile(@PathVariable("fileId") UUID fileId, HttpServletRequest servletRequest) {
        UUID userId = extractUserId(UserHeaderInformation.fromRequest(servletRequest));
        requireApplicationPermission(FILE_DELETE);
        fileService.deleteFile(fileId, userId);
        return ApiResponse.<Void>builder().status("success").code(200).message("deleted").build();
    }

    /**
     * Phân hệ tích hợp phải có permission tương ứng (403 nếu thiếu); người dùng HVTra giữ nguyên quy tắc cũ.
     *
     * @return true nếu người gọi là phân hệ tích hợp
     */
    private static boolean requireApplicationPermission(String permission) {
        if (!isApplicationClient()) {
            return false;
        }
        SecurityUtils.requirePermission(permission);
        return true;
    }

    private static boolean isApplicationClient() {
        try {
            return SecurityUtils.isApplicationClient();
        } catch (AccessDeniedException notAuthenticated) {
            // Chưa có principal nội bộ (header cũ / test): không phải phân hệ, giữ quy tắc người dùng.
            return false;
        }
    }

    /**2d
     * Lấy userId từ header do API Gateway hoặc authentication filter truyền xuống.
     *
     * File service không tự đăng nhập user.
     * Nó tin vào header nội bộ đã được gateway xác thực trước đó.
     */
    private UUID extractUserId(UserHeaderInformation userHeader) {
        String userIdStr = userHeader != null ? userHeader.getUserId() : null;

        if (userIdStr == null || userIdStr.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authenticated human user required");
        }
        try {
            return UUID.fromString(userIdStr);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authenticated human user required");
        }
    }
}
