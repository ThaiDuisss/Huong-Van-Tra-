package org.hvtra.catalog.repository;

import org.hvtra.catalog.entity.PriceConfig;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PriceConfigRepository extends JpaRepository<PriceConfig, UUID> {

    Optional<PriceConfig> findByProductVariantId(UUID variantId);

    Optional<PriceConfig> findByProductVariantIdIsNull();

    List<PriceConfig> findByProductVariantIdIn(Collection<UUID> variantIds);
}
