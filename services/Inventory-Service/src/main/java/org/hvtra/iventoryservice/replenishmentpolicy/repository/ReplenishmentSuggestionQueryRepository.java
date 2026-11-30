package org.hvtra.iventoryservice.replenishmentpolicy.repository;

import org.hvtra.iventoryservice.domain.entity.production.ProductionOrder;
import org.hvtra.iventoryservice.domain.enums.ProductionOrderStatus;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Các con số tổng hợp dùng để gợi ý số lượng bổ sung hàng. */
public interface ReplenishmentSuggestionQueryRepository extends Repository<ProductionOrder, UUID> {

    /**
     * Thành phẩm sắp làm ra từ lệnh sản xuất còn mở, theo mặt hàng tồn kho. Không tính lệnh làm cho đơn chờ hàng
     * (sourceOrderId): hàng đó được giữ riêng cho đơn, không bù vào tồn chung.
     */
    @Query("""
            select o.productVariant.id, coalesce(sum(o.plannedQuantity), 0)
            from ProductionOrder o
            where o.productVariant.id in :itemIds and o.isDeleted = false
              and o.sourceOrderId is null and o.status in :statuses
            group by o.productVariant.id
            """)
    List<Object[]> sumOpenProductionByItem(
            @Param("itemIds") Collection<UUID> itemIds,
            @Param("statuses") Collection<ProductionOrderStatus> statuses);

    /** Nguyên liệu các lệnh sản xuất còn mở cần mà chưa giữ chỗ (phần đã giữ đã bị trừ khỏi tồn khả dụng). */
    @Query("""
            select l.ingredient.id, coalesce(sum(l.requiredQuantity - l.reservedQuantity), 0)
            from ProductionOrderLine l
            where l.ingredient.id in :itemIds and l.isDeleted = false
              and l.productionOrder.isDeleted = false and l.productionOrder.status in :statuses
            group by l.ingredient.id
            """)
    List<Object[]> sumUnreservedMaterialNeedByItem(
            @Param("itemIds") Collection<UUID> itemIds,
            @Param("statuses") Collection<ProductionOrderStatus> statuses);
}
