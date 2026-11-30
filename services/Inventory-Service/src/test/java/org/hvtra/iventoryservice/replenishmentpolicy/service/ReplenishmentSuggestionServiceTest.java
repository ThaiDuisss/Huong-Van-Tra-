package org.hvtra.iventoryservice.replenishmentpolicy.service;

import org.hvtra.iventoryservice.availability.repository.AvailabilityQueryRepository;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.InventoryReplenishmentPolicy;
import org.hvtra.iventoryservice.domain.entity.document.GoodsReceipt;
import org.hvtra.iventoryservice.domain.entity.document.InventoryDocumentLine;
import org.hvtra.iventoryservice.domain.enums.InventoryDocumentStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryLocationType;
import org.hvtra.iventoryservice.domain.enums.InventoryStatus;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.replenishmentpolicy.dto.ReplenishmentSuggestionType;
import org.hvtra.iventoryservice.replenishmentpolicy.dto.response.ReplenishmentSuggestionResponse;
import org.hvtra.iventoryservice.replenishmentpolicy.repository.InventoryReplenishmentPolicyRepository;
import org.hvtra.iventoryservice.replenishmentpolicy.repository.ReplenishmentSuggestionQueryRepository;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ReplenishmentSuggestionServiceTest {

    @Mock
    private InventoryReplenishmentPolicyRepository policyRepository;
    @Mock
    private ReplenishmentSuggestionQueryRepository suggestionQueries;
    @Mock
    private AvailabilityQueryRepository availabilityQueries;
    @Mock
    private InventoryLocationRepository locationRepository;
    @Mock
    private InventoryBalanceRepository balanceRepository;

    private ReplenishmentSuggestionService service;
    private InventoryLocation warehouse;
    private InventoryLocation shelf;

    @BeforeEach
    void setUp() {
        service = new ReplenishmentSuggestionService(policyRepository, suggestionQueries, availabilityQueries,
                locationRepository, balanceRepository);
        warehouse = location(InventoryLocationType.WAREHOUSE);
        shelf = location(InventoryLocationType.SHELF);
        when(locationRepository.findFirstByTypeAndStatusOrderByCreatedAtAsc(
                InventoryLocationType.WAREHOUSE, InventoryStatus.ACTIVE)).thenReturn(Optional.of(warehouse));
        when(locationRepository.findByParentLocation_IdAndTypeAndStatusAndIsDeletedFalseOrderByCreatedAtAsc(
                warehouse.getId(), InventoryLocationType.SHELF, InventoryStatus.ACTIVE)).thenReturn(List.of(shelf));
        when(suggestionQueries.sumOpenProductionByItem(anyCollection(), anyCollection())).thenReturn(List.of());
        when(suggestionQueries.sumUnreservedMaterialNeedByItem(anyCollection(), anyCollection())).thenReturn(List.of());
        when(availabilityQueries.findOpenReceiptLines(anyCollection(), anyCollection())).thenReturn(List.of());
        when(availabilityQueries.findRecentPostedReceiptsByItem(any(), any())).thenReturn(List.of());
    }

    @Test
    void calculate_topsUpToMaximumOnlyWhenProjectedStockIsAtOrBelowMinimum() {
        InventoryReplenishmentPolicy policy = policy(item(InventoryItemType.PRODUCT_VARIANT), "10", "50");

        assertThat(ReplenishmentSuggestionService.calculate(policy, new BigDecimal("11"), BigDecimal.ZERO,
                BigDecimal.ZERO, true)).isNull();
        var atMinimum = ReplenishmentSuggestionService.calculate(policy, new BigDecimal("10"), BigDecimal.ZERO,
                BigDecimal.ZERO, true);
        assertThat(atMinimum.suggested()).isEqualByComparingTo("40");
    }

    @Test
    void calculate_withoutMaximumTopsUpToMinimumAndRoundsUp() {
        InventoryReplenishmentPolicy policy = policy(item(InventoryItemType.INGREDIENT), "5", null);

        var calc = ReplenishmentSuggestionService.calculate(policy, new BigDecimal("2.333"), BigDecimal.ZERO,
                BigDecimal.ZERO, false);

        assertThat(calc.target()).isEqualByComparingTo("5");
        assertThat(calc.suggested()).isEqualByComparingTo("2.67");
    }

    @Test
    void shelf_suggestsTopUpLimitedByWarehouseStock() {
        InventoryItem tea = item(InventoryItemType.PRODUCT_VARIANT);
        policies(InventoryLocationType.SHELF, InventoryItemType.PRODUCT_VARIANT, policy(tea, "5", "20"));
        stock(tea, shelf, "3");
        stock(tea, warehouse, "10");

        ReplenishmentSuggestionResponse row = service.suggest(ReplenishmentSuggestionType.SHELF, null).getFirst();

        // Cần 20 - 3 = 17 nhưng trong kho chỉ còn 10.
        assertThat(row.suggestedQuantity()).isEqualByComparingTo("10");
        assertThat(row.limitedBySource()).isTrue();
        assertThat(row.sourceAvailable()).isEqualByComparingTo("10");
        assertThat(row.productVariantId()).isEqualTo(tea.getReferenceId());
    }

    @Test
    void production_countsOpenProductionAsIncoming() {
        InventoryItem tea = item(InventoryItemType.PRODUCT_VARIANT);
        policies(InventoryLocationType.WAREHOUSE, InventoryItemType.PRODUCT_VARIANT, policy(tea, "30", "100"));
        stock(tea, warehouse, "10");
        when(suggestionQueries.sumOpenProductionByItem(anyCollection(), anyCollection()))
                .thenReturn(List.<Object[]>of(new Object[]{tea.getId(), new BigDecimal("15")}));

        ReplenishmentSuggestionResponse row = service.suggest(ReplenishmentSuggestionType.PRODUCTION, null).getFirst();

        assertThat(row.incomingQuantity()).isEqualByComparingTo("15");
        assertThat(row.projectedStock()).isEqualByComparingTo("25");
        assertThat(row.suggestedQuantity()).isEqualByComparingTo("75");
    }

    @Test
    void production_skipsItemsAboveMinimumOnceOpenProductionIsCounted() {
        InventoryItem tea = item(InventoryItemType.PRODUCT_VARIANT);
        policies(InventoryLocationType.WAREHOUSE, InventoryItemType.PRODUCT_VARIANT, policy(tea, "30", "100"));
        stock(tea, warehouse, "10");
        when(suggestionQueries.sumOpenProductionByItem(anyCollection(), anyCollection()))
                .thenReturn(List.<Object[]>of(new Object[]{tea.getId(), new BigDecimal("40")}));

        assertThat(service.suggest(ReplenishmentSuggestionType.PRODUCTION, null)).isEmpty();
    }

    @Test
    void purchase_addsOpenReceiptsSubtractsUnreservedProductionNeedsAndPrefillsLastSupplier() {
        InventoryItem greenTea = item(InventoryItemType.INGREDIENT);
        policies(InventoryLocationType.WAREHOUSE, InventoryItemType.INGREDIENT, policy(greenTea, "20", "60"));
        stock(greenTea, warehouse, "18");
        GoodsReceipt openReceipt = new GoodsReceipt();
        openReceipt.setStatus(InventoryDocumentStatus.APPROVED);
        InventoryDocumentLine line = new InventoryDocumentLine();
        line.setDocument(openReceipt);
        line.setInventoryItem(greenTea);
        line.setOrderedQuantity(new BigDecimal("12"));
        when(availabilityQueries.findOpenReceiptLines(anyCollection(), anyCollection())).thenReturn(List.of(line));
        when(suggestionQueries.sumUnreservedMaterialNeedByItem(anyCollection(), anyCollection()))
                .thenReturn(List.<Object[]>of(new Object[]{greenTea.getId(), new BigDecimal("15")}));
        UUID supplierId = UUID.randomUUID();
        GoodsReceipt lastPosted = new GoodsReceipt();
        lastPosted.setSupplierId(supplierId);
        when(availabilityQueries.findRecentPostedReceiptsByItem(eq(greenTea.getId()), any()))
                .thenReturn(List.of(lastPosted));

        ReplenishmentSuggestionResponse row = service.suggest(ReplenishmentSuggestionType.PURCHASE, null).getFirst();

        // 18 + 12 - 15 = 15 <= 20 nên bù lên 60.
        assertThat(row.projectedStock()).isEqualByComparingTo("15");
        assertThat(row.suggestedQuantity()).isEqualByComparingTo("45");
        assertThat(row.lastSupplierId()).isEqualTo(supplierId);
        assertThat(row.productVariantId()).isNull();
    }

    private void policies(InventoryLocationType type, InventoryItemType itemType, InventoryReplenishmentPolicy... policies) {
        when(policyRepository.findEnabledWithItem(type, itemType)).thenReturn(List.of(policies));
    }

    private void stock(InventoryItem item, InventoryLocation location, String available) {
        when(balanceRepository.sumAvailableByItemsAndLocations(anyCollection(), eq(Set.of(location.getId()))))
                .thenReturn(List.<Object[]>of(new Object[]{item.getId(), location.getId(), new BigDecimal(available)}));
    }

    private InventoryReplenishmentPolicy policy(InventoryItem item, String minimum, String maximum) {
        InventoryReplenishmentPolicy policy = new InventoryReplenishmentPolicy();
        policy.setInventoryItem(item);
        policy.setMinimumStock(new BigDecimal(minimum));
        policy.setMaximumStock(maximum == null ? null : new BigDecimal(maximum));
        return policy;
    }

    private InventoryItem item(InventoryItemType type) {
        InventoryItem item = new InventoryItem();
        item.setId(UUID.randomUUID());
        item.setReferenceId(UUID.randomUUID());
        item.setReferenceCode("SKU-" + type.name());
        item.setName(type.name());
        item.setItemType(type);
        item.setStatus(InventoryStatus.ACTIVE);
        return item;
    }

    private InventoryLocation location(InventoryLocationType type) {
        InventoryLocation location = new InventoryLocation();
        location.setId(UUID.randomUUID());
        location.setType(type);
        location.setStatus(InventoryStatus.ACTIVE);
        return location;
    }
}
