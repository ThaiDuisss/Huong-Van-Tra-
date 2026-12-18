package org.hvtra.iventoryservice.reservation;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Entity;
import org.hvtra.commonservice.common_core.domain.constants.Role;
import org.hvtra.commonservice.common_core.domain.entity.InternalUserPrincipal;
import org.hvtra.commonservice.common_core.service.BusinessSequenceService;
import org.hvtra.iventoryservice.availability.service.SupplyLeadTimeService;
import org.hvtra.iventoryservice.batch.repository.InventoryBatchRepository;
import org.hvtra.iventoryservice.counting.mapper.AdjustmentMapper;
import org.hvtra.iventoryservice.counting.repository.InventoryAdjustmentRepository;
import org.hvtra.iventoryservice.counting.service.InventoryAdjustmentService;
import org.hvtra.iventoryservice.counting.service.InventoryAdjustmentServiceImpl;
import org.hvtra.iventoryservice.domain.entity.counting.InventoryCountLine;
import org.hvtra.iventoryservice.domain.entity.document.InventoryAdjustment;
import org.hvtra.iventoryservice.domain.entity.document.InventoryDocumentLine;
import org.hvtra.iventoryservice.domain.entity.document.InventoryDocumentBatchAllocation;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrder;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrderLine;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrderBatchAllocation;
import org.hvtra.iventoryservice.movement.repository.InventoryTransactionLineRepository;
import org.hvtra.iventoryservice.production.repository.ProductionOrderRepository;
import org.hvtra.iventoryservice.production.mapper.ProductionOrderMapper;
import org.hvtra.iventoryservice.production.service.ProductionOrderService;
import org.hvtra.iventoryservice.production.service.impl.ProductionOrderServiceImpl;
import org.hvtra.iventoryservice.integration.catalog.client.CatalogClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import java.util.Set;
import java.util.ArrayList;
import java.util.function.BiConsumer;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.Reader;
import java.sql.DriverManager;
import java.util.Properties;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.hvtra.iventoryservice.domain.entity.*;
import org.hvtra.iventoryservice.domain.entity.batch.InventoryBatch;
import org.hvtra.iventoryservice.domain.enums.*;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.movement.repository.InventoryTransactionRepository;
import org.hvtra.iventoryservice.reservation.dto.request.*;
import org.hvtra.iventoryservice.reservation.repository.InventoryReservationRepository;
import org.hvtra.iventoryservice.reservation.service.InventoryReservationService;
import org.hvtra.iventoryservice.reservation.service.InventoryReservationServiceImpl;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.hvtra.iventoryservice.shared.exception.MissingInventoryReservationException;
import org.hvtra.iventoryservice.shared.exception.OutOfStockException;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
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

/** Opt-in verification against a guarded, separate local MySQL instance only. */
@EnabledIfSystemProperty(named = "hvtra.mysql.verification.config", matches = ".+")
class MySqlInventoryConcurrencyVerificationTest {
    private static SessionFactory factory;
    private static Properties mysql;
    private EntityManager em;
    private TransactionTemplate tx;
    private InventoryReservationService service;
    private Fixture fixture;
    private UUID order;

    @BeforeAll
    static void database() {
        try {
            mysql = new Properties();
            try (Reader reader = Files.newBufferedReader(Path.of(System.getProperty("hvtra.mysql.verification.config")))) {
                mysql.load(reader);
            }
            String url = mysql.getProperty("url");
            if (url == null || !url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/hvtra_mysql_verify_[a-f0-9]+[?].*")) {
                throw new IllegalStateException("Only a separately identified loopback fixture DB is allowed");
            }
            try (var connection = DriverManager.getConnection(url, mysql.getProperty("user"), mysql.getProperty("password"));
                 var statement = connection.createStatement()) {
                try (var rs = statement.executeQuery("SELECT @@version, @@server_uuid, DATABASE(), @@transaction_isolation")) {
                    if (!rs.next() || !mysql.getProperty("version").equals(rs.getString(1))
                            || !mysql.getProperty("server_uuid").equals(rs.getString(2))
                            || "a5116344-6161-11f1-b832-aac623966e32".equals(rs.getString(2))
                            || !mysql.getProperty("schema").equals(rs.getString(3))
                            || !"REPEATABLE-READ".equals(rs.getString(4))) {
                        throw new IllegalStateException("MySQL fixture identity/isolation mismatch");
                    }
                }
                try (var rs = statement.executeQuery("SELECT environment_id FROM test_environment_identity")) {
                    if (!rs.next() || !mysql.getProperty("marker").equals(rs.getString(1))) {
                        throw new IllegalStateException("MySQL fixture ownership marker mismatch");
                    }
                }
            }
            Configuration configuration = new Configuration();
            var scanner = new ClassPathScanningCandidateComponentProvider(false);
            scanner.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
            for (var entity : scanner.findCandidateComponents("org.hvtra.iventoryservice.domain.entity")) {
                configuration.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
            }
            factory = configuration.setProperty("hibernate.connection.driver_class", "com.mysql.cj.jdbc.Driver")
                    .setProperty("hibernate.connection.url", url)
                    .setProperty("hibernate.connection.username", mysql.getProperty("user"))
                    .setProperty("hibernate.connection.password", mysql.getProperty("password"))
                    .setProperty("hibernate.hbm2ddl.auto", "create-drop")
                    .setProperty("hibernate.show_sql", "false")
                    .setProperty("hibernate.connection.pool_size", "12")
                    .buildSessionFactory();
            System.out.println("MYSQL_FIXTURE_IDENTITY_VERIFIED version=" + mysql.getProperty("version")
                    + " schema=" + mysql.getProperty("schema") + " isolation=REPEATABLE-READ");
        } catch (Exception error) {
            throw new IllegalStateException("Isolated MySQL setup failed: " + error.getClass().getSimpleName(), error);
        }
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
                repos.getRepository(InventoryTransactionRepository.class));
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
    void concurrentFirstRequestsUseOneClaimInMySql() throws Exception {
        race(() -> apply(fixture, "10"), () -> apply(fixture, "10"));
        assertStock("200", "10");
        inTransaction(db -> { assertThat(claims()).hasSize(1); return null; });
    }

    @Test
    void concurrentConfirmCancelHasOnlyOneTerminalEffectInMySql() throws Exception {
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

    private <T> T transactional(T target, Class<T> contract) {
        var manager = new JpaTransactionManager(factory);
        var proxy = new ProxyFactory(target);
        proxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        return contract.cast(proxy.getProxy());
    }

    private ProductionOrderService productionService() {
        var repos = new JpaRepositoryFactory(em);
        return transactional(new ProductionOrderServiceImpl(repos.getRepository(ProductionOrderRepository.class),
                mock(BusinessSequenceService.class), repos.getRepository(InventoryItemRepository.class),
                repos.getRepository(InventoryLocationRepository.class), repos.getRepository(InventoryBatchRepository.class),
                repos.getRepository(InventoryBalanceRepository.class), repos.getRepository(InventoryTransactionRepository.class),
                mock(CatalogClient.class), mock(ProductionOrderMapper.class), service, mock(SupplyLeadTimeService.class), null),
                ProductionOrderService.class);
    }

    private void asRole(Role role, Runnable action) {
        var principal = new InternalUserPrincipal(UUID.randomUUID().toString(), "local-fixture", "isolated-test",
                Set.of(role.name()), "mysql-verification");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority(role.authority()))));
        try { action.run(); } finally { SecurityContextHolder.clearContext(); }
    }

    private UUID production(Fixture material, String quantity, boolean held) {
        return inTransaction(db -> {
            ProductionOrder po = new ProductionOrder(); po.setOrderCode("LOCAL-" + UUID.randomUUID());
            po.setProductVariant(db.find(InventoryItem.class, fixture.item())); po.setPlannedQuantity(new BigDecimal("50"));
            po.setLocationId(material.location()); po.setUnitId(UUID.randomUUID()); po.setStatus(ProductionOrderStatus.DRAFT);
            ProductionOrderLine line = new ProductionOrderLine(); line.setIngredient(db.find(InventoryItem.class, material.item()));
            line.setRequiredQuantity(new BigDecimal(quantity));
            if (held) {
                InventoryBalance stock = balances(material).getFirst(); stock.setQuantityReserved(new BigDecimal(quantity));
                ProductionOrderBatchAllocation a = new ProductionOrderBatchAllocation(); a.setInventoryBatch(stock.getInventoryBatch());
                a.setLocationId(material.location()); a.setReservedQuantity(new BigDecimal(quantity));
                a.setStatus(ReservationStatus.RESERVED); line.addAllocation(a); line.setReservedQuantity(new BigDecimal(quantity));
            }
            po.addLine(line); db.persist(po); return po.getId();
        });
    }

    private UUID materialClaim(Fixture material, String quantity, boolean legacy) {
        return inTransaction(db -> {
            InventoryBalance b = balances(material).getFirst(); b.setQuantityReserved(b.getQuantityReserved().add(new BigDecimal(quantity)));
            InventoryReservation r = new InventoryReservation();
            r.setReferenceType(ReservationReferenceType.SALE);
            r.setOrderId(order); r.setProductVariantId(fixture.variant());
            r.setReservationType(ReservationType.MATERIAL); r.setLocation(b.getLocation()); r.setQuantity(new BigDecimal(quantity));
            r.setExpiresAt(Instant.parse("9999-12-31T00:00:00Z"));
            if (legacy) r.setInventoryItemProduct(b.getInventoryItem()); else r.setInventoryItemIngredient(b.getInventoryItem());
            InventoryReservationBatchAllocation a = new InventoryReservationBatchAllocation(); a.setInventoryBatch(b.getInventoryBatch());
            a.setQuantity(new BigDecimal(quantity)); r.addBatchAllocation(a); db.persist(r); return r.getId();
        });
    }

    @Test
    void mixedGenericReleaseOrderClosesProductAndLegacyMaterialAllocations() {
        Fixture material = inTransaction(db -> fixture(db, InventoryItemType.INGREDIENT));
        apply(fixture, "10"); materialClaim(material, "20", true);
        service.releaseOrder(new ReleaseInventoryReservationOrderRequest(order));
        assertStock("200", "0");
        inTransaction(db -> {
            assertThat(claims()).hasSize(2).allMatch(r -> r.getStatus() == ReservationStatus.RELEASED);
            assertThat(claims()).allMatch(r -> r.getBatchAllocations().stream().allMatch(a -> a.getStatus() == ReservationStatus.RELEASED));
            assertThat(balances(material)).allMatch(b -> b.getQuantityReserved().signum() == 0); return null;
        });
    }

    @Test
    void materialConsumptionUsesActualMovementSumsForBothStocktakeLevels() {
        Fixture material = inTransaction(db -> fixture(db, InventoryItemType.INGREDIENT));
        inTransaction(db -> {
            InventoryBalance unused = balances(material).getLast(); var batch = unused.getInventoryBatch();
            db.remove(unused); db.flush(); db.remove(batch); return null;
        });
        materialClaim(material, "20", false);
        Instant snapshot = Instant.now().minusSeconds(1);
        service.consumeMaterials(new ReleaseInventoryReservationOrderRequest(order));
        inTransaction(db -> {
            var movements = new JpaRepositoryFactory(em).getRepository(InventoryTransactionLineRepository.class);
            InventoryBalance balance = balances(material).getFirst();
            BigDecimal itemSum = movements.sumMovementAfterSnapshot(material.item(), material.location(), snapshot);
            BigDecimal batchSum = movements.sumBatchMovementAfterSnapshot(balance.getInventoryBatch().getId(), material.location(), snapshot);
            for (BigDecimal sum : List.of(itemSum, batchSum)) {
                assertThat(sum).isEqualByComparingTo("-20");
                InventoryCountLine count = new InventoryCountLine(); count.takeSnapshot(new BigDecimal("100"));
                count.reconcileMovements(sum); count.recordCount(new BigDecimal("80"), "LOCAL", "Isolated MySQL");
                assertThat(count.getExpectedQuantity()).isEqualByComparingTo("80");
                assertThat(count.getVarianceQuantity()).isEqualByComparingTo("0");
            }
            assertThat(balance.getQuantityOnHand()).isEqualByComparingTo("80");
            System.out.println("MYSQL_MATERIAL_STOCKTAKE itemSum=" + itemSum + " batchSum=" + batchSum + " variance=0"); return null;
        });
    }

    @Test
    void productionIssueAndReceiptUseActualSignedMovementAggregation() {
        Fixture material = inTransaction(db -> fixture(db, InventoryItemType.INGREDIENT));
        UUID po = production(material, "20", true); Instant snapshot = Instant.now().minusSeconds(1);
        asRole(Role.MANAGER, () -> productionService().approve(po));
        inTransaction(db -> {
            var movements = new JpaRepositoryFactory(em).getRepository(InventoryTransactionLineRepository.class);
            var balance = balances(material).getFirst();
            assertThat(movements.sumMovementAfterSnapshot(material.item(), material.location(), snapshot)).isEqualByComparingTo("-20");
            assertThat(movements.sumBatchMovementAfterSnapshot(balance.getInventoryBatch().getId(), material.location(), snapshot)).isEqualByComparingTo("-20");
            assertThat(movements.sumMovementAfterSnapshot(fixture.item(), material.location(), snapshot)).isEqualByComparingTo("50");
            assertThat(balance.getQuantityReserved()).isEqualByComparingTo("0");
            System.out.println("MYSQL_PRODUCTION_MOVEMENTS issue=-20 receipt=50"); return null;
        });
    }

    @Test
    void concurrentGenericMaterialReleaseAndRealProductionAllocationPreserveOwnership() throws Exception {
        Fixture material = inTransaction(db -> fixture(db, InventoryItemType.INGREDIENT));
        materialClaim(material, "20", true); UUID po = production(material, "60", false);
        race(() -> service.releaseOrder(new ReleaseInventoryReservationOrderRequest(order)),
                () -> asRole(Role.INVENTORY_STAFF, () -> productionService().submit(po)));
        inTransaction(db -> {
            assertThat(claims().getFirst().getStatus()).isEqualTo(ReservationStatus.RELEASED);
            ProductionOrder production = db.find(ProductionOrder.class, po);
            BigDecimal allocated = production.getLines().stream().flatMap(line -> line.getAllocations().stream())
                    .filter(a -> a.getStatus() == ReservationStatus.RESERVED).map(ProductionOrderBatchAllocation::getReservedQuantity)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal reserved = balances(material).stream().map(InventoryBalance::getQuantityReserved).reduce(BigDecimal.ZERO, BigDecimal::add);
            assertThat(allocated).isEqualByComparingTo("60"); assertThat(reserved).isEqualByComparingTo(allocated);
            System.out.println("MYSQL_MATERIAL_PRODUCTION_RACE allocated=" + allocated + " reserved=" + reserved); return null;
        });
    }

    @Test
    void concurrentTargetUpdatesKeepOneConsistentOwnedQuantity() throws Exception {
        apply(fixture, "50"); race(() -> apply(fixture, "30"), () -> apply(fixture, "80"));
        inTransaction(db -> {
            assertThat(claims()).hasSize(1); var claim = claims().getFirst();
            assertThat(claim.getQuantity().intValueExact()).isIn(30, 80);
            BigDecimal held = claim.getBatchAllocations().stream().filter(a -> a.getStatus() == ReservationStatus.RESERVED)
                    .map(InventoryReservationBatchAllocation::getQuantity).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal reserved = balances(fixture).stream().map(InventoryBalance::getQuantityReserved).reduce(BigDecimal.ZERO, BigDecimal::add);
            assertThat(held).isEqualByComparingTo(claim.getQuantity()); assertThat(reserved).isEqualByComparingTo(held); return null;
        });
    }

    @Test
    void concurrentInsufficientStockAllowsOnlyOneOrderAndRollsBackLoser() throws Exception {
        AtomicInteger accepted = new AtomicInteger(); AtomicInteger rejected = new AtomicInteger(); UUID other = UUID.randomUUID();
        Runnable first = () -> {
            try { apply(fixture, "150"); accepted.incrementAndGet(); } catch (OutOfStockException expected) { rejected.incrementAndGet(); }
        };
        Runnable second = () -> {
            try {
                service.apply(new ApplyInventoryReservationRequest(other, fixture.branch(), fixture.variant(), fixture.location(),
                        new BigDecimal("150"), Instant.now().plusSeconds(600))); accepted.incrementAndGet();
            } catch (OutOfStockException expected) { rejected.incrementAndGet(); }
        };
        race(first, second); assertThat(accepted.get()).isEqualTo(1); assertThat(rejected.get()).isEqualTo(1);
        assertStock("200", "150");
        inTransaction(db -> {
            assertThat(db.createQuery("select count(r) from InventoryReservation r where r.productVariantId = :variant", Long.class)
                    .setParameter("variant", fixture.variant()).getSingleResult()).isEqualTo(1); return null;
        });
    }

    private InventoryBalance lock(Fixture f) {
        return new JpaRepositoryFactory(em).getRepository(InventoryBalanceRepository.class)
                .findByInventoryItem_IdAndLocation_IdAndIsDeletedFalseOrderById(f.item(), f.location()).getFirst();
    }

    private static void await(CountDownLatch latch) {
        try { if (!latch.await(6, TimeUnit.SECONDS)) throw new AssertionError("Isolated schedule timeout"); }
        catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new AssertionError(ex); }
    }

    private static int sqlCode(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) return sql.getErrorCode();
        }
        return 0;
    }

    @Test
    void deliberateInverseRepositoryLocksExposeDeadlockAndRollbackVictimCompletely() throws Exception {
        Fixture other = inTransaction(db -> fixture(db, InventoryItemType.PRODUCT_VARIANT));
        CountDownLatch firstLocks = new CountDownLatch(2); AtomicInteger committed = new AtomicInteger();
        var failures = new ConcurrentLinkedQueue<Throwable>();
        BiConsumer<Fixture, Fixture> work = (left, right) -> {
            try {
                inTransaction(db -> {
                    var first = lock(left); first.setQuantityBlocked(first.getQuantityBlocked().add(BigDecimal.ONE)); db.flush();
                    firstLocks.countDown(); await(firstLocks);
                    var second = lock(right); second.setQuantityBlocked(second.getQuantityBlocked().add(BigDecimal.ONE)); return null;
                }); committed.incrementAndGet();
            } catch (RuntimeException failure) { failures.add(failure); }
        };
        race(() -> work.accept(fixture, other), () -> work.accept(other, fixture));
        assertThat(committed.get()).isEqualTo(1); assertThat(failures).hasSize(1);
        assertThat(sqlCode(failures.peek())).isEqualTo(1213);
        inTransaction(db -> {
            assertThat(balances(fixture).stream().map(InventoryBalance::getQuantityBlocked).reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("1");
            assertThat(balances(other).stream().map(InventoryBalance::getQuantityBlocked).reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("1"); return null;
        });
        System.out.println("MYSQL_DEADLOCK code=1213 committed=1 victims=1 victim_changes_rolled_back=true");
    }

    @Test
    void lockWaitTimeoutRollsBackEarlierManagedBalanceChangesInWholeTransaction() throws Exception {
        Fixture other = inTransaction(db -> fixture(db, InventoryItemType.PRODUCT_VARIANT));
        CountDownLatch locked = new CountDownLatch(1); CountDownLatch release = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var holder = pool.submit(() -> inTransaction(db -> {
                var b = lock(fixture); b.setQuantityBlocked(BigDecimal.ONE); db.flush(); locked.countDown(); await(release); return null;
            }));
            await(locked);
            try {
                var waiter = pool.submit(() -> {
                    try {
                        inTransaction(db -> {
                            db.createNativeQuery("SET SESSION innodb_lock_wait_timeout = 2").executeUpdate();
                            var earlier = lock(other); earlier.setQuantityBlocked(new BigDecimal("9")); db.flush();
                            lock(fixture); return null;
                        }); return 0;
                    } catch (RuntimeException failure) { return sqlCode(failure); }
                });
                assertThat(waiter.get(5, TimeUnit.SECONDS)).isEqualTo(1205);
            } finally { release.countDown(); }
            holder.get(5, TimeUnit.SECONDS);
        }
        inTransaction(db -> {
            assertThat(balances(other).stream().map(InventoryBalance::getQuantityBlocked).reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("0");
            assertThat(balances(fixture).stream().map(InventoryBalance::getQuantityBlocked).reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("1"); return null;
        });
        System.out.println("MYSQL_LOCK_WAIT code=1205 earlier_change=9 rolled_back_to=0");
    }

    @Test
    void concurrentAdjustmentAndReservationPreserveReservedAndBlockedBounds() throws Exception {
        UUID adjustmentId = inTransaction(db -> {
            var balance = balances(fixture).getFirst(); InventoryAdjustment adjustment = InventoryAdjustment.forNetQuantity(new BigDecimal("-95"));
            adjustment.setDocumentCode("LOCAL-ADJ-" + UUID.randomUUID()); adjustment.setBranchId(fixture.branch());
            InventoryDocumentLine line = new InventoryDocumentLine(); line.setLineNo(1); line.setInventoryItem(balance.getInventoryItem());
            line.setSourceLocation(balance.getLocation()); line.setUnitId(UUID.randomUUID()); line.setOrderedQuantity(new BigDecimal("-95"));
            InventoryDocumentBatchAllocation allocation = new InventoryDocumentBatchAllocation(); allocation.setInventoryBatch(balance.getInventoryBatch());
            allocation.setQuantity(new BigDecimal("-95")); line.addBatchAllocation(allocation); adjustment.addLine(line);
            adjustment.approve(UUID.randomUUID()); db.persist(adjustment); return adjustment.getId();
        });
        var repos = new JpaRepositoryFactory(em);
        InventoryAdjustmentService adjustments = transactional(new InventoryAdjustmentServiceImpl(
                repos.getRepository(InventoryAdjustmentRepository.class), repos.getRepository(InventoryBalanceRepository.class),
                repos.getRepository(InventoryItemRepository.class), repos.getRepository(InventoryLocationRepository.class),
                repos.getRepository(InventoryTransactionRepository.class), mock(AdjustmentMapper.class)), InventoryAdjustmentService.class);
        AtomicInteger posted = new AtomicInteger();
        race(() -> apply(fixture, "10"), () -> asRole(Role.MANAGER, () -> {
            try { adjustments.post(adjustmentId); posted.incrementAndGet(); } catch (BadRequestException protectedReservation) { }
        }));
        inTransaction(db -> {
            var stocks = balances(fixture);
            assertThat(stocks).allMatch(b -> b.getQuantityOnHand().compareTo(b.getQuantityReserved().add(b.getQuantityBlocked())) >= 0);
            BigDecimal onHand = stocks.stream().map(InventoryBalance::getQuantityOnHand).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal reserved = stocks.stream().map(InventoryBalance::getQuantityReserved).reduce(BigDecimal.ZERO, BigDecimal::add);
            assertThat(onHand).isEqualByComparingTo(posted.get() == 1 ? "105" : "200"); assertThat(reserved).isEqualByComparingTo("10"); return null;
        });
        System.out.println("MYSQL_ADJUSTMENT_RESERVATION_RACE adjustment_posted=" + posted.get() + " owned_reserved=10");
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
