package org.hvtra.orderservice.repository;

import jakarta.persistence.LockModeType;
import org.hvtra.orderservice.domain.entity.Quotation;
import org.hvtra.orderservice.domain.enums.QuotationStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface QuotationRepository extends JpaRepository<Quotation, UUID>, JpaSpecificationExecutor<Quotation> {

    Optional<Quotation> findByIdAndIsDeletedFalse(UUID id);

    /** Khoá dòng báo giá khi đổi trạng thái, để hai lần bấm "Khách đồng ý" không tạo hai đơn. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select q from Quotation q where q.id = :id and q.isDeleted = false")
    Optional<Quotation> findForUpdate(@Param("id") UUID id);

    Optional<Quotation> findByOrderIdAndIsDeletedFalse(UUID orderId);

    boolean existsByQuotationCode(String quotationCode);

    @Query("select q.id from Quotation q where q.status = :status and q.validUntil < :today and q.isDeleted = false")
    List<UUID> findIdsByStatusAndValidUntilBefore(@Param("status") QuotationStatus status,
                                                   @Param("today") LocalDate today);
}
