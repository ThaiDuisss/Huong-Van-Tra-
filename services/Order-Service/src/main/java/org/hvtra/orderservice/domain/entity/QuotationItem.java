package org.hvtra.orderservice.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hvtra.commonservice.common_core.domain.entity.BaseEntity;

import java.math.BigDecimal;
import java.util.UUID;

/** Một dòng báo giá: giá sản phẩm lúc thêm (tham khảo) và giá chốt chào khách. Không lưu giá vốn. */
@Entity
@Table(name = "quotation_items")
@Getter
@Setter
public class QuotationItem extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "quotation_id", nullable = false, columnDefinition = "BINARY(16)")
    private Quotation quotation;

    @Column(name = "line_no", nullable = false)
    private int lineNo;

    @Column(name = "product_variant_id", nullable = false, columnDefinition = "BINARY(16)")
    private UUID productVariantId;

    @Column(name = "sku_snapshot", length = 100)
    private String skuSnapshot;

    @Column(name = "product_name_snapshot")
    private String productNameSnapshot;

    @Column(name = "variant_name_snapshot")
    private String variantNameSnapshot;

    @Column(name = "quantity", nullable = false, precision = 18, scale = 2)
    private BigDecimal quantity;

    @Column(name = "product_price", nullable = false, precision = 18, scale = 2)
    private BigDecimal productPrice;

    @Column(name = "final_unit_price", nullable = false, precision = 18, scale = 2)
    private BigDecimal finalUnitPrice;

    @Column(name = "line_amount", nullable = false, precision = 18, scale = 2)
    private BigDecimal lineAmount;

    @Column(name = "short_quantity", nullable = false, precision = 18, scale = 2)
    private BigDecimal shortQuantity = BigDecimal.ZERO;
}
