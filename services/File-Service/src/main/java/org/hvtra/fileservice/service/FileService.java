package org.hvtra.fileservice.service;

import io.minio.GetPresignedObjectUrlArgs;
import io.minio.Http.Method;
import io.minio.MinioClient;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hvtra.commonservice.common_core.exception.AppException;
import org.hvtra.fileservice.config.FileBucketResolver;
import org.hvtra.fileservice.config.MinioProperties;
import org.hvtra.fileservice.exception.UploadCompletionException;
import org.hvtra.fileservice.model.entity.FileMetadata;
import org.hvtra.fileservice.model.enums.FilePurpose;
import org.hvtra.fileservice.model.enums.FileStatus;
import org.hvtra.fileservice.model.enums.FileVisibility;
import org.hvtra.fileservice.model.request.FileAttach;
import org.hvtra.fileservice.model.request.InitUploadRequest;
import org.hvtra.fileservice.model.response.CompleteUploadResponse;
import org.hvtra.fileservice.model.response.DownloadUrlResponse;
import org.hvtra.fileservice.model.response.FileInfoResponse;
import org.hvtra.fileservice.model.response.FilePageResponse;
import org.hvtra.fileservice.model.response.InitUploadResponse;
import org.hvtra.fileservice.repository.FileMetadataRepository;
import org.hvtra.fileservice.repository.FileReferenceRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class FileService {
    /** ownerType của file do phân hệ tích hợp bên ngoài upload. */
    public static final String APPLICATION_OWNER_TYPE = "APPLICATION";
    private static final int MAX_PAGE_SIZE = 100;

    private final MinioClient minioClient;
    private final MinioProperties minioProperties;
    private final FileBucketResolver bucketResolver;
    private final FileMetadataRepository fileRepository;
    private final FileReferenceRepository referenceRepository;

    public InitUploadResponse initUpload(InitUploadRequest request, UUID currentUserId) {
        return initUpload(request, currentUserId, false);
    }

    /**
     * @param application người gọi là phân hệ tích hợp: chỉ được upload {@link FilePurpose#APPLICATION_FILE}, file luôn
     *                    thuộc về chính phân hệ (bỏ qua ownerId/ownerType trong request). Người dùng HVTra không dùng
     *                    được APPLICATION_FILE.
     */
    public InitUploadResponse initUpload(InitUploadRequest request, UUID currentUserId, boolean application) {
        validateUploadRequest(request);
        if (application != (request.purpose() == FilePurpose.APPLICATION_FILE)) {
            throw new AppException(7011, application
                    ? "Integrated applications can only upload APPLICATION_FILE"
                    : "APPLICATION_FILE is reserved for integrated applications");
        }
        if (request.purpose() == FilePurpose.USER_DOCUMENT
                && request.ownerId() != null && !currentUserId.equals(request.ownerId())) {
            throw new AppException(7003, "Document owner must be the authenticated user");
        }

        UUID fileId = UUID.randomUUID();

        FileVisibility visibility = bucketResolver.resolveVisibility(request.purpose());
        String bucket = bucketResolver.resolveBucket(visibility);

        String extension = extractExtension(request.originalFilename());
        String objectKey = buildObjectKey(
                request.purpose(),
                request.refId(),
                currentUserId,
                fileId,
                extension
        );

        String publicUrl = null;

        if (visibility == FileVisibility.PUBLIC) {
            publicUrl = buildPublicUrl(bucket, objectKey);
        }

        FileMetadata file = FileMetadata.builder()
                .id(fileId)
                .bucket(bucket)
                .objectKey(objectKey)
                .publicUrl(publicUrl)
                .originalFilename(request.originalFilename())
                .contentType(request.contentType())
                .extension(extension)
                .sizeBytes(request.sizeBytes())
                .purpose(request.purpose())
                .visibility(visibility)
                .status(FileStatus.PENDING)
                .ownerId(application || request.ownerId() == null ? currentUserId : request.ownerId())
                .ownerType(application ? APPLICATION_OWNER_TYPE : request.ownerType())
                .refId(request.refId())
                .build();

        fileRepository.save(file);

        String uploadUrl = createPresignedUploadUrl(bucket, objectKey);

        return new InitUploadResponse(
                fileId,
                visibility,
                bucket,
                objectKey,
                uploadUrl,
                publicUrl,
                minioProperties.getPresignedUploadExpirySeconds()
        );
    }

    private String createPresignedUploadUrl(String bucket, String objectKey) {
        try {
            return minioClient.getPresignedObjectUrl(
                    GetPresignedObjectUrlArgs.builder()
                            .method(Method.PUT)
                            .bucket(bucket)
                            .object(objectKey)
                            .expiry(minioProperties.getPresignedUploadExpirySeconds())
                            .build()
            );
        } catch (Exception e) {
            throw new AppException(8001, "Cannot create upload URL");
        }
    }
    @Transactional
    public Integer attachFile(FileAttach attach, UUID currentUserId) {
        if (attach.fieldId() == null) {
            throw new AppException(7000, "File id is required");
        }

        if (attach.refId() == null) {
            throw new AppException(7001, "Reference id is required");
        }

        FileMetadata file = fileRepository.findForUpdate(attach.fieldId())
                .orElseThrow(() -> new AppException(7000, "File not found"));

        checkOwnerOrPermission(file, currentUserId);

        if (!referenceRepository.findByFile_IdAndIsDeletedFalse(file.getId()).isEmpty()) {
            throw new AppException(7003, "Typed business attachment cannot be changed by generic attach");
        }

        if (Boolean.TRUE.equals(file.getIsDeleted()) || file.getStatus() != FileStatus.ACTIVE) {
            throw new AppException(7009, "File is not available");
        }

        file.setRefId(attach.refId());
        fileRepository.save(file);

        return 1;
    }


    private String buildPublicUrl(String bucket, String objectKey) {
        String base = minioProperties.getPublicEndpoint();

        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }

        return base + "/" + bucket + "/" + objectKey;
    }


    @Transactional(dontRollbackOn = UploadCompletionException.class)
    public CompleteUploadResponse completeUpload(UUID fileId, UUID currentUserId) {
        FileMetadata file = fileRepository.findForUpdate(fileId)
                .orElseThrow(() -> new AppException(7000, "File not found"));

        checkOwnerOrPermission(file, currentUserId);

        if (Boolean.TRUE.equals(file.getIsDeleted())) {
            throw new AppException(7009, "File is not available");
        }

        if (file.getStatus() == FileStatus.ACTIVE) {
            return new CompleteUploadResponse(
                    file.getId(),
                    file.getVisibility(),
                    file.getPublicUrl()
            );
        }

        if (file.getStatus() != FileStatus.PENDING) {
            throw new AppException(7008, "File is not pending");
        }

        try {
            StatObjectResponse stat = minioClient.statObject(
                    StatObjectArgs.builder()
                            .bucket(file.getBucket())
                            .object(file.getObjectKey())
                            .build()
            );

            if (stat.size() != file.getSizeBytes()) {
                file.setStatus(FileStatus.FAILED);
                fileRepository.save(file);
                throw new UploadCompletionException(7010, "Uploaded file size does not match");
            }

            file.setEtag(stat.etag());
            file.setStatus(FileStatus.ACTIVE);
            fileRepository.save(file);

            return new CompleteUploadResponse(
                    file.getId(),
                    file.getVisibility(),
                    file.getPublicUrl()
            );

        } catch (UploadCompletionException e) {
            throw e;
        } catch (Exception e) {
            file.setStatus(FileStatus.FAILED);
            fileRepository.save(file);
            throw new UploadCompletionException(8002, "Cannot complete upload");
        }
    }

    public DownloadUrlResponse createDownloadUrl(UUID fileId, UUID currentUserId) {
        FileMetadata file = fileRepository.findById(fileId)
                .orElseThrow(() -> new AppException(7000, "File not found"));

        if (file.getIsDeleted() || file.getStatus() != FileStatus.ACTIVE) {
            throw new AppException(7009, "File is not available");
        }

        if (file.getVisibility() == FileVisibility.PUBLIC) {
            return new DownloadUrlResponse(
                    file.getPublicUrl(),
                    null,
                    FileVisibility.PUBLIC
            );
        }

        checkDownloadPermission(file, currentUserId);

        try {
            String url = minioClient.getPresignedObjectUrl(
                    GetPresignedObjectUrlArgs.builder()
                            .method(Method.GET)
                            .bucket(file.getBucket())
                            .object(file.getObjectKey())
                            .expiry(minioProperties.getPresignedDownloadExpirySeconds())
                            .build()
            );

            return new DownloadUrlResponse(
                    url,
                    minioProperties.getPresignedDownloadExpirySeconds(),
                    FileVisibility.PRIVATE
            );

        } catch (Exception e) {
            throw new AppException(8003, "Cannot create download URL");
        }
    }

    /** Thông tin file: chủ sở hữu, hoặc file công khai. */
    public FileInfoResponse getFile(UUID fileId, UUID currentUserId) {
        FileMetadata file = fileRepository.findById(fileId)
                .filter(found -> !Boolean.TRUE.equals(found.getIsDeleted()))
                .orElseThrow(() -> new AppException(7000, "File not found"));
        if (file.getVisibility() != FileVisibility.PUBLIC && !currentUserId.equals(file.getOwnerId())) {
            // Không tiết lộ file của người khác có tồn tại hay không.
            throw new AppException(7000, "File not found");
        }
        return FileInfoResponse.of(file);
    }

    /** File do người gọi sở hữu, mới nhất trước. */
    public FilePageResponse listOwnFiles(UUID currentUserId, UUID refId, FilePurpose purpose, FileStatus status,
                                         int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        var pageable = PageRequest.of(Math.max(page, 0), safeSize, Sort.by(Sort.Direction.DESC, "createdAt"));
        return FilePageResponse.of(fileRepository.searchOwned(currentUserId, refId, purpose, status, pageable)
                .map(FileInfoResponse::of));
    }

    /**
     * Xoá mềm file của chính người gọi và xoá object trên MinIO. File đã gắn vào chứng từ nghiệp vụ (file_references)
     * thì không xoá được ở đây.
     */
    public void deleteFile(UUID fileId, UUID currentUserId) {
        FileMetadata file = fileRepository.findForUpdate(fileId)
                .filter(found -> !Boolean.TRUE.equals(found.getIsDeleted()))
                .orElseThrow(() -> new AppException(7000, "File not found"));
        if (!currentUserId.equals(file.getOwnerId())) {
            throw new AppException(7000, "File not found");
        }
        if (!referenceRepository.findByFile_IdAndIsDeletedFalse(file.getId()).isEmpty()) {
            throw new AppException(7012, "File is attached to a business document and cannot be deleted");
        }
        file.setIsDeleted(true);
        file.setStatus(FileStatus.DELETED);
        fileRepository.save(file);
        try {
            minioClient.removeObject(RemoveObjectArgs.builder()
                    .bucket(file.getBucket())
                    .object(file.getObjectKey())
                    .build());
        } catch (Exception e) {
            // Metadata đã xoá nên không ai tải được nữa; object sót lại chỉ tốn dung lượng.
            log.warn("Cannot remove object of deleted file {}: {}", file.getId(), e.getClass().getSimpleName());
        }
    }

    private void validateUploadRequest(InitUploadRequest request) {
        if (request.sizeBytes() <= 0) {
            throw new AppException(7004,"File is empty");
        }

        if (request.sizeBytes() > 10 * 1024 * 1024) {
            throw new AppException(7005, "File too large");
        }

        Set<String> allowed = Set.of(
                "image/png",
                "image/jpeg",
                "image/webp",
                "application/pdf",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        );

        if (!allowed.contains(request.contentType())) {
            throw new AppException(7006, "Unsupported content type");
        }
    }


    private String buildObjectKey(
            FilePurpose purpose,
            UUID refId,
            UUID currentUserId,
            UUID fileId,
            String extension
    ) {
        String ext = extension == null ? "" : "." + extension;

        return switch (purpose) {
            case PRODUCT_IMAGE, ITEM_IMAGE -> {
                if (refId != null) {
                    yield "items/%s/%s%s".formatted(refId, fileId, ext);
                }

                yield "pending/items/%s/%s%s".formatted(currentUserId, fileId, ext);
            }

            case CATEGORY_IMAGE -> {
                if (refId != null) {
                    yield "categories/%s/%s%s".formatted(refId, fileId, ext);
                }

                yield "pending/categories/%s/%s%s".formatted(currentUserId, fileId, ext);
            }

            case PROMOTION_IMAGE, BANNER_IMAGE -> {
                yield "public-assets/%s/%s%s".formatted(purpose.name().toLowerCase(), fileId, ext);
            }

            case USER_AVATAR -> {
                yield "users/%s/avatar/%s%s".formatted(currentUserId, fileId, ext);
            }

            case USER_DOCUMENT -> {
                yield "users/%s/documents/%s%s".formatted(currentUserId, fileId, ext);
            }

            case PAYMENT_PROOF -> {
                yield "payments/%s/proofs/%s%s".formatted(refId, fileId, ext);
            }

            case INVOICE -> {
                yield "invoices/%s%s".formatted(fileId, ext);
            }

            case APPLICATION_FILE -> {
                yield "applications/%s/%s%s".formatted(currentUserId, fileId, ext);
            }
        };
    }


    private String extractExtension(String filename) {
        if (filename == null || !filename.contains(".")) {
            return null;
        }

        String ext = filename.substring(filename.lastIndexOf(".") + 1)
                .toLowerCase(Locale.ROOT);

        if (!ext.matches("[a-z0-9]{1,10}")) {
            throw new AppException(7003, "Invalid file extension");
        }

        return ext;
    }

    private void checkDownloadPermission(FileMetadata file, UUID userId) {
        if (file.getVisibility() == FileVisibility.PUBLIC) {
            return;
        }

        if (!file.getOwnerId().equals(userId)) {
            throw new AppException(7002, "Forbidden to access upload resource");
        }
    }

    private void checkOwnerOrPermission(FileMetadata file, UUID currentUserId) {
        if (file.getOwnerId() != null && !file.getOwnerId().equals(currentUserId)) {
            throw new AppException(7003, "Forbidden");
        }
    }
}
