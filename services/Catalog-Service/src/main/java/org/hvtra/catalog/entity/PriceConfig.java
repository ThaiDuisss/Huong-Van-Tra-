package org.hvtra.catalog.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.math.BigDecimal;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "price_config")
public class PriceConfig {

    @Id
    @GeneratedValue
    @UuidGenerator
    @Column(columnDefinition = "BINARY(16)", updatable = false, nullable = false)
    private UUID id;

    @Column(name = "product_variant_id", columnDefinition = "BINARY(16)", unique = true)
    private UUID productVariantId;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal productionCost;

    @Column(nullable = false, precision = 16, scale = 6)
    private BigDecimal profitPercent;
}
