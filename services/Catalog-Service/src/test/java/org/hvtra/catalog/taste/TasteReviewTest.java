package org.hvtra.catalog.taste;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.hvtra.catalog.entity.Product;
import org.hvtra.catalog.entity.ProductVariant;
import org.hvtra.catalog.enums.Status;
import org.hvtra.catalog.repository.ProductVariantRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TasteReviewTest {
    @Test
    void inheritanceRequiresCurrentBasisAndNeverUpdatesAnExistingDraft() throws Exception {
        var profiles = mock(VariantTasteProfileRepository.class);
        var variants = mock(ProductVariantRepository.class);
        var composition = mock(TasteComposition.class);
        var manifests = mock(TasteManifest.class);
        var documents = mock(TasteDocuments.class);
        var service = new VariantTasteService(profiles, null, variants, null, null, composition, manifests, documents, null);
        UUID id = UUID.randomUUID();
        UUID variantId = UUID.randomUUID();
        var variant = mock(ProductVariant.class);
        var product = mock(Product.class);
        when(product.getStatus()).thenReturn(Status.ACTIVE);
        when(variant.getProduct()).thenReturn(product);
        when(variant.getId()).thenReturn(variantId);
        when(variant.getStatus()).thenReturn(Status.ACTIVE);
        when(variant.getCompositionRevision()).thenReturn(3L);
        when(variant.getCompositionSha256()).thenReturn("same");
        when(variants.findByIdForUpdate(variantId)).thenReturn(Optional.of(variant));
        var taxonomy = new TasteTaxonomy();
        taxonomy.setVersionCode("hvtra-tea-v4");
        taxonomy.setState(TasteTaxonomy.State.PUBLISHED);
        taxonomy.setManifestSha256("taxonomy");
        var source = new VariantTasteProfile();
        ReflectionTestUtils.setField(source, "id", id);
        ReflectionTestUtils.setField(source, "rowVersion", 2L);
        source.setVariantId(variantId);
        source.setTaxonomy(taxonomy);
        source.setCompositionRevision(1L);
        source.setCompositionSha256("same");
        source.setApprovedAt(LocalDateTime.now());
        source.setStatus(VariantTasteProfile.State.STALE);
        source.setSourceMethod("WEB_REFERENCED_ENRICHMENT");
        source.setPreparationCode("HOT");
        var json = new ObjectMapper();
        var protocol = json.readTree("{\"instructions\":\"brew\",\"servingBasis\":\"cup\"}");
        var sensory = json.readTree("{\"BODY\":[\"LIGHT\"]}");
        source.setPreparationProtocol(protocol);
        source.setSensoryValues(sensory);
        when(profiles.findById(id)).thenReturn(Optional.of(source));
        var basis = new TasteComposition.Basis(json.createObjectNode(), "same", true);
        when(composition.inspectForApproval(variant)).thenReturn(basis);
        var assessment = new VariantTasteService.Assessment("HOT", protocol, sensory, source.getSourceMethod());
        var request = new VariantTasteService.Draft(taxonomy.getVersionCode(), assessment,
                new VariantTasteService.ReviewedBasis(3, "same"));
        try (var access = mockStatic(TasteAccess.class)) {
            access.when(TasteAccess::assess).thenReturn(UUID.randomUUID());
            assertThrows(TasteFailure.class, () -> service.revision(id, 1, request));
            var outdated = new VariantTasteService.Draft(taxonomy.getVersionCode(), assessment,
                    new VariantTasteService.ReviewedBasis(2, "same"));
            assertThrows(TasteFailure.class, () -> service.revision(id, 2, outdated));
            source.setCompositionSha256("different");
            assertThrows(TasteFailure.class, () -> service.revision(id, 2, request));
            source.setCompositionSha256("same");
            var existingDraft = new VariantTasteProfile();
            ReflectionTestUtils.setField(existingDraft, "id", UUID.randomUUID());
            when(profiles.findByVariantIdAndTaxonomyIdAndPreparationCodeAndStatusIn(any(), any(), any(), any()))
                    .thenReturn(List.of(existingDraft)).thenReturn(List.of());
            assertThrows(TasteFailure.class, () -> service.revision(id, 2, request));
            verify(profiles, never()).saveAndFlush(any());
            var release = mock(TasteManifest.Release.class);
            when(release.digest()).thenReturn("taxonomy");
            when(manifests.normalize("hvtra-tea-v4", null, true)).thenReturn(release);
            when(manifests.sensory(sensory, release)).thenReturn(sensory);
            when(documents.canonical(protocol)).thenReturn(protocol);
            when(profiles.saveAndFlush(any())).thenAnswer(call -> {
                VariantTasteProfile created = call.getArgument(0);
                assertNotSame(source, created);
                ReflectionTestUtils.setField(created, "rowVersion", 0L);
                return created;
            });
            var result = service.revision(id, 2, request);
            assertEquals(VariantTasteProfile.State.DRAFT, result.status());
            assertEquals(3, result.compositionRevision());
            assertEquals(source.getSourceMethod(), result.sourceMethod());
            assertEquals(sensory, result.sensoryValues());
            assertNull(result.approvedAt());
            assertEquals(VariantTasteProfile.State.STALE, source.getStatus());
            assertEquals(1, source.getCompositionRevision());
        }
    }
}
