package org.hvtra.orderservice.service.support;

import lombok.extern.slf4j.Slf4j;
import org.hvtra.orderservice.client.CustomBundleCatalogClient;
import org.hvtra.orderservice.client.CustomBundleInventoryClient;
import org.hvtra.orderservice.client.InventoryClient;
import org.hvtra.orderservice.domain.entity.Order;
import org.hvtra.orderservice.domain.entity.OrderItem;
import org.hvtra.orderservice.domain.entity.OrderItemBundleBom;
import org.hvtra.orderservice.domain.entity.OrderItemBundleBomLine;
import org.hvtra.orderservice.domain.entity.OrderItemComponent;
import org.hvtra.orderservice.domain.enums.BundlePackingStatus;
import org.hvtra.orderservice.dto.request.CustomBundleBomRequest;
import org.hvtra.orderservice.dto.request.CustomBundleLineRequest;
import org.hvtra.orderservice.exception.InvalidOrderStatusException;
import org.hvtra.orderservice.exception.InventoryReservationFailedException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Phần dùng chung của dòng "Trà đóng theo yêu cầu" (CUSTOM_BUNDLE): định giá theo nguyên liệu, kiểm tra giới hạn
 * bundle, gửi/đồng bộ yêu cầu đóng gói bên Inventory. Dòng bundle không đi qua các bước trừ tồn theo
 * variant/BOM của đơn thường; nguyên liệu được giữ chỗ và trừ khi kho xác nhận đóng gói.
 */
@Component
@Slf4j
public class OrderCustomBundleSupport {

    private static final String ACTIVE = "ACTIVE";
    private static final int RECIPE_INGREDIENT = 1;

    private final CustomBundleCatalogClient catalogClient;
    private final CustomBundleInventoryClient inventoryClient;
    private final InventoryClient reservationClient;
    private final int maxIngredients;
    private final BigDecimal packagingFee;

    public OrderCustomBundleSupport(
            CustomBundleCatalogClient catalogClient,
            CustomBundleInventoryClient inventoryClient,
            InventoryClient reservationClient,
            @Value("${order.custom-bundle.max-ingredients:10}") int maxIngredients,
            @Value("${order.custom-bundle.packaging-fee:0}") BigDecimal packagingFee) {
        this.catalogClient = catalogClient;
        this.inventoryClient = inventoryClient;
        this.reservationClient = reservationClient;
        this.maxIngredients = maxIngredients;
        this.packagingFee = packagingFee;
    }

    public boolean hasBundle(Order order) {
        return order.getItems() != null && order.getItems().stream().anyMatch(OrderItem::isCustomBundle);
    }

    public void holdDraftMaterials(Order order, OrderItem item) {
        if (!item.isCustomBundle() || item.getId() == null) return;
        try {
            List<InventoryClient.ReserveMaterialLineRequest> lines = item.getComponents().stream()
                    .map(component -> new InventoryClient.ReserveMaterialLineRequest(item.getId(), item.getProductVariantId(),
                            component.getIngredientId(), null, null, component.getQuantity()))
                    .toList();
            reservationClient.reserveMaterials(new InventoryClient.ReserveMaterialOrderRequest(
                    item.getId(), order.getBranchId(), 0, order.getExpiresAt(), lines));
        } catch (RuntimeException exception) {
            log.warn("Cannot hold draft custom bundle materials. orderId={}, orderItemId={}", order.getId(), item.getId(), exception);
        }
    }

    /**
     * Hóa đơn nháp vừa được gia hạn: kéo hạn giữ nguyên liệu của mọi dòng bundle chưa gửi đóng gói theo hạn mới
     * của đơn, để job hết hạn bên Inventory không nhả nguyên liệu khi hóa đơn còn hiệu lực.
     */
    public void extendDraftMaterials(Order order) {
        if (order == null || order.getExpiresAt() == null) return;
        List<UUID> keys = bundleItems(order).stream()
                .filter(item -> item.getId() != null && item.getPackingReferenceId() == null)
                .map(OrderItem::getId)
                .toList();
        if (keys.isEmpty()) return;
        try {
            reservationClient.extendMaterials(
                    new InventoryClient.ExtendMaterialReservationRequest(keys, order.getExpiresAt()));
        } catch (RuntimeException exception) {
            log.warn("Cannot extend draft custom bundle materials. orderId={}", order.getId(), exception);
        }
    }

    public void releaseDraftMaterials(OrderItem item) {
        if (item == null || !item.isCustomBundle() || item.getId() == null) return;
        try {
            reservationClient.releaseMaterials(new InventoryClient.ReleaseInventoryReservationOrderRequest(item.getId()));
        } catch (RuntimeException exception) {
            log.warn("Cannot release draft custom bundle materials. orderItemId={}", item.getId(), exception);
        }
    }

    public void releaseDraftMaterials(Order order) {
        if (order.getItems() != null) order.getItems().stream().filter(OrderItem::isCustomBundle).forEach(this::releaseDraftMaterials);
    }

    private List<OrderItem> bundleItems(Order order) {
        return order.getItems() == null
                ? List.of()
                : order.getItems().stream().filter(OrderItem::isCustomBundle).toList();
    }

    public CatalogVariant customBundleVariant() {
        var variant = catalogClient.getCustomBundleVariant();
        if (variant == null || variant.variantId() == null) {
            throw new InvalidOrderStatusException("Chưa cấu hình mặt hàng hệ thống \"Trà đóng theo yêu cầu\"");
        }
        return new CatalogVariant(variant.variantId(), variant.sku(), variant.productName(), variant.variantName());
    }

    /**
     * Kiểm tra bundle hợp lệ và chốt giá từng nguyên liệu theo Catalog. Số lượng tính theo đơn vị tồn kho của
     * nguyên liệu; khối lượng không giới hạn, chỉ cần lớn hơn 0.
     */
    public PricedBundle price(List<CustomBundleLineRequest> lines) {
        return price(lines, null);
    }

    public PricedBundle price(List<CustomBundleLineRequest> lines, OrderItem previous) {
        Map<UUID, BigDecimal> quantityByIngredient = mergeLineQuantities(lines);
        if (quantityByIngredient.size() > maxIngredients) {
            throw new InvalidOrderStatusException("Bundle tối đa " + maxIngredients + " nguyên liệu");
        }
        Map<UUID, CustomBundleCatalogClient.IngredientResponse> ingredients =
                fetchRetailIngredients(quantityByIngredient.keySet(), retainedIngredients(previous));
        return buildMergedPricing(quantityByIngredient, ingredients, List.of());
    }

    /**
     * Kiểm tra và chốt giá một Bundle tổng hợp gồm nhiều công thức (BOM). Toàn bộ nguyên liệu được gộp chung
     * để tính giá và kiểm tra tồn kho theo đúng cơ chế Bundle hiện hành, đồng thời lưu snapshot từng BOM
     * và ghi chú riêng tương ứng.
     */
    public PricedBundle priceMultiBom(List<CustomBundleBomRequest> boms) {
        return priceMultiBom(boms, null);
    }

    public PricedBundle priceMultiBom(List<CustomBundleBomRequest> boms, OrderItem previous) {
        if (boms == null || boms.isEmpty()) {
            throw new InvalidOrderStatusException("Bundle phải có ít nhất một công thức");
        }
        Set<UUID> seenVariants = new LinkedHashSet<>();
        List<CustomBundleLineRequest> combinedLines = new ArrayList<>();
        List<Map<UUID, BigDecimal>> perBomQuantities = new ArrayList<>();
        for (CustomBundleBomRequest bom : boms) {
            if (bom.getVariantId() == null) {
                throw new InvalidOrderStatusException("Công thức trong Bundle thiếu mã định danh");
            }
            if (!seenVariants.add(bom.getVariantId())) {
                throw new InvalidOrderStatusException("Không được chọn trùng cùng một công thức trong Bundle");
            }
            if (bom.getBomName() == null || bom.getBomName().isBlank()) {
                throw new InvalidOrderStatusException("Công thức trong Bundle phải có tên");
            }
            Map<UUID, BigDecimal> bomQuantities = mergeLineQuantities(bom.getLines());
            perBomQuantities.add(bomQuantities);
            combinedLines.addAll(bom.getLines());
        }

        Map<UUID, BigDecimal> mergedTotals = mergeLineQuantities(combinedLines);
        if (mergedTotals.size() > maxIngredients) {
            throw new InvalidOrderStatusException("Bundle tối đa " + maxIngredients + " nguyên liệu");
        }
        Map<UUID, CustomBundleCatalogClient.IngredientResponse> ingredients =
                fetchRetailIngredients(mergedTotals.keySet(), retainedIngredients(previous));

        List<OrderItemBundleBom> bundleBoms = new ArrayList<>();
        for (int index = 0; index < boms.size(); index++) {
            bundleBoms.add(buildBundleBomSnapshot(index, boms.get(index), perBomQuantities.get(index), ingredients));
        }
        return buildMergedPricing(mergedTotals, ingredients, bundleBoms);
    }

    private static final int MAX_QUANTITY_SCALE = 3;

    private Map<UUID, BigDecimal> mergeLineQuantities(List<CustomBundleLineRequest> lines) {
        if (lines == null || lines.isEmpty()) {
            throw new InvalidOrderStatusException("Bundle phải có ít nhất một nguyên liệu");
        }
        Map<UUID, BigDecimal> quantityByIngredient = new LinkedHashMap<>();
        for (CustomBundleLineRequest line : lines) {
            if (line.getIngredientId() == null || line.getQuantity() == null
                    || line.getQuantity().compareTo(BigDecimal.ZERO) <= 0) {
                throw new InvalidOrderStatusException("Số lượng nguyên liệu phải lớn hơn 0");
            }
            if (line.getQuantity().stripTrailingZeros().scale() > MAX_QUANTITY_SCALE) {
                throw new InvalidOrderStatusException("Số lượng nguyên liệu tối đa 3 chữ số thập phân");
            }
            quantityByIngredient.merge(line.getIngredientId(), line.getQuantity(), BigDecimal::add);
        }
        return quantityByIngredient;
    }

    void validateDraftIngredients(Order order) {
        Set<UUID> ids = new LinkedHashSet<>();
        for (OrderItem item : bundleItems(order)) {
            if (item.getComponents() == null || item.getComponents().isEmpty()) {
                throw new InvalidOrderStatusException("Trà đóng theo yêu cầu thiếu nguyên liệu");
            }
            item.getComponents().forEach(component -> ids.add(component.getIngredientId()));
        }
        fetchRetailIngredients(ids, ids);
    }

    private Set<UUID> retainedIngredients(OrderItem previous) {
        if (previous == null || previous.getComponents() == null) return Set.of();
        return previous.getComponents().stream().map(OrderItemComponent::getIngredientId).collect(Collectors.toSet());
    }

    private Map<UUID, CustomBundleCatalogClient.IngredientResponse> fetchRetailIngredients(Collection<UUID> ids, Set<UUID> retained) {
        Map<UUID, CustomBundleCatalogClient.IngredientResponse> ingredients = catalogClient
                .getIngredientsByIds(new ArrayList<>(ids)).stream()
                .collect(Collectors.toMap(CustomBundleCatalogClient.IngredientResponse::id, Function.identity(),
                        (a, b) -> a));
        for (UUID id : ids) {
            var ingredient = ingredients.get(id);
            if (ingredient == null) {
                throw new InvalidOrderStatusException("Có nguyên liệu đã chọn không còn trong danh mục");
            }
            if ((!ACTIVE.equals(ingredient.status()) && !retained.contains(id)) || ingredient.type() == null
                    || ingredient.type() != RECIPE_INGREDIENT || ingredient.retailPricePerUnit() == null) {
                throw new InvalidOrderStatusException("Nguyên liệu " + ingredient.name() + " hiện không bán lẻ");
            }
        }
        return ingredients;
    }

    private PricedBundle buildMergedPricing(
            Map<UUID, BigDecimal> quantityByIngredient,
            Map<UUID, CustomBundleCatalogClient.IngredientResponse> ingredients,
            List<OrderItemBundleBom> bundleBoms) {
        List<OrderItemComponent> components = new ArrayList<>();
        BigDecimal ingredientsAmount = BigDecimal.ZERO;
        for (Map.Entry<UUID, BigDecimal> entry : quantityByIngredient.entrySet()) {
            var ingredient = ingredients.get(entry.getKey());
            OrderItemComponent component = new OrderItemComponent();
            component.setIngredientId(ingredient.id());
            component.setIngredientCodeSnapshot(ingredient.ingredientCode());
            component.setIngredientNameSnapshot(ingredient.name());
            component.setUnitSnapshot(ingredient.unitSymbol());
            component.setQuantity(entry.getValue());
            component.setUnitPrice(ingredient.retailPricePerUnit());
            BigDecimal lineTotal = calculateLineTotal(entry.getValue(), ingredient.retailPricePerUnit());
            component.setLineTotal(lineTotal);
            components.add(component);
            ingredientsAmount = ingredientsAmount.add(lineTotal);
        }
        BigDecimal unitPrice = ingredientsAmount.add(packagingFee).setScale(0, RoundingMode.HALF_UP);
        return new PricedBundle(components, unitPrice, bundleBoms);
    }

    private OrderItemBundleBom buildBundleBomSnapshot(
            int displayOrder,
            CustomBundleBomRequest request,
            Map<UUID, BigDecimal> quantities,
            Map<UUID, CustomBundleCatalogClient.IngredientResponse> ingredients) {
        OrderItemBundleBom bom = new OrderItemBundleBom();
        bom.setDisplayOrder(displayOrder);
        bom.setSourceVariantId(request.getVariantId());
        bom.setBomSkuSnapshot(normalizeText(request.getBomSku()));
        bom.setBomNameSnapshot(request.getBomName().trim());
        bom.setNote(normalizeText(request.getNote()));

        List<OrderItemBundleBomLine> snapshotLines = new ArrayList<>();
        BigDecimal bomAmount = BigDecimal.ZERO;
        for (Map.Entry<UUID, BigDecimal> entry : quantities.entrySet()) {
            var ingredient = ingredients.get(entry.getKey());
            OrderItemBundleBomLine bomLine = new OrderItemBundleBomLine();
            bomLine.setIngredientId(ingredient.id());
            bomLine.setIngredientCodeSnapshot(ingredient.ingredientCode());
            bomLine.setIngredientNameSnapshot(ingredient.name());
            bomLine.setUnitSnapshot(ingredient.unitSymbol());
            bomLine.setQuantity(entry.getValue());
            bomLine.setUnitPrice(ingredient.retailPricePerUnit());
            BigDecimal lineTotal = calculateLineTotal(entry.getValue(), ingredient.retailPricePerUnit());
            bomLine.setLineTotal(lineTotal);
            snapshotLines.add(bomLine);
            bomAmount = bomAmount.add(lineTotal);
        }
        bom.replaceLines(snapshotLines);
        bom.setEstimatedPrice(bomAmount.setScale(0, RoundingMode.HALF_UP));
        return bom;
    }

    private static BigDecimal calculateLineTotal(BigDecimal quantity, BigDecimal unitPrice) {
        return quantity.multiply(unitPrice).setScale(2, RoundingMode.HALF_UP);
    }

    private static String normalizeText(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /**
     * Ước tính đủ/thiếu nguyên liệu cho toàn bộ các dòng bundle chưa gửi yêu cầu đóng gói trong đơn (trước khi thu
     * tiền). Cộng dồn định lượng theo từng nguyên liệu dùng chung giữa nhiều bundle để tránh vượt tồn khi từng
     * bundle kiểm tra riêng lẻ đều đủ.
     */
    public BundleAvailability availability(Order order) {
        Map<UUID, BigDecimal> totalByIngredient = new LinkedHashMap<>();
        Map<UUID, String> nameByIngredient = new LinkedHashMap<>();
        List<UUID> reservationKeys = new ArrayList<>();
        for (OrderItem item : bundleItems(order)) {
            if (item.getPackingReferenceId() != null) {
                continue;
            }
            if (item.getId() != null) {
                reservationKeys.add(item.getId());
            }
            for (OrderItemComponent component : item.getComponents()) {
                if (component.getIngredientId() == null || component.getQuantity() == null) {
                    continue;
                }
                totalByIngredient.merge(component.getIngredientId(), component.getQuantity(), BigDecimal::add);
                nameByIngredient.putIfAbsent(component.getIngredientId(), component.getIngredientNameSnapshot());
            }
        }
        if (totalByIngredient.isEmpty()) {
            return new BundleAvailability(true, null);
        }
        List<CustomBundleInventoryClient.BundleLine> aggregatedLines = totalByIngredient.entrySet().stream()
                .map(entry -> new CustomBundleInventoryClient.BundleLine(
                        entry.getKey(), nameByIngredient.get(entry.getKey()), entry.getValue()))
                .toList();
        var response = inventoryClient.checkAvailability(
                new CustomBundleInventoryClient.AvailabilityRequest(order.getBranchId(), aggregatedLines, reservationKeys));
        if (response == null) {
            throw new InventoryReservationFailedException("Inventory không trả về kết quả kiểm tra nguyên liệu");
        }
        return new BundleAvailability(response.enough(), response.enough() ? null : response.estimatedAvailableAt());
    }

    /**
     * Sau khi dòng bundle đã thu tiền: tạo yêu cầu đóng gói cho dòng chưa có (Inventory idempotent theo
     * orderItemId). Lỗi không làm hỏng việc thu tiền; nút kiểm tra / giao hàng gọi lại bước này.
     */
    public void requestPacking(Order order) {
        for (OrderItem item : bundleItems(order)) {
            if (item.getPackingReferenceId() != null) {
                continue;
            }
            try {
                var packing = inventoryClient.createPacking(new CustomBundleInventoryClient.CreatePackingRequest(
                        order.getId(),
                        order.getOrderCode(),
                        item.getId(),
                        item.getProductVariantId(),
                        item.getVariantNameSnapshot(),
                        order.getBranchId(),
                        toLines(item)));
                apply(order, item, packing);
            } catch (RuntimeException exception) {
                log.error("Cannot create custom bundle packing. orderCode={}, orderItemId={}",
                        order.getOrderCode(), item.getId(), exception);
            }
        }
    }

    /** Tạo yêu cầu còn thiếu rồi lấy lại trạng thái mới nhất từ Inventory. */
    public void refreshPacking(Order order) {
        if (!hasBundle(order)) {
            return;
        }
        requestPacking(order);
        Map<UUID, CustomBundleInventoryClient.PackingResponse> byItem = inventoryClient
                .findPackingsByOrder(order.getId()).stream()
                .collect(Collectors.toMap(CustomBundleInventoryClient.PackingResponse::orderItemId,
                        Function.identity(), (a, b) -> a));
        for (OrderItem item : bundleItems(order)) {
            var packing = byItem.get(item.getId());
            if (packing != null) {
                apply(order, item, packing);
            }
        }
    }

    /** Đóng gói tại quầy POS và đồng bộ trạng thái các dòng bundle từ Inventory. */
    public void packAtCounter(Order order) {
        if (!hasBundle(order)) {
            return;
        }
        List<CustomBundleInventoryClient.PackingResponse> packings = inventoryClient.packAtCounter(
                new CustomBundleInventoryClient.PackAtCounterRequest(order.getId()));
        Map<UUID, CustomBundleInventoryClient.PackingResponse> byItem = packings.stream()
                .collect(Collectors.toMap(CustomBundleInventoryClient.PackingResponse::orderItemId,
                        Function.identity(), (a, b) -> a));
        for (OrderItem item : bundleItems(order)) {
            var packing = byItem.get(item.getId());
            if (packing != null) {
                apply(order, item, packing);
            }
        }
    }

    public boolean anyWaitingMaterial(Order order) {
        return bundleItems(order).stream()
                .anyMatch(item -> item.getPackingStatus() == BundlePackingStatus.WAITING_MATERIAL);
    }

    public boolean allPacked(Order order) {
        return bundleItems(order).stream().allMatch(item -> item.getPackingStatus() == BundlePackingStatus.PACKED);
    }

    public void requireAllPacked(Order order) {
        List<String> pending = bundleItems(order).stream()
                .filter(item -> item.getPackingStatus() != BundlePackingStatus.PACKED)
                .map(item -> item.getPackingCode() == null ? item.getVariantNameSnapshot() : item.getPackingCode())
                .toList();
        if (!pending.isEmpty()) {
            throw new InvalidOrderStatusException("Trà đóng theo yêu cầu chưa đóng gói xong: " + String.join(", ", pending));
        }
    }

    /** Huỷ yêu cầu đóng gói chưa đóng và trả nguyên liệu đã giữ; bundle đã đóng gói thì không huỷ được. */
    public void cancelPacking(Order order, String reason) {
        boolean requested = bundleItems(order).stream().anyMatch(item -> item.getPackingReferenceId() != null);
        if (!requested) {
            return;
        }
        List<CustomBundleInventoryClient.PackingResponse> cancelled;
        try {
            cancelled = inventoryClient.cancelPackingsByOrder(
                    new CustomBundleInventoryClient.CancelPackingsRequest(order.getId(), reason));
        } catch (RuntimeException exception) {
            throw new InvalidOrderStatusException("Không huỷ được yêu cầu đóng gói: " + exception.getMessage());
        }
        Map<UUID, CustomBundleInventoryClient.PackingResponse> byItem = cancelled.stream()
                .collect(Collectors.toMap(CustomBundleInventoryClient.PackingResponse::orderItemId,
                        Function.identity(), (a, b) -> a));
        bundleItems(order).forEach(item -> {
            var packing = byItem.get(item.getId());
            if (packing != null) {
                apply(order, item, packing);
            }
        });
    }

    /** Kafka CUSTOM_BUNDLE_PACKED. */
    public boolean markPacked(OrderItem item, String packingCode) {
        if (!item.isCustomBundle() || item.getPackingStatus() == BundlePackingStatus.PACKED) {
            return false;
        }
        item.setPackingStatus(BundlePackingStatus.PACKED);
        if (packingCode != null && !packingCode.isBlank()) {
            item.setPackingCode(packingCode);
        }
        return true;
    }

    private void apply(Order order, OrderItem item, CustomBundleInventoryClient.PackingResponse packing) {
        if (packing == null) {
            return;
        }
        item.setPackingReferenceId(packing.id());
        item.setPackingCode(packing.packingCode());
        item.setPackingStatus(parseStatus(packing.status()));
        if (item.getPackingStatus() == BundlePackingStatus.WAITING_MATERIAL) {
            order.setExpectedAvailableAt(later(order.getExpectedAvailableAt(), packing.expectedAvailableAt()));
        }
    }

    private List<CustomBundleInventoryClient.BundleLine> toLines(OrderItem item) {
        return item.getComponents().stream()
                .map(component -> new CustomBundleInventoryClient.BundleLine(
                        component.getIngredientId(), component.getIngredientNameSnapshot(), component.getQuantity()))
                .toList();
    }

    private static BundlePackingStatus parseStatus(String status) {
        try {
            return status == null ? null : BundlePackingStatus.valueOf(status);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static Instant later(Instant current, Instant candidate) {
        if (candidate == null) {
            return current;
        }
        return current == null || candidate.isAfter(current) ? candidate : current;
    }

    public record CatalogVariant(UUID id, String sku, String productName, String variantName) {
    }

    public record PricedBundle(
            List<OrderItemComponent> components,
            BigDecimal unitPrice,
            List<OrderItemBundleBom> bundleBoms) {
        public PricedBundle(List<OrderItemComponent> components, BigDecimal unitPrice) {
            this(components, unitPrice, List.of());
        }
    }

    public record BundleAvailability(boolean enough, Instant estimatedAvailableAt) {
    }
}
