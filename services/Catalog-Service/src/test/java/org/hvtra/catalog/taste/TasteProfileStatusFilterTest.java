package org.hvtra.catalog.taste;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.hvtra.catalog.entity.Category;
import org.hvtra.catalog.entity.Product;
import org.hvtra.catalog.entity.ProductVariant;
import org.hvtra.catalog.entity.Unit;
import org.hvtra.catalog.enums.InventoryPolicy;
import org.hvtra.catalog.enums.Status;
import org.hvtra.catalog.mapper.ProductMapper;
import org.hvtra.catalog.repository.ProductVariantRepository;
import org.hvtra.catalog.service.ProductVariantService;
import org.hvtra.catalog.service.impl.ProductVariantServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Sort;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:taste-status-filter;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.flyway.enabled=false", "spring.sql.init.mode=never",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
class TasteProfileStatusFilterTest {
    @Autowired EntityManager entityManager;
    @Autowired ProductVariantRepository variants;
    private Product product;
    private Unit unit;
    private TasteTaxonomy current;
    private TasteTaxonomy legacy;
    private int revision;
    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void setUp() {
        var category = new Category();
        category.setCategoryCode("TEA");
        category.setName("Tea");
        entityManager.persist(category);
        product = new Product();
        product.setCategory(category);
        product.setProductCode("TEA");
        product.setName("Tea product");
        entityManager.persist(product);
        unit = new Unit();
        unit.setName("Box");
        unit.setSymbol("box");
        unit.setPrecisionScale(0);
        entityManager.persist(unit);
        current = taxonomy("current", true);
        legacy = taxonomy("legacy", false);
    }

    @Test
    void filtersEveryDisplayedStatusAndPreservesMultiPreparationRows() {
        variant("NONE");
        var draft = variant("DRAFT");
        profile(draft, current, VariantTasteProfile.State.DRAFT);
        profile(draft, current, VariantTasteProfile.State.DRAFT);
        var approved = variant("APPROVED");
        profile(approved, current, VariantTasteProfile.State.APPROVED);
        var both = variant("BOTH");
        profile(both, current, VariantTasteProfile.State.APPROVED);
        profile(both, current, VariantTasteProfile.State.DRAFT);
        var stale = variant("STALE");
        profile(stale, current, VariantTasteProfile.State.STALE);
        var oldDraft = variant("OLD-DRAFT");
        profile(oldDraft, legacy, VariantTasteProfile.State.DRAFT);
        var oldApproved = variant("OLD-APPROVED");
        profile(oldApproved, legacy, VariantTasteProfile.State.APPROVED);
        var retired = variant("RETIRED");
        profile(retired, current, VariantTasteProfile.State.RETIRED);
        // RETIRED precedes legacy approved; current draft precedes STALE/RETIRED.
        profile(retired, legacy, VariantTasteProfile.State.APPROVED);
        profile(draft, current, VariantTasteProfile.State.STALE);
        profile(draft, current, VariantTasteProfile.State.RETIRED);

        assertSkus(VariantTasteService.ProfileStatus.NONE, "NONE");
        assertSkus(VariantTasteService.ProfileStatus.DRAFT, "BOTH", "DRAFT");
        assertSkus(VariantTasteService.ProfileStatus.APPROVED, "APPROVED", "BOTH", "OLD-APPROVED");
        assertSkus(VariantTasteService.ProfileStatus.STALE, "OLD-DRAFT", "STALE");
        assertSkus(VariantTasteService.ProfileStatus.RETIRED, "RETIRED");
    }

    @Test
    void combinesExistingSearchAndItemStatusBeforePagingAndCounting() {
        for (int i = 0; i < 4; i++) {
            var variant = variant("MATCH-" + i);
            profile(variant, current, VariantTasteProfile.State.DRAFT);
            profile(variant, current, VariantTasteProfile.State.DRAFT);
            if (i == 3) variant.setStatus(Status.INACTIVE);
        }
        profile(variant("OTHER"), current, VariantTasteProfile.State.DRAFT);
        variant("MATCH-EMPTY");
        entityManager.flush();
        var service = new ProductVariantServiceImpl(variants, null, new ProductMapper(null),
                null, null, null, null, null, null, null);
        var filter = VariantTasteService.profileStatusFilter(VariantTasteService.ProfileStatus.DRAFT);
        var first = service.findAllEntities("match", Status.ACTIVE, filter,
                PageRequest.of(0, 2, Sort.by("sku")));
        var second = service.findAllEntities("match", Status.ACTIVE, filter,
                PageRequest.of(1, 2, Sort.by("sku")));
        assertThat(first.getTotalElements()).isEqualTo(3);
        assertThat(first.getTotalPages()).isEqualTo(2);
        assertThat(first.getContent()).extracting(ProductVariant::getSku).containsExactly("MATCH-0", "MATCH-1");
        assertThat(second.getContent()).extracting(ProductVariant::getSku).containsExactly("MATCH-2");
        assertThat(service.findAllEntities("missing", Status.ACTIVE, filter, PageRequest.of(0, 2))).isEmpty();
    }

    @Test
    void missingCurrentTaxonomyUsesSameFallbackAsDisplaySummary() {
        current.setCurrent(false);
        profile(variant("LEGACY-DRAFT"), legacy, VariantTasteProfile.State.DRAFT);
        profile(variant("LEGACY-APPROVED"), legacy, VariantTasteProfile.State.APPROVED);
        assertSkus(VariantTasteService.ProfileStatus.DRAFT, "LEGACY-DRAFT");
        assertSkus(VariantTasteService.ProfileStatus.APPROVED, "LEGACY-APPROVED");
        assertSkus(VariantTasteService.ProfileStatus.STALE);
    }

    @Test
    void oldClientKeepsDefaultEmbeddedStatusesWithoutFilteringVariants() {
        var productVariants = mock(ProductVariantService.class);
        var profiles = mock(VariantTasteProfileRepository.class);
        var item = variant("EMPTY");
        var page = PageRequest.of(0, 10);
        when(productVariants.findAllEntities(null, null, page))
                .thenReturn(new PageImpl<>(List.of(item), page, 1));
        when(profiles.findByVariantIdInAndStatusInOrderByVariantIdAscProfileRevisionDesc(any(), any()))
                .thenReturn(List.of());
        var service = new VariantTasteService(profiles, null, variants, productVariants,
                new ProductMapper(null), null, null, null, null);
        try (var access = mockStatic(TasteAccess.class)) {
            var result = service.listVariantProfiles(null, null, null, page);
            assertThat(result.totalElements()).isEqualTo(1);
            assertThat(result.content()).hasSize(1);
            verify(profiles).findByVariantIdInAndStatusInOrderByVariantIdAscProfileRevisionDesc(
                    any(), eq(Set.of(VariantTasteProfile.State.APPROVED, VariantTasteProfile.State.DRAFT)));
            verify(productVariants, never()).findAllEntities(any(), any(), any(), any());
        }
    }

    private void assertSkus(VariantTasteService.ProfileStatus status, String... expected) {
        entityManager.flush();
        var result = variants.findAll(VariantTasteService.profileStatusFilter(status),
                PageRequest.of(0, 20, Sort.by("sku")));
        assertThat(result.getContent()).extracting(ProductVariant::getSku).containsExactly(expected);
        assertThat(result.getTotalElements()).isEqualTo(expected.length);
    }

    private ProductVariant variant(String sku) {
        var variant = new ProductVariant();
        variant.setProduct(product);
        variant.setUnit(unit);
        variant.setSku(sku);
        variant.setVariantName(sku);
        variant.setQuantity(BigDecimal.ONE);
        variant.setSellingPrice(BigDecimal.ONE);
        variant.setCostPrice(BigDecimal.ONE);
        variant.setInventoryPolicy(InventoryPolicy.TRACK_STOCK);
        entityManager.persist(variant);
        return variant;
    }

    private TasteTaxonomy taxonomy(String code, boolean isCurrent) {
        var taxonomy = new TasteTaxonomy();
        taxonomy.setVersionCode(code);
        taxonomy.setCurrent(isCurrent);
        taxonomy.setState(TasteTaxonomy.State.PUBLISHED);
        taxonomy.setManifest(json.createObjectNode());
        taxonomy.setManifestSha256("a".repeat(64));
        taxonomy.stamp(UUID.randomUUID(), TasteComposition.now());
        entityManager.persist(taxonomy);
        return taxonomy;
    }

    private void profile(ProductVariant variant, TasteTaxonomy taxonomy, VariantTasteProfile.State status) {
        var profile = new VariantTasteProfile();
        profile.setVariantId(variant.getId());
        profile.setTaxonomy(taxonomy);
        profile.setProfileRevision(++revision);
        profile.setCompositionRevision(1);
        profile.setCompositionSha256("a".repeat(64));
        profile.setBasisSnapshot(json.createObjectNode());
        profile.setPreparationCode("BREW_" + revision);
        profile.setPreparationProtocol(json.createObjectNode());
        profile.setPreparationSha256("b".repeat(64));
        profile.setSensoryValues(json.createObjectNode());
        profile.setSourceMethod("INTERNAL_PANEL");
        profile.setStatus(status);
        profile.stamp(UUID.randomUUID(), TasteComposition.now());
        entityManager.persist(profile);
    }
}
