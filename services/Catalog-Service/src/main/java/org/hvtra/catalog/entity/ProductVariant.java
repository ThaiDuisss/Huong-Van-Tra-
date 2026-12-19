package org.hvtra.catalog.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hvtra.commonservice.common_core.domain.entity.BaseEntity;
import org.hvtra.catalog.enums.InventoryPolicy;
import org.hvtra.catalog.enums.ProductType;
import org.hvtra.catalog.enums.Status;

import java.math.BigDecimal;

@Entity
@Table(name = "product_variants", uniqueConstraints = @UniqueConstraint(columnNames = "sku"))
@Getter
@Setter
public class ProductVariant extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @Column(nullable = false, unique = true, length = 100)
    private String sku;

    @Column(name = "variant_name", nullable = false)
    private String variantName;

    /**
     * Định lượng của Mặt hàng, ví dụ 100, 250, 500.
     * Dùng để tự sinh variantName = "{Tên sản phẩm} {quantity} {Tên đơn vị}".
     */
    @Column(name = "quantity", nullable = false, precision = 18, scale = 2)
    private BigDecimal quantity;

    @Column(name = "selling_price", nullable = false, precision = 18, scale = 2)
    private BigDecimal sellingPrice;

    @Column(name = "cost_price", nullable = false, precision = 18, scale = 2)
    private BigDecimal costPrice;

    @Column(name = "sellable_quantity", nullable = false, precision = 18, scale = 2)
    private BigDecimal sellableQuantity = BigDecimal.ZERO;

    /**
     * Đơn vị bán thương mại của Mặt hàng này.
     * Ví dụ: "Hộp 100g", "Gói 250g", "Cốc".
     */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "unit_id", nullable = false)
    private Unit unit;

    @Enumerated(EnumType.STRING)
    @Column(name = "inventory_policy", nullable = false, length = 50)
    private InventoryPolicy inventoryPolicy;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private Status status = Status.ACTIVE;

    @Enumerated(EnumType.STRING)
    @Column(name = "product_type", nullable = false, length = 50)
    private ProductType productType = ProductType.FINISHED_PRODUCT;

    /**
     * Hash SHA-256 chuẩn hoá công thức nguyên liệu của biến thể CUSTOMER để khử trùng toàn hệ thống.
     * Null với FINISHED_PRODUCT.
     */
    @Column(name = "recipe_sha256", unique = true, columnDefinition = "CHAR(64)")
    private String recipeSha256;

    /**
     * Variant hệ thống "Trà đóng theo yêu cầu": dòng bundle trong đơn bán, giá và nguyên liệu nằm ở
     * thành phần của dòng đơn. Không hiện trong danh sách bán, không quản lý sellable quantity.
     */
    @Column(name = "custom_bundle", nullable = false)
    private boolean customBundle = false;

    @Column(name = "barcode", unique = true, length = 100)
    private String barcode;

    @Column(name = "composition_revision", nullable = false)
    private long compositionRevision;

    @Column(name = "composition_sha256", columnDefinition = "CHAR(64)")
    private String compositionSha256;

    public boolean isSellable() {
        Product product = getProduct();
        return product != null && !isCustomBundle() && !Boolean.TRUE.equals(getIsDeleted())
                && !Boolean.TRUE.equals(product.getIsDeleted())
                && product.getCategory() != null
                && !Boolean.TRUE.equals(product.getCategory().getIsDeleted())
                && getUnit() != null
                && !Boolean.TRUE.equals(getUnit().getIsDeleted())
                && getStatus() == Status.ACTIVE;
    }
}
