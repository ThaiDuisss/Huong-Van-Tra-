package org.hvtra.catalog.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.hvtra.catalog.dto.request.PriceConfigUpdate;
import org.hvtra.catalog.dto.request.PriceConfigInput;
import org.hvtra.catalog.dto.request.PriceConfigQuoteRequest;
import org.hvtra.catalog.dto.response.PageResponse;
import org.hvtra.catalog.dto.response.PriceConfigRow;
import org.hvtra.catalog.dto.response.PriceConfigQuote;
import org.hvtra.catalog.entity.Ingredient;
import org.hvtra.catalog.entity.ProductVariant;
import org.hvtra.catalog.entity.PriceConfig;
import org.hvtra.catalog.enums.ProductType;
import org.hvtra.catalog.exception.BadRequestException;
import org.hvtra.catalog.repository.IngredientRepository;
import org.hvtra.catalog.repository.PriceConfigBatchRepository;
import org.hvtra.catalog.repository.PriceConfigRepository;
import org.hvtra.catalog.repository.ProductVariantRepository;
import org.hvtra.catalog.taste.TasteComposition;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PriceConfigService {

    public enum ItemType { PRODUCT_VARIANT, INGREDIENT }

    public static final int MAX_ROWS = 500;
    private static final int WRITE_BATCH_SIZE = 50;

    private final ProductVariantRepository variants;
    private final IngredientRepository ingredients;
    private final PriceConfigRepository configurations;
    private final PriceConfigQuoteService pricing;
    private final PriceConfigBatchRepository writes;
    private final TasteComposition composition;
    private final Validator validator;
    private final EntityManager entityManager;

    private PriceConfig defaultConfig() {
        return configurations.findByProductVariantIdIsNull().orElseThrow();
    }

    public record TemplateRow(String code, BigDecimal firstPrice, BigDecimal secondPrice, BigDecimal sellingPrice) {}

    public void exportPrices(ItemType type, Consumer<TemplateRow> writer) {
        boolean ingredient = type == ItemType.INGREDIENT;
        if (!ingredient) {
            PriceConfig defaults = defaultConfig();
            writer.accept(new TemplateRow(PriceConfigWorkbook.DEFAULT_SKU, defaults.getProductionCost(),
                    defaults.getProfitPercent(), null));
        }
        String query = ingredient ? """
                select i.ingredientCode, i.purchasePricePerUnit, i.retailPricePerUnit, cast(null as BigDecimal)
                from Ingredient i where i.isDeleted = false and i.ingredientCode > :after
                order by i.ingredientCode
                """ : """
                select v.sku, c.productionCost, c.profitPercent, v.sellingPrice
                from ProductVariant v left join PriceConfig c on c.productVariantId = v.id
                where v.isDeleted = false and v.product.isDeleted = false and v.customBundle = false
                and v.productType = :productType and v.sku > :after
                order by v.sku
                """;
        var prices = entityManager.createQuery(query, TemplateRow.class).setMaxResults(MAX_ROWS);
        if (!ingredient) prices.setParameter("productType", ProductType.FINISHED_PRODUCT);
        String after = "";
        while (true) {
            var batch = prices.setParameter("after", after).getResultList();
            batch.forEach(writer);
            if (batch.size() < MAX_ROWS) return;
            after = batch.getLast().code();
        }
    }

    public UUID defaultId() {
        return defaultConfig().getId();
    }

    public PageResponse<PriceConfigRow> list(ItemType type, String search, int page, int size) {
        String term = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        if (type == ItemType.INGREDIENT) {
            Page<Ingredient> result = ingredients.findAll((root, query, cb) -> {
                if (query.getResultType() != Long.class) root.fetch("unit", JoinType.LEFT);
                return cb.and(cb.isFalse(root.get("isDeleted")),
                        matches(cb, term, root.get("ingredientCode"), root.get("name")));
            }, PageRequest.of(page, size, Sort.by("ingredientCode")));
            return PageResponse.from(result.map(item -> new PriceConfigRow(item.getId(), item.getIngredientCode(),
                    item.getName(), item.getUnit() == null ? null : item.getUnit().getSymbol(),
                    item.getPurchasePricePerUnit(), item.getRetailPricePerUnit(), null, null)));
        }

        Page<ProductVariant> result = variants.findAll((root, query, cb) -> {
            if (query.getResultType() != Long.class) root.fetch("unit");
            return cb.and(cb.isFalse(root.get("isDeleted")), cb.isFalse(root.get("customBundle")),
                    cb.isFalse(root.get("product").get("isDeleted")),
                    cb.equal(root.get("productType"), ProductType.FINISHED_PRODUCT),
                    matches(cb, term, root.get("sku"), root.get("variantName")));
        }, PageRequest.of(page, size, Sort.by("sku")));
        PriceConfig defaults = defaultConfig();
        List<PriceConfigRow> rows = new ArrayList<>(result.getNumberOfElements() + 1);
        rows.add(new PriceConfigRow(defaults.getId(), null, "Cấu hình mặc định", null, null, null,
                defaults.getProductionCost(), defaults.getProfitPercent()));
        if (result.hasContent()) {
            Map<UUID, PriceConfig> overrides = configurations.findByProductVariantIdIn(
                            result.getContent().stream().map(ProductVariant::getId).toList()).stream()
                    .collect(Collectors.toMap(PriceConfig::getProductVariantId, Function.identity()));
            for (ProductVariant item : result) {
                PriceConfig config = overrides.getOrDefault(item.getId(), defaults);
                rows.add(new PriceConfigRow(item.getId(), item.getSku(), item.getVariantName(), item.getUnit().getSymbol(),
                        item.getCostPrice(), item.getSellingPrice(), config.getProductionCost(), config.getProfitPercent()));
            }
        }
        return new PageResponse<>(rows, page, size, result.getTotalElements(), result.getTotalPages(),
                result.isFirst(), result.isLast());
    }

    private Predicate matches(CriteriaBuilder cb, String term,
                              Expression<String> code,
                              Expression<String> name) {
        if (term.isEmpty()) return cb.conjunction();
        String pattern = "%" + term.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        return cb.or(cb.like(cb.lower(code), pattern, '!'), cb.like(cb.lower(name), pattern, '!'));
    }

    @Transactional
    public int update(ItemType type, List<PriceConfigUpdate> rows) {
        if (rows.isEmpty() || rows.size() > MAX_ROWS) {
            throw new BadRequestException("Vui lòng gửi từ 1 đến " + MAX_ROWS + " dòng giá.");
        }
        Map<String, PriceConfigUpdate> updates = new LinkedHashMap<>();
        PriceConfigUpdate defaultUpdate = null;
        for (PriceConfigUpdate row : rows) {
            var violations = validator.validate(row);
            if (!violations.isEmpty()) {
                var violation = violations.iterator().next();
                throw invalid(row.code(), violation.getPropertyPath() + " " + violation.getMessage());
            }
            if (row.code() == null) {
                if (type != ItemType.PRODUCT_VARIANT || row.id() == null || defaultUpdate != null) {
                    throw new BadRequestException("Dòng cấu hình mặc định không hợp lệ hoặc bị trùng.");
                }
                defaultUpdate = row;
                continue;
            }
            if (row.code().isBlank() || row.id() != null) {
                throw new BadRequestException("Mã dòng cấu hình giá không hợp lệ.");
            }
            if (updates.putIfAbsent(key(row.code()), row) != null) {
                throw invalid(row.code(), "Mã xuất hiện nhiều lần.");
            }
        }

        composition.lockWrites();
        if (defaultUpdate != null) {
            applyDefaults(defaultUpdate);
        }
        var entries = new ArrayList<>(updates.entrySet());
        for (int start = 0; start < entries.size(); start += WRITE_BATCH_SIZE) {
            int end = Math.min(entries.size(), start + WRITE_BATCH_SIZE);
            Map<String, PriceConfigUpdate> batch = new LinkedHashMap<>();
            entries.subList(start, end).forEach(entry -> batch.put(entry.getKey(), entry.getValue()));
            if (type == ItemType.INGREDIENT) {
                updateIngredients(batch);
            } else {
                updateVariants(batch);
            }
            entityManager.flush();
            entityManager.clear();
        }
        return rows.size();
    }

    private void applyDefaults(PriceConfigUpdate update) {
        PriceConfig defaults = defaultConfig();
        if (!defaults.getId().equals(update.id())) {
            throw new BadRequestException("Không tìm thấy dòng cấu hình mặc định.");
        }
        if (update.sellingPrice() != null || update.purchasePrice() != null
                || (update.productionCost() == null && update.profitPercent() == null)) {
            throw new BadRequestException("Cấu hình mặc định chỉ hỗ trợ chi phí sản xuất và tỷ lệ lợi nhuận.");
        }
        var batch = writes.newBatch();
        batch.config(defaults, update.productionCost(), update.profitPercent());
        writes.execute(batch);
        entityManager.detach(defaults);
    }

    private void updateIngredients(Map<String, PriceConfigUpdate> updates) {
        var batch = writes.newBatch();
        Map<String, Ingredient> byCode = ingredients.findPricingRowsForUpdate(codes(updates)).stream()
                .collect(Collectors.toMap(item -> key(item.getIngredientCode()), Function.identity()));
        for (var entry : updates.entrySet()) {
            PriceConfigUpdate row = entry.getValue();
            Ingredient item = byCode.get(entry.getKey());
            if (item == null) throw invalid(row.code(), "Nguyên liệu không tồn tại.");
            if (row.productionCost() != null || row.profitPercent() != null
                    || (row.purchasePrice() == null && row.sellingPrice() == null)) {
                throw invalid(row.code(), "Vui lòng nhập giá nhập hoặc giá bán nguyên liệu.");
            }
            if (row.purchasePrice() != null && item.getUnit() == null) {
                throw invalid(row.code(), "Nguyên liệu chưa có đơn vị tính.");
            }
            if (row.sellingPrice() != null && row.sellingPrice().signum() == 0) {
                throw invalid(row.code(), "Giá bán phải lớn hơn 0.");
            }
            batch.ingredient(item, row.purchasePrice(), row.sellingPrice());
        }
        writes.execute(batch);
    }

    private void updateVariants(Map<String, PriceConfigUpdate> updates) {
        Map<String, ProductVariant> bySku = variants.findPricingRowsForUpdate(codes(updates)).stream()
                .collect(Collectors.toMap(item -> key(item.getSku()), Function.identity()));
        Map<PriceConfigQuoteRequest, ProductVariant> requests = new LinkedHashMap<>();
        for (var entry : updates.entrySet()) {
            PriceConfigUpdate row = entry.getValue();
            ProductVariant item = bySku.get(entry.getKey());
            if (item == null) throw invalid(row.code(), "Mặt hàng không tồn tại hoặc không hỗ trợ cấu hình.");
            if (row.purchasePrice() != null || (row.productionCost() == null && row.profitPercent() == null
                    && row.sellingPrice() == null)) {
                throw invalid(row.code(), "Vui lòng nhập chi phí sản xuất, tỷ lệ lợi nhuận hoặc giá bán.");
            }
            requests.put(new PriceConfigQuoteRequest(item.getId(), null,
                    new PriceConfigInput(row.productionCost(), row.profitPercent(), row.sellingPrice())), item);
        }

        var data = pricing.load(requests.keySet());
        var batch = writes.newBatch();
        for (var entry : requests.entrySet()) {
            ProductVariant item = entry.getValue();
            try {
                PriceConfigQuote quote = data.quote(entry.getKey());
                batch.variant(item, quote.costPrice(), quote.sellingPrice());
                PriceConfig existing = data.overrides().get(item.getId());
                BigDecimal profit = PriceConfigQuoteService.overrideProfit(data.defaults(), existing, quote);
                if (profit == null) {
                    if (existing != null) batch.delete(existing);
                } else if (existing == null) {
                    batch.insert(item.getId(), quote.productionCost(), profit);
                } else {
                    batch.config(existing, quote.productionCost(), profit);
                }
            } catch (BadRequestException error) {
                throw invalid(item.getSku(), error.getMessage());
            }
        }

        writes.execute(batch);
    }

    private static List<String> codes(Map<String, PriceConfigUpdate> updates) {
        return updates.values().stream().map(row -> row.code().trim()).toList();
    }

    private static String key(String code) {
        return code.trim().toUpperCase(Locale.ROOT);
    }

    private static BadRequestException invalid(String code, String message) {
        return new BadRequestException(code == null || code.isBlank() ? message : code + ": " + message);
    }
}
