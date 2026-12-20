package org.hvtra.iventoryservice.production.repository;

import org.hvtra.iventoryservice.domain.entity.production.ProductionOrderReservationAllocation;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrder;
import jakarta.persistence.LockModeType;
import org.hvtra.iventoryservice.domain.entity.InventoryReservationBatchAllocation;
import org.hvtra.iventoryservice.domain.enums.ProductionOrderStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ProductionOrderRepository
        extends JpaRepository<ProductionOrder, UUID>, JpaSpecificationExecutor<ProductionOrder> {

    @Override
    @EntityGraph(attributePaths = {"productVariant"})
    Page<ProductionOrder> findAll(Specification<ProductionOrder> spec, Pageable pageable);

    interface StatusCount {
        ProductionOrderStatus getStatus();
        long getTotal();
    }

    @Query("""
            SELECT o.status AS status, COUNT(o) AS total
            FROM ProductionOrder o
            WHERE o.isDeleted = false AND (:seeAll = true OR o.createdBy = :createdBy)
            GROUP BY o.status
            """)
    List<StatusCount> findStatusCounts(@Param("seeAll") boolean seeAll, @Param("createdBy") UUID createdBy);

    boolean existsByOrderCode(String orderCode);

    /**
     * Chỉ fetch "lines" (1 bag) kèm productVariant và lines.ingredient (đều là ManyToOne).
     * KHÔNG fetch kèm "lines.allocations" ở đây — join 2 collection dạng
     * List (bag) cùng lúc bị Hibernate ném MultipleBagFetchException. "allocations" của từng dòng vẫn
     * lazy-load bình thường khi cần (đã có @BatchSize trên ProductionOrderLine.allocations để Hibernate
     * gộp nhiều lần lazy-load đó thành 1 câu "IN (...)" thay vì N query riêng lẻ).
     */
    @Query("""
            SELECT DISTINCT o FROM ProductionOrder o
            JOIN FETCH o.productVariant
            LEFT JOIN FETCH o.lines l
            LEFT JOIN FETCH l.ingredient
            WHERE o.id = :id AND o.isDeleted = false
            """)
    Optional<ProductionOrder> findByIdWithLines(@Param("id") UUID id);

    Optional<ProductionOrder> findByIdAndIsDeletedFalse(UUID id);

    @Query("""
            SELECT o FROM ProductionOrder o
            WHERE o.productVariant.id IN :itemIds AND o.isDeleted = false AND o.status IN :statuses
            ORDER BY o.createdAt ASC
            """)
    List<ProductionOrder> findByProductVariantIdInAndStatusIn(
            @Param("itemIds") Collection<UUID> itemIds,
            @Param("statuses") Collection<ProductionOrderStatus> statuses);

    /**
     * Khóa dòng lệnh sản xuất trước khi giữ chỗ / nhả / tiêu thụ nguyên liệu để hai luồng song song (gửi duyệt,
     * "Kiểm tra hàng", nhập kho nguyên liệu, hủy) không cùng giữ chỗ hoặc bỏ sót phần đã giữ.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM ProductionOrder o WHERE o.id = :id")
    Optional<ProductionOrder> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Lệnh sản xuất theo đơn chờ hàng (sourceOrderId khác null) còn chờ nguyên liệu và có dùng một trong các
     * nguyên liệu vừa nhập, lệnh tạo trước xếp trước.
     */
    @Query("""
            SELECT o.id FROM ProductionOrder o
            WHERE o.isDeleted = false AND o.sourceOrderId IS NOT NULL AND o.status IN :statuses
              AND o.locationId = :locationId
              AND EXISTS (SELECT 1 FROM ProductionOrderLine l
                          WHERE l.productionOrder = o AND l.ingredient.id IN :ingredientIds)
            ORDER BY o.createdAt ASC, o.id ASC
            """)
    List<UUID> findSourceOrderIdsUsingIngredients(
            @Param("locationId") UUID locationId,
            @Param("statuses") Collection<ProductionOrderStatus> statuses,
            @Param("ingredientIds") Collection<UUID> ingredientIds);

    @Query("""
            SELECT o.productVariant.referenceId, SUM(o.plannedQuantity)
            FROM ProductionOrder o
            WHERE o.sourceOrderId = :orderId AND o.isDeleted = false
              AND o.status = org.hvtra.iventoryservice.domain.enums.ProductionOrderStatus.APPROVED
            GROUP BY o.productVariant.referenceId
            """)
    List<Object[]> findApprovedOutputBySourceOrderId(@Param("orderId") UUID orderId);

    /** Lệnh đã duyệt trong kỳ kèm dòng nguyên liệu — dùng cho báo cáo sản xuất. */
    @Query("""
            SELECT DISTINCT o FROM ProductionOrder o
            JOIN FETCH o.productVariant
            LEFT JOIN FETCH o.lines l
            LEFT JOIN FETCH l.ingredient
            WHERE o.isDeleted = false
              AND o.status = org.hvtra.iventoryservice.domain.enums.ProductionOrderStatus.APPROVED
              AND o.approvedAt >= :from AND o.approvedAt < :to
            """)
    List<ProductionOrder> findApprovedWithLinesBetween(@Param("from") Instant from, @Param("to") Instant to);

    @Query("""
            SELECT DISTINCT o FROM ProductionOrder o
            LEFT JOIN FETCH o.lines l
            LEFT JOIN FETCH l.ingredient
            WHERE o.isDeleted = false AND o.status IN :statuses
            """)
    List<ProductionOrder> findWithLinesByStatusIn(@Param("statuses") Collection<ProductionOrderStatus> statuses);

    @Query("""
            SELECT a FROM InventoryReservationBatchAllocation a
            JOIN FETCH a.reservation r
            WHERE a.inventoryBatch.id IN :batchIds
              AND a.status = org.hvtra.iventoryservice.domain.enums.ReservationStatus.RESERVED
              AND r.status = org.hvtra.iventoryservice.domain.enums.ReservationStatus.RESERVED
              AND r.reservationType = org.hvtra.iventoryservice.domain.enums.ReservationType.MATERIAL
              AND a.isDeleted = false AND r.isDeleted = false
              AND r.referenceType = org.hvtra.iventoryservice.domain.enums.ReservationReferenceType.SALE
              AND r.releasedByOrder = false
            ORDER BY r.createdAt, r.id, a.id
            """)
    List<InventoryReservationBatchAllocation> findReservedSalesMaterialsByBatchIds(
            @Param("batchIds") List<UUID> batchIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT a FROM InventoryReservationBatchAllocation a
            JOIN FETCH a.reservation r
            WHERE a.inventoryBatch.id IN :batchIds
              AND a.status = org.hvtra.iventoryservice.domain.enums.ReservationStatus.RESERVED
              AND r.status = org.hvtra.iventoryservice.domain.enums.ReservationStatus.RESERVED
              AND r.reservationType = org.hvtra.iventoryservice.domain.enums.ReservationType.MATERIAL
              AND a.isDeleted = false AND r.isDeleted = false
              AND r.referenceType = org.hvtra.iventoryservice.domain.enums.ReservationReferenceType.SALE
              AND r.releasedByOrder = false
            ORDER BY r.createdAt, r.id, a.id
            """)
    List<InventoryReservationBatchAllocation> findReservedSalesMaterialsByBatchIdsForUpdate(
            @Param("batchIds") List<UUID> batchIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT link FROM ProductionOrderReservationAllocation link
            JOIN FETCH link.reservationAllocation a
            JOIN FETCH a.reservation r
            WHERE link.productionAllocation.id IN :allocationIds AND link.isDeleted = false
              AND a.isDeleted = false AND r.isDeleted = false AND r.releasedByOrder = false
              AND r.reservationType = org.hvtra.iventoryservice.domain.enums.ReservationType.MATERIAL
              AND r.referenceType = org.hvtra.iventoryservice.domain.enums.ReservationReferenceType.SALE
              AND NOT EXISTS (SELECT newer.id FROM InventoryReservation newer
                              WHERE newer.orderId = r.orderId AND newer.reservationType = r.reservationType
                                AND newer.processingAttempt > r.processingAttempt)
            ORDER BY r.id, a.id, link.id
            """)
    List<ProductionOrderReservationAllocation> findRestorableAllocationsByProductionAllocationIdsForUpdate(
            @Param("allocationIds") List<UUID> allocationIds);
}
