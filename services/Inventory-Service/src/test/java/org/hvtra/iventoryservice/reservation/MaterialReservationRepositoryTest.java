package org.hvtra.iventoryservice.reservation;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.hvtra.iventoryservice.domain.entity.InventoryBalance;
import org.hvtra.iventoryservice.domain.entity.InventoryReplenishmentPolicy;
import org.hvtra.iventoryservice.domain.entity.document.GoodsReceipt;
import org.hvtra.iventoryservice.domain.enums.InventoryDocumentStatus;
import org.hvtra.iventoryservice.goodsreceipt.repository.GoodsReceiptRepository;
import org.hvtra.iventoryservice.replenishmentAlert.repository.InventoryReplenishmentPolicyRepository;
import org.hvtra.iventoryservice.reservation.service.PendingMaterialService;
import org.hvtra.iventoryservice.stock.service.InventoryStockMutationService;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.InventoryReservation;
import org.hvtra.iventoryservice.domain.entity.InventoryReservationBatchAllocation;
import org.hvtra.iventoryservice.domain.entity.batch.InventoryBatch;
import org.hvtra.iventoryservice.customerreturn.repository.CustomerReturnInspectionRepository;
import org.hvtra.iventoryservice.domain.entity.customerreturn.CustomerReturnInspection;
import org.hvtra.iventoryservice.domain.entity.customerreturn.CustomerReturnInspectionLine;
import org.hvtra.iventoryservice.domain.entity.disposal.DisposalRequest;
import org.hvtra.iventoryservice.domain.entity.document.InventoryDocument;
import org.hvtra.iventoryservice.domain.entity.document.InventoryDocumentLine;
import org.hvtra.iventoryservice.domain.entity.document.InventoryDocumentBatchAllocation;
import org.hvtra.iventoryservice.domain.entity.transaction.InventoryTransaction;
import org.hvtra.iventoryservice.domain.entity.transaction.InventoryTransactionBatchAllocation;
import org.hvtra.iventoryservice.domain.entity.transaction.InventoryTransactionLine;
import org.hvtra.iventoryservice.domain.enums.CustomerReturnQcResult;
import org.hvtra.iventoryservice.domain.enums.InventoryReferenceType;
import org.hvtra.iventoryservice.domain.enums.InventoryTransactionType;
import org.hvtra.iventoryservice.transaction.repository.InventoryTransactionRepository;
import org.hvtra.iventoryservice.domain.enums.InventoryBatchStatus;
import org.hvtra.iventoryservice.domain.entity.bundle.CustomBundlePacking;
import org.hvtra.iventoryservice.domain.entity.bundle.CustomBundlePackingLine;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrder;
import org.hvtra.iventoryservice.domain.enums.ProductionOrderStatus;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrderReservationAllocation;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrderLine;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrderBatchAllocation;
import org.hvtra.iventoryservice.production.repository.ProductionOrderRepository;
import org.hvtra.iventoryservice.batch.repository.InventoryBatchRepository;
import org.hvtra.iventoryservice.production.service.impl.ProductionOrderServiceImpl;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryLocationType;
import org.hvtra.iventoryservice.domain.enums.InventoryStatus;
import org.hvtra.iventoryservice.domain.enums.ReservationStatus;
import org.hvtra.iventoryservice.domain.enums.ReservationReferenceType;
import org.hvtra.iventoryservice.domain.enums.ReservationType;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.reservation.dto.request.ReleaseInventoryReservationOrderRequest;
import org.hvtra.iventoryservice.reservation.dto.request.ReserveMaterialLineRequest;
import org.hvtra.iventoryservice.reservation.dto.request.ReserveMaterialOrderRequest;
import org.hvtra.iventoryservice.reservation.repository.InventoryReservationRepository;
import org.hvtra.iventoryservice.reservation.service.InventoryReservationServiceImpl;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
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
                .addAnnotatedClass(InventoryBalance.class)
                .addAnnotatedClass(GoodsReceipt.class)
                .addAnnotatedClass(InventoryReplenishmentPolicy.class)
                .addAnnotatedClass(InventoryBatch.class)
                .addAnnotatedClass(CustomBundlePacking.class)
                .addAnnotatedClass(CustomBundlePackingLine.class)
                .addAnnotatedClass(ProductionOrder.class)
                .addAnnotatedClass(ProductionOrderLine.class)
                .addAnnotatedClass(ProductionOrderBatchAllocation.class)
                .addAnnotatedClass(ProductionOrderReservationAllocation.class)
                .addAnnotatedClass(InventoryReservation.class)
                .addAnnotatedClass(InventoryReservationBatchAllocation.class)
                .addAnnotatedClass(CustomerReturnInspection.class)
                .addAnnotatedClass(CustomerReturnInspectionLine.class)
                .addAnnotatedClass(DisposalRequest.class)
                .addAnnotatedClass(InventoryDocument.class)
                .addAnnotatedClass(InventoryDocumentLine.class)
                .addAnnotatedClass(InventoryDocumentBatchAllocation.class)
                .addAnnotatedClass(InventoryTransaction.class)
                .addAnnotatedClass(InventoryTransactionLine.class)
                .addAnnotatedClass(InventoryTransactionBatchAllocation.class)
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
    void incomingCountsOnlyOpenReceiptsAndAcceptedExceptionsAtSelectedWarehouse() {
        GoodsReceipt edited = null;
        for (InventoryDocumentStatus status : InventoryDocumentStatus.values()) {
            GoodsReceipt receipt = new GoodsReceipt();
            receipt.setDocumentCode(status.name());
            receipt.setLocationId(location.getId());
            receipt.setStatus(status);
            InventoryDocumentLine line = new InventoryDocumentLine();
            line.setLineNo(1);
            line.setInventoryItem(material);
            line.setOrderedQuantity(new BigDecimal("100"));
            line.setAcceptedQuantity(new BigDecimal("80"));
            receipt.addLine(line);
            entityManager.persist(receipt);
            if (status == InventoryDocumentStatus.APPROVED) {
                edited = receipt;
            }
        }
        entityManager.flush();
        var receipts = new JpaRepositoryFactory(entityManager).getRepository(GoodsReceiptRepository.class);
        var items = Set.of(material.getId());
        var result = receipts.findIncomingMaterialsByLocation(location.getId(), items, null);
        assertThat(result).hasSize(1);
        assertThat((BigDecimal) result.getFirst()[3]).isEqualByComparingTo("380");
        var excluding = receipts.findIncomingMaterialsByLocation(location.getId(), items, edited.getId());
        assertThat((BigDecimal) excluding.getFirst()[3]).isEqualByComparingTo("280");
        assertThat(receipts.findIncomingMaterialsByLocation(UUID.randomUUID(), items, null)).isEmpty();
    }

    @Test
    void reservesOnlyStockAboveMinimumAndReplayingDoesNotReserveTwice() {
        var repos = new JpaRepositoryFactory(entityManager);
        var balances = repos.getRepository(InventoryBalanceRepository.class);
        var policies = repos.getRepository(InventoryReplenishmentPolicyRepository.class);
        var service = new PendingMaterialService(repository, balances, policies, new InventoryStockMutationService(balances, null));
        var pending = claim(material, false, ReservationType.MATERIAL, ReservationStatus.RESERVED);
        pending.setQuantity(BigDecimal.ZERO);
        pending.setQuantityPending(new BigDecimal("500"));
        var policy = new InventoryReplenishmentPolicy();
        policy.setInventoryItem(material);
        policy.setLocationType(InventoryLocationType.WAREHOUSE);
        policy.setMinimumStock(new BigDecimal("400"));
        entityManager.persist(policy);
        for (String quantity : List.of("300", "500")) {
            var batch = new InventoryBatch();
            batch.setInventoryItem(material);
            batch.setBatchCode(quantity);
            batch.setStatus(InventoryBatchStatus.AVAILABLE);
            batch.setExpiryDate(LocalDate.now().plusDays(Long.parseLong(quantity)));
            entityManager.persist(batch);
            var balance = new InventoryBalance();
            balance.setLocation(location);
            balance.setInventoryItem(material);
            balance.setInventoryBatch(batch);
            balance.setQuantityOnHand(new BigDecimal(quantity));
            entityManager.persist(balance);
        }
        entityManager.flush();
        entityManager.clear();
        Set<UUID> items = Set.of(material.getId());
        service.reservePendingMaterials(location.getId(), items);
        entityManager.flush();
        entityManager.clear();
        service.reservePendingMaterials(location.getId(), items);
        var saved = entityManager.find(InventoryReservation.class, pending.getId());
        assertThat(saved.getQuantityPending()).isEqualByComparingTo("100");
        assertThat(saved.getQuantity()).isEqualByComparingTo("400");
        assertThat(saved.getBatchAllocations()).hasSize(2);
        assertThat(saved.getStatus()).isEqualTo(ReservationStatus.RESERVED);
        var available = balances.sumFefoAvailableByItemsAtLocation(items, location.getId(), InventoryStatus.ACTIVE, LocalDate.now());
        assertThat((BigDecimal) available.getFirst()[1]).isEqualByComparingTo("400");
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

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void restockLocksOnlyTheSalesLiveAggregatePlan(boolean legacy) {
        var plan = claim(material, legacy, ReservationType.MATERIAL, ReservationStatus.RESERVED);
        plan.setIngredientId(material.getReferenceId());
        var batch = new InventoryBatch();
        batch.setInventoryItem(material);
        batch.setBatchCode("A");
        entityManager.persist(batch);
        var allocation = new InventoryReservationBatchAllocation();
        allocation.setInventoryBatch(batch);
        allocation.setQuantity(plan.getQuantity());
        plan.addBatchAllocation(allocation);
        var other = claim(material, false, ReservationType.MATERIAL, ReservationStatus.RESERVED);
        other.setIngredientId(material.getReferenceId());
        var consumed = claim(material, false, ReservationType.MATERIAL, ReservationStatus.CONFIRMED);
        consumed.setOrderId(plan.getOrderId());
        consumed.setIngredientId(material.getReferenceId());
        var lineClaim = claim(material, false, ReservationType.MATERIAL, ReservationStatus.RESERVED);
        lineClaim.setOrderId(plan.getOrderId());
        lineClaim.setIngredientId(material.getReferenceId());
        lineClaim.setOrderItemId(UUID.randomUUID());
        var wrongOwner = claim(material, legacy, ReservationType.MATERIAL, ReservationStatus.RESERVED);
        wrongOwner.setOrderId(plan.getOrderId());
        wrongOwner.setIngredientId(material.getReferenceId());
        wrongOwner.setReferenceType(ReservationReferenceType.CUSTOM_BUNDLE);
        var wrongIngredient = claim(material, legacy, ReservationType.MATERIAL, ReservationStatus.RESERVED);
        wrongIngredient.setOrderId(plan.getOrderId());
        wrongIngredient.setIngredientId(UUID.randomUUID());
        entityManager.flush();
        entityManager.clear();

        assertThat(repository.findSalePlanBatchIds(plan.getOrderId(), variantId)).containsExactly(batch.getId());
        var locked = repository.findSalePlansForUpdate(plan.getOrderId(), variantId);
        assertThat(locked).extracting(InventoryReservation::getId).containsExactly(plan.getId());
        assertThat(entityManager.getLockMode(locked.getFirst())).isEqualTo(LockModeType.PESSIMISTIC_WRITE);
    }

    @Test
    void restockBasisUsesSplitSaleLinesAndOnlyPreviouslyPostedSellableReturns() {
        UUID orderId = UUID.randomUUID();
        var product = item(InventoryItemType.PRODUCT_VARIANT);
        var sale = new InventoryTransaction();
        sale.setType(InventoryTransactionType.SALE_OUT);
        sale.setReferenceType(InventoryReferenceType.ORDER);
        sale.setReferenceId(orderId.toString());
        sale.setTransactionCode("SALE-" + orderId);
        sale.setBranchId(location.getBranchId());
        for (int quantity : List.of(-1, -2)) {
            var movement = new InventoryTransactionLine();
            movement.setInventoryItem(product);
            movement.setLocation(location);
            movement.setQuantity(BigDecimal.valueOf(quantity));
            movement.setBeforeQuantity(BigDecimal.TEN);
            movement.setAfterQuantity(BigDecimal.TEN.add(movement.getQuantity()));
            sale.addLine(movement);
        }
        entityManager.persist(sale);
        var inspection = new CustomerReturnInspection();
        inspection.setInspectionCode("QC-1");
        inspection.setReturnCode("R-1");
        inspection.setReturnId(UUID.randomUUID());
        inspection.setOrderId(orderId);
        for (var result : List.of(CustomerReturnQcResult.RESTOCK, CustomerReturnQcResult.DAMAGED,
                CustomerReturnQcResult.RESTOCK)) {
            var line = new CustomerReturnInspectionLine();
            line.setReturnItemId(UUID.randomUUID());
            line.setInventoryItem(product);
            line.setProductVariantId(product.getReferenceId());
            line.setQuantity(BigDecimal.ONE);
            line.setResult(result);
            line.setPosted(inspection.getLines().size() < 2);
            inspection.addLine(line);
        }
        entityManager.persist(inspection);
        entityManager.flush();
        var repos = new JpaRepositoryFactory(entityManager);
        var transactions = repos.getRepository(InventoryTransactionRepository.class);
        var inspections = repos.getRepository(CustomerReturnInspectionRepository.class);
        assertThat(transactions.soldQuantity(sale.getTransactionCode(), orderId.toString(), product.getReferenceId()))
                .isEqualByComparingTo("3");
        assertThat(inspections.sumPostedRestock(orderId, product.getReferenceId())).isEqualByComparingTo("1");
        assertThat(inspections.sumPostedRestock(UUID.randomUUID(), product.getReferenceId())).isZero();
    }

    @Test
    void partialRestockOrphanRemovesZeroAllocationAndSupportsSubsequentProductionTakeover() {
        // Validates real JPA/Hibernate persistence, orphanRemoval DELETE, dirty-checking flush, and
        // deterministic batch ordering on H2 (MySQL InnoDB concurrency locking still requires E2E).
        UUID orderId = UUID.randomUUID();
        InventoryItem product = item(InventoryItemType.PRODUCT_VARIANT);
        product.setReferenceId(variantId);
        InventoryTransaction sale = new InventoryTransaction();
        sale.setType(InventoryTransactionType.SALE_OUT);
        sale.setReferenceType(InventoryReferenceType.ORDER);
        sale.setReferenceId(orderId.toString());
        sale.setTransactionCode("SALE-" + orderId);
        sale.setBranchId(location.getBranchId());
        InventoryTransactionLine movement = new InventoryTransactionLine();
        movement.setInventoryItem(product);
        movement.setLocation(location);
        movement.setQuantity(new BigDecimal("-3.00"));
        movement.setBeforeQuantity(new BigDecimal("10.00"));
        movement.setAfterQuantity(new BigDecimal("7.00"));
        sale.addLine(movement);
        entityManager.persist(sale);

        InventoryBatch batchOne = new InventoryBatch();
        batchOne.setInventoryItem(material);
        batchOne.setBatchCode("BATCH-1");
        entityManager.persist(batchOne);
        InventoryBatch batchTwo = new InventoryBatch();
        batchTwo.setInventoryItem(material);
        batchTwo.setBatchCode("BATCH-2");
        entityManager.persist(batchTwo);
        entityManager.flush();

        // Ensure firstBatch has smaller unsigned BINARY(16) UUID to match SQL ORDER BY and Java unsigned order.
        boolean batchOneSmaller = Long.compareUnsigned(batchOne.getId().getMostSignificantBits(),
                batchTwo.getId().getMostSignificantBits()) < 0
                || (batchOne.getId().getMostSignificantBits() == batchTwo.getId().getMostSignificantBits()
                && Long.compareUnsigned(batchOne.getId().getLeastSignificantBits(),
                batchTwo.getId().getLeastSignificantBits()) <= 0);
        InventoryBatch firstBatch = batchOneSmaller ? batchOne : batchTwo;
        InventoryBatch secondBatch = batchOneSmaller ? batchTwo : batchOne;

        InventoryBalance firstBalance = new InventoryBalance();
        firstBalance.setInventoryItem(material);
        firstBalance.setInventoryBatch(firstBatch);
        firstBalance.setLocation(location);
        firstBalance.setQuantityOnHand(new BigDecimal("40.00"));
        firstBalance.setQuantityReserved(new BigDecimal("12.00")); // 2 for this order + 10 for another order
        firstBalance.setQuantityBlocked(BigDecimal.ZERO);
        entityManager.persist(firstBalance);

        InventoryBalance secondBalance = new InventoryBalance();
        secondBalance.setInventoryItem(material);
        secondBalance.setInventoryBatch(secondBatch);
        secondBalance.setLocation(location);
        secondBalance.setQuantityOnHand(new BigDecimal("90.00"));
        secondBalance.setQuantityReserved(new BigDecimal("8.00"));
        secondBalance.setQuantityBlocked(BigDecimal.ZERO);
        entityManager.persist(secondBalance);

        InventoryReservation plan = claim(material, false, ReservationType.MATERIAL, ReservationStatus.RESERVED);
        plan.setOrderId(orderId);
        plan.setIngredientId(material.getReferenceId());
        plan.setQuantity(new BigDecimal("10.00"));
        InventoryReservationBatchAllocation allocOne = new InventoryReservationBatchAllocation();
        allocOne.setInventoryBatch(firstBatch);
        allocOne.setQuantity(new BigDecimal("2.00"));
        allocOne.setStatus(ReservationStatus.RESERVED);
        plan.addBatchAllocation(allocOne);
        InventoryReservationBatchAllocation allocTwo = new InventoryReservationBatchAllocation();
        allocTwo.setInventoryBatch(secondBatch);
        allocTwo.setQuantity(new BigDecimal("8.00"));
        allocTwo.setStatus(ReservationStatus.RESERVED);
        plan.addBatchAllocation(allocTwo);
        entityManager.flush();
        entityManager.clear();

        JpaRepositoryFactory repos = new JpaRepositoryFactory(entityManager);
        InventoryBalanceRepository balances = repos.getRepository(InventoryBalanceRepository.class);
        InventoryReservationServiceImpl reservationService = new InventoryReservationServiceImpl(
                repository,
                repos.getRepository(InventoryItemRepository.class),
                repos.getRepository(InventoryLocationRepository.class),
                balances,
                repos.getRepository(InventoryTransactionRepository.class));

        // Deterministic ordering check on findForUpdateByBatchIdIn and findSalePlanBatchIds.
        assertThat(repository.findSalePlanBatchIds(orderId, variantId))
                .containsExactly(firstBatch.getId(), secondBatch.getId());
        assertThat(balances.findForUpdateByBatchIdIn(List.of(secondBatch.getId(), firstBatch.getId())))
                .extracting(b -> b.getInventoryBatch().getId())
                .containsExactly(firstBatch.getId(), secondBatch.getId());

        // Step 1: Return 1 of 3 -> releases 3.3333 (2.0000 drains firstBatch as RELEASED/0 to preserve FK + 1.3333 from secondBatch).
        reservationService.releaseRestockedMaterials(orderId, variantId, BigDecimal.ZERO, BigDecimal.ONE);
        entityManager.flush();
        entityManager.clear();

        InventoryReservation afterPartial = repository.findById(plan.getId()).orElseThrow();
        assertThat(afterPartial.getStatus()).isEqualTo(ReservationStatus.RESERVED);
        assertThat(afterPartial.getQuantity()).isEqualByComparingTo("6.6667");
        List<InventoryReservationBatchAllocation> activeAllocations = afterPartial.getBatchAllocations().stream()
                .filter(a -> a.getStatus() == ReservationStatus.RESERVED)
                .toList();
        assertThat(activeAllocations).hasSize(1);
        assertThat(activeAllocations.getFirst().getInventoryBatch().getId())
                .isEqualTo(secondBatch.getId());
        assertThat(activeAllocations.getFirst().getQuantity()).isEqualByComparingTo("6.6667");
        InventoryReservationBatchAllocation drainedAllocation = afterPartial.getBatchAllocations().stream()
                .filter(a -> a.getInventoryBatch().getId().equals(firstBatch.getId()))
                .findFirst().orElseThrow();
        assertThat(drainedAllocation.getStatus()).isEqualTo(ReservationStatus.RELEASED);
        assertThat(drainedAllocation.getQuantity()).isEqualByComparingTo("0.0000");
        assertThat(balances.findById(firstBalance.getId()).orElseThrow().getQuantityReserved())
                .isEqualByComparingTo("10.0000");
        assertThat(balances.findById(secondBalance.getId()).orElseThrow().getQuantityReserved())
                .isEqualByComparingTo("6.6667");

        // Step 2: Production takes over the remaining planned reservation cleanly.
        BigDecimal takenOver = reservationService.releasePlannedMaterials(
                variantId, material.getId(), new BigDecimal("6.6667"));
        entityManager.flush();
        entityManager.clear();

        assertThat(takenOver).isEqualByComparingTo("6.6667");
        InventoryReservation afterProduction = repository.findById(plan.getId()).orElseThrow();
        assertThat(afterProduction.getStatus()).isEqualTo(ReservationStatus.RELEASED);
        assertThat(afterProduction.getQuantity()).isEqualByComparingTo("0.00");
        assertThat(balances.findById(firstBalance.getId()).orElseThrow().getQuantityReserved())
                .isEqualByComparingTo("10.00");
        assertThat(balances.findById(secondBalance.getId()).orElseThrow().getQuantityReserved())
                .isEqualByComparingTo("0.00");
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

    @Test
    void fractionalKgMaterialReserveReleaseAndConsumePreserveFourDecimalPrecisionAcrossBatches() {
        material.setStatus(InventoryStatus.ACTIVE);
        location.setStatus(InventoryStatus.ACTIVE);
        location.setType(InventoryLocationType.WAREHOUSE);
        location.setBranchId(UUID.randomUUID());

        InventoryBatch earlyBatch = new InventoryBatch();
        earlyBatch.setInventoryItem(material);
        earlyBatch.setBatchCode("KG-BATCH-1");
        earlyBatch.setStatus(InventoryBatchStatus.AVAILABLE);
        earlyBatch.setExpiryDate(LocalDate.now().plusDays(10));
        earlyBatch.setReceivedAt(Instant.parse("2026-09-01T00:00:00Z"));
        entityManager.persist(earlyBatch);

        InventoryBatch laterBatch = new InventoryBatch();
        laterBatch.setInventoryItem(material);
        laterBatch.setBatchCode("KG-BATCH-2");
        laterBatch.setStatus(InventoryBatchStatus.AVAILABLE);
        laterBatch.setExpiryDate(LocalDate.now().plusDays(20));
        laterBatch.setReceivedAt(Instant.parse("2026-09-02T00:00:00Z"));
        entityManager.persist(laterBatch);

        InventoryBalance firstBalance = new InventoryBalance();
        firstBalance.setInventoryItem(material);
        firstBalance.setInventoryBatch(earlyBatch);
        firstBalance.setLocation(location);
        firstBalance.setQuantityOnHand(new BigDecimal("0.0150"));
        firstBalance.setQuantityReserved(BigDecimal.ZERO);
        firstBalance.setQuantityBlocked(BigDecimal.ZERO);
        entityManager.persist(firstBalance);

        InventoryBalance secondBalance = new InventoryBalance();
        secondBalance.setInventoryItem(material);
        secondBalance.setInventoryBatch(laterBatch);
        secondBalance.setLocation(location);
        secondBalance.setQuantityOnHand(new BigDecimal("0.0250"));
        secondBalance.setQuantityReserved(BigDecimal.ZERO);
        secondBalance.setQuantityBlocked(BigDecimal.ZERO);
        entityManager.persist(secondBalance);
        entityManager.flush();
        entityManager.clear();

        JpaRepositoryFactory repos = new JpaRepositoryFactory(entityManager);
        InventoryBalanceRepository balances = repos.getRepository(InventoryBalanceRepository.class);
        InventoryTransactionRepository transactions = repos.getRepository(InventoryTransactionRepository.class);
        InventoryReservationServiceImpl reservationService = new InventoryReservationServiceImpl(
                repository,
                repos.getRepository(InventoryItemRepository.class),
                repos.getRepository(InventoryLocationRepository.class),
                balances,
                transactions);

        // 1) Reserve 0.001 kg (1g) and release cleanly: must NOT truncate to 0.00.
        UUID packingSmall = UUID.randomUUID();
        reservationService.reserveMaterials(new ReserveMaterialOrderRequest(
                packingSmall, location.getBranchId(), 1, null,
                List.of(new ReserveMaterialLineRequest(
                        null, variantId, material.getReferenceId(), material.getId(), location.getId(),
                        new BigDecimal("0.001")))));
        entityManager.flush();
        entityManager.clear();

        assertThat(balances.findById(firstBalance.getId()).orElseThrow().getQuantityReserved())
                .isEqualByComparingTo("0.0010");
        assertThat(balances.findById(firstBalance.getId()).orElseThrow().getAvailableQuantity())
                .isEqualByComparingTo("0.0140");

        reservationService.releaseMaterials(new ReleaseInventoryReservationOrderRequest(packingSmall));
        entityManager.flush();
        entityManager.clear();

        assertThat(balances.findById(firstBalance.getId()).orElseThrow().getQuantityReserved())
                .isEqualByComparingTo("0.0000");
        assertThat(balances.findById(firstBalance.getId()).orElseThrow().getQuantityOnHand())
                .isEqualByComparingTo("0.0150");

        // 2) Reserve 0.025 kg (25g) splitting across FEFO batches (0.0150 + 0.0100), then consume.
        UUID packingSplit = UUID.randomUUID();
        reservationService.reserveMaterials(new ReserveMaterialOrderRequest(
                packingSplit, location.getBranchId(), 1, null,
                List.of(new ReserveMaterialLineRequest(
                        null, variantId, material.getReferenceId(), material.getId(), location.getId(),
                        new BigDecimal("0.025")))));
        entityManager.flush();
        entityManager.clear();

        assertThat(balances.findById(firstBalance.getId()).orElseThrow().getQuantityReserved())
                .isEqualByComparingTo("0.0150");
        assertThat(balances.findById(secondBalance.getId()).orElseThrow().getQuantityReserved())
                .isEqualByComparingTo("0.0100");

        reservationService.consumeMaterials(
                packingSplit,
                InventoryTransactionType.SALE_OUT,
                InventoryReferenceType.CUSTOM_BUNDLE_PACKING,
                packingSplit.toString(),
                "PXB-00099");
        entityManager.flush();
        entityManager.clear();

        InventoryBalance finalFirst = balances.findById(firstBalance.getId()).orElseThrow();
        InventoryBalance finalSecond = balances.findById(secondBalance.getId()).orElseThrow();
        assertThat(finalFirst.getQuantityOnHand()).isEqualByComparingTo("0.0000");
        assertThat(finalFirst.getQuantityReserved()).isEqualByComparingTo("0.0000");
        assertThat(finalSecond.getQuantityOnHand()).isEqualByComparingTo("0.0150");
        assertThat(finalSecond.getQuantityReserved()).isEqualByComparingTo("0.0000");

        // Verify movement ledger recorded exact 4-decimal quantities without rounding to 0.02 / 0.01.
        List<InventoryTransactionLine> ledgerLines = entityManager.createQuery(
                        "select l from InventoryTransactionLine l where l.transaction.transactionCode = :code order by l.id",
                        InventoryTransactionLine.class)
                .setParameter("code", "PXB-00099")
                .getResultList();
        assertThat(ledgerLines).hasSize(2);
        BigDecimal totalConsumed = ledgerLines.stream()
                .map(InventoryTransactionLine::getQuantity)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(totalConsumed).isEqualByComparingTo("-0.0250");
    }

    private List<InventoryReservation> find(UUID itemId, ReservationType type, ReservationStatus status) {
        return repository.findByProductVariantIdAndInventoryItem_IdAndReservationTypeAndStatusOrderByCreatedAtAsc(
                variantId, itemId, type, status);
    }

    @Test
    void partialBackorderThenTwoReceiptsPersistAllocationsAndRefillSaleOnlyAfterProduction() {
        location.setStatus(InventoryStatus.ACTIVE);
        material.setStatus(InventoryStatus.ACTIVE);
        var batch = new InventoryBatch();
        batch.setInventoryItem(material);
        batch.setBatchCode("BACKORDER-TEA");
        batch.setStatus(InventoryBatchStatus.AVAILABLE);
        batch.setReceivedAt(Instant.now());
        entityManager.persist(batch);
        var stock = new InventoryBalance();
        stock.setLocation(location);
        stock.setInventoryBatch(batch);
        stock.setInventoryItem(material);
        stock.setQuantityOnHand(new BigDecimal("60"));
        stock.setQuantityReserved(new BigDecimal("40"));
        stock.setQuantityBlocked(BigDecimal.ZERO);
        entityManager.persist(stock);
        var sale = claim(material, false, ReservationType.MATERIAL, ReservationStatus.RESERVED);
        sale.setQuantity(new BigDecimal("40"));
        sale.setIngredientId(material.getReferenceId());
        var source = new InventoryReservationBatchAllocation();
        source.setInventoryBatch(batch);
        source.setQuantity(sale.getQuantity());
        sale.addBatchAllocation(source);
        var order = new ProductionOrder();
        order.setOrderCode("LSX-BACKORDER");
        order.setLocationId(location.getId());
        order.setProductVariant(item(InventoryItemType.PRODUCT_VARIANT));
        order.setSourceOrderId(UUID.randomUUID());
        order.setPlannedQuantity(BigDecimal.TEN);
        var line = new ProductionOrderLine();
        line.setIngredient(material);
        line.setRequiredQuantity(new BigDecimal("100"));
        order.addLine(line);
        entityManager.persist(order);
        entityManager.flush();
        entityManager.clear();

        var repos = new JpaRepositoryFactory(entityManager);
        var balances = repos.getRepository(InventoryBalanceRepository.class);
        var items = repos.getRepository(InventoryItemRepository.class);
        var locations = repos.getRepository(InventoryLocationRepository.class);
        var transactions = repos.getRepository(InventoryTransactionRepository.class);
        var reservations = new InventoryReservationServiceImpl(repository, items, locations, balances, transactions);
        var pendingMaterials = new PendingMaterialService(repository, balances,
                repos.getRepository(InventoryReplenishmentPolicyRepository.class), new InventoryStockMutationService(balances, null));
        var orders = new ProductionOrderServiceImpl(repos.getRepository(ProductionOrderRepository.class),
                null, items, locations, repos.getRepository(InventoryBatchRepository.class), balances,
                transactions, null, null, reservations, null, null, null);

        assertThat(orders.reserveMaterialsForSourceOrder(order.getId())).isFalse();
        entityManager.flush();
        entityManager.clear();
        assertThat(repository.sumPendingSaleMaterialsByLocation(location.getId())).singleElement()
                .satisfies(row -> assertThat((BigDecimal) row[1]).isEqualByComparingTo("80"));

        var current = entityManager.find(InventoryBalance.class, stock.getId());
        current.setQuantityOnHand(new BigDecimal("90"));
        assertThat(orders.reserveMaterialsForSourceOrder(order.getId())).isFalse();
        pendingMaterials.reservePendingMaterials(location.getId(), Set.of(material.getId()));
        entityManager.flush();
        entityManager.clear();
        assertThat(repository.sumPendingSaleMaterialsByLocation(location.getId())).singleElement()
                .satisfies(row -> assertThat((BigDecimal) row[1]).isEqualByComparingTo("50"));

        entityManager.find(InventoryBalance.class, stock.getId()).setQuantityOnHand(new BigDecimal("150"));
        for (int attempt = 0; attempt < 2; attempt++) {
            assertThat(orders.reserveMaterialsForSourceOrder(order.getId())).isTrue();
            pendingMaterials.reservePendingMaterials(location.getId(), Set.of(material.getId()));
            entityManager.flush();
            entityManager.clear();
        }
        assertThat(repository.sumPendingSaleMaterialsByLocation(location.getId())).isEmpty();
        var saved = entityManager.find(ProductionOrder.class, order.getId());
        assertThat(saved.getStatus()).isEqualTo(ProductionOrderStatus.PENDING_APPROVAL);
        assertThat(saved.getLines().getFirst().getAllocations()).singleElement()
                .satisfies(a -> assertThat(a.getReservedQuantity()).isEqualByComparingTo("100"));
        var refilled = entityManager.find(InventoryReservation.class, sale.getId());
        assertThat(refilled.getQuantity()).isEqualByComparingTo("40");
        assertThat(refilled.getBatchAllocations()).hasSize(1);
        assertThat(entityManager.find(InventoryBalance.class, stock.getId()).getAvailableQuantity())
                .isEqualByComparingTo("10");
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
