package org.hvtra.catalog.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;
import org.hvtra.catalog.enums.Status;
import org.hvtra.commonservice.common_core.domain.entity.BaseEntity;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Set;

@Entity
@Table(name = "ingredients", uniqueConstraints = @UniqueConstraint(columnNames = "ingredient_code"))
@Getter
@Setter
public class Ingredient extends BaseEntity {

    @Column(name = "ingredient_code", nullable = false, unique = true, length = 100)
    private String ingredientCode;

    @Column(nullable = false)
    private String name;

    @Column(name = "image_url", length = 500)
    private String imageUrl;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "unit_id")
    private Unit unit;

    /** Giá bán lẻ cho 1 đơn vị (vd 1 gram) khi khách tự chọn nguyên liệu đóng bundle. Null = không bán lẻ. */
    @Column(name = "retail_price_per_unit", precision = 18, scale = 2)
    private BigDecimal retailPricePerUnit;

    @Column(name = "purchase_price_per_unit", precision = 18, scale = 6)
    private BigDecimal purchasePricePerUnit;

    /**
     * Ingredient kind. {@code 1} = food and beverage ingredient, {@code 2} = packaging.
     */
    @Column(name = "type", nullable = false)
    private Integer type = 1;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private Status status = Status.ACTIVE;

    @ManyToMany(mappedBy = "ingredients", fetch = FetchType.LAZY)
    private Set<Supplier> suppliers = new HashSet<>();
}
