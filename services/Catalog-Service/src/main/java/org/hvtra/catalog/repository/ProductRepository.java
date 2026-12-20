package org.hvtra.catalog.repository;

import org.hvtra.catalog.entity.Product;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface ProductRepository extends JpaRepository<Product, UUID>, JpaSpecificationExecutor<Product> {
    @Query("""
            select p.id from Product p join p.category c
            where p.id in :ids and p.isDeleted = false and p.status = org.hvtra.catalog.enums.Status.ACTIVE
              and c.isDeleted = false
            """)
    List<UUID> findActiveIds(@Param("ids") Collection<UUID> ids);

    boolean existsByCategoryId(UUID categoryId);
    Optional<Product> findByProductCode(String productCode);
    boolean existsByProductCode(String productCode);
    @Query("select p from Product p left join fetch p.category where p.productCode in :codes")
    List<Product> findAllByProductCodeIn(@Param("codes") Collection<String> codes);
    @Query("""
            select p from Product p join p.category c
            where p.isDeleted = false and (:includeInactive = true or p.status = org.hvtra.catalog.enums.Status.ACTIVE)
              and c.isDeleted = false
              and not exists (
                  select 1 from ProductVariant v
                  where v.product = p and v.productType = org.hvtra.catalog.enums.ProductType.CUSTOMER)
              and (:name is null or lower(p.name) like lower(concat('%', :name, '%')))
            """)
    Page<Product> findByNameContainingIgnoreCaseAndIsDeletedFalse(@Param("name") String name, @Param("includeInactive") boolean includeInactive, Pageable pageable);

    @Query("""
            select p from Product p
            left join fetch p.category
            where p.isDeleted = false and p.id in :ids
            """)
    List<Product> findAllByIdWithCategory(@Param("ids") Collection<UUID> ids);

    /** Export Excel — fetch sẵn category để không lazy-load theo từng sản phẩm. */
    @Query("""
            select p from Product p
            left join fetch p.category
            where p.isDeleted = false and p.productCode != 'CUSTOM-BUNDLE'
            order by p.name asc
            """)
    List<Product> findAllWithCategory();
}

