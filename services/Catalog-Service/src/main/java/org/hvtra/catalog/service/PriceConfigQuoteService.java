package org.hvtra.catalog.service;

import lombok.RequiredArgsConstructor;
import org.hvtra.catalog.dto.request.BomItemRequest;
import org.hvtra.catalog.dto.request.PriceConfigInput;
import org.hvtra.catalog.dto.request.PriceConfigQuoteRequest;
import org.hvtra.catalog.dto.response.PriceConfigQuote;
import org.hvtra.catalog.entity.BomItem;
import org.hvtra.catalog.entity.Ingredient;
import org.hvtra.catalog.entity.PriceConfig;
import org.hvtra.catalog.exception.BadRequestException;
import org.hvtra.catalog.repository.BomItemRepository;
import org.hvtra.catalog.repository.IngredientRepository;
import org.hvtra.catalog.repository.PriceConfigRepository;
import org.hvtra.catalog.repository.UnitRepository;
import org.hvtra.commonservice.common_core.util.UnitConversionUtils;
import org.hvtra.commonservice.common_core.util.UnitConversionUtils.UnitNode;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PriceConfigQuoteService {

    private final PriceConfigRepository pricingRepository;
    private final IngredientRepository ingredientRepository;
    private final UnitRepository unitRepository;
    private final BomItemRepository bomItemRepository;

    public PriceConfigQuote quote(PriceConfigQuoteRequest request) {
        return load(List.of(request)).quote(request);
    }

    public PricingData load(Collection<PriceConfigQuoteRequest> requests) {
        Set<UUID> variantIds = new HashSet<>();
        Set<UUID> existingBomIds = new HashSet<>();
        Set<UUID> ingredientIds = new HashSet<>();
        for (PriceConfigQuoteRequest request : requests) {
            if (request.variantId() != null) {
                variantIds.add(request.variantId());
                if (request.bomItems() == null) {
                    existingBomIds.add(request.variantId());
                }
            }
            if (request.bomItems() != null) {
                request.bomItems().stream().map(BomItemRequest::ingredientId).forEach(ingredientIds::add);
            }
        }

        Map<UUID, List<BomItemRequest>> existingBom = existingBomIds.isEmpty() ? Map.of() :
                bomItemRepository.findByProductVariantIdIn(existingBomIds).stream()
                        .collect(Collectors.groupingBy(BomItem::getProductVariantId,
                                Collectors.mapping(item -> new BomItemRequest(item.getIngredient().getId(),
                                        item.getQuantity(), item.getUnit().getId(), item.getWasteRate()), Collectors.toList())));
        existingBom.values().stream().flatMap(List::stream).map(BomItemRequest::ingredientId)
                .forEach(ingredientIds::add);
        Map<UUID, Ingredient> ingredients = ingredientIds.isEmpty() ? Map.of() :
                ingredientRepository.findAllByIdWithUnit(ingredientIds).stream()
                        .collect(Collectors.toMap(Ingredient::getId, Function.identity()));
        Map<UUID, UnitNode> units = ingredientIds.isEmpty() ? Map.of() :
                UnitConversionUtils.toUnitMap(unitRepository.findByIsDeletedFalse(Sort.unsorted()),
                        unit -> new UnitNode(unit.getId(), unit.getName(), unit.getSymbol(),
                                unit.getBaseUnit() == null ? null : unit.getBaseUnit().getId(), unit.getConversionRate()));
        Map<UUID, PriceConfig> overrides = variantIds.isEmpty() ? Map.of() :
                pricingRepository.findByProductVariantIdIn(variantIds).stream()
                        .collect(Collectors.toMap(PriceConfig::getProductVariantId, Function.identity()));
        return new PricingData(defaultPricing(), overrides, ingredients, units, existingBom);
    }

    @Transactional
    public void save(UUID variantId, PriceConfigQuote quote) {
        PriceConfig defaults = defaultPricing();
        PriceConfig existing = pricingRepository.findByProductVariantId(variantId).orElse(null);
        BigDecimal profit = overrideProfit(defaults, existing, quote);
        if (profit == null) {
            if (existing != null) pricingRepository.delete(existing);
            return;
        }
        PriceConfig config = existing == null ? new PriceConfig() : existing;
        config.setProductVariantId(variantId);
        config.setProductionCost(quote.productionCost());
        config.setProfitPercent(profit);
        if (existing == null) pricingRepository.save(config);
    }

    static BigDecimal overrideProfit(PriceConfig defaults, PriceConfig existing, PriceConfigQuote quote) {
        BigDecimal profit = quote.profitPercent() == null
                ? (existing == null ? defaults : existing).getProfitPercent()
                : quote.profitPercent();
        return quote.productionCost().compareTo(defaults.getProductionCost()) == 0
                && profit.compareTo(defaults.getProfitPercent()) == 0 ? null : profit;
    }

    private PriceConfig defaultPricing() {
        PriceConfig config = pricingRepository.findByProductVariantIdIsNull().orElse(null);
        if (config != null) {
            return config;
        }
        throw new IllegalStateException("Thiếu cấu hình giá mặc định của mặt hàng.");
    }

    public record PricingData(
            PriceConfig defaults,
            Map<UUID, PriceConfig> overrides,
            Map<UUID, Ingredient> ingredients,
            Map<UUID, UnitNode> units,
            Map<UUID, List<BomItemRequest>> existingBom
    ) {
        public PriceConfigQuote quote(PriceConfigQuoteRequest request) {
            PriceConfig config = request.variantId() == null
                    ? defaults : overrides.getOrDefault(request.variantId(), defaults);
            List<BomItemRequest> bom = request.bomItems() != null ? request.bomItems()
                    : (request.variantId() == null ? List.of() : existingBom.getOrDefault(request.variantId(), List.of()));
            BigDecimal cost = money(bom.stream().map(this::lineCost).reduce(BigDecimal.ZERO, BigDecimal::add));
            PriceConfigInput input = request.pricing();
            BigDecimal production = input.productionCost() == null ? config.getProductionCost() : input.productionCost();
            BigDecimal percent = input.profitPercent() == null ? config.getProfitPercent() : input.profitPercent();
            BigDecimal total = cost.add(production);
            BigDecimal selling = input.manualSellingPrice();
            if (selling == null) {
                selling = total.multiply(BigDecimal.ONE.add(percent.movePointLeft(2)));
            } else {
                percent = total.signum() == 0 ? null
                        : selling.subtract(total).movePointRight(2).divide(total, 6, RoundingMode.HALF_UP);
            }
            if (percent != null && percent.precision() - percent.scale() > 10) {
                throw new BadRequestException("Tỷ lệ lợi nhuận vượt giới hạn cho phép.");
            }
            return new PriceConfigQuote(cost, production, percent, money(selling));
        }

        private BigDecimal lineCost(BomItemRequest line) {
            Ingredient ingredient = ingredients.get(line.ingredientId());
            if (ingredient == null) {
                throw new BadRequestException("Nguyên liệu trong định mức không tồn tại.");
            }
            if (ingredient.getPurchasePricePerUnit() == null || ingredient.getUnit() == null) {
                throw new BadRequestException("Cần khai báo đơn vị và giá nhập cho nguyên liệu " + ingredient.getName() + ".");
            }
            if (line.wasteRate().compareTo(BigDecimal.valueOf(100)) > 0) {
                throw new BadRequestException("Tỷ lệ hao hụt phải từ 0% đến 100%.");
            }
            UUID purchaseUnitId = ingredient.getUnit().getId();
            UnitNode purchaseUnit = units.get(purchaseUnitId);
            if (purchaseUnit == null || purchaseUnit.baseUnitId() != null || !units.containsKey(line.unitId())) {
                throw new BadRequestException("Đơn vị nhập hoặc định mức của " + ingredient.getName() + " không hợp lệ.");
            }
            try {
                BigDecimal quantity = UnitConversionUtils.convert(
                        line.quantity().setScale(2, RoundingMode.HALF_UP), line.unitId(), purchaseUnitId, units);
                return quantity
                        .multiply(BigDecimal.ONE.add(line.wasteRate().setScale(2, RoundingMode.HALF_UP).movePointLeft(2)))
                        .multiply(ingredient.getPurchasePricePerUnit());
            } catch (IllegalArgumentException e) {
                throw new BadRequestException("Đơn vị định mức không thể quy đổi cho nguyên liệu " + ingredient.getName() + ".");
            }
        }

        private static BigDecimal money(BigDecimal amount) {
            BigDecimal rounded = amount.setScale(2, RoundingMode.HALF_UP);
            if (rounded.precision() > 18) {
                throw new BadRequestException("Giá mặt hàng vượt giới hạn cho phép.");
            }
            return rounded;
        }
    }
}
