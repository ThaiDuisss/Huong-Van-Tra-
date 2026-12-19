package org.hvtra.catalog.repository;

import org.hvtra.catalog.entity.Unit;
import org.hvtra.catalog.enums.Status;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

public interface UnitRepository extends JpaRepository<Unit, UUID>, JpaSpecificationExecutor<Unit> {
    interface IngredientUsage {
        long getTotal();
        String getExampleName();
    }

    @Query("""
            select count(i) as total, min(i.name) as exampleName
            from Ingredient i
            where i.unit.id = :id and i.isDeleted = false and i.status = org.hvtra.catalog.enums.Status.ACTIVE
              and not exists (select u.id from Unit u where u.baseUnit.id = :id
                  and u.isDeleted = false and u.status = org.hvtra.catalog.enums.Status.ACTIVE)
            """)
    IngredientUsage findUncoveredUsage(@Param("id") UUID id);

    List<Unit> findByIsDeletedFalse(Sort sort);
    Page<Unit> findByNameContainingIgnoreCaseAndIsDeletedFalse(String name, Pageable pageable);
    List<Unit> findByBaseUnitIsNullAndIsDeletedFalseAndStatus(Status status);
    Optional<Unit> findByNameIgnoreCaseAndIsDeletedFalse(String name);
    Optional<Unit> findBySymbolIgnoreCaseAndIsDeletedFalse(String symbol);
    boolean existsBySymbolIgnoreCaseAndIsDeletedFalse(String symbol);
    boolean existsBySymbolIgnoreCaseAndIdNotAndIsDeletedFalse(String symbol, UUID id);
}
