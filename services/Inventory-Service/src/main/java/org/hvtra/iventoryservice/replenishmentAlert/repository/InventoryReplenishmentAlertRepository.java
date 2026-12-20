package org.hvtra.iventoryservice.replenishmentAlert.repository;

import jakarta.persistence.LockModeType;
import org.hvtra.iventoryservice.domain.entity.InventoryReplenishmentAlert;
import org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface InventoryReplenishmentAlertRepository
        extends JpaRepository<InventoryReplenishmentAlert, UUID>, JpaSpecificationExecutor<InventoryReplenishmentAlert> {

    @Override
    @EntityGraph(attributePaths = {"inventoryItem", "location"})
    Page<InventoryReplenishmentAlert> findAll(Specification<InventoryReplenishmentAlert> spec, Pageable pageable);

    @Query("""
            select a from InventoryReplenishmentAlert a
            where a.inventoryItem.id = :itemId
              and a.location.id = :locationId
              and a.status in :statuses
              and a.isDeleted = false
            """)
    List<InventoryReplenishmentAlert> findByItemAndLocationAndStatusIn(
            @Param("itemId") UUID itemId,
            @Param("locationId") UUID locationId,
            @Param("statuses") Collection<InventoryReplenishmentAlertStatus> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select a from InventoryReplenishmentAlert a
            where a.inventoryItem.id in :itemIds
              and a.location.type = org.hvtra.iventoryservice.domain.enums.InventoryLocationType.SHELF
              and a.alertType = org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertType.LOW_STOCK
              and a.isDeleted = false
            order by a.openedAt desc, a.id
            """)
    List<InventoryReplenishmentAlert> findShelfAlertsByItemIdsForUpdate(@Param("itemIds") Collection<UUID> itemIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select a from InventoryReplenishmentAlert a
            where a.inventoryItem.id in :itemIds
              and a.location.id in :locationIds
              and a.status in :statuses
              and a.isDeleted = false
            order by a.id
            """)
    List<InventoryReplenishmentAlert> findByItemsAndLocationsAndStatusInForUpdate(
            @Param("itemIds") Collection<UUID> itemIds,
            @Param("locationIds") Collection<UUID> locationIds,
            @Param("statuses") Collection<InventoryReplenishmentAlertStatus> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select a from InventoryReplenishmentAlert a
            where a.inventoryItem.id = :itemId
              and a.location.id = :locationId
              and a.status in :statuses
              and a.isDeleted = false
            """)
    List<InventoryReplenishmentAlert> findByItemAndLocationAndStatusInForUpdate(
            @Param("itemId") UUID itemId,
            @Param("locationId") UUID locationId,
            @Param("statuses") Collection<InventoryReplenishmentAlertStatus> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select a from InventoryReplenishmentAlert a
            where a.inventoryItem.id = :itemId
              and a.location.id = :locationId
              and a.isDeleted = false
              and a.alertType = :alertType
            order by a.openedAt desc
            """)
    List<InventoryReplenishmentAlert> findByItemAndLocationAndAlertTypeForUpdate(
            @Param("itemId") UUID itemId,
            @Param("locationId") UUID locationId,
            @Param("alertType") InventoryReplenishmentAlertType alertType);

    @Query("""
            select (count(a) > 0) from InventoryReplenishmentAlert a
            where a.inventoryItem.id = :itemId and a.location.id = :locationId
              and a.isDeleted = false
              and a.alertType = org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertType.PRODUCTION_REQUIRED
              and a.status in (org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertStatus.OPEN,
                               org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertStatus.ACKNOWLEDGED,
                               org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertStatus.ORDERED)
            """)
    boolean existsOpenProductionAlert(@Param("itemId") UUID itemId, @Param("locationId") UUID locationId);

    /** Đã có cảnh báo còn mở thuộc một trong các loại cho mặt hàng tại vị trí này chưa (tránh tạo trùng). */
    @Query("""
            select (count(a) > 0) from InventoryReplenishmentAlert a
            where a.inventoryItem.id = :itemId and a.location.id = :locationId
              and a.isDeleted = false
              and a.alertType in :types
              and a.status in (org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertStatus.OPEN,
                               org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertStatus.ACKNOWLEDGED,
                               org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertStatus.ORDERED)
            """)
    boolean existsOpenAlert(@Param("itemId") UUID itemId, @Param("locationId") UUID locationId,
            @Param("types") Collection<InventoryReplenishmentAlertType> types);
}
