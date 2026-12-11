package org.hvtra.catalog.taste;

import lombok.RequiredArgsConstructor;
import org.hvtra.catalog.entity.Product;
import org.hvtra.catalog.entity.ProductVariant;
import org.hvtra.catalog.enums.ProductType;
import org.hvtra.catalog.enums.Status;
import org.hvtra.catalog.repository.ProductVariantRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Guarded domain recovery utility for Catalog BOM composition digests.
 * Defaults strictly to read-only dry-run and requires explicit allowlist membership,
 * operator approval reference, and exact manifest SHA-256 verification before writing.
 */
@Service
@RequiredArgsConstructor
public class BomDigestRecoveryService {

    public enum RecoveryGroup {
        GROUP_A,
        GROUP_B
    }

    public enum RecoveryAction {
        WILL_UPDATE,
        UPDATED,
        ALREADY_CURRENT,
        INVALID
    }

    public record RecoveryItem(
            UUID variantId,
            String sku,
            long beforeRevision,
            long afterRevision,
            String beforeSha256,
            String afterSha256,
            int approvedProfilesBefore,
            int approvedProfilesAfter,
            int staleProfilesAfter,
            RecoveryAction action,
            String detail
    ) { }

    public record RecoveryReport(
            RecoveryGroup group,
            boolean dryRun,
            int requestedCount,
            int eligibleCount,
            int updatedCount,
            int alreadyCurrentCount,
            int invalidCount,
            int approvedToStaleCount,
            String manifestSha256,
            String approvalReference,
            List<RecoveryItem> items
    ) { }

    public record ExecuteRequest(
            RecoveryGroup group,
            Collection<UUID> allowlist,
            boolean apply,
            String approvalReference,
            String expectedManifestSha256
    ) {
        public static ExecuteRequest dryRun(RecoveryGroup group, Collection<UUID> allowlist) {
            return new ExecuteRequest(group, allowlist, false, null, null);
        }
    }

    static final Set<UUID> AUDITED_GROUP_A_VARIANTS = Set.of(
            UUID.fromString("00a358d1-3691-c9e3-4140-9fe3f8a41ece"), UUID.fromString("00b513e0-a8f1-76d8-ef8f-2a4549443e0f"), UUID.fromString("02477df1-ff2b-358a-3484-2957b32f1e16"),
            UUID.fromString("0248dfe2-f0f1-7fc6-0382-707d85636300"), UUID.fromString("0c3ac974-f558-b88c-7c5d-9850fc4f76c1"), UUID.fromString("0d7a2a45-3853-fb02-c755-997dcf21944f"),
            UUID.fromString("106325f0-f626-103b-c3fc-aff47648843d"), UUID.fromString("10abe881-b3e7-0724-c7cd-0df9191d4a44"), UUID.fromString("1435f667-00ad-cfb4-9b51-c23832e317fc"),
            UUID.fromString("144ba000-59fa-2a41-8670-86445e8094f8"), UUID.fromString("16fbb415-54e3-04e8-1f94-349327cdb934"), UUID.fromString("18afca2c-80a4-6bfd-5d48-12a76634071a"),
            UUID.fromString("1ad3b44b-676c-0901-fdf9-7e14ccf7bbf9"), UUID.fromString("2168c875-325f-cb69-c924-776d3f947c8f"), UUID.fromString("219b48cb-49a7-7a00-c2d9-a17b3efe11ed"),
            UUID.fromString("23d4b216-0902-1b50-661f-1bab85553ce9"), UUID.fromString("2533878a-a10b-e0d6-5ae8-b41c90d286a0"), UUID.fromString("274f7f98-0eb9-7230-6b34-d76997d919ec"),
            UUID.fromString("27d41fbb-3a52-0d2c-d7f0-b65353fdba80"), UUID.fromString("28037cbc-71fb-f221-6c6b-d231c53a8274"), UUID.fromString("281d98bf-9b6f-f0b6-0c82-b5002e648e4c"),
            UUID.fromString("2b62ba38-a51a-c7f3-973a-d4d1d5f57124"), UUID.fromString("3008729c-7a1d-74f1-b9b3-3e67a8e39a8f"), UUID.fromString("32cb5280-5c19-6646-87f1-b1e0582cbcb5"),
            UUID.fromString("331657f8-c11f-60d2-4d4e-bd966f24cbb5"), UUID.fromString("3401f0f5-2134-d100-25fb-2ca7aae34c3b"), UUID.fromString("36a2a6e8-c65b-e80a-aa40-b4c15b0c88b3"),
            UUID.fromString("3df29111-b29f-5ce0-09f2-4c0d7eefe880"), UUID.fromString("4092ca14-f86d-a57c-fd31-04e9257d6851"), UUID.fromString("4107709c-3b50-c690-2b75-eda56d7d969b"),
            UUID.fromString("43eff2df-585f-3e68-64f0-2c8f98eeac77"), UUID.fromString("49af7c92-a0b5-dffc-8164-5a32dd582390"), UUID.fromString("4a79316b-f927-1457-e2fb-ec0b47fae39f"),
            UUID.fromString("4d44b3e1-8ccb-7945-b5f1-9e27e38bf813"), UUID.fromString("5181a2af-69be-0561-8320-a961b3ecca31"), UUID.fromString("51953282-95c7-c11c-6d4f-518e699bb18e"),
            UUID.fromString("52fd2d23-cfe1-7605-570c-c4150b00e793"), UUID.fromString("5451acdf-cb9f-cf65-06d2-72e8118c14df"), UUID.fromString("54a07898-5f7f-58ab-6dcc-9addc609b1ff"),
            UUID.fromString("55b2cfca-14de-bc1c-e4f3-3f7797368f7c"), UUID.fromString("57801093-d983-57f6-8ecf-073684aa2c3f"), UUID.fromString("57c176dd-397b-5f4c-15b2-c7221f26d35e"),
            UUID.fromString("58a80999-f973-9fb9-1b9c-f1d82bf25375"), UUID.fromString("58c0bb91-ea73-f71c-eb19-dd6031f5b122"), UUID.fromString("5aa8a815-f5ef-2253-f69d-65bbc7b67fe3"),
            UUID.fromString("5ca14ad5-b40e-d2eb-f713-13c915a2d2f7"), UUID.fromString("60bf7abc-eeca-bc88-539a-f099ea948b5d"), UUID.fromString("625d38f4-68bd-74ab-71cd-cf987b2fe606"),
            UUID.fromString("625e2db4-1fcd-e2aa-e2cc-46b9c2c1baa3"), UUID.fromString("6381ac4d-53f7-9693-e801-387267ea9e80"), UUID.fromString("649ca642-ed85-53e8-1ccf-d8a5ff27f0ef"),
            UUID.fromString("6596ccfe-42b0-c005-2059-c23607b679cc"), UUID.fromString("6768aeb0-7913-2302-9720-8b66301451e3"), UUID.fromString("687fc800-f69e-2715-c853-38b893c2fe6b"),
            UUID.fromString("695379bb-05ca-1c66-9eef-395a66f8857f"), UUID.fromString("6ad9ba95-f1d3-5b5b-6fef-c9f90a06fc47"), UUID.fromString("7bc0e2e6-f1ab-9b38-4efe-53a557ff88da"),
            UUID.fromString("7e5dd7d6-bb09-a970-da7b-d1a73be71d93"), UUID.fromString("7fa26d10-1838-4e61-8754-6b9e68f6a297"), UUID.fromString("7ff69061-0ecb-7240-ad0d-1c951f02fa97"),
            UUID.fromString("82945384-b8e5-1318-9ef1-4bf154c08049"), UUID.fromString("8628f3ef-c512-8f71-d87c-d051e32026b5"), UUID.fromString("86dbe5fd-41e5-b5c6-189b-f05c11734f1a"),
            UUID.fromString("8a8fd14c-c47b-6b2b-b0b7-9379279610c7"), UUID.fromString("8b76bf77-67ad-c0cd-fb45-c95ad947aff7"), UUID.fromString("8c276481-f639-f305-862d-2d341363a826"),
            UUID.fromString("8d18fcf6-beb3-8f38-947c-23ab855719c5"), UUID.fromString("a4786cdf-83e0-dc69-59be-58702404400b"), UUID.fromString("a59ad45e-3a90-6061-6b1b-901c553d25c5"),
            UUID.fromString("a795ae08-76d1-8819-3def-d45e6c47c02d"), UUID.fromString("a807a188-3e54-eaea-16b4-241a388c759f"), UUID.fromString("a8a0edb7-8c72-0ff3-960d-0ba12ca652f4"),
            UUID.fromString("aa165d72-3768-708b-f6b9-6a353f3219a7"), UUID.fromString("ab2b779b-9ff5-5734-f2ab-cc764fe5424d"), UUID.fromString("b1000000-0000-0000-0000-000000000003"),
            UUID.fromString("b1000000-0000-0000-0000-000000000004"), UUID.fromString("b1000000-0000-0000-0000-000000000005"), UUID.fromString("b1000000-0000-0000-0000-000000000008"),
            UUID.fromString("b1000000-0000-0000-0000-000000000009"), UUID.fromString("b1000000-0000-0000-0000-000000000012"), UUID.fromString("b1561105-ea52-ad1f-9091-18c383f86477"),
            UUID.fromString("b3b6a5ae-c372-1fec-8464-9cac6cbe9e78"), UUID.fromString("b4725fc9-f85e-3964-5dd2-accda7b82457"), UUID.fromString("b4b3fc62-7b26-7eae-92e6-8d25b9aba7e3"),
            UUID.fromString("b5059a54-bf2a-e8dc-c20d-77519fc2a977"), UUID.fromString("b859ad1d-5d7c-d569-52cf-f0d22da8bbd7"), UUID.fromString("b873250a-dee3-b3a1-7624-f040512fbcf9"),
            UUID.fromString("bb52f4ba-80cf-14b1-1d9f-d066fce8cf43"), UUID.fromString("bbbb1f61-739b-38f8-30d4-5e8a2900e812"), UUID.fromString("bbc9df98-30b9-dc3a-4e2b-30af42dc7bfc"),
            UUID.fromString("bc063977-505f-b807-7a4b-73061955367d"), UUID.fromString("bef6b409-51e2-835e-aa36-072b79a0ab1a"), UUID.fromString("c16ed332-946b-5543-f30b-c68170572ff3"),
            UUID.fromString("c66a91eb-2383-60a9-2953-6b4cbbc2c5b3"), UUID.fromString("c8c0c05c-78db-9810-94e1-1c5b9c1837cc"), UUID.fromString("c8e67e0a-7d09-a945-a113-3e2db242b69e"),
            UUID.fromString("cb5255b4-3ffb-4ffd-b194-5ce45d99aa54"), UUID.fromString("cc1c1c70-31f6-08f8-126c-228ed542d137"), UUID.fromString("cc3b80c0-5e47-a0f4-275d-46dc229eef3c"),
            UUID.fromString("ce29d7a7-b3ed-2fa3-aa85-9e581ba198ba"), UUID.fromString("d16118de-96d7-d919-0646-ca84d1682b9e"), UUID.fromString("d29a9ad0-7688-d3d0-3e24-6fc0f3a0cf4c"),
            UUID.fromString("d3ddd741-2920-4db6-0e83-3bc7824b69c6"), UUID.fromString("d6685d06-d731-5718-f99e-c7c0c5d7a2ee"), UUID.fromString("dd201ae3-79df-a2c4-dab5-d2c0efbc6c77"),
            UUID.fromString("de66e577-98e1-34f4-a91d-80e3315f36b4"), UUID.fromString("de7c0e09-edd9-b5c9-d6ed-e1e294a99e6b"), UUID.fromString("dfe3e054-14a4-cc39-35dc-d0c8cfa0c2c7"),
            UUID.fromString("e455d698-e061-1889-ed3e-370cea118ade"), UUID.fromString("e565da78-0155-c341-61d0-adbb7d082324"), UUID.fromString("e609f4d9-4fdd-9037-8c72-869c91c86c9c"),
            UUID.fromString("e663b3ba-89dd-60c3-5c6c-c2e42eee9bf6"), UUID.fromString("ea15f9da-03f0-b927-abb6-fa1c8b3dc4b4"), UUID.fromString("ee04064c-a6cc-2c19-7ed7-4797012942ef"),
            UUID.fromString("ee8eebd8-1611-4ef0-9a54-913fbefd2516"), UUID.fromString("f04c61f9-f664-9e5c-2da4-7eb976714a24"), UUID.fromString("f34f9d4c-3e1c-c5e4-87d0-445ac31fb009"),
            UUID.fromString("f65f9f98-871c-bf40-f235-ca7d891f5919"), UUID.fromString("f6c139f6-f72d-15b7-26b1-5d92c5e035cc"), UUID.fromString("f78581e2-5614-2e19-287f-3cb106145d43"),
            UUID.fromString("f9748a8b-af96-39a7-5d02-2e73c6cce9f4"), UUID.fromString("fbd4a428-9eaa-41d0-fcc8-654ba73871c6"), UUID.fromString("fc033ae2-e727-eeb8-69f1-87c540a56e6f"),
            UUID.fromString("fce1359c-1e8d-19ce-83dd-d7245a1f226a"), UUID.fromString("fea8c1e4-c2a7-49aa-523b-8bafd7131604"), UUID.fromString("ff69b092-a9bb-673b-1928-ac7a9be0b916")
    );

    static final UUID SKU_TDN_250G_ID = UUID.fromString("b1000000-0000-0000-0000-000000000002");
    static final Set<UUID> AUDITED_GROUP_B_VARIANTS = Set.of(SKU_TDN_250G_ID);

    private final TasteComposition composition;
    private final ProductVariantRepository variants;
    private final VariantTasteProfileRepository profiles;

    public static Set<UUID> defaultAllowlist(RecoveryGroup group) {
        return switch (Objects.requireNonNull(group, "Recovery group is required")) {
            case GROUP_A -> AUDITED_GROUP_A_VARIANTS;
            case GROUP_B -> AUDITED_GROUP_B_VARIANTS;
        };
    }

    @Transactional(readOnly = true)
    public RecoveryReport dryRun(RecoveryGroup group, Collection<UUID> requestedAllowlist) {
        Set<UUID> targetIds = resolveTargetIds(group, requestedAllowlist);
        Map<UUID, ProductVariant> variantMap = loadVariantMap(targetIds);
        Map<UUID, TasteComposition.Basis> bases = composition.inspectAll(variantMap.values());
        Map<UUID, Integer> approvedCounts = approvedCountByVariant(targetIds);
        Map<UUID, Integer> staleCounts = staleCountByVariant(targetIds);

        List<RecoveryItem> items = new ArrayList<>(targetIds.size());
        int updated = 0;
        int alreadyCurrent = 0;
        int invalid = 0;
        int predictedApprovedToStale = 0;

        for (UUID variantId : targetIds) {
            ProductVariant variant = variantMap.get(variantId);
            int approvedBefore = approvedCounts.getOrDefault(variantId, 0);
            int staleBefore = staleCounts.getOrDefault(variantId, 0);
            if (variant == null) {
                invalid++;
                items.add(new RecoveryItem(variantId, null, 0L, 0L, null, null,
                        approvedBefore, approvedBefore, staleBefore, RecoveryAction.INVALID, "VARIANT_NOT_FOUND"));
                continue;
            }
            String eligibilityError = checkEligibility(group, variant, approvedBefore);
            TasteComposition.Basis basis = bases.get(variantId);
            if (eligibilityError != null || basis == null || !basis.valid()) {
                invalid++;
                items.add(new RecoveryItem(variantId, variant.getSku(), variant.getCompositionRevision(),
                        variant.getCompositionRevision(), variant.getCompositionSha256(),
                        basis != null ? basis.digest() : null,
                        approvedBefore, approvedBefore, staleBefore, RecoveryAction.INVALID,
                        eligibilityError != null ? eligibilityError : "INVALID_COMPOSITION_BASIS"));
                continue;
            }

            boolean matches = basis.digest().equals(variant.getCompositionSha256());
            if (matches) {
                alreadyCurrent++;
                items.add(new RecoveryItem(variantId, variant.getSku(), variant.getCompositionRevision(),
                        variant.getCompositionRevision(), variant.getCompositionSha256(), basis.digest(),
                        approvedBefore, approvedBefore, staleBefore, RecoveryAction.ALREADY_CURRENT,
                        "IDEMPOTENT_ALREADY_CURRENT"));
            } else {
                updated++;
                predictedApprovedToStale += approvedBefore;
                items.add(new RecoveryItem(variantId, variant.getSku(), variant.getCompositionRevision(),
                        Math.incrementExact(variant.getCompositionRevision()), variant.getCompositionSha256(),
                        basis.digest(), approvedBefore, 0, staleBefore + approvedBefore,
                        RecoveryAction.WILL_UPDATE, approvedBefore > 0 ? "WILL_RECAPTURE_AND_MARK_STALE" : "WILL_RECAPTURE"));
            }
        }

        String manifestSha256 = computeManifestSha256(items);
        return new RecoveryReport(
                group,
                true,
                targetIds.size(),
                targetIds.size() - invalid,
                updated,
                alreadyCurrent,
                invalid,
                predictedApprovedToStale,
                manifestSha256,
                null,
                List.copyOf(items)
        );
    }

    @Transactional(rollbackFor = Exception.class)
    public RecoveryReport execute(ExecuteRequest request) {
        return executeWithHook(request, null);
    }

    @Transactional(rollbackFor = Exception.class)
    RecoveryReport executeWithHook(ExecuteRequest request, Consumer<UUID> afterEachVariant) {
        Objects.requireNonNull(request, "ExecuteRequest is required");
        if (!request.apply()) {
            return dryRun(request.group(), request.allowlist());
        }
        if (request.approvalReference() == null || request.approvalReference().isBlank()) {
            throw new IllegalArgumentException("EXPLICIT_APPROVAL_REFERENCE_REQUIRED");
        }
        if (request.expectedManifestSha256() == null || !request.expectedManifestSha256().matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("VALID_EXPECTED_MANIFEST_SHA256_REQUIRED");
        }

        Set<UUID> targetIds = resolveTargetIds(request.group(), request.allowlist());
        composition.lockWrites();

        Map<UUID, ProductVariant> lockedVariants = new LinkedHashMap<>();
        List<RecoveryItem> previewItems = new ArrayList<>(targetIds.size());
        for (UUID variantId : targetIds) {
            ProductVariant variant = variants.findByIdForUpdate(variantId)
                    .orElseThrow(() -> new IllegalStateException("VARIANT_MISSING_UNDER_LOCK:" + variantId));
            int approvedBefore = profiles.findByVariantIdAndStatus(variantId, VariantTasteProfile.State.APPROVED).size();
            String eligibilityError = checkEligibility(request.group(), variant, approvedBefore);
            if (eligibilityError != null) {
                throw new IllegalStateException(eligibilityError + ":" + variant.getSku());
            }
            TasteComposition.Basis beforeBasis = composition.inspectForApproval(variant);
            if (!beforeBasis.valid()) {
                throw new IllegalStateException("INVALID_COMPOSITION_BASIS:" + variant.getSku());
            }
            lockedVariants.put(variantId, variant);
            boolean current = beforeBasis.digest().equals(variant.getCompositionSha256());
            previewItems.add(new RecoveryItem(
                    variantId,
                    variant.getSku(),
                    variant.getCompositionRevision(),
                    current ? variant.getCompositionRevision() : Math.incrementExact(variant.getCompositionRevision()),
                    variant.getCompositionSha256(),
                    beforeBasis.digest(),
                    approvedBefore,
                    current ? approvedBefore : 0,
                    0,
                    current ? RecoveryAction.ALREADY_CURRENT : RecoveryAction.WILL_UPDATE,
                    "PRECHECK"
            ));
        }

        String actualManifestSha256 = computeManifestSha256(previewItems);
        if (!actualManifestSha256.equals(request.expectedManifestSha256())) {
            throw new IllegalStateException("MANIFEST_SHA256_MISMATCH:expected="
                    + request.expectedManifestSha256() + ",actual=" + actualManifestSha256);
        }

        List<RecoveryItem> appliedItems = new ArrayList<>(targetIds.size());
        int updated = 0;
        int alreadyCurrent = 0;
        int approvedToStale = 0;

        for (UUID variantId : targetIds) {
            ProductVariant variant = lockedVariants.get(variantId);
            long beforeRev = variant.getCompositionRevision();
            String beforeSha = variant.getCompositionSha256();
            List<VariantTasteProfile> approvedListBefore =
                    profiles.findByVariantIdAndStatus(variantId, VariantTasteProfile.State.APPROVED);
            int approvedBefore = approvedListBefore.size();
            int staleBefore = profiles.findByVariantIdAndStatus(variantId, VariantTasteProfile.State.STALE).size();

            TasteComposition.Basis captured = composition.refreshTrackedDigest(variantId)
                    .orElseThrow(() -> new IllegalStateException("UNTRACKED_OR_MISSING_VARIANT:" + variant.getSku()));
            TasteComposition.Basis afterBasis = composition.inspect(variant);
            if (!afterBasis.valid() || !afterBasis.digest().equals(variant.getCompositionSha256())) {
                throw new IllegalStateException("POST_VALIDATION_DIGEST_MISMATCH:" + variant.getSku());
            }

            int approvedAfter = profiles.findByVariantIdAndStatus(variantId, VariantTasteProfile.State.APPROVED).size();
            int staleAfter = profiles.findByVariantIdAndStatus(variantId, VariantTasteProfile.State.STALE).size();
            boolean changed = !Objects.equals(beforeSha, captured.digest());

            if (changed) {
                if (variant.getCompositionRevision() != Math.incrementExact(beforeRev)) {
                    throw new IllegalStateException("POST_VALIDATION_REVISION_MISMATCH:" + variant.getSku());
                }
                if (approvedBefore > 0 && (approvedAfter != 0 || staleAfter < staleBefore + approvedBefore)) {
                    throw new IllegalStateException("POST_VALIDATION_PROFILE_STALE_MISMATCH:" + variant.getSku());
                }
                updated++;
                approvedToStale += approvedBefore;
                appliedItems.add(new RecoveryItem(variantId, variant.getSku(), beforeRev,
                        variant.getCompositionRevision(), beforeSha, variant.getCompositionSha256(),
                        approvedBefore, approvedAfter, staleAfter, RecoveryAction.UPDATED,
                        approvedBefore > 0 ? "RECAPTURED_AND_MARKED_STALE" : "RECAPTURED"));
            } else {
                if (variant.getCompositionRevision() != beforeRev) {
                    throw new IllegalStateException("IDEMPOTENCY_VIOLATION_REVISION_CHANGED:" + variant.getSku());
                }
                alreadyCurrent++;
                appliedItems.add(new RecoveryItem(variantId, variant.getSku(), beforeRev,
                        variant.getCompositionRevision(), beforeSha, variant.getCompositionSha256(),
                        approvedBefore, approvedAfter, staleAfter, RecoveryAction.ALREADY_CURRENT,
                        "IDEMPOTENT_ALREADY_CURRENT"));
            }
            if (afterEachVariant != null) {
                afterEachVariant.accept(variantId);
            }
        }

        return new RecoveryReport(
                request.group(),
                false,
                targetIds.size(),
                targetIds.size(),
                updated,
                alreadyCurrent,
                0,
                approvedToStale,
                actualManifestSha256,
                request.approvalReference(),
                List.copyOf(appliedItems)
        );
    }

    private Set<UUID> resolveTargetIds(RecoveryGroup group, Collection<UUID> requestedAllowlist) {
        Objects.requireNonNull(group, "Recovery group is required");
        Set<UUID> canonicalGroup = defaultAllowlist(group);
        Collection<UUID> source = (requestedAllowlist == null || requestedAllowlist.isEmpty())
                ? canonicalGroup
                : requestedAllowlist;
        Set<UUID> sorted = new TreeSet<>(Comparator.comparing(UUID::toString));
        for (UUID id : source) {
            if (id == null) {
                throw new IllegalArgumentException("NULL_VARIANT_ID_IN_ALLOWLIST");
            }
            if (!canonicalGroup.contains(id)) {
                throw new IllegalArgumentException("VARIANT_NOT_IN_" + group.name() + "_ALLOWLIST:" + id);
            }
            sorted.add(id);
        }
        return sorted;
    }

    private Map<UUID, ProductVariant> loadVariantMap(Set<UUID> targetIds) {
        Map<UUID, ProductVariant> map = new LinkedHashMap<>(targetIds.size());
        for (ProductVariant variant : variants.findAllById(targetIds)) {
            map.put(variant.getId(), variant);
        }
        return map;
    }

    private Map<UUID, Integer> approvedCountByVariant(Set<UUID> targetIds) {
        Map<UUID, Integer> counts = new LinkedHashMap<>();
        List<VariantTasteProfile> found = profiles.findByVariantIdInAndStatusInOrderByVariantIdAscProfileRevisionDesc(
                targetIds, List.of(VariantTasteProfile.State.APPROVED));
        for (VariantTasteProfile profile : found) {
            counts.merge(profile.getVariantId(), 1, Integer::sum);
        }
        return counts;
    }

    private Map<UUID, Integer> staleCountByVariant(Set<UUID> targetIds) {
        Map<UUID, Integer> counts = new LinkedHashMap<>();
        List<VariantTasteProfile> found = profiles.findByVariantIdInAndStatusInOrderByVariantIdAscProfileRevisionDesc(
                targetIds, List.of(VariantTasteProfile.State.STALE));
        for (VariantTasteProfile profile : found) {
            counts.merge(profile.getVariantId(), 1, Integer::sum);
        }
        return counts;
    }

    private String checkEligibility(RecoveryGroup group, ProductVariant variant, int approvedProfileCount) {
        if (Boolean.TRUE.equals(variant.getIsDeleted())) {
            return "VARIANT_DELETED";
        }
        if (variant.getStatus() != Status.ACTIVE) {
            return "VARIANT_INACTIVE";
        }
        if (variant.isCustomBundle()) {
            return "CUSTOM_BUNDLE_EXCLUDED";
        }
        if (variant.getProductType() != ProductType.FINISHED_PRODUCT) {
            return "NON_FINISHED_PRODUCT_EXCLUDED";
        }
        Product product = variant.getProduct();
        if (product == null || Boolean.TRUE.equals(product.getIsDeleted()) || product.getStatus() != Status.ACTIVE) {
            return "PARENT_PRODUCT_INACTIVE";
        }
        if (variant.getCompositionRevision() <= 0) {
            return "NO_REVISION_EXCLUDED";
        }
        if (group == RecoveryGroup.GROUP_A && approvedProfileCount > 0) {
            return "GROUP_A_UNEXPECTED_APPROVED_PROFILE";
        }
        if (group == RecoveryGroup.GROUP_B && !SKU_TDN_250G_ID.equals(variant.getId())) {
            return "GROUP_B_ONLY_ALLOWS_SKU_TDN_250G";
        }
        return null;
    }

    static String computeManifestSha256(List<RecoveryItem> items) {
        StringBuilder builder = new StringBuilder();
        List<RecoveryItem> ordered = items.stream()
                .sorted(Comparator.comparing(item -> item.variantId().toString()))
                .toList();
        for (int i = 0; i < ordered.size(); i++) {
            RecoveryItem item = ordered.get(i);
            if (i > 0) {
                builder.append('\n');
            }
            builder.append(item.variantId())
                    .append('|').append(Objects.toString(item.sku(), ""))
                    .append('|').append(item.beforeRevision())
                    .append('|').append(Objects.toString(item.beforeSha256(), ""))
                    .append('|').append(Objects.toString(item.afterSha256(), ""));
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(builder.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
