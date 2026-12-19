package org.hvtra.orderservice.service.support;

import lombok.RequiredArgsConstructor;
import org.hvtra.orderservice.client.CatalogClient;
import org.hvtra.orderservice.client.CatalogClient.ProductVariantPosViewResponse;
import org.hvtra.orderservice.domain.entity.Order;
import org.hvtra.orderservice.domain.entity.OrderItem;
import org.hvtra.orderservice.exception.InvalidOrderStatusException;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class ProductSnapshotResolver {

    private final CatalogClient catalogClient;
    private final OrderCustomBundleSupport bundleSupport;

    public ProductVariantPosViewResponse resolvePosView(UUID productVariantId) {
        ProductVariantPosViewResponse variant = catalogClient.getProductVariantPosView(productVariantId);
        if (variant == null) {
            throw new IllegalArgumentException("Không tìm thấy mặt hàng " + productVariantId);
        }
        if (!variant.sellable() || !productVariantId.equals(variant.variantId())) {
            throw unavailable();
        }
        return variant;
    }

    public void validateDraft(Order order) {
        if (order.getItems().stream().anyMatch(OrderItem::isCustomBundle)) {
            bundleSupport.validateDraftIngredients(order);
        }
        resolveAll(order.getItems().stream().filter(item -> !item.isCustomBundle())
                .map(OrderItem::getProductVariantId).distinct().toList());
    }

    public Map<UUID, ProductVariantPosViewResponse> resolveAll(List<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        if (ids.stream().anyMatch(id -> id == null)) throw unavailable();
        if (ids.size() == 1) return Map.of(ids.get(0), resolvePosView(ids.get(0)));
        var variants = catalogClient.findVariantsByIds(ids);
        if (variants == null) throw unavailable();
        Map<UUID, ProductVariantPosViewResponse> result = new HashMap<>();
        for (var v : variants) {
            if (!v.sellable()) throw unavailable();
            result.put(v.id(), new ProductVariantPosViewResponse(v.productId(), v.id(), v.sku(), v.productName(),
                    v.variantName(), v.categoryName(), v.sellingPrice(), v.sellableQuantity(), v.imageUrl(),
                    v.productType(), v.sellable()));
        }
        if (!result.keySet().containsAll(ids)) throw unavailable();
        return result;
    }

    private InvalidOrderStatusException unavailable() {
        return new InvalidOrderStatusException("Có mặt hàng không còn được phép bán. Vui lòng kiểm tra lại giỏ hàng.");
    }
}
