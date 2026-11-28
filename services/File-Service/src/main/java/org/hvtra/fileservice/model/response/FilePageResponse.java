package org.hvtra.fileservice.model.response;

import org.springframework.data.domain.Page;

import java.util.List;

public record FilePageResponse(
        List<FileInfoResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
    public static FilePageResponse of(Page<FileInfoResponse> page) {
        return new FilePageResponse(page.getContent(), page.getNumber(), page.getSize(), page.getTotalElements(),
                page.getTotalPages());
    }
}
