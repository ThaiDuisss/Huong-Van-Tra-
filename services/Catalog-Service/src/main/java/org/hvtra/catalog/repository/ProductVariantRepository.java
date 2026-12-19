package org.hvtra.catalog.repository;

import org.hvtra.catalog.dto.response.VariantCostResponse;
import org.hvtra.catalog.dto.response.VariantInventorySummaryResponse;
import org.hvtra.catalog.entity.ProductVariant;
import org.hvtra.catalog.enums.ProductType;
import org.hvtra.catalog.enums.Status;
import org.hvtra.catalog.repository.projection.IdNameView;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Query;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import java.util.List;

public interface ProductVariantRepository extends JpaRepository<ProductVariant, UUID>,
        JpaSpecificationExecutor<ProductVariant> {
    boolean existsBySku(String sku);
    boolean existsBySkuAndIdNot(String sku, UUID id);
    @Query("select v.id as id, coalesce(nullif(trim(v.variantName), ''), p.name) as name from ProductVariant v join v.product p where v.isDeleted = false and v.id in :ids")
    List<IdNameView> findLookupByIds(@Param("ids") Collection<UUID> ids);

    @Query("select v from ProductVariant v where v.product.id = :productId and v.isDeleted = false")
    List<ProductVariant> findByProductId(@Param("productId") UUID productId);

    Optional<ProductVariant> findFirstByCustomBundleTrueAndIsDeletedFalse();

    String SELLABLE_FINISHED_VARIANTS = """
            select v from ProductVariant v join fetch v.product p join fetch v.unit u
            join fetch p.category c
            where v.isDeleted = false and v.customBundle = false and v.status = :active
              and p.isDeleted = false and c.isDeleted = false and u.isDeleted = false
              and v.productType = org.hvtra.catalog.enums.ProductType.FINISHED_PRODUCT
            """;

    @Query(SELLABLE_FINISHED_VARIANTS + " order by v.id")
    List<ProductVariant> findTasteSnapshotVariants(@Param("active") Status active, Pageable page);

    @Query(SELLABLE_FINISHED_VARIANTS + " and v.id in :ids")
    List<ProductVariant> findActiveBomRecipeVariants(@Param("ids") Collection<UUID> ids, @Param("active") Status active);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from ProductVariant v join fetch v.product p where v.recipeSha256 = :recipeSha256 and v.isDeleted = false")
    Optional<ProductVariant> findByRecipeSha256ForUpdate(@Param("recipeSha256") String recipeSha256);

    @Query("select v from ProductVariant v join fetch v.product p where v.recipeSha256 = :recipeSha256 and v.isDeleted = false")
    Optional<ProductVariant> findFirstByRecipeSha256AndIsDeletedFalse(@Param("recipeSha256") String recipeSha256);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from ProductVariant v where v.id = :id and v.isDeleted = false")
    Optional<ProductVariant> findByIdForUpdate(@Param("id") UUID id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update ProductVariant v
            set v.sellableQuantity = v.sellableQuantity - :quantity,
                v.version = v.version + 1
            where v.id = :id
              and v.isDeleted = false
              and v.sellableQuantity >= :quantity
            """)
    int decrementSellableIfEnough(@Param("id") UUID id, @Param("quantity") BigDecimal quantity);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update ProductVariant v
            set v.sellableQuantity = v.sellableQuantity + :quantity,
                v.version = v.version + 1
            where v.id = :id
              and v.isDeleted = false
            """)
    int restoreSellable(@Param("id") UUID id, @Param("quantity") BigDecimal quantity);

    boolean existsByBarcode(String barcode);
    boolean existsByBarcodeAndIdNot(String barcode, UUID id);
    Optional<ProductVariant> findByBarcodeAndIsDeletedFalse(String barcode);

    @Query("""
            select v from ProductVariant v
            join fetch v.product p
            where p.id in :productIds and v.isDeleted = false
            """)
    List<ProductVariant> findByProductIds(@Param("productIds") Collection<UUID> productIds);

    @Query("""
            select distinct v from ProductVariant v
            join fetch v.product p
            left join fetch p.category
            left join fetch v.unit
            where p.id in :productIds and v.isDeleted = false
            order by v.sku
            """)
    List<ProductVariant> findByProductIdsWithDetails(@Param("productIds") Collection<UUID> productIds);

    /** Export Excel — fetch sẵn product/unit; productId null = tất cả. */
    @Query("""
            select v from ProductVariant v
            join fetch v.product p
            left join fetch v.unit
            where (:productId is null or p.id = :productId) and v.isDeleted = false
            """)
    List<ProductVariant> findAllForExport(@Param("productId") UUID productId);

    @Query("""
            select v from ProductVariant v
            join fetch v.product p
            left join fetch v.unit
            where v.sku in :skus and v.isDeleted = false
            """)
    List<ProductVariant> findAllBySkuInWithDetails(@Param("skus") Collection<String> skus);

    List<ProductVariant> findAllByBarcodeIn(Collection<String> barcodes);

    @Query("select v.sku from ProductVariant v where v.sku in :skus")
    List<String> findSkusIn(@Param("skus") Collection<String> skus);

    /** Batch theo id cho service khác (Feign) — fetch sẵn product/category/unit để tránh N+1 khi map. */
    @Query("""
            select distinct v from ProductVariant v
            join fetch v.product p
            left join fetch p.category
            left join fetch v.unit
            where v.id in :ids and v.isDeleted = false
            """)
    List<ProductVariant> findAllByIdWithDetails(@Param("ids") Collection<UUID> ids);

    @Query("""
            SELECT new org.hvtra.catalog.dto.response.VariantCostResponse(v.id, v.costPrice)
            FROM ProductVariant v
            WHERE v.id IN :ids AND v.isDeleted = false
            """)
    List<VariantCostResponse> findCostPricesByIds(@Param("ids") Collection<UUID> ids);

    @Query("""
            SELECT new org.hvtra.catalog.dto.response.VariantInventorySummaryResponse(
                v.id,
                v.sku,
                v.variantName,
                p.id,
                p.productCode,
                p.name,
                c.id,
                c.categoryCode,
                c.name,
                u.id,
                u.name,
                u.symbol,
                v.costPrice,
                v.sellingPrice,
                p.imageUrl
            )
            FROM ProductVariant v
            JOIN v.product p
            LEFT JOIN p.category c
            LEFT JOIN v.unit u
            WHERE v.id IN :ids AND v.isDeleted = false
            """)
    List<VariantInventorySummaryResponse> findInventorySummariesByIds(@Param("ids") Collection<UUID> ids);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select v from ProductVariant v join fetch v.unit join v.product p
            where v.sku in :codes and v.isDeleted = false and p.isDeleted = false and v.customBundle = false
              and v.productType = org.hvtra.catalog.enums.ProductType.FINISHED_PRODUCT order by v.id
            """)
    List<ProductVariant> findPricingRowsForUpdate(@Param("codes") Collection<String> codes);
}
