package org.hvtra.iventoryservice.integration.catalog.client;

import org.hvtra.iventoryservice.shared.exception.BadRequestException;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

public final class ActiveCatalog {
    private final Set<UUID> ingredients = new HashSet<>();
    private final Set<UUID> variants = new HashSet<>();
    private final Set<UUID> units = new HashSet<>();
    private final Set<UUID> newIngredients = new HashSet<>();
    private final Set<UUID> newVariants = new HashSet<>();
    private final Set<UUID> newUnits = new HashSet<>();

    public void ingredient(UUID id, boolean retained) {
        ingredients.add(id);
        if (!retained) newIngredients.add(id);
    }

    public void variant(UUID id, boolean retained) {
        variants.add(id);
        if (!retained) newVariants.add(id);
    }

    public void unit(UUID id, boolean retained) {
        if (id == null) return;
        units.add(id);
        if (!retained) newUnits.add(id);
    }

    public void validate(CatalogClient catalog, UUID supplierId, UUID previousSupplierId) {
        if (supplierId != null && catalog.getSuppliersBatch(List.of(supplierId)).stream()
                .noneMatch(s -> supplierId.equals(s.id()) && (supplierId.equals(previousSupplierId) || "ACTIVE".equals(s.status())))) {
            throw new BadRequestException("Nhà cung cấp không tồn tại hoặc đã ngừng hoạt động");
        }
        check(ingredients, newIngredients, catalog::getIngredientsBatch, CatalogClient.IngredientResponse::id,
                i -> "ACTIVE".equals(i.status()), "Nguyên liệu không tồn tại hoặc đã ngừng hoạt động");
        check(variants, newVariants, catalog::getVariantsBatch, CatalogClient.VariantResponse::id,
                CatalogClient.VariantResponse::sellable, "Mặt hàng không tồn tại hoặc đã ngừng hoạt động");
        check(units, newUnits, catalog::getUnitsBatch, CatalogClient.UnitResponse::id,
                u -> "ACTIVE".equals(u.status()), "Đơn vị không tồn tại hoặc đã ngừng hoạt động");
    }

    private <T> void check(Set<UUID> ids, Set<UUID> added, Function<List<UUID>, List<T>> load,
                           Function<T, UUID> idOf, Predicate<T> active, String message) {
        if (ids.isEmpty()) return;
        Set<UUID> missing = new HashSet<>(ids);
        for (T row : load.apply(List.copyOf(ids))) {
            UUID id = idOf.apply(row);
            if (!added.contains(id) || active.test(row)) missing.remove(id);
        }
        if (!missing.isEmpty()) throw new BadRequestException(message);
    }
}
