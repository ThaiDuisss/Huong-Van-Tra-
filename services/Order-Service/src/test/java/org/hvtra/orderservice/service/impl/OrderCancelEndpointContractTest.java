package org.hvtra.orderservice.service.impl;

import org.hvtra.orderservice.client.CatalogClient;
import static org.mockito.Mockito.mock;
import org.hvtra.orderservice.service.support.ProductSnapshotResolver;
import org.hvtra.orderservice.service.support.OrderCustomBundleSupport;
import org.hvtra.orderservice.client.PaymentClient;
import org.hvtra.orderservice.domain.entity.Order;
import org.hvtra.orderservice.domain.enums.OrderInventoryProcessingStatus;
import org.hvtra.orderservice.domain.enums.OrderStatus;
import org.hvtra.orderservice.domain.enums.PaymentStatus;
import org.hvtra.orderservice.dto.request.CancelOrderRequest;
import org.hvtra.orderservice.dto.request.UpdateOrderStatusRequest;
import org.hvtra.orderservice.dto.response.OrderResponse;
import org.hvtra.orderservice.exception.InvalidOrderStatusException;
import org.hvtra.orderservice.outbox.service.OrderOutboxPublisher;
import org.hvtra.orderservice.repository.OrderDiscountRepository;
import org.hvtra.orderservice.repository.OrderRepository;
import org.hvtra.orderservice.repository.OrderStatusHistoryRepository;
import org.hvtra.orderservice.service.OrderDraftService;
import org.hvtra.orderservice.service.OrderInventoryReservationService;
import org.hvtra.orderservice.service.OrderPaymentEventService;
import org.hvtra.orderservice.service.OrderPaymentSagaService;
import org.hvtra.orderservice.service.OrderPaymentService;
import org.hvtra.orderservice.service.OrderStatusManagementService;
import org.hvtra.orderservice.service.TodaySalesService;
import org.hvtra.orderservice.service.mapper.OrderItemMapper;
import org.hvtra.orderservice.service.support.OrderBackorderSupport;
import org.hvtra.orderservice.service.support.OrderCheckoutPaymentProcessor;
import org.hvtra.orderservice.service.support.OrderResponseAssembler;
import org.hvtra.orderservice.service.support.OrderStatusHistoryWriter;
import org.hvtra.orderservice.service.validator.OrderValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderCancelEndpointContractTest {

    @Mock private OrderRepository orderRepository;
    @Mock private OrderStatusHistoryRepository orderStatusHistoryRepository;
    @Mock private CatalogClient catalogClient;
    @Mock private PaymentClient paymentClient;
    @Mock private OrderCustomerServiceImpl orderCustomerServiceImpl;
    @Mock private OrderOutboxPublisher orderOutboxPublisher;
    @Mock private OrderInventoryReservationService inventoryReservationService;
    @Mock private OrderPaymentSagaService orderPaymentSagaService;
    @Mock private OrderDiscountRepository orderDiscountRepository;
    @Mock private OrderDraftService orderDraftService;
    @Mock private OrderPaymentEventService orderPaymentEventService;
    @Mock private OrderStatusManagementService orderStatusManagementService;
    @Mock private OrderCheckoutPaymentProcessor orderCheckoutPaymentProcessor;
    @Mock private OrderPaymentService orderPaymentService;
    @Mock private TodaySalesService todaySalesService;
    @Mock private OrderStatusHistoryWriter statusHistoryWriter;
    @Mock private OrderResponseAssembler responseAssembler;
    @Mock private OrderBackorderSupport orderBackorderSupport;

    private OrderServiceImpl orderService;

    @BeforeEach
    void setUp() {
        OrderCancellationServiceImpl cancellationService = new OrderCancellationServiceImpl(
                orderRepository,
                new OrderValidator(),
                statusHistoryWriter,
                responseAssembler,
                paymentClient,
                inventoryReservationService,
                orderBackorderSupport);
        orderService = new OrderServiceImpl(
                orderRepository,
                orderStatusHistoryRepository,
                new ProductSnapshotResolver(catalogClient, mock(OrderCustomBundleSupport.class)),
                paymentClient,
                orderCustomerServiceImpl,
                orderOutboxPublisher,
                inventoryReservationService,
                orderPaymentSagaService,
                orderDiscountRepository,
                orderDraftService,
                orderPaymentEventService,
                orderStatusManagementService,
                orderCheckoutPaymentProcessor,
                orderPaymentService,
                new OrderItemMapper(),
                todaySalesService, cancellationService);
    }

    @Test
    void cancelOrder_delegatesToStandardCancellationForDraftWithProductReservation() {
        UUID orderId = UUID.randomUUID();
        Order draft = order(orderId, "POS", OrderStatus.DRAFT, PaymentStatus.UNPAID);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(draft));
        when(orderRepository.save(draft)).thenReturn(draft);
        when(responseAssembler.toResponse(draft)).thenReturn(OrderResponse.builder().id(orderId).status(OrderStatus.CANCELLED).build());

        OrderResponse response = orderService.cancelOrder(orderId, reason("Khách đổi ý"));

        assertEquals(OrderStatus.CANCELLED, response.getStatus());
        assertEquals(OrderStatus.CANCELLED, draft.getStatus());
        verify(inventoryReservationService).releaseOrderReservation(orderId);
        verifyNoInteractions(paymentClient, orderStatusManagementService);
    }

    @Test
    void cancelOrder_closesPendingQrAndCancelsBundlePackingAndReleasesStockOnMixedOrder() {
        UUID orderId = UUID.randomUUID();
        Order pending = order(orderId, "POS", OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(pending));
        when(orderBackorderSupport.hasBundle(pending)).thenReturn(true);
        when(orderRepository.save(pending)).thenReturn(pending);
        when(responseAssembler.toResponse(pending)).thenReturn(OrderResponse.builder().id(orderId).status(OrderStatus.CANCELLED).build());

        orderService.cancelOrder(orderId, reason("Hủy đơn hỗn hợp chờ QR"));

        assertEquals(OrderStatus.CANCELLED, pending.getStatus());
        assertEquals(PaymentStatus.FAILED, pending.getPaymentStatus());
        verify(orderBackorderSupport).cancelBundlePacking(pending, "Hủy đơn hỗn hợp chờ QR");
        verify(paymentClient).cancelPendingPayment(orderId);
        verify(inventoryReservationService).releaseOrderReservation(orderId);
    }

    @ParameterizedTest
    @EnumSource(value = PaymentStatus.class, names = {"PARTIALLY_PAID", "WAITING_REMAINING"})
    void cancelOrder_blocksDepositPaidOrdersAndKeepsAllReservationsIntact(PaymentStatus depositStatus) {
        UUID orderId = UUID.randomUUID();
        Order depositOrder = order(orderId, "POS", OrderStatus.PAYMENT_CONFIRMED, depositStatus);
        depositOrder.setDepositAmount(new BigDecimal("50000"));
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(depositOrder));

        assertThrows(InvalidOrderStatusException.class,
                () -> orderService.cancelOrder(orderId, reason("Thử hủy đơn đã cọc")));

        assertEquals(OrderStatus.PAYMENT_CONFIRMED, depositOrder.getStatus());
        verify(orderRepository, never()).save(any());
        verifyNoInteractions(orderBackorderSupport, paymentClient, inventoryReservationService, orderStatusManagementService);
    }

    @Test
    void cancelOrder_blocksDoubleCancelWithZeroDuplicateSideEffects() {
        UUID orderId = UUID.randomUUID();
        Order alreadyCancelled = order(orderId, "POS", OrderStatus.CANCELLED, PaymentStatus.FAILED);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(alreadyCancelled));

        assertThrows(InvalidOrderStatusException.class,
                () -> orderService.cancelOrder(orderId, reason("Hủy lần hai")));

        verify(orderRepository, never()).save(any());
        verifyNoInteractions(orderBackorderSupport, paymentClient, inventoryReservationService, statusHistoryWriter);
    }

    @Test
    void cancelOrder_blocksPackedBundleBeforeCancellingOrder() {
        UUID orderId = UUID.randomUUID();
        Order bundleOrder = order(orderId, "POS", OrderStatus.PENDING_PAYMENT, PaymentStatus.UNPAID);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(bundleOrder));
        when(orderBackorderSupport.hasBundle(bundleOrder)).thenReturn(true);
        doThrow(new InvalidOrderStatusException("Không huỷ được yêu cầu đóng gói: PACKED"))
                .when(orderBackorderSupport).cancelBundlePacking(bundleOrder, "Hủy khi đã đóng gói");

        assertThrows(InvalidOrderStatusException.class,
                () -> orderService.cancelOrder(orderId, reason("Hủy khi đã đóng gói")));

        assertEquals(OrderStatus.PENDING_PAYMENT, bundleOrder.getStatus());
        verify(orderRepository, never()).save(any());
        verifyNoInteractions(paymentClient, inventoryReservationService);
    }

    @Test
    void cancelOrder_preservesPaidOnlineUnfulfilledDelegationToStatusManagement() {
        UUID orderId = UUID.randomUUID();
        Order onlinePaid = order(orderId, "ONLINE", OrderStatus.PAYMENT_CONFIRMED, PaymentStatus.PAID);
        onlinePaid.setInventoryProcessingStatus(OrderInventoryProcessingStatus.RESERVED);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(onlinePaid));
        when(orderStatusManagementService.updateOrderStatus(eq(orderId), any(UpdateOrderStatusRequest.class)))
                .thenReturn(OrderResponse.builder().id(orderId).status(OrderStatus.CANCELLED).build());

        orderService.cancelOrder(orderId, reason("Khách hủy đơn online chưa giao"));

        ArgumentCaptor<UpdateOrderStatusRequest> captor = ArgumentCaptor.forClass(UpdateOrderStatusRequest.class);
        verify(orderStatusManagementService).updateOrderStatus(eq(orderId), captor.capture());
        assertEquals(OrderStatus.CANCELLED, captor.getValue().getStatus());
        assertEquals("Khách hủy đơn online chưa giao", captor.getValue().getNote());
        verify(orderRepository, never()).save(any());
    }

    private Order order(UUID id, String orderType, OrderStatus status, PaymentStatus paymentStatus) {
        Order order = Order.builder()
                .orderCode("ORD-CANCEL-" + id.toString().substring(0, 6))
                .orderType(orderType)
                .status(status)
                .paymentStatus(paymentStatus)
                .originalAmount(new BigDecimal("100000"))
                .discountAmount(BigDecimal.ZERO)
                .shippingFee(BigDecimal.ZERO)
                .finalAmount(new BigDecimal("100000"))
                .paidAmount(BigDecimal.ZERO)
                .debtAmount(new BigDecimal("100000"))
                .build();
        order.setId(id);
        return order;
    }

    private CancelOrderRequest reason(String text) {
        CancelOrderRequest request = new CancelOrderRequest();
        request.setReason(text);
        return request;
    }
}
