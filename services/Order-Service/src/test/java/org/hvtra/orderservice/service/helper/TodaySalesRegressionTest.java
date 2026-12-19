package org.hvtra.orderservice.service.helper;

import org.hvtra.orderservice.domain.entity.Order;
import org.hvtra.orderservice.domain.enums.OrderStatus;
import org.hvtra.orderservice.domain.enums.PaymentStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.Arguments;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TodaySalesRegressionTest {
    private final OrderAmountCalculator calculator = new OrderAmountCalculator();

    static Stream<Arguments> statusMatrix() {
        return Stream.of(OrderStatus.values()).flatMap(status ->
                Stream.of(PaymentStatus.values()).map(payment -> Arguments.of(status, payment)));
    }

    @ParameterizedTest
    @MethodSource("statusMatrix")
    void classifiesEveryKnownStatusPair(OrderStatus status, PaymentStatus payment) {
        var order = order(status, payment, "100000", "40000");
        var result = calculator.calculateTodaySalesSummary(List.of(order));
        boolean included = status != OrderStatus.DRAFT;
        boolean saleStatus = status == OrderStatus.COMPLETED || status == OrderStatus.PAYMENT_CONFIRMED;
        boolean paid = saleStatus && List.of(PaymentStatus.PAID, PaymentStatus.PARTIALLY_REFUNDED,
                PaymentStatus.REFUNDED).contains(payment);
        boolean pending = (status == OrderStatus.PENDING_PAYMENT || status == OrderStatus.PAYMENT_CONFIRMED)
                && List.of(PaymentStatus.UNPAID, PaymentStatus.WAITING_PAYMENT, PaymentStatus.PARTIALLY_PAID,
                PaymentStatus.WAITING_REMAINING).contains(payment);
        assertEquals(included ? 1 : 0, result.getTotalOrders());
        assertEquals(paid ? 1 : 0, result.getCompletedOrders());
        assertEquals(pending ? 1 : 0, result.getPendingPaymentOrders());
        assertEquals(0, result.getTodayRevenue().compareTo(new BigDecimal(paid ? "100000" : "0")));
        assertEquals(0, result.getPendingAmount().compareTo(new BigDecimal(pending ? "40000" : "0")));
    }

    @Test
    void sevenAbandonedCartsDoNotInflateFourteenOrderSummary() {
        List<Order> orders = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            orders.add(order(OrderStatus.DRAFT, PaymentStatus.UNPAID, i == 0 ? "120000" : "80000", "0"));
            orders.add(order(OrderStatus.COMPLETED, PaymentStatus.PAID, "100000", "0"));
        }
        var result = calculator.calculateTodaySalesSummary(orders);
        assertEquals(7, result.getTotalOrders());
        assertEquals(7, result.getCompletedOrders());
        assertEquals(0, result.getPendingPaymentOrders());
        assertEquals(0, result.getPendingAmount().signum());
        assertEquals(0, result.getTodayRevenue().compareTo(new BigDecimal("700000")));
    }

    @Test
    void draftOnlyHasNoSalesKpis() {
        var result = calculator.calculateTodaySalesSummary(List.of(
                order(OrderStatus.DRAFT, PaymentStatus.UNPAID, "600000", "600000")));
        assertEquals(0, result.getTotalOrders());
        assertEquals(0, result.getTodayRevenue().signum());
        assertEquals(0, result.getPendingAmount().signum());
    }

    @Test
    void depositWithoutDebtSnapshotUsesOnlyUnpaidRemainder() {
        Order order = order(OrderStatus.PAYMENT_CONFIRMED, PaymentStatus.PARTIALLY_PAID, "100000", null);
        order.setPaidAmount(new BigDecimal("60000"));
        var result = calculator.calculateTodaySalesSummary(List.of(order));
        assertEquals(1, result.getPendingPaymentOrders());
        assertEquals(0, result.getPendingAmount().compareTo(new BigDecimal("40000")));
    }

    @Test
    void zeroDebtDepositDoesNotFallBackToFullInvoiceValue() {
        var result = calculator.calculateTodaySalesSummary(List.of(
                order(OrderStatus.PAYMENT_CONFIRMED, PaymentStatus.WAITING_REMAINING, "100000", "0")));
        assertEquals(0, result.getPendingAmount().signum());
    }

    private Order order(OrderStatus status, PaymentStatus payment, String amount, String debt) {
        return Order.builder().status(status).paymentStatus(payment).finalAmount(new BigDecimal(amount))
                .debtAmount(debt == null ? null : new BigDecimal(debt)).build();
    }
}
