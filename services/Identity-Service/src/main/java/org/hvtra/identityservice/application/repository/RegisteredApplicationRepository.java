package org.hvtra.identityservice.application.repository;

import org.hvtra.identityservice.application.entity.ApplicationStatus;
import org.hvtra.identityservice.application.entity.RegisteredApplication;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface RegisteredApplicationRepository extends JpaRepository<RegisteredApplication, UUID> {

    List<RegisteredApplication> findAllByOrderByCreatedAtDesc();

    /** Ứng viên cho màn chọn phân hệ; lọc theo role và loại ở tầng service. */
    List<RegisteredApplication> findAllByStatusAndShowInPortalTrue(ApplicationStatus status);

    /** Tính cả bản ghi đã xóa mềm: clientId đã dùng thì không cấp lại. */
    @Query(value = "SELECT COUNT(*) FROM registered_applications WHERE code = :code", nativeQuery = true)
    long countByCodeIncludingDeleted(@Param("code") String code);
}
