package org.hvtra.iventoryservice.transaction.repository;

import org.hvtra.iventoryservice.domain.entity.transaction.InventoryTransaction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface InventoryTransactionRepository extends
        JpaRepository<InventoryTransaction, UUID>,
        JpaSpecificationExecutor<InventoryTransaction> {

    /**
     * Nạp transaction kèm lines, item và location cho 1 trang đã phân trang — tránh N+1 khi map lines từng transaction.
     */
    @Query("""
            select distinct t from InventoryTransaction t
            left join fetch t.lines l
            left join fetch l.inventoryItem
            left join fetch l.location
            where t.id in :ids
            """)
    List<InventoryTransaction> findAllWithLinesByIdIn(@Param("ids") Collection<UUID> ids);

    @Query("""
            select distinct t from InventoryTransaction t
            left join fetch t.lines l
            left join fetch l.inventoryItem
            left join fetch l.location
            where t.id = :id
            """)
    Optional<InventoryTransaction> findByIdWithLines(@Param("id") UUID id);

    /** Mã giao dịch là duy nhất, dùng để chặn ghi trùng khi một đơn bán được xử lý lại. */
    boolean existsByTransactionCode(String transactionCode);

    @Query("""
            select -sum(l.quantity) from InventoryTransaction t join t.lines l
            where t.transactionCode = :code and t.referenceId = :orderRef
              and t.referenceType = org.hvtra.iventoryservice.domain.enums.InventoryReferenceType.ORDER
              and t.type = org.hvtra.iventoryservice.domain.enums.InventoryTransactionType.SALE_OUT
              and l.inventoryItem.itemType = org.hvtra.iventoryservice.domain.enums.InventoryItemType.PRODUCT_VARIANT
              and l.inventoryItem.referenceId = :variantId and l.quantity < 0
              and t.isDeleted = false and l.isDeleted = false
            """)
    BigDecimal soldQuantity(@Param("code") String code, @Param("orderRef") String orderRef,
                            @Param("variantId") UUID variantId);
}
