package org.hvtra.orderservice.service.support;

import org.hvtra.orderservice.client.CustomBundleCatalogClient;
import org.hvtra.orderservice.client.CustomBundleInventoryClient;
import org.hvtra.orderservice.domain.entity.Order;
import org.hvtra.orderservice.domain.entity.OrderItem;
import org.hvtra.orderservice.domain.entity.OrderItemComponent;
import org.hvtra.orderservice.domain.enums.BundlePackingStatus;
import org.hvtra.orderservice.domain.enums.OrderItemType;
import org.hvtra.orderservice.dto.request.CustomBundleBomRequest;
import org.hvtra.orderservice.dto.request.CustomBundleLineRequest;
import org.hvtra.orderservice.exception.InvalidOrderStatusException;
import org.hvtra.orderservice.exception.InventoryReservationFailedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderCustomBundleSupportTest {
    @Mock private CustomBundleCatalogClient catalog;
    @Mock private CustomBundleInventoryClient inventory;
    private OrderCustomBundleSupport support;
    private final UUID ingredientId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        support = new OrderCustomBundleSupport(catalog, inventory, org.mockito.Mockito.mock(org.hvtra.orderservice.client.InventoryClient.class), 10, new BigDecimal("2.50"));
    }

    @Test
    void mergesIngredientLinesSnapshotsCatalogAndRoundsBeforeAddingPackaging() {
        when(catalog.getIngredientsByIds(List.of(ingredientId)))
                .thenReturn(List.of(ingredient("ACTIVE", 1, new BigDecimal("1.2345"))));
        var priced = support.price(List.of(line(ingredientId, "20"), line(ingredientId, "30")));
        assertEquals(1, priced.components().size());
        var component = priced.components().getFirst();
        assertEquals(ingredientId, component.getIngredientId());
        assertEquals(new BigDecimal("50"), component.getQuantity());
        assertEquals("g", component.getUnitSnapshot());
        assertEquals("TEA", component.getIngredientCodeSnapshot());
        assertEquals("Tea", component.getIngredientNameSnapshot());
        assertEquals(new BigDecimal("1.2345"), component.getUnitPrice());
        assertEquals(new BigDecimal("61.73"), component.getLineTotal());
        assertEquals(new BigDecimal("64"), priced.unitPrice());
        verifyNoInteractions(inventory);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.001", "0.005", "0.015", "0.025", "0.5", "1", "49.999", "1000.001", "5000"})
    void acceptsAnyPositiveQuantityUpToThreeDecimalPlaces(String quantity) {
        when(catalog.getIngredientsByIds(List.of(ingredientId))).thenReturn(List.of(ingredient("ACTIVE", 1, BigDecimal.ONE)));
        assertEquals(new BigDecimal(quantity), support.price(List.of(line(ingredientId, quantity))).components().getFirst().getQuantity());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.0001", "0.0005", "1.2345"})
    void rejectsQuantityExceedingThreeDecimalPlacesBeforeCatalogCall(String quantity) {
        assertThrows(InvalidOrderStatusException.class, () -> support.price(List.of(line(ingredientId, quantity))));
        verifyNoInteractions(catalog, inventory);
    }

    @ParameterizedTest
    @NullAndEmptySource
    void rejectsBundleWithoutIngredients(List<CustomBundleLineRequest> lines) {
        assertThrows(InvalidOrderStatusException.class, () -> support.price(lines));
        verifyNoInteractions(catalog, inventory);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"0", "-1"})
    void rejectsMissingOrNonPositiveQuantityBeforeCatalogCall(String quantity) {
        CustomBundleLineRequest line = line(ingredientId, quantity == null || quantity.isEmpty() ? null : quantity);
        assertThrows(InvalidOrderStatusException.class, () -> support.price(List.of(line)));
        verifyNoInteractions(catalog, inventory);
    }

    @Test
    void rejectsMissingIdentityOrTooManyDistinctIngredientsBeforeLookup() {
        assertThrows(InvalidOrderStatusException.class, () -> support.price(List.of(line(null, "50"))));
        var tooMany = IntStream.range(0, 11).mapToObj(i -> line(UUID.randomUUID(), "5")).toList();
        assertThrows(InvalidOrderStatusException.class, () -> support.price(tooMany));
        verifyNoInteractions(catalog, inventory);
    }

    @ParameterizedTest
    @CsvSource({"INACTIVE,1,1", "ACTIVE,0,1", "ACTIVE,,1", "ACTIVE,1,"})
    void rejectsIngredientThatIsNotRetailSaleable(String status, Integer type, BigDecimal price) {
        when(catalog.getIngredientsByIds(List.of(ingredientId))).thenReturn(List.of(ingredient(status, type, price)));
        assertThrows(InvalidOrderStatusException.class, () -> support.price(List.of(line(ingredientId, "50"))));
    }

    @Test
    void rejectsWhenAnySelectedIngredientIsMissingFromCatalog() {
        UUID other = UUID.randomUUID();
        var lines = List.of(line(ingredientId, "4.99"), line(other, "50"));
        when(catalog.getIngredientsByIds(List.of(ingredientId, other))).thenReturn(List.of());
        assertThrows(InvalidOrderStatusException.class, () -> support.price(lines));
        when(catalog.getIngredientsByIds(List.of(ingredientId, other))).thenReturn(List.of(ingredient("ACTIVE", 1, BigDecimal.ONE)));
        assertThrows(InvalidOrderStatusException.class, () -> support.price(lines));
    }

    @Test
    void missingSystemVariantIsAConfigurationFailure() {
        assertThrows(InvalidOrderStatusException.class, support::customBundleVariant);
    }

    @Test
    void availabilityAggregatesSharedIngredientsAcrossUnpackedBundlesAndSkipsAlreadyRequested() {
        OrderItem first = bundleWithQuantity("25");
        OrderItem second = bundleWithQuantity("30");
        OrderItem requested = bundleWithQuantity("50");
        requested.setPackingReferenceId(UUID.randomUUID());
        Order order = order(first, second, requested);
        Instant eta = Instant.parse("2026-11-03T02:00:00Z");
        when(inventory.checkAvailability(any())).thenReturn(
                new CustomBundleInventoryClient.AvailabilityResponse(false, eta, 1));

        var result = support.availability(order);

        assertFalse(result.enough());
        assertEquals(eta, result.estimatedAvailableAt());
        ArgumentCaptor<CustomBundleInventoryClient.AvailabilityRequest> captor =
                ArgumentCaptor.forClass(CustomBundleInventoryClient.AvailabilityRequest.class);
        verify(inventory, times(1)).checkAvailability(captor.capture());
        assertEquals(1, captor.getValue().lines().size());
        assertEquals(ingredientId, captor.getValue().lines().getFirst().ingredientId());
        assertEquals(new BigDecimal("55"), captor.getValue().lines().getFirst().quantity());
        assertEquals(List.of(first.getId(), second.getId()), captor.getValue().excludeReservationKeys());
    }

    @Test
    void availabilityFailsClosedWhenInventoryReturnsNull() {
        Order order = order(bundleWithQuantity("25"));
        when(inventory.checkAvailability(any())).thenReturn(null);

        assertThrows(InventoryReservationFailedException.class, () -> support.availability(order));
    }

    private OrderItem bundleWithQuantity(String quantity) {
        OrderItem item = bundle();
        item.getComponents().getFirst().setQuantity(new BigDecimal(quantity));
        return item;
    }

    @Test
    void packingRequestCarriesExactComponentsAndIsNotCreatedTwice() {
        OrderItem item = bundle();
        Order order = order(item);
        UUID packingId = UUID.randomUUID();
        Instant eta = Instant.parse("2026-11-04T00:00:00Z");
        when(inventory.createPacking(any())).thenReturn(new CustomBundleInventoryClient.PackingResponse(
                packingId, "PACK-1", order.getId(), item.getId(), "WAITING_MATERIAL", eta));
        support.requestPacking(order);
        support.requestPacking(order);
        ArgumentCaptor<CustomBundleInventoryClient.CreatePackingRequest> request =
                ArgumentCaptor.forClass(CustomBundleInventoryClient.CreatePackingRequest.class);
        verify(inventory).createPacking(request.capture());
        assertEquals(order.getId(), request.getValue().orderId());
        assertEquals(item.getId(), request.getValue().orderItemId());
        assertEquals(item.getProductVariantId(), request.getValue().productVariantId());
        assertEquals(order.getBranchId(), request.getValue().branchId());
        assertEquals(ingredientId, request.getValue().lines().getFirst().ingredientId());
        assertEquals(new BigDecimal("50"), request.getValue().lines().getFirst().quantity());
        assertEquals(packingId, item.getPackingReferenceId());
        assertEquals(BundlePackingStatus.WAITING_MATERIAL, item.getPackingStatus());
        assertEquals(eta, order.getExpectedAvailableAt());
    }

    @Test
    void packingFailureDoesNotUndoPaymentAndRefreshCanRecoverLater() {
        OrderItem item = bundle();
        Order order = order(item);
        when(inventory.createPacking(any())).thenThrow(new IllegalStateException("inventory down"));
        assertDoesNotThrow(() -> support.requestPacking(order));
        assertNull(item.getPackingReferenceId());
        when(inventory.findPackingsByOrder(order.getId())).thenReturn(List.of(new CustomBundleInventoryClient.PackingResponse(
                UUID.randomUUID(), "PACK-2", order.getId(), item.getId(), "PACKED", null)));
        support.refreshPacking(order);
        assertTrue(support.allPacked(order));
        assertDoesNotThrow(() -> support.requireAllPacked(order));
    }

    @Test
    void handoverRejectsUnpackedBundleAndPackedEventIsIdempotent() {
        OrderItem item = bundle();
        item.setVariantNameSnapshot("Custom tea");
        Order order = order(item);
        assertFalse(support.allPacked(order));
        assertThrows(InvalidOrderStatusException.class, () -> support.requireAllPacked(order));
        assertTrue(support.markPacked(item, "PACK-3"));
        assertFalse(support.markPacked(item, "OTHER"));
        assertEquals("PACK-3", item.getPackingCode());
        assertFalse(support.markPacked(new OrderItem(), "PACK-3"));
    }

    @Test
    void cancelPackingPropagatesFailureAndAppliesSuccessfulCancellation() {
        OrderItem item = bundle();
        Order order = order(item);
        support.cancelPacking(order, "customer cancelled");
        verifyNoInteractions(inventory);
        item.setPackingReferenceId(UUID.randomUUID());
        when(inventory.cancelPackingsByOrder(any())).thenThrow(new IllegalStateException("already packed"));
        assertThrows(InvalidOrderStatusException.class, () -> support.cancelPacking(order, "reason"));
        doReturn(List.of(new CustomBundleInventoryClient.PackingResponse(
                item.getPackingReferenceId(), "PACK-4", order.getId(), item.getId(), "CANCELLED", null)))
                .when(inventory).cancelPackingsByOrder(any());
        support.cancelPacking(order, "reason");
        assertEquals(BundlePackingStatus.CANCELLED, item.getPackingStatus());
    }

    @Test
    void ordersWithoutBundlesNeverCallInventory() {
        Order order = order(new OrderItem());
        assertFalse(support.hasBundle(order));
        assertTrue(support.allPacked(order));
        support.refreshPacking(order);
        support.requestPacking(order);
        assertTrue(support.availability(order).enough());
        order.setItems(null);
        assertFalse(support.hasBundle(order));
        assertTrue(support.allPacked(order));
        verifyNoInteractions(inventory);
    }

    @Test
    void priceMultiBomMergesSharedIngredientsForPricingAndPreservesPerBomLinesAndNotes() {
        UUID secondIngredient = UUID.randomUUID();
        UUID variantA = UUID.randomUUID();
        UUID variantB = UUID.randomUUID();
        when(catalog.getIngredientsByIds(anyList())).thenReturn(List.of(
                ingredient("ACTIVE", 1, new BigDecimal("2.00")),
                new CustomBundleCatalogClient.IngredientResponse(
                        secondIngredient, "JAS", "Hoa nhài", "g", 1, "ACTIVE", new BigDecimal("5.00"))));

        var bomA = bom(variantA, "SKU-A", "Trà Ô Long Nhài", "  Khách lấy 200g, chia 2 túi  ",
                List.of(line(ingredientId, "20"), line(secondIngredient, "5")));
        var bomB = bom(variantB, "SKU-B", "Trà Ô Long Thuần", "Đóng gói riêng",
                List.of(line(ingredientId, "30")));

        var priced = support.priceMultiBom(List.of(bomA, bomB));

        assertEquals(2, priced.components().size());
        assertEquals(new BigDecimal("50"), priced.components().getFirst().getQuantity());
        // 50*2 + 5*5 = 125 + 2.50 packagingFee -> 128
        assertEquals(new BigDecimal("128"), priced.unitPrice());
        assertEquals(2, priced.bundleBoms().size());
        assertEquals(variantA, priced.bundleBoms().get(0).getSourceVariantId());
        assertEquals("Khách lấy 200g, chia 2 túi", priced.bundleBoms().get(0).getNote());
        assertEquals(2, priced.bundleBoms().get(0).getLines().size());
        assertEquals(new BigDecimal("65"), priced.bundleBoms().get(0).getEstimatedPrice());
        assertEquals(variantB, priced.bundleBoms().get(1).getSourceVariantId());
        assertEquals("Đóng gói riêng", priced.bundleBoms().get(1).getNote());
        assertEquals(1, priced.bundleBoms().get(1).getLines().size());
        assertEquals(new BigDecimal("20"), priced.bundleBoms().get(0).getLines().getFirst().getQuantity());
        assertEquals(new BigDecimal("30"), priced.bundleBoms().get(1).getLines().getFirst().getQuantity());
    }

    @Test
    void priceMultiBomRejectsDuplicateVariantAndEmptyRequests() {
        UUID duplicateVariant = UUID.randomUUID();
        var bomA = bom(duplicateVariant, "SKU-1", "Trà 1", "", List.of(line(ingredientId, "10")));
        var bomB = bom(duplicateVariant, "SKU-1", "Trà 1", "", List.of(line(ingredientId, "15")));

        assertThrows(InvalidOrderStatusException.class, () -> support.priceMultiBom(List.of()));
        assertThrows(InvalidOrderStatusException.class, () -> support.priceMultiBom(List.of(bomA, bomB)));
        verifyNoInteractions(catalog, inventory);
    }

    private CustomBundleBomRequest bom(
            UUID variantId, String sku, String name, String note, List<CustomBundleLineRequest> lines) {
        var req = new CustomBundleBomRequest();
        req.setVariantId(variantId);
        req.setBomSku(sku);
        req.setBomName(name);
        req.setNote(note);
        req.setLines(lines);
        return req;
    }

    private CustomBundleCatalogClient.IngredientResponse ingredient(String status, Integer type, BigDecimal price) {
        return new CustomBundleCatalogClient.IngredientResponse(ingredientId, "TEA", "Tea", "g", type, status, price);
    }

    private CustomBundleLineRequest line(UUID id, String quantity) {
        var line = new CustomBundleLineRequest();
        line.setIngredientId(id);
        line.setQuantity(quantity == null ? null : new BigDecimal(quantity));
        return line;
    }

    private OrderItem bundle() {
        var component = new OrderItemComponent();
        component.setIngredientId(ingredientId);
        component.setIngredientNameSnapshot("Tea");
        component.setQuantity(new BigDecimal("50"));
        OrderItem item = new OrderItem();
        item.setId(UUID.randomUUID());
        item.setProductVariantId(UUID.randomUUID());
        item.setItemType(OrderItemType.CUSTOM_BUNDLE);
        item.setComponents(List.of(component));
        return item;
    }

    private Order order(OrderItem... items) {
        Order order = new Order();
        order.setId(UUID.randomUUID());
        order.setOrderCode("UNIT-BUNDLE");
        order.setBranchId(UUID.randomUUID());
        order.setItems(List.of(items));
        return order;
    }
}
