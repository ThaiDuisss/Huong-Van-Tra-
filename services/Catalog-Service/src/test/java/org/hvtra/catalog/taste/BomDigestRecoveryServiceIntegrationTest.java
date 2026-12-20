package org.hvtra.catalog.taste;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import org.hvtra.catalog.dto.request.UnitRequest;
import org.hvtra.catalog.entity.BomItem;
import org.hvtra.catalog.entity.Category;
import org.hvtra.catalog.entity.Ingredient;
import org.hvtra.catalog.entity.Product;
import org.hvtra.catalog.entity.ProductVariant;
import org.hvtra.catalog.entity.Unit;
import org.hvtra.catalog.enums.InventoryPolicy;
import org.hvtra.catalog.enums.ProductType;
import org.hvtra.catalog.enums.Status;
import org.hvtra.catalog.enums.UnitType;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.hvtra.catalog.mapper.UnitMapper;
import org.hvtra.catalog.mapper.ProductMapper;
import org.hvtra.catalog.service.impl.ProductVariantServiceImpl;
import org.springframework.data.domain.PageRequest;
import org.hvtra.catalog.exception.BadRequestException;
import org.hvtra.catalog.repository.CategoryRepository;
import org.hvtra.catalog.service.impl.UnitServiceImpl;
import org.hvtra.catalog.repository.BomItemRepository;
import org.hvtra.catalog.repository.ProductRepository;
import org.hvtra.catalog.repository.ProductVariantRepository;
import org.hvtra.catalog.taste.BomDigestRecoveryService.ExecuteRequest;
import org.hvtra.catalog.taste.BomDigestRecoveryService.RecoveryAction;
import org.hvtra.catalog.taste.BomDigestRecoveryService.RecoveryGroup;
import org.hvtra.catalog.taste.BomDigestRecoveryService.RecoveryReport;
import org.hvtra.commonservice.common_core.repository.BusinessSequenceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.AuditorAware;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:bomdigestrecovery;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@Import({
        UnitServiceImpl.class,
        UnitMapper.class,
        TasteDocuments.class,
        TasteWriteLock.class,
        TasteComposition.class,
        BomDigestRecoveryService.class,
        BomDigestRecoveryServiceIntegrationTest.TestAuditConfig.class
})
class BomDigestRecoveryServiceIntegrationTest {

    @TestConfiguration
    static class TestAuditConfig {
        @Bean
        AuditorAware<UUID> auditorAware() {
            return () -> Optional.of(UUID.fromString("00000000-0000-0000-0000-000000000001"));
        }

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }
    }

    private static final UUID GROUP_A_FIRST = UUID.fromString("00a358d1-3691-c9e3-4140-9fe3f8a41ece");
    private static final UUID GROUP_A_SECOND = UUID.fromString("00b513e0-a8f1-76d8-ef8f-2a4549443e0f");
    private static final UUID GROUP_B_TDN_250G = BomDigestRecoveryService.SKU_TDN_250G_ID;
    private static final UUID NO_REVISION_VARIANT = UUID.fromString("b1000000-0000-0000-0000-000000000001");

    @Autowired EntityManager entityManager;
    @Autowired TransactionTemplate transactionTemplate;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired TasteComposition tasteComposition;
    @Autowired UnitServiceImpl unitService;
    @MockitoBean TasteWriteLock writeLock;
    @Autowired BomDigestRecoveryService recoveryService;
    @Autowired CategoryRepository categoryRepository;
    @Autowired ProductRepository productRepository;
    @Autowired ProductVariantRepository variantRepository;
    @Autowired BomItemRepository bomItemRepository;
    @Autowired VariantTasteProfileRepository profileRepository;
    @Autowired TasteTaxonomyRepository taxonomyRepository;
    @Autowired BusinessSequenceRepository sequenceRepository;

    private final ObjectMapper mapper = new ObjectMapper();
    private UUID gramUnitId;
    private UUID kgUnitId;
    private UUID ingredientId;
    private UUID productId;
    private String preMigrationDigestA1;
    private String preMigrationDigestA2;
    private String preMigrationDigestGroupB;

    @BeforeEach
    void setUpScenario() {
        transactionTemplate.executeWithoutResult(status -> {
            profileRepository.deleteAllInBatch();
            taxonomyRepository.deleteAllInBatch();
            bomItemRepository.deleteAllInBatch();
            variantRepository.deleteAllInBatch();
            productRepository.deleteAllInBatch();
            entityManager.createQuery("DELETE FROM Ingredient").executeUpdate();
            entityManager.createQuery("DELETE FROM Category").executeUpdate();
            entityManager.createQuery("DELETE FROM Unit").executeUpdate();
            sequenceRepository.deleteAllInBatch();

            Unit gram = new Unit();
            gram.setName("Gram");
            gram.setSymbol("g");
            gram.setPrecisionScale(0);
            gram.setType(UnitType.WEIGHT);
            gram.setConversionRate(BigDecimal.ONE);
            gram.setStatus(Status.ACTIVE);
            entityManager.persist(gram);

            Unit kg = new Unit();
            kg.setName("Kilogram");
            kg.setSymbol("kg");
            kg.setBaseUnit(gram);
            kg.setPrecisionScale(0);
            kg.setType(UnitType.WEIGHT);
            kg.setConversionRate(new BigDecimal("1000.0000"));
            kg.setStatus(Status.ACTIVE);
            entityManager.persist(kg);

            Category category = new Category();
            category.setCategoryCode("TRA-XANH");
            category.setName("Trà xanh");
            category.setStatus(Status.ACTIVE);
            entityManager.persist(category);

            Product product = new Product();
            product.setCategory(category);
            product.setProductCode("PRD-TDN");
            product.setName("Trà Đinh Ngọc");
            product.setStatus(Status.ACTIVE);
            entityManager.persist(product);

            Ingredient ingredient = new Ingredient();
            ingredient.setIngredientCode("ING-BUP-TAN-CUONG");
            ingredient.setName("Búp chè Tân Cương");
            ingredient.setUnit(kg); // Initial unit = kg before SQL migration
            ingredient.setType(1);
            ingredient.setStatus(Status.ACTIVE);
            entityManager.persist(ingredient);

            entityManager.flush();
            gramUnitId = gram.getId();
            kgUnitId = kg.getId();
            productId = product.getId();
            ingredientId = ingredient.getId();

            insertVariantWithBom(GROUP_A_FIRST, "LFM-TEST-A1", new BigDecimal("200.00"),
                    new BigDecimal("200.00"), 1L, gram, ingredient);
            insertVariantWithBom(GROUP_A_SECOND, "LFM-TEST-A2", new BigDecimal("100.00"),
                    new BigDecimal("100.00"), 2L, gram, ingredient);
            insertVariantWithBom(GROUP_B_TDN_250G, "SKU-TDN-250G", new BigDecimal("300.00"),
                    new BigDecimal("300.00"), 1L, gram, ingredient);
            insertVariantWithBom(NO_REVISION_VARIANT, "SKU-TDN-100G", new BigDecimal("100.00"),
                    new BigDecimal("100.00"), 0L, gram, ingredient);

            entityManager.clear();

            // Capture digests under pre-migration unit (kg) using TasteComposition directly
            for (UUID vid : List.of(GROUP_A_FIRST, GROUP_A_SECOND, GROUP_B_TDN_250G)) {
                ProductVariant variant = variantRepository.findByIdForUpdate(vid).orElseThrow();
                long existingRev = variant.getCompositionRevision();
                TasteComposition.Basis basis = tasteComposition.capture(variant);
                if (existingRev == 2L) {
                    variant.setCompositionRevision(2L);
                } else {
                    variant.setCompositionRevision(1L);
                }
                variantRepository.saveAndFlush(variant);
                assertNotNull(basis.digest());
            }

            ProductVariant a1 = variantRepository.findById(GROUP_A_FIRST).orElseThrow();
            ProductVariant a2 = variantRepository.findById(GROUP_A_SECOND).orElseThrow();
            ProductVariant b1 = variantRepository.findById(GROUP_B_TDN_250G).orElseThrow();
            preMigrationDigestA1 = a1.getCompositionSha256();
            preMigrationDigestA2 = a2.getCompositionSha256();
            preMigrationDigestGroupB = b1.getCompositionSha256();

            // Create APPROVED taste profile for SKU-TDN-250G tied to pre-migration digest
            ObjectNode manifest = mapper.createObjectNode().put("versionCode", "v1");
            TasteTaxonomy taxonomy = new TasteTaxonomy();
            taxonomy.setVersionCode("v1");
            taxonomy.setManifest(manifest);
            taxonomy.setManifestSha256("a".repeat(64));
            taxonomy.setState(TasteTaxonomy.State.PUBLISHED);
            taxonomy.setCurrent(true);
            taxonomy.stamp(UUID.fromString("00000000-0000-0000-0000-000000000001"), TasteComposition.now());
            taxonomyRepository.saveAndFlush(taxonomy);

            ObjectNode protocol = mapper.createObjectNode().put("waterTempC", 85).put("steepSeconds", 120);
            ObjectNode sensory = mapper.createObjectNode().put("umami", 4).put("astringency", 2);
            TasteComposition.Basis bBasis = tasteComposition.inspect(b1);

            VariantTasteProfile profile = new VariantTasteProfile();
            profile.setVariantId(GROUP_B_TDN_250G);
            profile.setTaxonomy(taxonomy);
            profile.setProfileRevision(1);
            profile.setCompositionRevision(1L);
            profile.setCompositionSha256(preMigrationDigestGroupB);
            profile.setBasisSnapshot(bBasis.document());
            profile.setPreparationCode("TDN_HOT_PLAIN_FIRST_INFUSION");
            profile.setPreparationProtocol(protocol);
            profile.setPreparationSha256("b".repeat(64));
            profile.setSensoryValues(sensory);
            profile.setSourceMethod("MANUAL");
            profile.setApprovedBy(UUID.fromString("00000000-0000-0000-0000-000000000002"));
            profile.setApprovedAt(LocalDateTime.now(ZoneOffset.UTC));
            profile.setProfileSha256("c".repeat(64));
            profile.setStatus(VariantTasteProfile.State.APPROVED);
            profile.stamp(UUID.fromString("00000000-0000-0000-0000-000000000002"), TasteComposition.now());
            profileRepository.saveAndFlush(profile);

            // Simulate out-of-band SQL migration V20261130005327: change ingredient unit kg -> g without TasteComposition
            jdbcTemplate.update("UPDATE ingredients SET unit_id = ? WHERE id = ?",
                    bytes(gramUnitId), bytes(ingredientId));
        });
    }

    @Test
    void managementFiltersCanIncludeInactiveParentsWithoutChangingAssignmentLookups() {
        Product product = productRepository.findById(productId).orElseThrow();
        product.setStatus(Status.INACTIVE);
        product.getCategory().setStatus(Status.INACTIVE);
        entityManager.flush();
        var page = PageRequest.of(0, 10);
        assertTrue(categoryRepository.findLookup("Trà xanh", false, page).isEmpty());
        assertEquals(1, categoryRepository.findLookup("Trà xanh", true, page).getTotalElements());
        assertTrue(productRepository.findByNameContainingIgnoreCaseAndIsDeletedFalse("Đinh", false, page).isEmpty());
        assertEquals(1, productRepository.findByNameContainingIgnoreCaseAndIsDeletedFalse("Đinh", true, page).getTotalElements());
    }

    @Test
    void blocksRootDeactivationWithoutAnActiveConversion() {
        unitService.updateStatus(kgUnitId, Status.INACTIVE);
        var error = assertThrows(BadRequestException.class,
                () -> unitService.updateStatus(gramUnitId, Status.INACTIVE));
        assertTrue(error.getMessage().contains("[Gram]"));
        assertTrue(error.getMessage().contains("1 nguyên liệu"));
        assertTrue(error.getMessage().contains("Búp chè Tân Cương"));
        assertThrows(BadRequestException.class, () -> unitService.update(gramUnitId,
                new UnitRequest("Gram", "g", 0, UnitType.WEIGHT, null, BigDecimal.ONE, Status.INACTIVE)));
    }

    @Test
    void posSearchAllowsExistingVariantAfterDisablingItsParentsButNotAfterDisablingIt() {
        ProductVariantServiceImpl service = new ProductVariantServiceImpl(variantRepository, productRepository,
                new ProductMapper(null), null, sequenceRepository, null, null, null, tasteComposition, bomItemRepository);
        Product product = productRepository.findById(productId).orElseThrow();
        product.getCategory().setStatus(Status.INACTIVE);
        product.setStatus(Status.INACTIVE);
        unitService.updateStatus(gramUnitId, Status.INACTIVE);
        entityManager.flush();
        entityManager.clear();

        var page = PageRequest.of(0, 1);
        var visible = service.findAll("LFM-TEST-A1", null, null, null, null, null, null, true, false, page);
        assertEquals(1, visible.content().size());
        assertTrue(visible.content().getFirst().sellable());
        var snapshotPage = PageRequest.of(0, 100);
        assertTrue(variantRepository.findTasteSnapshotVariants(Status.ACTIVE, snapshotPage).stream()
                .anyMatch(v -> v.getId().equals(GROUP_A_FIRST) && v.isSellable()));
        assertEquals(1, variantRepository.findActiveBomRecipeVariants(List.of(GROUP_A_FIRST), Status.ACTIVE).size());
        variantRepository.findById(GROUP_A_FIRST).orElseThrow().setStatus(Status.INACTIVE);
        entityManager.flush();
        entityManager.clear();
        assertTrue(variantRepository.findTasteSnapshotVariants(Status.ACTIVE, snapshotPage).stream()
                .noneMatch(v -> v.getId().equals(GROUP_A_FIRST)));
        assertTrue(variantRepository.findActiveBomRecipeVariants(List.of(GROUP_A_FIRST), Status.ACTIVE).isEmpty());
        assertTrue(service.findAll("LFM-TEST-A1", null, null, null, null, null, null, true, false, page).content().isEmpty());
    }

    @Test
    void statusToggleUsesConstantSqlAndPreservesApprovedComposition() {
        jdbcTemplate.update("UPDATE ingredients SET unit_id = ? WHERE id = ?", bytes(kgUnitId), bytes(ingredientId));
        entityManager.clear();
        Statistics stats = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        boolean wasEnabled = stats.isStatisticsEnabled();
        stats.setStatisticsEnabled(true);
        try {
            long start = stats.getPrepareStatementCount();
            assertEquals(Status.INACTIVE, unitService.updateStatus(gramUnitId, Status.INACTIVE).status());
            entityManager.flush();
            assertEquals(3L, stats.getPrepareStatementCount() - start);
            entityManager.clear();

            start = stats.getPrepareStatementCount();
            assertEquals(Status.INACTIVE, unitService.updateStatus(gramUnitId, Status.INACTIVE).status());
            entityManager.flush();
            assertEquals(1L, stats.getPrepareStatementCount() - start);
        } finally {
            stats.setStatisticsEnabled(wasEnabled);
        }

        ProductVariant variant = variantRepository.findById(GROUP_B_TDN_250G).orElseThrow();
        TasteComposition.Basis basis = tasteComposition.capture(variant);
        assertTrue(basis.valid());
        assertEquals("INACTIVE", basis.document().at("/unit/0/status").asText());
        assertEquals(preMigrationDigestGroupB, basis.digest());
        assertEquals(1L, variant.getCompositionRevision());
        assertEquals(basis, tasteComposition.inspectAll(List.of(variant)).get(variant.getId()));
        assertEquals(1, profileRepository.findByVariantIdAndStatus(variant.getId(), VariantTasteProfile.State.APPROVED).size());
        unitService.updateStatus(gramUnitId, Status.ACTIVE);
        entityManager.flush();
        assertEquals(preMigrationDigestGroupB, tasteComposition.inspect(variant).digest());

        unitService.update(kgUnitId, new UnitRequest("Kilogram", "kg", 0, UnitType.WEIGHT,
                gramUnitId, new BigDecimal("900"), Status.ACTIVE));
        entityManager.flush();
        assertEquals(2L, variant.getCompositionRevision());
        assertEquals(1, profileRepository.findByVariantIdAndStatus(variant.getId(), VariantTasteProfile.State.STALE).size());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void dryRunDefaultsToReadOnlyRejectsOutOfScopeAndMatchesExpectedTransitions() {
        RecoveryReport dryA = recoveryService.execute(
                ExecuteRequest.dryRun(RecoveryGroup.GROUP_A, List.of(GROUP_A_FIRST, GROUP_A_SECOND)));
        assertTrue(dryA.dryRun());
        assertEquals(2, dryA.requestedCount());
        assertEquals(2, dryA.eligibleCount());
        assertEquals(2, dryA.updatedCount());
        assertEquals(0, dryA.invalidCount());
        assertEquals(0, dryA.approvedToStaleCount());
        assertEquals(RecoveryAction.WILL_UPDATE, dryA.items().get(0).action());
        assertEquals(1L, dryA.items().get(0).beforeRevision());
        assertEquals(2L, dryA.items().get(0).afterRevision());
        assertEquals(2L, dryA.items().get(1).beforeRevision());
        assertEquals(3L, dryA.items().get(1).afterRevision());

        RecoveryReport dryB = recoveryService.dryRun(RecoveryGroup.GROUP_B, List.of(GROUP_B_TDN_250G));
        assertTrue(dryB.dryRun());
        assertEquals(1, dryB.updatedCount());
        assertEquals(1, dryB.approvedToStaleCount());
        assertEquals(1, dryB.items().get(0).approvedProfilesBefore());
        assertEquals(0, dryB.items().get(0).approvedProfilesAfter());
        assertEquals(1, dryB.items().get(0).staleProfilesAfter());

        // Must never accept NO_REVISION or foreign IDs or mix Group B into Group A
        assertThrows(IllegalArgumentException.class,
                () -> recoveryService.dryRun(RecoveryGroup.GROUP_A, List.of(NO_REVISION_VARIANT)));
        assertThrows(IllegalArgumentException.class,
                () -> recoveryService.dryRun(RecoveryGroup.GROUP_A, List.of(GROUP_B_TDN_250G)));

        // Verify shared state untouched after dry-run
        transactionTemplate.executeWithoutResult(status -> {
            assertEquals(preMigrationDigestA1, variantRepository.findById(GROUP_A_FIRST).orElseThrow().getCompositionSha256());
            assertEquals(preMigrationDigestGroupB, variantRepository.findById(GROUP_B_TDN_250G).orElseThrow().getCompositionSha256());
            assertEquals(VariantTasteProfile.State.APPROVED,
                    profileRepository.findFirstByVariantIdOrderByProfileRevisionDesc(GROUP_B_TDN_250G).orElseThrow().getStatus());
        });
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void recoveryRecoversGroupAAndGroupBSeparatelyWithApprovalGateAndIdempotency() {
        RecoveryReport dryA = recoveryService.dryRun(RecoveryGroup.GROUP_A, List.of(GROUP_A_FIRST, GROUP_A_SECOND));
        RecoveryReport dryB = recoveryService.dryRun(RecoveryGroup.GROUP_B, List.of(GROUP_B_TDN_250G));

        // Approval gate rejects blank approval reference or wrong manifest hash
        assertThrows(IllegalArgumentException.class, () -> recoveryService.execute(
                new ExecuteRequest(RecoveryGroup.GROUP_A, List.of(GROUP_A_FIRST, GROUP_A_SECOND), true, "  ", dryA.manifestSha256())));
        assertThrows(IllegalStateException.class, () -> recoveryService.execute(
                new ExecuteRequest(RecoveryGroup.GROUP_A, List.of(GROUP_A_FIRST, GROUP_A_SECOND), true, "OP-APR-01", "0".repeat(64))));

        // Execute Group A only -> Group B must stay untouched
        RecoveryReport execA = recoveryService.execute(new ExecuteRequest(
                RecoveryGroup.GROUP_A, List.of(GROUP_A_FIRST, GROUP_A_SECOND), true, "APR-GROUP-A-20261207", dryA.manifestSha256()));
        assertEquals(2, execA.updatedCount());
        assertEquals(0, execA.approvedToStaleCount());
        verify(writeLock, atLeastOnce()).acquire();

        transactionTemplate.executeWithoutResult(status -> {
            ProductVariant a1 = variantRepository.findById(GROUP_A_FIRST).orElseThrow();
            ProductVariant a2 = variantRepository.findById(GROUP_A_SECOND).orElseThrow();
            ProductVariant b1 = variantRepository.findById(GROUP_B_TDN_250G).orElseThrow();
            assertEquals(2L, a1.getCompositionRevision());
            assertEquals(3L, a2.getCompositionRevision());
            assertNotEquals(preMigrationDigestA1, a1.getCompositionSha256());
            assertNotEquals(preMigrationDigestA2, a2.getCompositionSha256());
            assertEquals(tasteComposition.inspect(a1).digest(), a1.getCompositionSha256());
            assertEquals(tasteComposition.inspect(a2).digest(), a2.getCompositionSha256());
            // Group B still untouched
            assertEquals(1L, b1.getCompositionRevision());
            assertEquals(preMigrationDigestGroupB, b1.getCompositionSha256());
            assertEquals(VariantTasteProfile.State.APPROVED,
                    profileRepository.findFirstByVariantIdOrderByProfileRevisionDesc(GROUP_B_TDN_250G).orElseThrow().getStatus());
        });

        // Execute Group B only -> digest updated, rev 1->2, APPROVED -> STALE preserving sensory/prep fields
        RecoveryReport execB = recoveryService.execute(new ExecuteRequest(
                RecoveryGroup.GROUP_B, List.of(GROUP_B_TDN_250G), true, "APR-GROUP-B-20261207", dryB.manifestSha256()));
        assertEquals(1, execB.updatedCount());
        assertEquals(1, execB.approvedToStaleCount());

        transactionTemplate.executeWithoutResult(status -> {
            ProductVariant b1 = variantRepository.findById(GROUP_B_TDN_250G).orElseThrow();
            assertEquals(2L, b1.getCompositionRevision());
            assertNotEquals(preMigrationDigestGroupB, b1.getCompositionSha256());
            assertEquals(tasteComposition.inspect(b1).digest(), b1.getCompositionSha256());

            VariantTasteProfile staleProfile = profileRepository
                    .findFirstByVariantIdOrderByProfileRevisionDesc(GROUP_B_TDN_250G).orElseThrow();
            assertEquals(VariantTasteProfile.State.STALE, staleProfile.getStatus());
            assertEquals("TDN_HOT_PLAIN_FIRST_INFUSION", staleProfile.getPreparationCode());
            assertEquals(4, staleProfile.getSensoryValues().get("umami").asInt());
            assertEquals(1L, staleProfile.getCompositionRevision());
            assertEquals(preMigrationDigestGroupB, staleProfile.getCompositionSha256());
        });

        // Idempotency: re-running after recovery performs zero updates and keeps revisions intact
        RecoveryReport secondDryA = recoveryService.dryRun(RecoveryGroup.GROUP_A, List.of(GROUP_A_FIRST, GROUP_A_SECOND));
        assertEquals(0, secondDryA.updatedCount());
        assertEquals(2, secondDryA.alreadyCurrentCount());
        RecoveryReport secondExecA = recoveryService.execute(new ExecuteRequest(
                RecoveryGroup.GROUP_A, List.of(GROUP_A_FIRST, GROUP_A_SECOND), true, "APR-IDEM-A", secondDryA.manifestSha256()));
        assertEquals(0, secondExecA.updatedCount());
        assertEquals(2, secondExecA.alreadyCurrentCount());

        RecoveryReport secondDryB = recoveryService.dryRun(RecoveryGroup.GROUP_B, List.of(GROUP_B_TDN_250G));
        RecoveryReport secondExecB = recoveryService.execute(new ExecuteRequest(
                RecoveryGroup.GROUP_B, List.of(GROUP_B_TDN_250G), true, "APR-IDEM-B", secondDryB.manifestSha256()));
        assertEquals(0, secondExecB.updatedCount());
        assertEquals(1, secondExecB.alreadyCurrentCount());
        assertEquals(2L, secondExecB.items().get(0).afterRevision());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void transactionRollsBackEntireBatchWhenValidationFails() {
        RecoveryReport dryA = recoveryService.dryRun(RecoveryGroup.GROUP_A, List.of(GROUP_A_FIRST, GROUP_A_SECOND));
        AtomicInteger processed = new AtomicInteger(0);
        assertThrows(IllegalStateException.class, () -> recoveryService.executeWithHook(
                new ExecuteRequest(RecoveryGroup.GROUP_A, List.of(GROUP_A_FIRST, GROUP_A_SECOND),
                        true, "APR-ROLLBACK", dryA.manifestSha256()),
                variantId -> {
                    if (processed.incrementAndGet() == 1) {
                        throw new IllegalStateException("SIMULATED_MID_BATCH_FAILURE_AFTER_FIRST_CAPTURE");
                    }
                }));

        transactionTemplate.executeWithoutResult(status -> {
            ProductVariant firstAfterRollback = variantRepository.findById(GROUP_A_FIRST).orElseThrow();
            ProductVariant secondAfterRollback = variantRepository.findById(GROUP_A_SECOND).orElseThrow();
            assertEquals(1L, firstAfterRollback.getCompositionRevision());
            assertEquals(preMigrationDigestA1, firstAfterRollback.getCompositionSha256());
            assertEquals(2L, secondAfterRollback.getCompositionRevision());
            assertEquals(preMigrationDigestA2, secondAfterRollback.getCompositionSha256());
        });
    }

    private void insertVariantWithBom(UUID variantId, String sku, BigDecimal variantQty,
                                      BigDecimal bomQty, long compRev, Unit unit, Ingredient ingredient) {
        UUID bomId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO product_variants (id, is_deleted, version, product_id, sku, variant_name, quantity,
                    selling_price, cost_price, sellable_quantity, unit_id, inventory_policy, status,
                    product_type, custom_bundle, composition_revision, composition_sha256)
                VALUES (?, false, 0, ?, ?, ?, ?, 100000.00, 50000.00, 10.00, ?, 'TRACK_STOCK', 'ACTIVE',
                    'FINISHED_PRODUCT', false, ?, NULL)
                """,
                bytes(variantId), bytes(productId), sku, sku, variantQty, bytes(unit.getId()), compRev);

        jdbcTemplate.update("""
                INSERT INTO bom_items (id, is_deleted, version, product_variant_id, ingredient_id, unit_id, quantity, waste_rate)
                VALUES (?, false, 0, ?, ?, ?, ?, 0.0000)
                """,
                bytes(bomId), bytes(variantId), bytes(ingredient.getId()), bytes(unit.getId()), bomQty);
    }

    private static byte[] bytes(UUID value) {
        return ByteBuffer.allocate(16)
                .putLong(value.getMostSignificantBits())
                .putLong(value.getLeastSignificantBits())
                .array();
    }
}
