package org.hvtra.iventoryservice.reservation;

import jakarta.persistence.EntityManager;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.hvtra.iventoryservice.domain.entity.InventoryBalance;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.InventoryReservation;
import org.hvtra.iventoryservice.domain.entity.InventoryReservationBatchAllocation;
import org.hvtra.iventoryservice.domain.entity.batch.InventoryBatch;
import org.hvtra.iventoryservice.domain.enums.InventoryBatchStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryLocationType;
import org.hvtra.iventoryservice.domain.enums.InventoryStatus;
import org.hvtra.iventoryservice.domain.enums.ReservationReferenceType;
import org.hvtra.iventoryservice.domain.enums.ReservationStatus;
import org.hvtra.iventoryservice.domain.enums.ReservationType;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.transaction.repository.InventoryTransactionRepository;
import org.hvtra.iventoryservice.reservation.dto.request.ReleaseInventoryReservationOrderRequest;
import org.hvtra.iventoryservice.reservation.repository.InventoryReservationRepository;
import org.hvtra.iventoryservice.reservation.service.InventoryReservationService;
import org.hvtra.iventoryservice.reservation.service.InventoryReservationServiceImpl;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Đơn chờ hàng ("mua trước trừ sau phải khóa"): khóa phần hàng đang có ở kho + kệ của chi nhánh cho đơn.
 * Repository thật và proxy transaction trên H2 trong bộ nhớ.
 */
class BackorderStockHoldTest {

    private static final Instant NO_EXPIRY = Instant.parse("9999-12-31T00:00:00Z");

    private static SessionFactory factory;
    private EntityManager em;
    private TransactionTemplate tx;
    private InventoryReservationService service;
    private InventoryReservationRepository reservations;
    private Fixture fixture;
    private UUID order;

    @BeforeAll
    static void database() {
        factory = new Configuration().addAnnotatedClass(InventoryItem.class)
                .addAnnotatedClass(InventoryLocation.class).addAnnotatedClass(InventoryBatch.class)
                .addAnnotatedClass(InventoryBalance.class).addAnnotatedClass(InventoryReservation.class)
                .addAnnotatedClass(InventoryReservationBatchAllocation.class)
                .setProperty("hibernate.connection.driver_class", "org.h2.Driver")
                .setProperty("hibernate.connection.url",
                        "jdbc:h2:mem:backorder-hold;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=5000")
                .setProperty("hibernate.hbm2ddl.auto", "create-drop").setProperty("hibernate.show_sql", "false")
                .setProperty("hibernate.connection.pool_size", "8").buildSessionFactory();
    }

    @AfterAll
    static void closeDatabase() {
        if (factory != null) {
            factory.close();
        }
    }

    @BeforeEach
    void setUp() {
        em = SharedEntityManagerCreator.createSharedEntityManager(factory);
        JpaTransactionManager manager = new JpaTransactionManager(factory);
        tx = new TransactionTemplate(manager);
        JpaRepositoryFactory repos = new JpaRepositoryFactory(em);
        reservations = repos.getRepository(InventoryReservationRepository.class);
        InventoryReservationServiceImpl target = new InventoryReservationServiceImpl(
                reservations, repos.getRepository(InventoryItemRepository.class),
                repos.getRepository(InventoryLocationRepository.class),
                repos.getRepository(InventoryBalanceRepository.class),
                mock(InventoryTransactionRepository.class));
        ProxyFactory proxy = new ProxyFactory(target);
        proxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        service = (InventoryReservationService) proxy.getProxy();
        fixture = inTransaction(this::fixture);
        order = UUID.randomUUID();
    }

    @Test
    void partialAvailability_locksWhatIsThereAcrossShelfAndWarehouse() {
        stock(fixture.shelf(), "1", 3);
        stock(fixture.warehouse(), "1", 30);

        BigDecimal held = hold("5");

        assertThat(held).isEqualByComparingTo("2");
        assertThat(available()).isEqualByComparingTo("0");
        assertThat(reserved()).isEqualByComparingTo("2");
        assertThat(heldForOrder()).isEqualByComparingTo("2");
        inTransaction(db -> {
            assertThat(claims(order)).hasSize(2)
                    .allMatch(r -> r.getStatus() == ReservationStatus.RESERVED)
                    .allMatch(r -> NO_EXPIRY.equals(r.getExpiresAt()))
                    .allMatch(r -> r.getReservationType() == ReservationType.PRODUCT_VARIANT)
                    .allMatch(r -> r.getReferenceType() == ReservationReferenceType.SALE);
            return null;
        });
    }

    @Test
    void fullShortage_reservesNothing() {
        BigDecimal held = hold("5");

        assertThat(held).isEqualByComparingTo("0");
        inTransaction(db -> {
            assertThat(claims(order)).isEmpty();
            return null;
        });
    }

    @Test
    void availablePlusReservedAlwaysAddUp() {
        stock(fixture.shelf(), "4", 3);
        stock(fixture.warehouse(), "6", 30);
        BigDecimal availableBefore = available();

        BigDecimal held = hold("7");

        assertThat(held).isEqualByComparingTo("7");
        assertThat(availableBefore.subtract(available())).isEqualByComparingTo(held);
        assertThat(available().add(reserved())).isEqualByComparingTo(onHand());
        // FEFO: lô trên kệ hết hạn sớm hơn nên giữ hết trước, phần còn lại lấy trong kho.
        assertThat(reservedAt(fixture.shelf())).isEqualByComparingTo("4");
        assertThat(reservedAt(fixture.warehouse())).isEqualByComparingTo("3");
    }

    @Test
    void fefoSpansLocations_earliestExpiryFirstEvenInWarehouse() {
        stock(fixture.shelf(), "5", 30);
        stock(fixture.warehouse(), "5", 3);

        hold("4");

        assertThat(reservedAt(fixture.warehouse())).isEqualByComparingTo("4");
        assertThat(reservedAt(fixture.shelf())).isEqualByComparingTo("0");
    }

    @Test
    void repeatedPrepare_topsUpToTargetButNeverDoubleReserves() {
        stock(fixture.shelf(), "2", 3);

        assertThat(hold("5")).isEqualByComparingTo("2");
        assertThat(hold("5")).isEqualByComparingTo("2");
        assertThat(reserved()).isEqualByComparingTo("2");

        // Hàng mới về kho: lần "Kiểm tra hàng" sau giữ bù cho đủ, không vượt số khách đặt.
        stock(fixture.warehouse(), "10", 30);
        assertThat(hold("5")).isEqualByComparingTo("5");
        assertThat(hold("5")).isEqualByComparingTo("5");
        assertThat(reserved()).isEqualByComparingTo("5");
        assertThat(heldForOrder()).isEqualByComparingTo("5");
        inTransaction(db -> {
            assertThat(claims(order)).hasSize(2);
            return null;
        });
    }

    @Test
    void draftHoldIsConvertedToNonExpiringAndCountedOnce() {
        stock(fixture.shelf(), "3", 3);
        stock(fixture.warehouse(), "4", 30);
        InventoryLocation shelf = inTransaction(db -> db.find(InventoryLocation.class, fixture.shelf()));
        service.holdUpTo(order, fixture.variant(), shelf, new BigDecimal("2"), Instant.now().plusSeconds(900));
        assertThat(reserved()).isEqualByComparingTo("2");

        BigDecimal held = hold("5");

        assertThat(held).isEqualByComparingTo("5");
        assertThat(reserved()).isEqualByComparingTo("5");
        inTransaction(db -> {
            assertThat(claims(order)).allMatch(r -> NO_EXPIRY.equals(r.getExpiresAt()));
            return null;
        });
    }

    @Test
    void expiryJobNeverReleasesBackorderHolds() {
        stock(fixture.shelf(), "5", 3);
        InventoryLocation shelf = inTransaction(db -> db.find(InventoryLocation.class, fixture.shelf()));
        // Hóa đơn nháp đã quá hạn giữ, nhưng đơn vừa thành đơn chờ hàng trước lượt chạy của job.
        service.holdUpTo(order, fixture.variant(), shelf, new BigDecimal("2"), Instant.now().minusSeconds(1));
        hold("3");
        // Đối chứng: một hóa đơn nháp khác quá hạn thì job vẫn nhả.
        UUID draft = UUID.randomUUID();
        service.holdUpTo(draft, fixture.variant(), shelf, new BigDecimal("1"), Instant.now().minusSeconds(1));

        int expired = service.expireReservations();

        assertThat(expired).isEqualTo(1);
        assertThat(heldForOrder()).isEqualByComparingTo("3");
        assertThat(reserved()).isEqualByComparingTo("3");
        inTransaction(db -> {
            assertThat(claims(draft)).allMatch(r -> r.getStatus() == ReservationStatus.EXPIRED);
            return null;
        });
    }

    @Test
    void cancellingTheOrderReleasesTheLock() {
        stock(fixture.shelf(), "3", 3);
        hold("3");

        service.releaseOrder(new ReleaseInventoryReservationOrderRequest(order));

        assertThat(reserved()).isEqualByComparingTo("0");
        assertThat(available()).isEqualByComparingTo("3");
    }

    @Test
    void twoOrdersRacingForTheSameUnits_neverOverReserve() throws Exception {
        stock(fixture.shelf(), "3", 3);
        UUID other = UUID.randomUUID();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        List<UUID> orders = List.of(order, other);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var tasks = orders.stream().map(orderId -> pool.submit(() -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                return service.holdForBackorder(orderId, fixture.variant(), fixture.branch(), new BigDecimal("3"));
            })).toList();
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            BigDecimal total = BigDecimal.ZERO;
            for (var task : tasks) {
                total = total.add(task.get(10, TimeUnit.SECONDS));
            }
            assertThat(total).isEqualByComparingTo("3");
        }
        assertThat(reserved()).isEqualByComparingTo("3");
        assertThat(available()).isEqualByComparingTo("0");
    }

    // ------------------------------------------------------------------ fixtures

    private BigDecimal hold(String quantity) {
        return service.holdForBackorder(order, fixture.variant(), fixture.branch(), new BigDecimal(quantity));
    }

    private <T> T inTransaction(Function<EntityManager, T> work) {
        return tx.execute(status -> work.apply(em));
    }

    private Fixture fixture(EntityManager db) {
        InventoryItem item = new InventoryItem();
        item.setReferenceId(UUID.randomUUID());
        item.setItemType(InventoryItemType.PRODUCT_VARIANT);
        item.setStatus(InventoryStatus.ACTIVE);
        db.persist(item);
        UUID branch = UUID.randomUUID();
        InventoryLocation warehouse = location(branch, "KHO", InventoryLocationType.WAREHOUSE, null);
        db.persist(warehouse);
        InventoryLocation shelf = location(branch, "KE", InventoryLocationType.SHELF, warehouse);
        db.persist(shelf);
        return new Fixture(item.getId(), item.getReferenceId(), branch, warehouse.getId(), shelf.getId());
    }

    private InventoryLocation location(UUID branch, String code, InventoryLocationType type,
                                       InventoryLocation parent) {
        InventoryLocation location = new InventoryLocation();
        location.setBranchId(branch);
        location.setCode(code + "-" + UUID.randomUUID());
        location.setName(code);
        location.setType(type);
        location.setStatus(InventoryStatus.ACTIVE);
        location.setParentLocation(parent);
        return location;
    }

    private void stock(UUID locationId, String onHand, int expiresInDays) {
        inTransaction(db -> {
            InventoryItem item = db.find(InventoryItem.class, fixture.item());
            InventoryBatch batch = new InventoryBatch();
            batch.setInventoryItem(item);
            batch.setBatchCode("LO-" + UUID.randomUUID());
            batch.setStatus(InventoryBatchStatus.AVAILABLE);
            batch.setExpiryDate(LocalDate.now().plusDays(expiresInDays));
            batch.setReceivedAt(Instant.parse("2026-01-01T00:00:00Z"));
            db.persist(batch);
            InventoryBalance balance = new InventoryBalance();
            balance.setInventoryItem(item);
            balance.setInventoryBatch(batch);
            balance.setLocation(db.find(InventoryLocation.class, locationId));
            balance.setQuantityOnHand(new BigDecimal(onHand));
            db.persist(balance);
            return null;
        });
    }

    private List<InventoryBalance> balances() {
        return em.createQuery("select b from InventoryBalance b where b.inventoryItem.id = :item",
                InventoryBalance.class).setParameter("item", fixture.item()).getResultList();
    }

    private List<InventoryReservation> claims(UUID orderId) {
        return em.createQuery("select r from InventoryReservation r where r.orderId = :id",
                InventoryReservation.class).setParameter("id", orderId).getResultList();
    }

    private BigDecimal available() {
        return inTransaction(db -> balances().stream().map(InventoryBalance::getAvailableQuantity)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    private BigDecimal reserved() {
        return inTransaction(db -> balances().stream().map(InventoryBalance::getQuantityReserved)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    private BigDecimal onHand() {
        return inTransaction(db -> balances().stream().map(InventoryBalance::getQuantityOnHand)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    private BigDecimal reservedAt(UUID locationId) {
        return inTransaction(db -> balances().stream()
                .filter(balance -> balance.getLocation().getId().equals(locationId))
                .map(InventoryBalance::getQuantityReserved)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    private BigDecimal heldForOrder() {
        return inTransaction(db -> reservations.sumOrderQuantity(order, fixture.item(),
                ReservationType.PRODUCT_VARIANT, ReservationStatus.RESERVED));
    }

    private record Fixture(UUID item, UUID variant, UUID branch, UUID warehouse, UUID shelf) {
    }
}
