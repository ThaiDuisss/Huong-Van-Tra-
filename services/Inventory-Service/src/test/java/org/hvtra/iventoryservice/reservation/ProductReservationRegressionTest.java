package org.hvtra.iventoryservice.reservation;

import jakarta.persistence.EntityManager;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.hvtra.iventoryservice.domain.entity.*;
import org.hvtra.iventoryservice.domain.entity.batch.InventoryBatch;
import org.hvtra.iventoryservice.domain.enums.*;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.transaction.repository.InventoryTransactionRepository;
import org.hvtra.iventoryservice.reservation.dto.request.*;
import org.hvtra.iventoryservice.reservation.repository.InventoryReservationRepository;
import org.hvtra.iventoryservice.reservation.service.InventoryReservationService;
import org.hvtra.iventoryservice.reservation.service.InventoryReservationServiceImpl;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.hvtra.iventoryservice.shared.exception.MissingInventoryReservationException;
import org.hvtra.iventoryservice.shared.exception.OutOfStockException;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.junit.jupiter.api.*;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** Real repositories and transactional service proxy, only H2 in memory. Not MySQL evidence. */
class ProductReservationRegressionTest {
    private static SessionFactory factory;
    private EntityManager em;
    private TransactionTemplate tx;
    private InventoryReservationService service;
    private Fixture fixture;
    private UUID order;

    @BeforeAll
    static void database() {
        factory = new Configuration().addAnnotatedClass(InventoryItem.class)
                .addAnnotatedClass(InventoryLocation.class).addAnnotatedClass(InventoryBatch.class)
                .addAnnotatedClass(InventoryBalance.class).addAnnotatedClass(InventoryReservation.class)
                .addAnnotatedClass(InventoryReservationBatchAllocation.class)
                .setProperty("hibernate.connection.driver_class", "org.h2.Driver")
                .setProperty("hibernate.connection.url", "jdbc:h2:mem:product-crr;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=5000")
                .setProperty("hibernate.hbm2ddl.auto", "create-drop").setProperty("hibernate.show_sql", "false")
                .setProperty("hibernate.connection.pool_size", "8").buildSessionFactory();
    }

    @AfterAll
    static void closeDatabase() { if (factory != null) factory.close(); }

    @BeforeEach
    void setup() {
        em = SharedEntityManagerCreator.createSharedEntityManager(factory);
        JpaTransactionManager manager = new JpaTransactionManager(factory);
        tx = new TransactionTemplate(manager);
        JpaRepositoryFactory repos = new JpaRepositoryFactory(em);
        InventoryReservationServiceImpl target = new InventoryReservationServiceImpl(
                repos.getRepository(InventoryReservationRepository.class), repos.getRepository(InventoryItemRepository.class),
                repos.getRepository(InventoryLocationRepository.class), repos.getRepository(InventoryBalanceRepository.class),
                mock(InventoryTransactionRepository.class));
        ProxyFactory proxy = new ProxyFactory(target);
        proxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        service = (InventoryReservationService) proxy.getProxy();
        fixture = inTransaction(db -> fixture(db, InventoryItemType.PRODUCT_VARIANT));
        order = UUID.randomUUID();
    }

    private <T> T inTransaction(Function<EntityManager, T> work) {
        return tx.execute(status -> work.apply(em));
    }

    private Fixture fixture(EntityManager db, InventoryItemType type) {
        InventoryItem item = new InventoryItem(); item.setReferenceId(UUID.randomUUID()); item.setItemType(type);
        item.setStatus(InventoryStatus.ACTIVE); db.persist(item);
        InventoryLocation location = new InventoryLocation(); location.setCode("FIXTURE-" + UUID.randomUUID());
        location.setName("Local fixture"); location.setBranchId(UUID.randomUUID());
        location.setType(InventoryLocationType.WAREHOUSE); location.setStatus(InventoryStatus.ACTIVE); db.persist(location);
        for (int day : List.of(30, 3)) {
            InventoryBatch batch = new InventoryBatch(); batch.setInventoryItem(item); batch.setBatchCode("LOCAL-" + day);
            batch.setStatus(InventoryBatchStatus.AVAILABLE); batch.setExpiryDate(LocalDate.now().plusDays(day));
            batch.setReceivedAt(Instant.parse("2026-01-01T00:00:00Z")); db.persist(batch);
            InventoryBalance balance = new InventoryBalance(); balance.setInventoryItem(item);
            balance.setInventoryBatch(batch); balance.setLocation(location); balance.setQuantityOnHand(new BigDecimal("100"));
            db.persist(balance);
        }
        return new Fixture(item.getId(), item.getReferenceId(), location.getId(), location.getBranchId());
    }

    private void apply(Fixture f, String quantity) {
        service.apply(new ApplyInventoryReservationRequest(order, f.branch(), f.variant(), f.location(),
                new BigDecimal(quantity), Instant.now().plusSeconds(600)));
    }

    private List<InventoryBalance> balances(Fixture f) {
        return em.createQuery("select b from InventoryBalance b where b.inventoryItem.id = :item order by b.inventoryBatch.expiryDate", InventoryBalance.class)
                .setParameter("item", f.item()).getResultList();
    }

    private List<InventoryReservation> claims() {
        return em.createQuery("select r from InventoryReservation r where r.orderId = :id", InventoryReservation.class)
                .setParameter("id", order).getResultList();
    }

    private void assertStock(String onHand, String reserved) {
        inTransaction(db -> {
            assertThat(balances(fixture).stream().map(InventoryBalance::getQuantityOnHand).reduce(BigDecimal.ZERO, BigDecimal::add))
                    .isEqualByComparingTo(onHand);
            assertThat(balances(fixture).stream().map(InventoryBalance::getQuantityReserved).reduce(BigDecimal.ZERO, BigDecimal::add))
                    .isEqualByComparingTo(reserved);
            return null;
        });
    }

    @Test
    void reserveAndConfirmTenExactlyOnceAcrossTwoHundred() {
        apply(fixture, "10"); apply(fixture, "10"); assertStock("200", "10");
        inTransaction(db -> { assertThat(balances(fixture).getFirst().getQuantityReserved()).isEqualByComparingTo("10"); return null; });
        service.confirmOrder(new ConfirmInventoryReservationOrderRequest(order));
        service.confirmOrder(new ConfirmInventoryReservationOrderRequest(order));
        service.releaseOrder(new ReleaseInventoryReservationOrderRequest(order));
        assertStock("190", "0");
        inTransaction(db -> {
            assertThat(claims().getFirst().getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
            assertThat(claims().getFirst().getBatchAllocations()).allMatch(a -> a.getStatus() == ReservationStatus.CONFIRMED);
            return null;
        });
    }

    @Test
    void releaseOnlyOwnedTenAndPreserveUnrelatedReservationsAndBlockedStock() {
        inTransaction(db -> { balances(fixture).forEach(b -> { b.setQuantityReserved(new BigDecimal("20")); b.setQuantityBlocked(BigDecimal.TEN); }); return null; });
        apply(fixture, "10"); assertStock("200", "50");
        service.releaseOrder(new ReleaseInventoryReservationOrderRequest(order));
        service.releaseOrder(new ReleaseInventoryReservationOrderRequest(order));
        assertStock("200", "40");
        inTransaction(db -> { assertThat(balances(fixture)).allMatch(b -> b.getQuantityBlocked().compareTo(BigDecimal.TEN) == 0); return null; });
    }

    @Test
    void confirmationPreservesUnrelatedSalesAndProductionQuantities() {
        inTransaction(db -> {
            balances(fixture).forEach(b -> {
                b.setQuantityReserved(new BigDecimal("20")); b.setQuantityBlocked(BigDecimal.TEN);
            }); return null;
        });
        apply(fixture, "10");
        service.confirmOrder(new ConfirmInventoryReservationOrderRequest(order));
        assertStock("190", "40");
        inTransaction(db -> {
            assertThat(balances(fixture)).allMatch(b -> b.getQuantityBlocked().compareTo(BigDecimal.TEN) == 0);
            return null;
        });
    }

    @Test
    void splitsByFefoAndSupportsTargetReductionAndIncrease() {
        apply(fixture, "150"); assertStock("200", "150");
        apply(fixture, "125");
        inTransaction(db -> {
            assertThat(balances(fixture).getFirst().getQuantityReserved()).isEqualByComparingTo("100");
            assertThat(balances(fixture).getLast().getQuantityReserved()).isEqualByComparingTo("25"); return null;
        });
        apply(fixture, "180"); service.confirmOrder(new ConfirmInventoryReservationOrderRequest(order));
        assertStock("20", "0");
    }

    @Test
    void releasedAllocationCanBeReusedWithoutDuplicateBatchRows() {
        apply(fixture, "150"); apply(fixture, "0"); apply(fixture, "125");
        assertStock("200", "125");
        inTransaction(db -> { assertThat(claims().getFirst().getBatchAllocations()).hasSize(2); return null; });
    }

    @Test
    void insufficientTotalRollsBackWithoutParentOrStockMutation() {
        assertThatThrownBy(() -> apply(fixture, "225")).isInstanceOf(OutOfStockException.class);
        assertStock("200", "0");
        inTransaction(db -> { assertThat(claims()).isEmpty(); return null; });
    }

    @Test
    void unavailableAndExpiredBatchesCannotBeNewlyReserved() {
        inTransaction(db -> {
            balances(fixture).getFirst().getInventoryBatch().setStatus(InventoryBatchStatus.QUARANTINED);
            balances(fixture).getLast().getInventoryBatch().setExpiryDate(LocalDate.now().minusDays(1)); return null;
        });
        assertThatThrownBy(() -> apply(fixture, "1")).isInstanceOf(OutOfStockException.class);
        assertStock("200", "0");
    }

    @Test
    void historicalProductClaimWithoutAllocationsFailsClosedIncludingExpiry() {
        inTransaction(db -> {
            InventoryReservation r = new InventoryReservation();
            r.setReferenceType(ReservationReferenceType.SALE);
            r.setOrderId(order); r.setProductVariantId(fixture.variant());
            r.setInventoryItemProduct(db.find(InventoryItem.class, fixture.item()));
            r.setLocation(db.find(InventoryLocation.class, fixture.location())); r.setQuantity(BigDecimal.TEN);
            r.setExpiresAt(Instant.now().minusSeconds(1)); db.persist(r);
            balances(fixture).getFirst().setQuantityReserved(BigDecimal.TEN); return null;
        });
        assertThatThrownBy(() -> apply(fixture, "10")).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.confirmOrder(new ConfirmInventoryReservationOrderRequest(order))).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.releaseOrder(new ReleaseInventoryReservationOrderRequest(order))).isInstanceOf(BadRequestException.class);
        assertThat(service.expireReservations()).isZero(); assertStock("200", "10");
        inTransaction(db -> { assertThat(claims().getFirst().getBatchAllocations()).isEmpty(); return null; });
    }

    @Test
    void genericMaterialReleaseSupportsLegacyColumnAndPreservesOtherOwners() {
        Fixture material = inTransaction(db -> fixture(db, InventoryItemType.INGREDIENT));
        UUID claimId = inTransaction(db -> {
            InventoryBalance b = balances(material).getFirst(); b.setQuantityReserved(new BigDecimal("80")); b.setQuantityBlocked(BigDecimal.TEN);
            InventoryReservation r = new InventoryReservation();
            r.setReferenceType(ReservationReferenceType.SALE);
            r.setOrderId(order); r.setProductVariantId(fixture.variant());
            r.setReservationType(ReservationType.MATERIAL); r.setInventoryItemProduct(b.getInventoryItem());
            r.setLocation(b.getLocation()); r.setQuantity(new BigDecimal("20")); r.setExpiresAt(Instant.parse("9999-12-31T00:00:00Z"));
            InventoryReservationBatchAllocation a = new InventoryReservationBatchAllocation(); a.setInventoryBatch(b.getInventoryBatch());
            a.setQuantity(new BigDecimal("20")); r.addBatchAllocation(a); db.persist(r); return r.getId();
        });
        service.releaseItem(new ReleaseInventoryReservationItemRequest(order, fixture.variant(), material.location()));
        service.releaseOrder(new ReleaseInventoryReservationOrderRequest(order));
        inTransaction(db -> {
            InventoryReservation r = db.find(InventoryReservation.class, claimId);
            assertThat(r.getStatus()).isEqualTo(ReservationStatus.RELEASED);
            assertThat(r.getQuantity()).isEqualByComparingTo("0");
            assertThat(r.getBatchAllocations().getFirst().getStatus()).isEqualTo(ReservationStatus.RELEASED);
            InventoryBalance b = balances(material).getFirst(); assertThat(b.getQuantityReserved()).isEqualByComparingTo("60");
            assertThat(b.getQuantityBlocked()).isEqualByComparingTo("10"); assertThat(b.getQuantityOnHand()).isEqualByComparingTo("100"); return null;
        });
    }

    @Test
    void malformedAllocationOrWrongBatchRollsBackRelease() {
        apply(fixture, "10");
        Fixture foreign = inTransaction(db -> fixture(db, InventoryItemType.PRODUCT_VARIANT));
        inTransaction(db -> { claims().getFirst().getBatchAllocations().getFirst().setInventoryBatch(balances(foreign).getFirst().getInventoryBatch()); return null; });
        assertThatThrownBy(() -> service.releaseOrder(new ReleaseInventoryReservationOrderRequest(order))).isInstanceOf(BadRequestException.class);
        assertStock("200", "10");
    }

    @Test
    void failureOnSecondClaimRollsBackEarlierConfirmationAndStatuses() {
        Fixture second = inTransaction(db -> fixture(db, InventoryItemType.PRODUCT_VARIANT));
        apply(fixture, "10"); apply(second, "10");
        inTransaction(db -> {
            claims().stream().max(Comparator.comparing(r -> r.getLocation().getId())).orElseThrow().setQuantity(new BigDecimal("11")); return null;
        });
        assertThatThrownBy(() -> service.confirmOrder(new ConfirmInventoryReservationOrderRequest(order))).isInstanceOf(BadRequestException.class);
        assertStock("200", "10");
        inTransaction(db -> {
            assertThat(claims()).allMatch(r -> r.getStatus() == ReservationStatus.RESERVED);
            assertThat(balances(second)).allMatch(b -> b.getQuantityOnHand().compareTo(new BigDecimal("100")) == 0); return null;
        });
    }

    @Test
    void concurrentFirstRequestsUseOneClaimInH2() throws Exception {
        race(() -> apply(fixture, "10"), () -> apply(fixture, "10"));
        assertStock("200", "10");
        inTransaction(db -> { assertThat(claims()).hasSize(1); return null; });
    }

    @Test
    void concurrentConfirmCancelHasOnlyOneTerminalEffectInH2() throws Exception {
        apply(fixture, "10");
        race(() -> {
            try { service.confirmOrder(new ConfirmInventoryReservationOrderRequest(order)); }
            catch (MissingInventoryReservationException expectedWhenCancelledFirst) { /* no stock write */ }
        }, () -> service.releaseOrder(new ReleaseInventoryReservationOrderRequest(order)));
        inTransaction(db -> {
            InventoryReservation r = claims().getFirst();
            assertThat(r.getStatus()).isIn(ReservationStatus.CONFIRMED, ReservationStatus.RELEASED);
            BigDecimal onHand = balances(fixture).stream().map(InventoryBalance::getQuantityOnHand).reduce(BigDecimal.ZERO, BigDecimal::add);
            assertThat(onHand).isEqualByComparingTo(r.getStatus() == ReservationStatus.CONFIRMED ? "190" : "200");
            assertThat(balances(fixture)).allMatch(b -> b.getQuantityReserved().signum() == 0); return null;
        });
    }

    private void race(Runnable first, Runnable second) throws Exception {
        CountDownLatch ready = new CountDownLatch(2); CountDownLatch go = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var tasks = List.of(first, second).stream().map(action -> pool.submit(() -> {
                ready.countDown();
                try { if (!go.await(5, TimeUnit.SECONDS)) throw new AssertionError("Fixture start timeout"); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new AssertionError(ex); }
                action.run();
            })).toList();
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue(); go.countDown();
            for (var task : tasks) task.get(10, TimeUnit.SECONDS);
        }
    }

    private record Fixture(UUID item, UUID variant, UUID location, UUID branch) { }
}
