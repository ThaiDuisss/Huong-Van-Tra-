package org.hvtra.iventoryservice.reservation;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.InventoryReservation;
import org.hvtra.iventoryservice.domain.entity.InventoryReservationBatchAllocation;
import org.hvtra.iventoryservice.domain.entity.batch.InventoryBatch;
import org.hvtra.iventoryservice.domain.entity.bundle.CustomBundlePacking;
import org.hvtra.iventoryservice.domain.entity.bundle.CustomBundlePackingLine;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrder;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrderReservationAllocation;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrderLine;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrderBatchAllocation;
import org.hvtra.iventoryservice.production.repository.ProductionOrderRepository;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryLocationType;
import org.hvtra.iventoryservice.domain.enums.ReservationStatus;
import org.hvtra.iventoryservice.domain.enums.ReservationReferenceType;
import org.hvtra.iventoryservice.domain.enums.ReservationType;
import org.hvtra.iventoryservice.reservation.repository.InventoryReservationRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Runs the real JPQL against an isolated in-memory H2 database, without a Spring application. */
class MaterialReservationRepositoryTest {
    private static SessionFactory factory;
    private EntityManager entityManager;
    private InventoryReservationRepository repository;
    private InventoryLocation location;
    private InventoryItem material;
    private UUID variantId;

    @BeforeAll
    static void createLocalDatabase() {
        factory = new Configuration()
                .addAnnotatedClass(InventoryItem.class)
                .addAnnotatedClass(InventoryLocation.class)
                .addAnnotatedClass(InventoryBatch.class)
                .addAnnotatedClass(CustomBundlePacking.class)
                .addAnnotatedClass(CustomBundlePackingLine.class)
                .addAnnotatedClass(ProductionOrder.class)
                .addAnnotatedClass(ProductionOrderLine.class)
                .addAnnotatedClass(ProductionOrderBatchAllocation.class)
                .addAnnotatedClass(ProductionOrderReservationAllocation.class)
                .addAnnotatedClass(InventoryReservation.class)
                .addAnnotatedClass(InventoryReservationBatchAllocation.class)
                .setProperty("hibernate.connection.driver_class", "org.h2.Driver")
                .setProperty("hibernate.connection.url", "jdbc:h2:mem:material-mapping;MODE=MySQL;DB_CLOSE_DELAY=-1")
                .setProperty("hibernate.hbm2ddl.auto", "create-drop")
                .setProperty("hibernate.show_sql", "false")
                .buildSessionFactory();
    }

    @AfterAll
    static void closeDatabase() {
        if (factory != null) {
            factory.close();
        }
    }

    @BeforeEach
    void beginLocalTransaction() {
        entityManager = factory.createEntityManager();
        entityManager.getTransaction().begin();
        repository = new JpaRepositoryFactory(entityManager).getRepository(InventoryReservationRepository.class);
        variantId = UUID.randomUUID();
        location = new InventoryLocation();
        location.setBranchId(UUID.randomUUID());
        location.setCode("LOCAL-WAREHOUSE");
        location.setName("Local fixture");
        location.setType(InventoryLocationType.WAREHOUSE);
        entityManager.persist(location);
        material = item(InventoryItemType.INGREDIENT);
    }

    @AfterEach
    void rollbackLocalTransaction() {
        entityManager.getTransaction().rollback();
        entityManager.close();
    }

    @Test
    void findsBothMappingsAndLocksOnlyActiveMaterialClaims() {
        InventoryReservation correct = claim(material, false, ReservationType.MATERIAL, ReservationStatus.RESERVED);
        correct.setInventoryItemProduct(item(InventoryItemType.PRODUCT_VARIANT));
        InventoryReservation legacy = claim(material, true, ReservationType.MATERIAL, ReservationStatus.RESERVED);
        claim(material, true, ReservationType.PRODUCT_VARIANT, ReservationStatus.RESERVED);
        claim(material, true, ReservationType.MATERIAL, ReservationStatus.RELEASED);
        claim(material, true, ReservationType.MATERIAL, ReservationStatus.RESERVED).setIsDeleted(true);
        InventoryReservation shadowed = claim(material, true, ReservationType.MATERIAL, ReservationStatus.RESERVED);
        shadowed.setInventoryItemIngredient(item(InventoryItemType.INGREDIENT));
        entityManager.flush();
        entityManager.clear();

        List<InventoryReservation> found = find(material.getId(), ReservationType.MATERIAL, ReservationStatus.RESERVED);

        assertThat(found).extracting(InventoryReservation::getId).containsExactlyInAnyOrder(correct.getId(), legacy.getId());
        assertThat(found).allSatisfy(row ->
                assertThat(entityManager.getLockMode(row)).isEqualTo(LockModeType.PESSIMISTIC_WRITE));
        assertThat(find(material.getId(), ReservationType.PRODUCT_VARIANT, ReservationStatus.RESERVED)).isEmpty();
        assertThat(find(material.getId(), ReservationType.MATERIAL, ReservationStatus.RELEASED)).isEmpty();
    }

    @Test
    void neverTreatsProductItemsOrDeletedItemsAsMaterials() {
        InventoryItem product = item(InventoryItemType.PRODUCT_VARIANT);
        claim(product, true, ReservationType.MATERIAL, ReservationStatus.RESERVED);
        claim(product, false, ReservationType.MATERIAL, ReservationStatus.RESERVED);
        InventoryItem deleted = item(InventoryItemType.INGREDIENT);
        deleted.setIsDeleted(true);
        claim(deleted, true, ReservationType.MATERIAL, ReservationStatus.RESERVED);
        entityManager.flush();

        assertThat(find(product.getId(), ReservationType.MATERIAL, ReservationStatus.RESERVED)).isEmpty();
        assertThat(find(deleted.getId(), ReservationType.MATERIAL, ReservationStatus.RESERVED)).isEmpty();
    }

    @Test
    void sumsActiveMaterialReservationsReadOnlyWithoutLocking() {
        InventoryReservation ingredientClaim = claim(material, false, ReservationType.MATERIAL, ReservationStatus.RESERVED);
        ingredientClaim.setQuantity(new BigDecimal("3.5"));
        InventoryReservation legacyClaim = claim(material, true, ReservationType.MATERIAL, ReservationStatus.RESERVED);
        legacyClaim.setQuantity(new BigDecimal("1.5"));
        claim(material, true, ReservationType.MATERIAL, ReservationStatus.RELEASED);
        claim(material, false, ReservationType.MATERIAL, ReservationStatus.RESERVED).setIsDeleted(true);
        claim(material, true, ReservationType.PRODUCT_VARIANT, ReservationStatus.RESERVED);
        entityManager.flush();
        entityManager.clear();

        BigDecimal total = repository.sumReservedMaterialQuantityForVariant(variantId, material.getId());

        assertThat(total).isEqualByComparingTo("5.0");
    }

    private List<InventoryReservation> find(UUID itemId, ReservationType type, ReservationStatus status) {
        return repository.findByProductVariantIdAndInventoryItem_IdAndReservationTypeAndStatusOrderByCreatedAtAsc(
                variantId, itemId, type, status);
    }

    @Test
    void productionSharesSalesAcrossVariantsButExcludesCustomPacking() {
        var production = new JpaRepositoryFactory(entityManager).getRepository(ProductionOrderRepository.class);
        InventoryBatch batch = new InventoryBatch();
        batch.setInventoryItem(material);
        batch.setBatchCode("TEST-TEA");
        entityManager.persist(batch);
        CustomBundlePacking packing = new CustomBundlePacking();
        packing.setPackingCode("PACK-1");
        packing.setOrderId(UUID.randomUUID());
        packing.setOrderItemId(UUID.randomUUID());
        packing.setProductVariantId(variantId);
        packing.setLocationId(location.getId());
        entityManager.persist(packing);
        for (UUID source : List.of(UUID.randomUUID(), UUID.randomUUID(), packing.getId())) {
            InventoryReservation hold = claim(material, false, ReservationType.MATERIAL, ReservationStatus.RESERVED);
            hold.setOrderId(source);
            if (source.equals(packing.getId())) hold.setReferenceType(ReservationReferenceType.CUSTOM_BUNDLE);
            hold.setProductVariantId(UUID.randomUUID());
            InventoryReservationBatchAllocation allocation = new InventoryReservationBatchAllocation();
            allocation.setInventoryBatch(batch);
            allocation.setQuantity(BigDecimal.TEN);
            hold.addBatchAllocation(allocation);
            entityManager.persist(allocation);
        }
        entityManager.flush();
        entityManager.clear();
        var ids = List.of(batch.getId());
        assertThat(production.findReservedSalesMaterialsByBatchIds(ids)).hasSize(2);
        assertThat(production.findReservedSalesMaterialsByBatchIdsForUpdate(ids)).hasSize(2).allSatisfy(a -> {
            assertThat(a.getReservation().getOrderId()).isNotEqualTo(packing.getId());
            assertThat(entityManager.getLockMode(a)).isEqualTo(LockModeType.PESSIMISTIC_WRITE);
        });
    }

    @Test
    void persistedTransferRestoresOnlyTheOriginalValidAttempt() {
        var production = new JpaRepositoryFactory(entityManager).getRepository(ProductionOrderRepository.class);
        InventoryBatch batch = new InventoryBatch();
        batch.setInventoryItem(material);
        batch.setBatchCode("TRANSFER");
        entityManager.persist(batch);
        InventoryReservation sale = claim(material, false, ReservationType.MATERIAL, ReservationStatus.RELEASED);
        sale.setQuantity(BigDecimal.ZERO);
        InventoryReservationBatchAllocation source = new InventoryReservationBatchAllocation();
        source.setInventoryBatch(batch);
        source.setStatus(ReservationStatus.RELEASED);
        sale.addBatchAllocation(source);
        entityManager.persist(source);

        ProductionOrder order = new ProductionOrder();
        order.setOrderCode("LSX-TRANSFER");
        order.setLocationId(location.getId());
        order.setProductVariant(item(InventoryItemType.PRODUCT_VARIANT));
        order.setPlannedQuantity(BigDecimal.ONE);
        ProductionOrderLine line = new ProductionOrderLine();
        line.setIngredient(material);
        line.setRequiredQuantity(BigDecimal.TEN);
        order.addLine(line);
        ProductionOrderBatchAllocation target = new ProductionOrderBatchAllocation();
        target.setInventoryBatch(batch);
        target.setLocationId(location.getId());
        target.setReservedQuantity(BigDecimal.TEN);
        line.addAllocation(target);
        ProductionOrderReservationAllocation link = new ProductionOrderReservationAllocation();
        link.setQuantity(BigDecimal.TEN);
        link.setReservationAllocation(source);
        target.addReservationAllocation(link);
        entityManager.persist(order);
        entityManager.flush();
        entityManager.clear();

        var ids = List.of(target.getId());
        var saved = production.findRestorableAllocationsByProductionAllocationIdsForUpdate(ids).getFirst();
        assertThat(saved.getReservationAllocation().getId()).isEqualTo(source.getId());
        assertThat(saved.getQuantity()).isEqualByComparingTo("10");
        var original = repository.findSaleMaterialsByOrderIdForUpdate(
                sale.getOrderId(), List.of(ReservationStatus.RELEASED)).getFirst();
        original.setReleasedByOrder(true);
        entityManager.flush();
        assertThat(production.findRestorableAllocationsByProductionAllocationIdsForUpdate(ids)).isEmpty();

        original.setReleasedByOrder(false);
        var newer = claim(entityManager.find(InventoryItem.class, material.getId()), false,
                ReservationType.MATERIAL, ReservationStatus.RESERVED);
        newer.setOrderId(sale.getOrderId());
        newer.setProcessingAttempt(1);
        entityManager.flush();
        assertThat(production.findRestorableAllocationsByProductionAllocationIdsForUpdate(ids)).isEmpty();
    }

    private InventoryItem item(InventoryItemType type) {
        InventoryItem item = new InventoryItem();
        item.setReferenceId(UUID.randomUUID());
        item.setItemType(type);
        entityManager.persist(item);
        return item;
    }

    private InventoryReservation claim(InventoryItem item, boolean legacy, ReservationType type, ReservationStatus status) {
        InventoryReservation claim = new InventoryReservation();
        claim.setOrderId(UUID.randomUUID());
        claim.setProductVariantId(variantId);
        claim.setLocation(location);
        claim.setReservationType(type);
        claim.setReferenceType(ReservationReferenceType.SALE);
        claim.setStatus(status);
        claim.setExpiresAt(Instant.parse("9999-12-31T00:00:00Z"));
        claim.setQuantity(BigDecimal.TEN);
        if (legacy) {
            claim.setInventoryItemProduct(item);
        } else {
            claim.setInventoryItemIngredient(item);
        }
        entityManager.persist(claim);
        return claim;
    }
}
