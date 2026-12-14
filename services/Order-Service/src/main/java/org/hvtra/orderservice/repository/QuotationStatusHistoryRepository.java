package org.hvtra.orderservice.repository;

import org.hvtra.orderservice.domain.entity.QuotationStatusHistory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface QuotationStatusHistoryRepository extends JpaRepository<QuotationStatusHistory, UUID> {

    List<QuotationStatusHistory> findByQuotationIdAndIsDeletedFalseOrderByChangedAtAsc(UUID quotationId);
}
