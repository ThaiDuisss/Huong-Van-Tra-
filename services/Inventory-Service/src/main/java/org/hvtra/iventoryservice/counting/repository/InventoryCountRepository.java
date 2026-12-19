package org.hvtra.iventoryservice.counting.repository;

import org.hvtra.iventoryservice.counting.repository.projection.InventoryCountLineStats;
import org.hvtra.iventoryservice.domain.entity.counting.InventoryCount;
import org.hvtra.iventoryservice.domain.enums.InventoryCountStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface InventoryCountRepository
        extends JpaRepository<InventoryCount, UUID>,
                JpaSpecificationExecutor<InventoryCount> {

    Optional<InventoryCount> findByIdAndIsDeletedFalse(UUID id);

    /** Danh sách phiếu: nạp kèm phiếu điều chỉnh (ManyToOne) trong cùng câu truy vấn, vẫn phân trang an toàn. */
    @Override
    @EntityGraph(attributePaths = "adjustmentDocument")
    Page<InventoryCount> findAll(Specification<InventoryCount> spec, Pageable pageable);

    /** Tổng hợp tiến độ (tổng dòng / đã đếm / có chênh lệch) cho nhiều phiếu trong một câu truy vấn. */
    @Query("""
            SELECT l.inventoryCount.id AS countId,
                   COUNT(l) AS totalLines,
                   SUM(CASE WHEN l.countedQuantity IS NOT NULL THEN 1 ELSE 0 END) AS countedLines,
                   SUM(CASE WHEN l.varianceQuantity IS NOT NULL AND l.varianceQuantity <> 0 THEN 1 ELSE 0 END) AS varianceLines
            FROM InventoryCountLine l
            WHERE l.inventoryCount.id IN :countIds
            GROUP BY l.inventoryCount.id
            """)
    List<InventoryCountLineStats> summarizeLines(@Param("countIds") Collection<UUID> countIds);

    boolean existsByCountCode(String countCode);

    List<InventoryCount> findByBranchIdAndStatusInAndIsDeletedFalse(
            UUID branchId, Collection<InventoryCountStatus> statuses);
}
