package org.hvtra.orderservice.service.impl;

import org.hvtra.orderservice.service.OrderCancellationService;
import static org.mockito.Mockito.mock;

import org.hvtra.orderservice.domain.entity.Order;
import org.hvtra.orderservice.domain.entity.OrderItem;
import org.hvtra.orderservice.domain.enums.OrderItemType;
import org.hvtra.orderservice.domain.enums.OrderReturnEligibility;
import org.hvtra.orderservice.domain.enums.OrderReturnStatus;
import org.hvtra.orderservice.domain.enums.OrderStatus;
import org.hvtra.orderservice.domain.enums.PaymentStatus;
import org.hvtra.orderservice.repository.OrderRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.domain.Page;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ContextConfiguration;

import java.math.BigDecimal;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Verifies Custom Bundle return eligibility query synchronization and OpenFeign timeout config. */
@DataJpaTest(showSql = false, properties = {
        "spring.datasource.url=jdbc:h2:mem:custom_bundle_hardening;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.sql.init.mode=never",
        "storage.initialization.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "logging.level.org.hibernate.SQL=OFF"
})
@ContextConfiguration(classes = CustomBundleHardeningContractTest.JpaConfig.class)
class CustomBundleHardeningContractTest {

    @Configuration(proxyBeanMethods = false)
    @EntityScan(basePackageClasses = Order.class)
    @EnableJpaRepositories(basePackageClasses = OrderRepository.class)
    static class JpaConfig {
    }

    @Autowired
    private OrderRepository orderRepository;

    @Test
    void returnEligibilityFilterExcludesCustomBundleOnlyOrdersButRetainsMixedOrders() {
        Order customBundleOnly = completedPaidOrder("ORD-BUNDLE-ONLY");
        customBundleOnly.addItem(item(OrderItemType.CUSTOM_BUNDLE, "CUSTOM-BUNDLE", "Trà đóng theo yêu cầu"));

        Order regularOnly = completedPaidOrder("ORD-REGULAR-ONLY");
        regularOnly.addItem(item(OrderItemType.PRODUCT, "PR-1GOI-00141", "Trà Lá Bụi Đỏ"));

        Order mixedOrder = completedPaidOrder("ORD-MIXED");
        mixedOrder.addItem(item(OrderItemType.CUSTOM_BUNDLE, "CUSTOM-BUNDLE", "Trà đóng theo yêu cầu"));
        mixedOrder.addItem(item(OrderItemType.PRODUCT, "BO-1GOI-00138", "Trà Ô Long"));

        orderRepository.saveAndFlush(customBundleOnly);
        orderRepository.saveAndFlush(regularOnly);
        orderRepository.saveAndFlush(mixedOrder);

        OrderServiceImpl service = new OrderServiceImpl(orderRepository, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, mock(OrderCancellationService.class));

        Page<?> eligible = service.getOrders(null, OrderStatus.COMPLETED, null, null, null, null,
                OrderReturnEligibility.ELIGIBLE, null, 0, 20);
        Page<?> ineligible = service.getOrders(null, null, null, null, null, null,
                OrderReturnEligibility.INELIGIBLE, null, 0, 20);
        var stats = service.getOrderReturnEligibilityStats(null);

        assertThat(eligible.getContent()).extracting("orderCode")
                .containsExactlyInAnyOrder("ORD-REGULAR-ONLY", "ORD-MIXED");
        assertThat(ineligible.getContent()).extracting("orderCode")
                .containsExactly("ORD-BUNDLE-ONLY");
        assertThat(stats.getTotal()).isEqualTo(3);
        assertThat(stats.getEligible()).isEqualTo(2);
        assertThat(stats.getIneligible()).isEqualTo(1);
    }

    @Test
    void returnEligibilityRequiresAtLeastOneWholeCommercialUnit() {
        Order belowOne = completedPaidOrder("ORD-BELOW-ONE");
        OrderItem fractional = item(OrderItemType.PRODUCT, "PR-HALF", "Half commercial unit");
        fractional.setQuantity(new BigDecimal("0.5"));
        belowOne.addItem(fractional);
        Order exactOne = completedPaidOrder("ORD-EXACT-ONE");
        exactOne.addItem(item(OrderItemType.PRODUCT, "PR-WHOLE", "Whole commercial unit"));
        orderRepository.saveAndFlush(belowOne);
        orderRepository.saveAndFlush(exactOne);
        OrderServiceImpl service = new OrderServiceImpl(orderRepository, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, mock(OrderCancellationService.class));

        assertThat(service.getOrders(null, null, null, null, null, null,
                OrderReturnEligibility.ELIGIBLE, null, 0, 10).getContent())
                .extracting("orderCode").containsExactly("ORD-EXACT-ONE");
        assertThat(service.getOrderReturnEligibilityStats(null).getEligible()).isEqualTo(1);
        assertThat(service.getOrderReturnEligibilityStats(null).getIneligible()).isEqualTo(1);
    }

    @Test
    void applicationYamlConfiguresCustomBundleInventoryClientTimeoutsMatchingInventoryService() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"));
        Properties props = yaml.getObject();

        assertThat(props).isNotNull();
        assertThat(props.getProperty("spring.cloud.openfeign.client.config.customBundleInventoryClient.connectTimeout"))
                .isEqualTo("2000");
        assertThat(props.getProperty("spring.cloud.openfeign.client.config.customBundleInventoryClient.readTimeout"))
                .isEqualTo("20000");
    }

    private Order completedPaidOrder(String orderCode) {
        return Order.builder()
                .orderCode(orderCode)
                .orderType("POS")
                .status(OrderStatus.COMPLETED)
                .paymentStatus(PaymentStatus.PAID)
                .returnStatus(OrderReturnStatus.NONE)
                .originalAmount(new BigDecimal("100000.00"))
                .discountAmount(BigDecimal.ZERO)
                .shippingFee(BigDecimal.ZERO)
                .finalAmount(new BigDecimal("100000.00"))
                .paidAmount(new BigDecimal("100000.00"))
                .debtAmount(BigDecimal.ZERO)
                .build();
    }

    private OrderItem item(OrderItemType type, String sku, String name) {
        return OrderItem.builder()
                .productVariantId(UUID.randomUUID())
                .skuSnapshot(sku)
                .productNameSnapshot(name)
                .variantNameSnapshot(name)
                .quantity(BigDecimal.ONE)
                .originalUnitPrice(new BigDecimal("100000.00"))
                .actualUnitPrice(new BigDecimal("100000.00"))
                .discountAmount(BigDecimal.ZERO)
                .lineTotal(new BigDecimal("100000.00"))
                .itemType(type)
                .build();
    }
}
