package org.hvtra.orderservice.service.impl;

import org.hvtra.orderservice.client.PaymentClient;
import org.hvtra.orderservice.domain.entity.Order;
import org.hvtra.orderservice.domain.enums.OrderStatus;
import org.hvtra.orderservice.domain.enums.PaymentStatus;
import org.hvtra.orderservice.dto.request.CancelOrderRequest;
import org.hvtra.orderservice.dto.response.OrderResponse;
import org.hvtra.orderservice.exception.InvalidOrderStatusException;
import org.hvtra.orderservice.exception.OrderNotFoundException;
import org.hvtra.orderservice.repository.OrderRepository;
import org.hvtra.orderservice.service.OrderInventoryReservationService;
import org.hvtra.orderservice.service.support.OrderBackorderSupport;
import org.hvtra.orderservice.service.support.OrderResponseAssembler;
import org.hvtra.orderservice.service.support.OrderStatusHistoryWriter;
import org.hvtra.orderservice.service.validator.OrderValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.lenient;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class OrderCancellationServiceImplTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private OrderValidator orderValidator;

    @Mock
    private OrderStatusHistoryWriter orderStatusHistoryWriter;

    @Mock
    private OrderResponseAssembler orderResponseAssembler;

    @Mock
    private PaymentClient paymentClient;

    @Mock
    private OrderInventoryReservationService inventoryReservationService;

    @Mock
    private OrderBackorderSupport orderBackorderSupport;

    private OrderCancellationServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new OrderCancellationServiceImpl(
                orderRepository,
                orderValidator,
                orderStatusHistoryWriter,
                orderResponseAssembler,
                paymentClient,
                inventoryReservationService,
                orderBackorderSupport
        );
    }

    @Test
    void cancelOrderKeepsValidateSaveHistoryAndResponseOrder() {
        UUID orderId = UUID.randomUUID();
        CancelOrderRequest request = new CancelOrderRequest();
        request.setReason("Khách hủy");
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        OrderResponse expected = OrderResponse.builder().id(orderId).build();
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);
        when(orderResponseAssembler.toResponse(order)).thenReturn(expected);

        OrderResponse actual = service.cancelOrder(orderId, request);

        assertSame(expected, actual);
        assertEquals(OrderStatus.CANCELLED, order.getStatus());
        // Đang chờ chuyển khoản: đóng phiên bên Payment-Service để tiền về muộn không tự hoàn tất đơn đã huỷ.
        assertEquals(PaymentStatus.FAILED, order.getPaymentStatus());
        org.mockito.Mockito.verify(paymentClient).cancelPendingPayment(orderId);
        InOrder inOrder = inOrder(orderRepository, orderValidator, orderStatusHistoryWriter, orderResponseAssembler);
        inOrder.verify(orderRepository).findByIdAndIsDeletedFalseWithItemsForUpdate(orderId);
        inOrder.verify(orderValidator).validateCancellation(order);
        inOrder.verify(orderRepository).save(order);
        inOrder.verify(orderStatusHistoryWriter).write(order, OrderStatus.PENDING_PAYMENT, OrderStatus.CANCELLED, "Khách hủy", null);
        inOrder.verify(orderResponseAssembler).toResponse(order);
    }

    @Test
    void cancelOrderKeepsExistingNotFoundMessageAndStopsSideEffects() {
        UUID orderId = UUID.randomUUID();
        CancelOrderRequest request = new CancelOrderRequest();
        request.setReason("Khách hủy");
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.empty());

        OrderNotFoundException exception = assertThrows(
                OrderNotFoundException.class,
                () -> service.cancelOrder(orderId, request)
        );

        assertEquals("Không tìm thấy đơn hàng: " + orderId, exception.getMessage());
        verifyNoInteractions(orderValidator, orderStatusHistoryWriter, orderResponseAssembler);
        verifyNoMoreInteractions(orderRepository);
    }

    @Test
    void cancelOrderPropagatesInvalidStatusBeforeSavingHistoryOrResponse() {
        UUID orderId = UUID.randomUUID();
        CancelOrderRequest request = new CancelOrderRequest();
        request.setReason("Khách hủy");
        Order order = order(orderId, OrderStatus.COMPLETED, PaymentStatus.PAID);
        InvalidOrderStatusException expected = new InvalidOrderStatusException("Không thể hủy");
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));
        doThrow(expected).when(orderValidator).validateCancellation(order);

        InvalidOrderStatusException actual = assertThrows(
                InvalidOrderStatusException.class,
                () -> service.cancelOrder(orderId, request)
        );

        assertSame(expected, actual);
        assertEquals(OrderStatus.COMPLETED, order.getStatus());
        verifyNoInteractions(orderStatusHistoryWriter, orderResponseAssembler);
        verifyNoMoreInteractions(orderRepository);
    }

    @Test
    void cancelOrderKeepsTransactionOnImplementation() throws NoSuchMethodException {
        Method method = OrderCancellationServiceImpl.class.getMethod(
                "cancelOrder",
                UUID.class,
                CancelOrderRequest.class
        );

        assertNotNull(method.getAnnotation(Transactional.class));
    }

    @Test
    void unavailablePaymentSessionDoesNotPreventCancellationButMarksWaitingPaymentFailed() {
        UUID id = UUID.randomUUID();
        Order order = order(id, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(id)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);
        doThrow(new IllegalStateException("payment unavailable")).when(paymentClient).cancelPendingPayment(id);
        CancelOrderRequest request = new CancelOrderRequest();
        request.setReason("Customer cancelled");
        service.cancelOrder(id, request);
        assertEquals(OrderStatus.CANCELLED, order.getStatus());
        assertEquals(PaymentStatus.FAILED, order.getPaymentStatus());
        verify(orderRepository).save(order);
        verify(orderStatusHistoryWriter).write(order, OrderStatus.PENDING_PAYMENT, OrderStatus.CANCELLED, request.getReason(), null);
    }

    @Test
    void unpaidCancellationDoesNotCallPaymentOrInventFailedPayment() {
        UUID id = UUID.randomUUID();
        Order order = order(id, OrderStatus.DRAFT, PaymentStatus.UNPAID);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(id)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);
        service.cancelOrder(id, new CancelOrderRequest());
        assertEquals(OrderStatus.CANCELLED, order.getStatus());
        assertEquals(PaymentStatus.UNPAID, order.getPaymentStatus());
        verifyNoInteractions(paymentClient);
        verify(inventoryReservationService).releaseOrderReservation(id);
    }

    @Test
    void inventoryReleaseFailureDoesNotReportCancellationOrClosePaymentAndCanBeRetried() {
        UUID id = UUID.randomUUID();
        Order order = order(id, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(id)).thenReturn(Optional.of(order));
        lenient().when(orderRepository.save(order)).thenReturn(order);
        doThrow(new IllegalStateException("inventory unavailable"))
                .doNothing()
                .when(inventoryReservationService).releaseOrderReservation(id);

        assertThrows(IllegalStateException.class, () -> service.cancelOrder(id, new CancelOrderRequest()));

        assertEquals(OrderStatus.PENDING_PAYMENT, order.getStatus());
        assertEquals(PaymentStatus.WAITING_PAYMENT, order.getPaymentStatus());
        verify(inventoryReservationService).releaseOrderReservation(id);
        verify(orderRepository, never()).save(any());
        verifyNoInteractions(paymentClient, orderStatusHistoryWriter, orderResponseAssembler);

        service.cancelOrder(id, new CancelOrderRequest());
        assertEquals(OrderStatus.CANCELLED, order.getStatus());
        verify(inventoryReservationService, times(2)).releaseOrderReservation(id);
        verify(orderRepository).save(order);
        verify(paymentClient).cancelPendingPayment(id);
    }

    @Test
    void rejectedCancellationKeepsTheStockHold() {
        UUID id = UUID.randomUUID();
        Order order = order(id, OrderStatus.PAYMENT_CONFIRMED, PaymentStatus.PARTIALLY_PAID);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(id)).thenReturn(Optional.of(order));
        doThrow(new InvalidOrderStatusException("Đơn đã thu tiền cọc")).when(orderValidator).validateCancellation(order);

        assertThrows(InvalidOrderStatusException.class, () -> service.cancelOrder(id, new CancelOrderRequest()));

        verifyNoInteractions(inventoryReservationService);
    }

    @Test
    void cancellingMixedOrderCancelsBundlePackingAndReleasesProductReservation() {
        UUID id = UUID.randomUUID();
        Order order = order(id, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        CancelOrderRequest request = new CancelOrderRequest();
        request.setReason("Khách hủy đơn hỗn hợp");
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(id)).thenReturn(Optional.of(order));
        when(orderBackorderSupport.hasBundle(order)).thenReturn(true);
        when(orderRepository.save(order)).thenReturn(order);

        service.cancelOrder(id, request);

        assertEquals(OrderStatus.CANCELLED, order.getStatus());
        assertEquals(PaymentStatus.FAILED, order.getPaymentStatus());
        verify(orderBackorderSupport).cancelBundlePacking(order, "Khách hủy đơn hỗn hợp");
        verify(paymentClient).cancelPendingPayment(id);
        verify(inventoryReservationService).releaseOrderReservation(id);
    }

    @Test
    void packedBundleBlocksCancellationBeforeMutatingOrderOrReleasingReservations() {
        UUID id = UUID.randomUUID();
        Order order = order(id, OrderStatus.PENDING_PAYMENT, PaymentStatus.UNPAID);
        CancelOrderRequest request = new CancelOrderRequest();
        request.setReason("Thử hủy khi đã đóng gói");
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(id)).thenReturn(Optional.of(order));
        when(orderBackorderSupport.hasBundle(order)).thenReturn(true);
        doThrow(new InvalidOrderStatusException("Không huỷ được yêu cầu đóng gói: already PACKED"))
                .when(orderBackorderSupport).cancelBundlePacking(order, "Thử hủy khi đã đóng gói");

        assertThrows(InvalidOrderStatusException.class, () -> service.cancelOrder(id, request));

        assertEquals(OrderStatus.PENDING_PAYMENT, order.getStatus());
        verifyNoInteractions(paymentClient, inventoryReservationService, orderStatusHistoryWriter, orderResponseAssembler);
        verifyNoMoreInteractions(orderRepository);
    }

    private Order order(UUID orderId, OrderStatus status, PaymentStatus paymentStatus) {
        Order order = Order.builder()
                .status(status)
                .paymentStatus(paymentStatus)
                .build();
        order.setId(orderId);
        return order;
    }
}
