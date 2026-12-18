package org.hvtra.iventoryservice.domain.entity.production;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hvtra.commonservice.common_core.domain.entity.BaseEntity;
import org.hvtra.iventoryservice.domain.entity.InventoryReservationBatchAllocation;

import java.math.BigDecimal;

/**
 * Bảng này chỉ sử dụng khi tạo yêu cầu sản xuất mà tận dụng số nguyên liệu bị khóa từ việc bán hàng
 * Khi từ chối hoặc hủy lệnh, dùng liên kết này để trả đúng phần đã lấy cho từng
 * đơn hàng còn hiệu lực. Khi duyệt, giữ liên kết để truy vết nguồn nguyên liệu.
 */
@Entity
@Table(name = "production_order_reservation_allocations",
        uniqueConstraints = @UniqueConstraint(name = "uq_prod_res_alloc",
                columnNames = {"production_order_batch_allocation_id", "inventory_reservation_batch_allocation_id"}),
        indexes = @Index(name = "idx_prod_res_source", columnList = "inventory_reservation_batch_allocation_id"))
@Getter
@Setter
public class ProductionOrderReservationAllocation extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "production_order_batch_allocation_id", nullable = false)
    private ProductionOrderBatchAllocation productionAllocation;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "inventory_reservation_batch_allocation_id", nullable = false)
    private InventoryReservationBatchAllocation reservationAllocation;

    @Column(nullable = false, precision = 18, scale = 4)
    private BigDecimal quantity;
}
