package org.hvtra.fileservice.model.response;

import org.hvtra.fileservice.model.entity.FileMetadata;
import org.hvtra.fileservice.model.enums.FilePurpose;
import org.hvtra.fileservice.model.enums.FileStatus;
import org.hvtra.fileservice.model.enums.FileVisibility;

import java.time.Instant;
import java.util.UUID;

/** Thông tin một file (không gồm bucket / objectKey nội bộ). */
public record FileInfoResponse(
        UUID fileId,
        String originalFilename,
        String contentType,
        Long sizeBytes,
        FilePurpose purpose,
        FileVisibility visibility,
        FileStatus status,
        UUID refId,
        String ownerType,
        String publicUrl,
        Instant createdAt,
        Instant updatedAt
) {
    public static FileInfoResponse of(FileMetadata file) {
        return new FileInfoResponse(file.getId(), file.getOriginalFilename(), file.getContentType(), file.getSizeBytes(),
                file.getPurpose(), file.getVisibility(), file.getStatus(), file.getRefId(), file.getOwnerType(),
                file.getPublicUrl(), file.getCreatedAt(), file.getUpdatedAt());
    }
}
