package org.hvtra.iventoryservice.transaction.repository;

import org.hvtra.iventoryservice.domain.entity.transaction.InventoryTransactionLine;
import org.hvtra.iventoryservice.transaction.repository.projection.BatchMovementEntry;
import org.hvtra.iventoryservice.transaction.repository.projection.ItemMovementEntry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface InventoryTransactionLineRepository extends JpaRepository<InventoryTransactionLine, UUID> {

    @Query("""
            select coalesce(sum(line.quantity), 0)
            from InventoryTransactionLine line
            where line.inventoryItem.id = :inventoryItemId
              and line.location.id = :locationId
              and line.transaction.createdAt > :snapshotAt
            """)
    BigDecimal sumMovementAfterSnapshot(
            @Param("inventoryItemId") UUID inventoryItemId,
            @Param("locationId") UUID locationId,
            @Param("snapshotAt") Instant snapshotAt);

    @Query("""
            select coalesce(sum(allocation.quantity), 0)
            from InventoryTransactionBatchAllocation allocation
            where allocation.inventoryBatch.id = :batchId
              and allocation.transactionLine.location.id = :locationId
              and allocation.transactionLine.transaction.createdAt > :snapshotAt
            """)
    BigDecimal sumBatchMovementAfterSnapshot(
            @Param("batchId") UUID batchId,
            @Param("locationId") UUID locationId,
            @Param("snapshotAt") Instant snapshotAt);

    /** Biến động sau mốc snapshot của nhiều mặt hàng × vị trí, trong một câu truy vấn (đối chiếu kiểm kê). */
    @Query("""
            select line.inventoryItem.id as inventoryItemId,
                   line.location.id as locationId,
                   line.transaction.createdAt as occurredAt,
                   line.quantity as quantity
            from InventoryTransactionLine line
            where line.inventoryItem.id in :inventoryItemIds
              and line.location.id in :locationIds
              and line.transaction.createdAt > :snapshotAt
            """)
    List<ItemMovementEntry> findItemMovementsAfterSnapshot(
            @Param("inventoryItemIds") Collection<UUID> inventoryItemIds,
            @Param("locationIds") Collection<UUID> locationIds,
            @Param("snapshotAt") Instant snapshotAt);

    /** Biến động theo lô sau mốc snapshot của nhiều lô × vị trí, trong một câu truy vấn (đối chiếu kiểm kê). */
    @Query("""
            select allocation.inventoryBatch.id as batchId,
                   allocation.transactionLine.location.id as locationId,
                   allocation.transactionLine.transaction.createdAt as occurredAt,
                   allocation.quantity as quantity
            from InventoryTransactionBatchAllocation allocation
            where allocation.inventoryBatch.id in :batchIds
              and allocation.transactionLine.location.id in :locationIds
              and allocation.transactionLine.transaction.createdAt > :snapshotAt
            """)
    List<BatchMovementEntry> findBatchMovementsAfterSnapshot(
            @Param("batchIds") Collection<UUID> batchIds,
            @Param("locationIds") Collection<UUID> locationIds,
            @Param("snapshotAt") Instant snapshotAt);
}
