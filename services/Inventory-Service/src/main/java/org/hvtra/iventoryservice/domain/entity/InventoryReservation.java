package org.hvtra.iventoryservice.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hvtra.commonservice.common_core.domain.entity.BaseEntity;
import org.hvtra.iventoryservice.domain.enums.ReservationStatus;
import org.hvtra.iventoryservice.domain.enums.ReservationReferenceType;
import org.hvtra.iventoryservice.domain.enums.ReservationType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(
        name = "inventory_reservations",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_inventory_reservation_scope",
                columnNames = {"order_id", "product_variant_id", "inventory_item_product_id", "inventory_item_ingredient_id", "location_id", "reservation_type", "processing_attempt"}
        )
)
@Getter
@Setter
public class InventoryReservation extends BaseEntity {

    @Column(name = "order_id", nullable = false, columnDefinition = "BINARY(16)")
    private UUID orderId;

    @Column(name = "product_variant_id", nullable = false, columnDefinition = "BINARY(16)")
    private UUID productVariantId;

    @Column(name = "order_item_id", columnDefinition = "BINARY(16)")
    private UUID orderItemId;

    @Column(name = "ingredient_id", columnDefinition = "BINARY(16)")
    private UUID ingredientId;

    @Enumerated(EnumType.STRING)
    @Column(name = "reservation_type", nullable = false, length = 50)
    private ReservationType reservationType = ReservationType.PRODUCT_VARIANT;

    @Enumerated(EnumType.STRING)
    @Column(name = "reference_type", nullable = false, length = 50)
    private ReservationReferenceType referenceType;

    // Đơn đã nhả nguyên liệu thì không nhận lại phần đang chuyển cho lệnh sản xuất.
    @Column(name = "released_by_order", nullable = false)
    private boolean releasedByOrder;

    @Column(name = "processing_attempt", nullable = false)
    private int processingAttempt = 0;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "inventory_item_product_id")
    private InventoryItem inventoryItemProduct;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "inventory_item_ingredient_id")
    private InventoryItem inventoryItemIngredient;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "location_id", nullable = false)
    private InventoryLocation location;

    @Column(name = "quantity", nullable = false, precision = 20, scale = 4)
    private BigDecimal quantity = BigDecimal.ZERO;

    @Column(name = "quantity_pending", nullable = false, precision = 20, scale = 4)
    private BigDecimal quantityPending = BigDecimal.ZERO;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 50)
    private ReservationStatus status = ReservationStatus.RESERVED;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @OneToMany(mappedBy = "reservation", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<InventoryReservationBatchAllocation> batchAllocations = new ArrayList<>();

    public void addBatchAllocation(InventoryReservationBatchAllocation allocation) {
        batchAllocations.add(allocation);
        allocation.setReservation(this);
    }

    @Transient
    public InventoryItem getEffectiveInventoryItem() {
        if (reservationType == ReservationType.MATERIAL) {
            return inventoryItemIngredient != null ? inventoryItemIngredient : inventoryItemProduct;
        }
        return inventoryItemProduct != null ? inventoryItemProduct : inventoryItemIngredient;
    }

    @Transient
    public InventoryItem getInventoryItem() {
        return getEffectiveInventoryItem();
    }

    public void setInventoryItem(InventoryItem item) {
        if (reservationType == ReservationType.MATERIAL) {
            this.inventoryItemIngredient = item;
        } else {
            this.inventoryItemProduct = item;
        }
    }
}
