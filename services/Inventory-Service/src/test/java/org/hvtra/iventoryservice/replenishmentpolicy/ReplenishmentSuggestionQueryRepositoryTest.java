package org.hvtra.iventoryservice.replenishmentpolicy;

import jakarta.persistence.EntityManager;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryReplenishmentPolicy;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrder;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrderLine;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryLocationType;
import org.hvtra.iventoryservice.domain.enums.InventoryStatus;
import org.hvtra.iventoryservice.domain.enums.ProductionOrderStatus;
import org.hvtra.iventoryservice.replenishmentpolicy.repository.InventoryReplenishmentPolicyRepository;
import org.hvtra.iventoryservice.replenishmentpolicy.repository.ReplenishmentSuggestionQueryRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Chạy các câu JPQL của phần gợi ý bổ sung hàng trên database nhúng. */
@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:replenishment;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
class ReplenishmentSuggestionQueryRepositoryTest {

    private static final List<ProductionOrderStatus> OPEN = List.of(
            ProductionOrderStatus.DRAFT, ProductionOrderStatus.PENDING_APPROVAL);

    @Autowired EntityManager entityManager;
    @Autowired ReplenishmentSuggestionQueryRepository queries;
    @Autowired InventoryReplenishmentPolicyRepository policyRepository;

    @Test
    void openProductionExcludesOrdersMadeForWaitingOrdersAndClosedOrders() {
        InventoryItem tea = item(InventoryItemType.PRODUCT_VARIANT);
        production(tea, ProductionOrderStatus.PENDING_APPROVAL, null, "10");
        production(tea, ProductionOrderStatus.DRAFT, null, "5");
        production(tea, ProductionOrderStatus.PENDING_APPROVAL, UUID.randomUUID(), "7");
        production(tea, ProductionOrderStatus.APPROVED, null, "100");
        entityManager.flush();
        entityManager.clear();

        List<Object[]> rows = queries.sumOpenProductionByItem(List.of(tea.getId()), OPEN);

        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst()[0]).isEqualTo(tea.getId());
        assertThat((BigDecimal) rows.getFirst()[1]).isEqualByComparingTo("15");
    }

    @Test
    void unreservedMaterialNeedSumsOpenProductionLines() {
        InventoryItem tea = item(InventoryItemType.PRODUCT_VARIANT);
        InventoryItem leaf = item(InventoryItemType.INGREDIENT);
        ProductionOrder draft = production(tea, ProductionOrderStatus.DRAFT, null, "10");
        ProductionOrder pending = production(tea, ProductionOrderStatus.PENDING_APPROVAL, null, "10");
        ProductionOrder approved = production(tea, ProductionOrderStatus.APPROVED, null, "10");
        line(draft, leaf, "4", "0");
        line(pending, leaf, "6", "5");
        line(approved, leaf, "100", "0");
        entityManager.flush();
        entityManager.clear();

        List<Object[]> rows = queries.sumUnreservedMaterialNeedByItem(List.of(leaf.getId()), OPEN);

        assertThat(rows).hasSize(1);
        assertThat((BigDecimal) rows.getFirst()[1]).isEqualByComparingTo("5");
    }

    @Test
    void enabledPoliciesAreFilteredByLocationTypeAndItemType() {
        InventoryItem tea = item(InventoryItemType.PRODUCT_VARIANT);
        InventoryItem leaf = item(InventoryItemType.INGREDIENT);
        policy(tea, InventoryLocationType.SHELF, true);
        policy(tea, InventoryLocationType.WAREHOUSE, false);
        policy(leaf, InventoryLocationType.WAREHOUSE, true);
        entityManager.flush();
        entityManager.clear();

        assertThat(policyRepository.findEnabledWithItem(InventoryLocationType.SHELF, InventoryItemType.PRODUCT_VARIANT))
                .extracting(policy -> policy.getInventoryItem().getId()).containsExactly(tea.getId());
        assertThat(policyRepository.findEnabledWithItem(InventoryLocationType.WAREHOUSE, InventoryItemType.PRODUCT_VARIANT))
                .isEmpty();
        assertThat(policyRepository.findEnabledWithItem(InventoryLocationType.WAREHOUSE, InventoryItemType.INGREDIENT))
                .extracting(policy -> policy.getInventoryItem().getId()).containsExactly(leaf.getId());
    }

    private ProductionOrder production(InventoryItem variant, ProductionOrderStatus status, UUID sourceOrderId,
                                       String planned) {
        ProductionOrder order = new ProductionOrder();
        order.setOrderCode("LSX-" + UUID.randomUUID());
        order.setProductVariant(variant);
        order.setPlannedQuantity(new BigDecimal(planned));
        order.setLocationId(UUID.randomUUID());
        order.setStatus(status);
        order.setSourceOrderId(sourceOrderId);
        entityManager.persist(order);
        return order;
    }

    private void line(ProductionOrder order, InventoryItem ingredient, String required, String reserved) {
        ProductionOrderLine line = new ProductionOrderLine();
        line.setProductionOrder(order);
        line.setIngredient(ingredient);
        line.setRequiredQuantity(new BigDecimal(required));
        line.setReservedQuantity(new BigDecimal(reserved));
        entityManager.persist(line);
    }

    private void policy(InventoryItem item, InventoryLocationType type, boolean enabled) {
        InventoryReplenishmentPolicy policy = new InventoryReplenishmentPolicy();
        policy.setInventoryItem(item);
        policy.setLocationType(type);
        policy.setMinimumStock(BigDecimal.ONE);
        policy.setEnabled(enabled);
        entityManager.persist(policy);
    }

    private InventoryItem item(InventoryItemType type) {
        InventoryItem item = new InventoryItem();
        item.setReferenceId(UUID.randomUUID());
        item.setItemType(type);
        item.setStatus(InventoryStatus.ACTIVE);
        item.setReorderPoint(0);
        entityManager.persist(item);
        return item;
    }
}
