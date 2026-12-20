package org.hvtra.iventoryservice.reservation.repository;

import jakarta.persistence.LockModeType;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryReservation;
import org.hvtra.iventoryservice.domain.enums.ReservationStatus;
import org.hvtra.iventoryservice.domain.enums.ReservationType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface InventoryReservationRepository extends JpaRepository<InventoryReservation, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select distinct r from InventoryReservation r join r.batchAllocations a "
            + "where a.inventoryBatch.id = :batchId and r.location.id = :locationId and a.status = :status "
            + "and r.status = :status and r.isDeleted = false order by r.id")
    List<InventoryReservation> findReservedForBatchForUpdate(
            @Param("batchId") UUID batchId, @Param("locationId") UUID locationId,
            @Param("status") ReservationStatus status);

    // SaleFulfillmentService creates one aggregate claim per variant/ingredient, without an order line.
    String SALE_PLAN_SCOPE = """
            where r.orderId = :orderId and r.productVariantId = :variantId
              and r.orderItemId is null and r.ingredientId is not null
              and r.referenceType = org.hvtra.iventoryservice.domain.enums.ReservationReferenceType.SALE
              and ((legacy is null
                    and material.itemType = org.hvtra.iventoryservice.domain.enums.InventoryItemType.INGREDIENT
                    and material.isDeleted = false and material.referenceId = r.ingredientId)
                or (material is null
                    and legacy.itemType = org.hvtra.iventoryservice.domain.enums.InventoryItemType.INGREDIENT
                    and legacy.isDeleted = false and legacy.referenceId = r.ingredientId))
              and r.reservationType = org.hvtra.iventoryservice.domain.enums.ReservationType.MATERIAL
              and r.status = org.hvtra.iventoryservice.domain.enums.ReservationStatus.RESERVED
              and r.isDeleted = false
            """;

    String SALE_PLAN_JOINS = " left join r.inventoryItemIngredient material left join r.inventoryItemProduct legacy ";

    @Query("select distinct a.inventoryBatch.id from InventoryReservation r " + SALE_PLAN_JOINS + " join r.batchAllocations a "
            + SALE_PLAN_SCOPE + " order by a.inventoryBatch.id asc")
    List<UUID> findSalePlanBatchIds(@Param("orderId") UUID orderId, @Param("variantId") UUID variantId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from InventoryReservation r " + SALE_PLAN_JOINS + SALE_PLAN_SCOPE + " order by r.id")
    List<InventoryReservation> findSalePlansForUpdate(@Param("orderId") UUID orderId, @Param("variantId") UUID variantId);

    @Query("select r.inventoryItemIngredient.id, coalesce(sum(r.quantity), 0) from InventoryReservation r "
            + "where r.orderId in :keys and r.inventoryItemIngredient.id in :itemIds "
            + "and r.location.id = :locationId and r.reservationType = :type and r.status = :status "
            + "and r.isDeleted = false group by r.inventoryItemIngredient.id")
    List<Object[]> sumReservedMaterialsByKeysAndItemsAtLocation(
            @Param("keys") List<UUID> keys, @Param("itemIds") List<UUID> itemIds,
            @Param("locationId") UUID locationId, @Param("type") ReservationType type,
            @Param("status") ReservationStatus status);
    Optional<InventoryReservation> findByOrderIdAndProductVariantIdAndLocationId(
            UUID orderId,
            UUID productVariantId,
            UUID locationId);

    List<InventoryReservation> findByOrderIdAndStatus(UUID orderId, ReservationStatus status);

    @Query("""
            SELECT r.inventoryItemIngredient.id, COALESCE(SUM(r.quantityPending), 0) FROM InventoryReservation r
            WHERE r.location.id = :locationId AND r.isDeleted = false AND r.releasedByOrder = false
              AND r.reservationType = org.hvtra.iventoryservice.domain.enums.ReservationType.MATERIAL
              AND r.referenceType IN (org.hvtra.iventoryservice.domain.enums.ReservationReferenceType.SALE,
                                      org.hvtra.iventoryservice.domain.enums.ReservationReferenceType.PRODUCTION_ORDER)
              AND r.status = org.hvtra.iventoryservice.domain.enums.ReservationStatus.RESERVED
              AND r.quantityPending > 0
            GROUP BY r.inventoryItemIngredient.id
            """)
    List<Object[]> sumPendingSaleMaterialsByLocation(@Param("locationId") UUID locationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT r FROM InventoryReservation r LEFT JOIN FETCH r.batchAllocations
            WHERE r.location.id = :locationId AND r.inventoryItemIngredient.id IN :itemIds
              AND r.isDeleted = false AND r.releasedByOrder = false
              AND r.reservationType = org.hvtra.iventoryservice.domain.enums.ReservationType.MATERIAL
              AND r.referenceType = org.hvtra.iventoryservice.domain.enums.ReservationReferenceType.SALE
              AND r.status = org.hvtra.iventoryservice.domain.enums.ReservationStatus.RESERVED
              AND r.quantityPending > 0
            ORDER BY r.createdAt, r.id
            """)
    List<InventoryReservation> findPendingSaleMaterialsForUpdate(
            @Param("itemIds") Collection<UUID> itemIds, @Param("locationId") UUID locationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT r FROM InventoryReservation r
            WHERE r.orderId = :orderId AND r.isDeleted = false AND r.releasedByOrder = false
              AND r.reservationType = org.hvtra.iventoryservice.domain.enums.ReservationType.MATERIAL
              AND r.referenceType = org.hvtra.iventoryservice.domain.enums.ReservationReferenceType.SALE
              AND r.status IN :statuses
            ORDER BY r.id
            """)
    List<InventoryReservation> findSaleMaterialsByOrderIdForUpdate(
            @Param("orderId") UUID orderId, @Param("statuses") List<ReservationStatus> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from InventoryReservation r where r.orderId = :orderId "
            + "and r.reservationType = :reservationType and r.status = :status and r.isDeleted = false order by r.id")
    List<InventoryReservation> findByOrderIdAndReservationTypeAndStatus(
            UUID orderId,
            ReservationType reservationType,
            ReservationStatus status);

    /** Tổng thành phẩm đang giữ riêng cho một đơn (vd hàng sản xuất cho đơn chờ hàng). */
    @Query("""
            select coalesce(sum(r.quantity), 0) from InventoryReservation r
            where r.orderId = :orderId
              and r.inventoryItemProduct.id = :itemId
              and r.reservationType = :type and r.status = :status and r.isDeleted = false
            """)
    BigDecimal sumOrderQuantity(
            @Param("orderId") UUID orderId, @Param("itemId") UUID itemId,
            @Param("type") ReservationType type, @Param("status") ReservationStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from InventoryReservation r where r.orderId = :orderId "
            + "and r.status = :status and r.isDeleted = false order by r.id")
    List<InventoryReservation> findOrderClaimsForUpdate(@Param("orderId") UUID orderId,
                                                      @Param("status") ReservationStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from InventoryReservation r where r.orderId = :orderId "
            + "and r.productVariantId = :variantId and r.location.id = :locationId "
            + "and r.reservationType = org.hvtra.iventoryservice.domain.enums.ReservationType.PRODUCT_VARIANT "
            + "and r.isDeleted = false order by r.id")
    List<InventoryReservation> findProductScopeForUpdate(@Param("orderId") UUID orderId,
                                                       @Param("variantId") UUID variantId,
                                                       @Param("locationId") UUID locationId);

    List<InventoryReservation> findByStatusAndExpiresAtBefore(ReservationStatus status, Instant expiresAt);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<InventoryReservation> findByReservationTypeAndStatusAndExpiresAtBeforeAndIsDeletedFalseOrderById(
            ReservationType reservationType, ReservationStatus status, Instant expiresAt);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select r from InventoryReservation r
            where (r.inventoryItemProduct = :item
                or (r.inventoryItemProduct is null and r.inventoryItemIngredient = :item))
              and r.location.id = :locationId
              and r.reservationType = :type and r.status = :status and r.isDeleted = false
            order by r.id
            """)
    List<InventoryReservation> findActiveProductClaimsForUpdate(
            @Param("item") InventoryItem item, @Param("locationId") UUID locationId,
            @Param("type") ReservationType type, @Param("status") ReservationStatus status);

    /** Nguyên liệu đang giữ chỗ cho việc sản xuất bù một mặt hàng (sinh ra khi bán), cũ nhất trước. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select r from InventoryReservation r
            left join r.inventoryItemIngredient material
            left join r.inventoryItemProduct legacy
            where r.productVariantId = :productVariantId
              and ((material.id = :inventoryItemId
                    and material.itemType = org.hvtra.iventoryservice.domain.enums.InventoryItemType.INGREDIENT
                    and material.isDeleted = false)
                or (material is null and legacy.id = :inventoryItemId
                    and legacy.itemType = org.hvtra.iventoryservice.domain.enums.InventoryItemType.INGREDIENT
                    and legacy.isDeleted = false))
              and r.reservationType = :reservationType
              and r.reservationType = org.hvtra.iventoryservice.domain.enums.ReservationType.MATERIAL
              and r.referenceType = org.hvtra.iventoryservice.domain.enums.ReservationReferenceType.SALE
              and r.status = :status
              and r.status = org.hvtra.iventoryservice.domain.enums.ReservationStatus.RESERVED
              and r.isDeleted = false
            order by r.createdAt asc, r.id asc
            """)
    List<InventoryReservation> findByProductVariantIdAndInventoryItem_IdAndReservationTypeAndStatusOrderByCreatedAtAsc(
            @Param("productVariantId") UUID productVariantId,
            @Param("inventoryItemId") UUID inventoryItemId,
            @Param("reservationType") ReservationType reservationType,
            @Param("status") ReservationStatus status);

    /** Tổng số lượng nguyên liệu đang giữ chỗ (chỉ đọc, không khóa dòng để dùng trong transaction readOnly). */
    @Query("""
            select coalesce(sum(r.quantity), 0) from InventoryReservation r
            left join r.inventoryItemIngredient material
            left join r.inventoryItemProduct legacy
            where r.productVariantId = :productVariantId
              and ((material.id = :inventoryItemId
                    and material.itemType = org.hvtra.iventoryservice.domain.enums.InventoryItemType.INGREDIENT
                    and material.isDeleted = false)
                or (material is null and legacy.id = :inventoryItemId
                    and legacy.itemType = org.hvtra.iventoryservice.domain.enums.InventoryItemType.INGREDIENT
                    and legacy.isDeleted = false))
              and r.reservationType = org.hvtra.iventoryservice.domain.enums.ReservationType.MATERIAL
              and r.referenceType = org.hvtra.iventoryservice.domain.enums.ReservationReferenceType.SALE
              and r.status = org.hvtra.iventoryservice.domain.enums.ReservationStatus.RESERVED
              and r.isDeleted = false
            """)
    BigDecimal sumReservedMaterialQuantityForVariant(
            @Param("productVariantId") UUID productVariantId,
            @Param("inventoryItemId") UUID inventoryItemId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT r FROM InventoryReservation r
            WHERE r.orderId = :orderId AND r.productVariantId = :productVariantId AND r.location.id = :locationId
              AND r.reservationType = org.hvtra.iventoryservice.domain.enums.ReservationType.MATERIAL
              AND r.referenceType = org.hvtra.iventoryservice.domain.enums.ReservationReferenceType.PRODUCTION_ORDER
              AND r.status = org.hvtra.iventoryservice.domain.enums.ReservationStatus.RESERVED
              AND r.isDeleted = false
              AND r.releasedByOrder = false
            ORDER BY r.id
            """)
    List<InventoryReservation> findProductionMaterialsByOrderIdAndProductVariantIdAndLocationIdForUpdate(
            @Param("orderId") UUID orderId, @Param("productVariantId") UUID productVariantId,
            @Param("locationId") UUID locationId);
}
