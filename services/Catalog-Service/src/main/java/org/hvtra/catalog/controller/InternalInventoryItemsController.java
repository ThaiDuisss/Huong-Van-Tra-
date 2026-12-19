package org.hvtra.catalog.controller;

import jakarta.persistence.EntityManager;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.hvtra.catalog.dto.request.IngredientRequest;
import org.hvtra.catalog.dto.request.ProductVariantRequest;
import org.hvtra.catalog.enums.InventoryPolicy;
import org.hvtra.catalog.enums.Status;
import org.hvtra.catalog.exception.BadRequestException;
import org.hvtra.catalog.service.IngredientService;
import org.hvtra.catalog.service.ProductVariantService;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/internal/catalog/inventory-items")
@RequiredArgsConstructor
public class InternalInventoryItemsController {
    private final EntityManager em;
    private final IngredientService ingredients;
    private final ProductVariantService variants;
    private final Validator validator;

    public record Entry(UUID id, String type, String code, String name, UUID unitId, String status, boolean deleted) {}
    public record Creation(Entry item, UUID productId, BigDecimal quantity, BigDecimal sellingPrice,
                           BigDecimal costPrice, Integer ingredientType) {}

    @GetMapping
    @Transactional(readOnly = true)
    public List<Entry> list() {
        List<Entry> result = new ArrayList<>();
        for (Object[] row : em.createQuery("""
                select v.id,v.sku,v.variantName,v.unit.id,v.status,v.isDeleted,v.customBundle,v.productType
                from ProductVariant v
                """, Object[].class).getResultList()) {
            boolean excluded = Boolean.TRUE.equals(row[6]) || "CUSTOMER".equals(String.valueOf(row[7]));
            result.add(entry(row, "PRODUCT_VARIANT", excluded));
        }
        for (Object[] row : em.createQuery("""
                select i.id,i.ingredientCode,i.name,i.unit.id,i.status,i.isDeleted from Ingredient i
                """, Object[].class).getResultList()) {
            result.add(entry(row, "INGREDIENT", false));
        }
        return result;
    }

    private Entry entry(Object[] row, String type, boolean excluded) {
        return new Entry((UUID) row[0], type, (String) row[1], (String) row[2], (UUID) row[3],
                row[4].toString(), excluded || Boolean.TRUE.equals(row[5]));
    }

    @PostMapping
    @Transactional
    public Entry create(@RequestBody Creation input) {
        Entry item = input.item();
        if (item == null || item.code() == null || item.code().isBlank() || item.deleted() || item.unitId() == null) {
            throw new BadRequestException("Thiếu mã hoặc đơn vị");
        }
        Status status = Status.valueOf(item.status());
        if ("INGREDIENT".equals(item.type()) && input.ingredientType() != null) {
            var request = new IngredientRequest(item.name(), null, item.unitId(), input.ingredientType(), status, null);
            validate(request);
            var saved = ingredients.createWithCode(request, item.code());
            return new Entry(saved.id(), item.type(), saved.ingredientCode(), saved.name(), saved.unitId(), saved.status().name(), false);
        }
        if ("PRODUCT_VARIANT".equals(item.type()) && input.productId() != null) {
            var request = new ProductVariantRequest(input.quantity(), input.sellingPrice(), input.costPrice(),
                    item.unitId(), InventoryPolicy.TRACK_STOCK, status, null);
            validate(request);
            var saved = variants.create(input.productId(), request, item.code());
            return new Entry(saved.id(), item.type(), saved.sku(), saved.variantName(), item.unitId(), item.status(), false);
        }
        throw new BadRequestException("Cần chọn loại nguyên liệu hoặc sản phẩm cha");
    }

    private void validate(Object request) {
        var violations = validator.validate(request);
        if (!violations.isEmpty()) throw new BadRequestException(violations.iterator().next().getMessage());
    }
}
