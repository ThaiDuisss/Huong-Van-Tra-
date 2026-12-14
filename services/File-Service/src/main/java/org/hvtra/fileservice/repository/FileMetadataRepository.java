package org.hvtra.fileservice.repository;

import jakarta.persistence.LockModeType;
import org.hvtra.fileservice.model.entity.FileMetadata;
import org.hvtra.fileservice.model.enums.FilePurpose;
import org.hvtra.fileservice.model.enums.FileStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface FileMetadataRepository extends JpaRepository<FileMetadata, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from FileMetadata f where f.id = :id")
    Optional<FileMetadata> findForUpdate(@Param("id") UUID id);
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        update FileMetadata f
        set f.refId = :refId
        where f.id = :fileId
    """)
    int updateReferenceId(@Param("refId") UUID refId,
                          @Param("fileId") UUID fileId);

    /** File của một chủ sở hữu (chưa xoá), lọc tuỳ chọn theo refId, mục đích, trạng thái. */
    @Query("""
        select f from FileMetadata f
        where f.ownerId = :ownerId and f.isDeleted = false
          and (:refId is null or f.refId = :refId)
          and (:purpose is null or f.purpose = :purpose)
          and (:status is null or f.status = :status)
    """)
    Page<FileMetadata> searchOwned(@Param("ownerId") UUID ownerId,
                                   @Param("refId") UUID refId,
                                   @Param("purpose") FilePurpose purpose,
                                   @Param("status") FileStatus status,
                                   Pageable pageable);
}
