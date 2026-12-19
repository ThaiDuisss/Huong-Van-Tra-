package org.hvtra.orderservice.service.impl;

import org.hvtra.orderservice.domain.entity.Order;
import org.hvtra.orderservice.domain.entity.OrderItem;
import org.hvtra.orderservice.domain.enums.OrderInventoryProcessingStatus;
import org.hvtra.orderservice.domain.enums.OrderStatus;
import org.hvtra.orderservice.domain.enums.PaymentStatus;
import org.hvtra.orderservice.client.CatalogClient;
import org.hvtra.orderservice.client.InventoryClient;
import org.hvtra.orderservice.dto.event.PaymentOrderEventPayload;
import org.hvtra.orderservice.exception.InvalidPaymentAmountException;
import org.hvtra.orderservice.exception.OrderNotFoundException;
import org.hvtra.orderservice.outbox.service.OrderOutboxPublisher;
import org.hvtra.orderservice.repository.OrderRepository;
import org.hvtra.orderservice.service.OrderCustomerService;
import org.hvtra.orderservice.service.OrderPaymentSagaService;
import org.hvtra.orderservice.service.OrderService;
import org.hvtra.orderservice.service.helper.OrderAmountCalculator;
import org.hvtra.orderservice.service.helper.OrderDateTimeHelper;
import org.hvtra.orderservice.service.support.OrderBackorderSupport;
import org.hvtra.orderservice.service.support.OrderResponseAssembler;
import org.hvtra.orderservice.service.support.OrderStatusHistoryWriter;
import org.hvtra.orderservice.service.validator.OrderValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.Optional;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;
import static org.mockito.ArgumentMatchers.argThat;

@ExtendWith(MockitoExtension.class)
class OrderPaymentEventServiceImplTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private OrderCustomerService orderCustomerService;

    @Mock
    private OrderOutboxPublisher orderOutboxPublisher;

    @Mock
    private OrderPaymentSagaService orderPaymentSagaService;

    @Spy
    private OrderValidator orderValidator = new OrderValidator();

    @Spy
    private OrderAmountCalculator orderAmountCalculator = new OrderAmountCalculator();

    @Mock
    private OrderStatusHistoryWriter orderStatusHistoryWriter;

    @Mock
    private OrderResponseAssembler orderResponseAssembler;

    @Mock
    private CatalogClient catalogClient;

    @Mock
    private InventoryClient inventoryClient;

    @Mock
    private OrderBackorderSupport orderBackorderSupport;

    @Mock
    private OrderDateTimeHelper orderDateTimeHelper;

    private OrderPaymentEventServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new OrderPaymentEventServiceImpl(
                orderRepository,
                orderCustomerService,
                orderOutboxPublisher,
                orderPaymentSagaService,
                orderValidator,
                orderAmountCalculator,
                orderStatusHistoryWriter,
                orderResponseAssembler,
                catalogClient,
                inventoryClient,
                orderBackorderSupport,
                orderDateTimeHelper
        );
    }

    @Test
    void handlePaymentSucceededKeepsSuccessfulEventFlowAndSideEffectOrder() {
        UUID orderId = UUID.randomUUID();
        UUID sagaId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        order.setCustomerId(UUID.randomUUID());
        order.setPaymentMethod("CASH");
        order.setPaymentCode("OLD-CODE");
        PaymentOrderEventPayload event = event("payment.succeeded", orderId);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderResponseAssembler.normalizePaymentMethod("BANK")).thenReturn("BANK_TRANSFER");
        when(orderRepository.save(order)).thenReturn(order);
        when(orderPaymentSagaService.completePaymentSaga(order, event, event.getEventId())).thenReturn(sagaId);
        OrderPaymentEventServiceImpl serviceSpy = spy(service);

        serviceSpy.handlePaymentSucceeded(event);

        assertEquals(OrderStatus.COMPLETED, order.getStatus());
        assertEquals(PaymentStatus.PAID, order.getPaymentStatus());
        assertEquals("BANK_TRANSFER", order.getPaymentMethod());
        assertEquals("PAY-001", order.getPaymentCode());
        assertEquals(new BigDecimal("100.00"), order.getPaidAmount());
        assertEquals(BigDecimal.ZERO, order.getDebtAmount());

        InOrder inOrder = inOrder(
                orderRepository,
                orderAmountCalculator,
                orderValidator,
                orderResponseAssembler,
                orderStatusHistoryWriter,
                orderPaymentSagaService,
                orderCustomerService,
                orderOutboxPublisher
        );
        inOrder.verify(orderRepository).findByIdAndIsDeletedFalseWithItemsForUpdate(orderId);
        inOrder.verify(orderAmountCalculator).defaultZero(event.getAmountPaid());
        inOrder.verify(orderValidator).validatePaymentAmount(order, event.getAmountPaid());
        inOrder.verify(orderResponseAssembler).normalizePaymentMethod("BANK");
        inOrder.verify(orderRepository).save(order);
        // Bước "Paid" rồi mới trừ kho và "Completed": hai dòng lịch sử.
        inOrder.verify(orderStatusHistoryWriter).write(
                order,
                OrderStatus.PENDING_PAYMENT,
                OrderStatus.PAYMENT_CONFIRMED,
                "Thanh toán chuyển khoản thành công, mã thanh toán: PAY-001",
                null
        );
        inOrder.verify(orderStatusHistoryWriter).write(
                order,
                OrderStatus.PAYMENT_CONFIRMED,
                OrderStatus.COMPLETED,
                "Đã trừ tồn kho, hoàn tất đơn",
                null
        );
        inOrder.verify(orderPaymentSagaService).completePaymentSaga(order, event, event.getEventId());
        inOrder.verify(orderPaymentSagaService).markResourceConfirmationRequested(order, sagaId);
        inOrder.verify(orderOutboxPublisher).publishPaymentCompletedOrchestration(
                order,
                event.getEventId(),
                sagaId.toString()
        );
        inOrder.verify(orderOutboxPublisher).publishOrderPaymentSucceededNotification(
                order,
                event,
                OrderStatus.PENDING_PAYMENT,
                OrderStatus.COMPLETED,
                sagaId.toString()
        );
        verify(serviceSpy).handlePaymentEvent(event);
        verify(orderRepository, org.mockito.Mockito.times(2)).save(order);
    }

    @Test
    void paidEventWithoutCustomerSkipsLoyaltyUpdate() {
        UUID orderId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        PaymentOrderEventPayload event = event("payment.succeeded", orderId);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);
        when(orderPaymentSagaService.completePaymentSaga(order, event, event.getEventId())).thenReturn(UUID.randomUUID());

        service.handlePaymentEvent(event);

        assertEquals(OrderStatus.COMPLETED, order.getStatus());
        verifyNoInteractions(orderCustomerService);
    }

    @Test
    void lateTransferForCancelledOrderIsHeldForReviewInsteadOfCompleting() {
        UUID orderId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.CANCELLED, PaymentStatus.FAILED);
        PaymentOrderEventPayload event = event("payment.succeeded", orderId);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);

        service.handlePaymentEvent(event);

        assertEquals(OrderStatus.CANCELLED, order.getStatus());
        assertEquals(PaymentStatus.NEED_REVIEW, order.getPaymentStatus());
        verify(orderOutboxPublisher).publishOrderPaymentNeedReviewNotification(
                eq(order), eq(event), eq(OrderStatus.CANCELLED), eq(OrderStatus.CANCELLED), eq("saga-001"), any());
        verifyNoInteractions(inventoryClient, orderCustomerService);
        verify(orderOutboxPublisher, never()).publishPaymentCompletedOrchestration(any(), any(), any());
    }

    @Test
    void handlePaymentSucceededDelegatesNullToExistingNoOpFlow() {
        OrderPaymentEventServiceImpl serviceSpy = spy(service);

        serviceSpy.handlePaymentSucceeded(null);

        verify(serviceSpy).handlePaymentEvent(null);
        verifyNoInteractions(
                orderRepository,
                orderCustomerService,
                orderOutboxPublisher,
                orderPaymentSagaService,
                orderValidator,
                orderAmountCalculator,
                orderStatusHistoryWriter,
                orderResponseAssembler
        );
    }

    @Test
    void nullBlankAndUnknownEventsKeepExistingNoOpBehavior() {
        PaymentOrderEventPayload missingOrderId = new PaymentOrderEventPayload();
        missingOrderId.setEventType("PAYMENT_SUCCEEDED");
        PaymentOrderEventPayload missingType = event(null, UUID.randomUUID());
        PaymentOrderEventPayload unknownType = event("PAYMENT_UNSUPPORTED", UUID.randomUUID());

        service.handlePaymentEvent(null);
        service.handlePaymentEvent(missingOrderId);
        service.handlePaymentEvent(missingType);
        service.handlePaymentEvent(unknownType);

        verifyNoInteractions(
                orderRepository,
                orderCustomerService,
                orderOutboxPublisher,
                orderPaymentSagaService,
                orderValidator,
                orderAmountCalculator,
                orderStatusHistoryWriter,
                orderResponseAssembler
        );
    }

    @Test
    void eventKeepsNotFoundExceptionMessageAndStopsSideEffects() {
        UUID orderId = UUID.randomUUID();
        PaymentOrderEventPayload event = event("PAYMENT_SUCCEEDED", orderId);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.empty());

        OrderNotFoundException exception = assertThrows(
                OrderNotFoundException.class,
                () -> service.handlePaymentEvent(event)
        );

        assertEquals("Không tìm thấy đơn hàng: " + orderId, exception.getMessage());
        verify(orderRepository).findByIdAndIsDeletedFalseWithItemsForUpdate(orderId);
        verifyNoMoreInteractions(orderRepository);
        verifyNoInteractions(
                orderCustomerService,
                orderOutboxPublisher,
                orderPaymentSagaService,
                orderValidator,
                orderAmountCalculator,
                orderStatusHistoryWriter,
                orderResponseAssembler
        );
    }

    @Test
    void alreadyPaidSuccessEventOnlyCompletesSaga() {
        UUID orderId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.COMPLETED, PaymentStatus.PAID);
        order.setInventoryProcessingStatus(OrderInventoryProcessingStatus.CONSUMED);
        PaymentOrderEventPayload event = event("PAYMENT_SUCCEEDED", orderId);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));

        service.handlePaymentEvent(event);

        verify(orderPaymentSagaService).completePaymentSaga(order, event, event.getEventId());
        verify(orderRepository, never()).save(any(Order.class));
        verifyNoInteractions(
                orderCustomerService,
                orderOutboxPublisher,
                orderValidator,
                orderAmountCalculator,
                orderStatusHistoryWriter,
                orderResponseAssembler,
                catalogClient,
                inventoryClient
        );
    }

    @Test
    void paymentFailedDoesNotProcessInventory() {
        UUID orderId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        PaymentOrderEventPayload event = event("PAYMENT_FAILED", orderId);
        when(orderRepository.findByIdAndIsDeletedFalse(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);

        service.handlePaymentEvent(event);

        assertEquals(OrderInventoryProcessingStatus.NOT_STARTED, order.getInventoryProcessingStatus());
        verifyNoInteractions(catalogClient);
        // Không thu được tiền: chỉ trả lại phần hàng hóa đơn đang giữ, không xử lý kho nào khác.
        verify(inventoryClient).releaseOrder(argThat(request -> orderId.equals(request.orderId())));
        verifyNoMoreInteractions(inventoryClient);
    }

    @Test
    void paymentFailedAfterDepositKeepsTheBackorderStockLocked() {
        UUID orderId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PAYMENT_CONFIRMED, PaymentStatus.WAITING_REMAINING);
        PaymentOrderEventPayload event = event("PAYMENT_FAILED", orderId);
        when(orderRepository.findByIdAndIsDeletedFalse(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);

        service.handlePaymentEvent(event);

        verifyNoInteractions(inventoryClient);
    }

    @Test
    void paymentFailedStillCompletesWhenInventoryIsDown() {
        UUID orderId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        PaymentOrderEventPayload event = event("PAYMENT_FAILED", orderId);
        when(orderRepository.findByIdAndIsDeletedFalse(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);
        doThrow(new IllegalStateException("inventory down")).when(inventoryClient).releaseOrder(any());

        service.handlePaymentEvent(event);

        assertEquals(OrderStatus.PAYMENT_FAILED, order.getStatus());
        verify(orderPaymentSagaService).failPaymentSaga(eq(order), eq(event), any());
    }

    @Test
    void paymentWaitingDoesNotProcessInventory() {
        UUID orderId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        PaymentOrderEventPayload event = event("PAYMENT_WAITING", orderId);
        when(orderRepository.findByIdAndIsDeletedFalse(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);

        service.handlePaymentEvent(event);

        assertEquals(OrderInventoryProcessingStatus.NOT_STARTED, order.getInventoryProcessingStatus());
        verifyNoInteractions(catalogClient, inventoryClient);
    }

    @Test
    void paymentSucceededStartsInventoryProcessing() {
        UUID orderId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        PaymentOrderEventPayload event = event("PAYMENT_SUCCEEDED", orderId);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderResponseAssembler.normalizePaymentMethod("BANK")).thenReturn("BANK_TRANSFER");
        when(orderRepository.save(order)).thenReturn(order);
        when(orderPaymentSagaService.completePaymentSaga(order, event, event.getEventId())).thenReturn(UUID.randomUUID());

        service.handlePaymentEvent(event);

        assertEquals(PaymentStatus.PAID, order.getPaymentStatus());
        assertEquals(OrderInventoryProcessingStatus.CONSUMED, order.getInventoryProcessingStatus());
        verify(catalogClient, never()).restoreSellableQuantity(any(), any());
    }

    @Test
    void paymentSuccessHoldsFinishedGoodsForDeliveryOrder() {
        UUID orderId = UUID.randomUUID();
        UUID variantId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        order.setOrderType("ONLINE");
        OrderItem item = new OrderItem();
        item.setProductVariantId(variantId);
        item.setQuantity(new BigDecimal("2"));
        order.addItem(item);
        PaymentOrderEventPayload event = event("PAYMENT_SUCCEEDED", orderId);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);
        when(orderPaymentSagaService.completePaymentSaga(order, event, event.getEventId())).thenReturn(UUID.randomUUID());
        when(orderBackorderSupport.prepare(order))
                .thenReturn(new InventoryClient.AvailabilityEstimateResponse(false, null, List.of()));

        service.handlePaymentEvent(event);

        verify(orderBackorderSupport).prepare(order);
        verify(catalogClient, never()).decrementSellableQuantity(any(), any());
        verify(inventoryClient, never()).reserveMaterials(any());
        assertEquals(OrderInventoryProcessingStatus.RESERVED, order.getInventoryProcessingStatus());
        assertEquals(OrderStatus.PAYMENT_CONFIRMED, order.getStatus());
    }

    @Test
    void paymentSuccessTurnsDeliveryOrderIntoBackorderWhenStockRanOut() {
        UUID orderId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        order.setOrderType("ONLINE");
        OrderItem item = new OrderItem();
        item.setProductVariantId(UUID.randomUUID());
        item.setQuantity(BigDecimal.ONE);
        order.addItem(item);
        PaymentOrderEventPayload event = event("PAYMENT_SUCCEEDED", orderId);
        Instant availableAt = Instant.parse("2026-12-25T00:00:00Z");
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);
        when(orderPaymentSagaService.completePaymentSaga(order, event, event.getEventId())).thenReturn(UUID.randomUUID());
        when(orderBackorderSupport.prepare(order))
                .thenReturn(new InventoryClient.AvailabilityEstimateResponse(true, availableAt, List.of()));

        service.handlePaymentEvent(event);

        assertEquals(true, order.isBackorder());
        assertEquals(availableAt, order.getExpectedAvailableAt());
        assertEquals(OrderInventoryProcessingStatus.WAITING_STOCK, order.getInventoryProcessingStatus());
        assertEquals(OrderStatus.PAYMENT_CONFIRMED, order.getStatus());
    }

    @Test
    void posSaleRaisesProductionAlertWhenRealStockDropsToThreshold() {
        UUID orderId = UUID.randomUUID();
        UUID variantId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        order.setOrderType("POS");
        OrderItem item = new OrderItem();
        item.setProductVariantId(variantId);
        item.setQuantity(BigDecimal.ONE);
        order.addItem(item);
        PaymentOrderEventPayload event = event("PAYMENT_SUCCEEDED", orderId);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);
        when(orderPaymentSagaService.completePaymentSaga(order, event, event.getEventId())).thenReturn(UUID.randomUUID());
        // Inventory-Service tự kiểm tra ngưỡng sản xuất trong fulfillSale, Order-Service không gọi Catalog/alert nữa.
        when(inventoryClient.fulfillSale(any())).thenReturn(new InventoryClient.FulfillSaleResponse(
                orderId, false, null, List.of(new InventoryClient.FulfillSaleLineResult(
                        variantId, BigDecimal.ONE, BigDecimal.ZERO, new BigDecimal("20"), new BigDecimal("10")))));

        service.handlePaymentEvent(event);

        verify(catalogClient, never()).getVariantStockConfig(any());
        verify(inventoryClient, never()).createProductionRequiredAlert(any());
        verify(catalogClient, never()).decrementSellableQuantity(any(), any());
    }

    @Test
    void posSaleDoesNotAlertWhileRealStockIsAboveThreshold() {
        UUID orderId = UUID.randomUUID();
        UUID variantId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        order.setOrderType("POS");
        OrderItem item = new OrderItem();
        item.setProductVariantId(variantId);
        item.setQuantity(BigDecimal.ONE);
        order.addItem(item);
        PaymentOrderEventPayload event = event("PAYMENT_SUCCEEDED", orderId);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);
        when(orderPaymentSagaService.completePaymentSaga(order, event, event.getEventId())).thenReturn(UUID.randomUUID());
        when(inventoryClient.fulfillSale(any())).thenReturn(new InventoryClient.FulfillSaleResponse(
                orderId, false, null, List.of(new InventoryClient.FulfillSaleLineResult(
                        variantId, BigDecimal.ONE, BigDecimal.ZERO, new BigDecimal("40"), new BigDecimal("60")))));

        service.handlePaymentEvent(event);

        verify(inventoryClient, never()).createProductionRequiredAlert(any());
    }

    @Test
    void finishedGoodsHoldFailureRemainsRetryable() {
        UUID orderId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        order.setOrderType("ONLINE");
        OrderItem item = new OrderItem();
        item.setProductVariantId(UUID.randomUUID());
        item.setQuantity(BigDecimal.ONE);
        order.addItem(item);
        PaymentOrderEventPayload event = event("PAYMENT_SUCCEEDED", orderId);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);
        when(orderBackorderSupport.prepare(order)).thenThrow(new IllegalStateException("inventory down"));

        service.handlePaymentEvent(event);

        verifyNoInteractions(catalogClient);
        assertEquals(PaymentStatus.PAID, order.getPaymentStatus());
        assertEquals(OrderInventoryProcessingStatus.FAILED, order.getInventoryProcessingStatus());
        assertEquals(OrderStatus.PAYMENT_CONFIRMED, order.getStatus());
    }

    @Test
    void posSaleDeductsShelfStockInInventoryAndNeverTouchesCatalogSellable() {
        UUID orderId = UUID.randomUUID();
        UUID variantId = UUID.randomUUID();
        UUID ingredientId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        order.setOrderType("POS");
        OrderItem item = new OrderItem();
        item.setProductVariantId(variantId);
        item.setQuantity(new BigDecimal("30"));
        order.addItem(item);
        PaymentOrderEventPayload event = event("PAYMENT_SUCCEEDED", orderId);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);
        when(orderPaymentSagaService.completePaymentSaga(order, event, event.getEventId())).thenReturn(UUID.randomUUID());
        // BOM: 2 đơn vị nguyên liệu cho 1 thành phẩm, hao hụt 10%.
        when(catalogClient.getBomItemsByVariantId(variantId)).thenReturn(List.of(
                new CatalogClient.BomItemResponse(ingredientId, new BigDecimal("2"), new BigDecimal("10"))));
        when(inventoryClient.fulfillSale(any())).thenReturn(new InventoryClient.FulfillSaleResponse(
                orderId, false, "NKE-00001", List.of()));

        service.handlePaymentEvent(event);

        verify(inventoryClient).fulfillSale(argThat(r ->
                r.orderId().equals(orderId)
                        && r.lines().size() == 1
                        && r.lines().get(0).productVariantId().equals(variantId)
                        && r.lines().get(0).quantity().compareTo(new BigDecimal("30")) == 0
                        && r.materials().size() == 1
                        && r.materials().get(0).ingredientId().equals(ingredientId)
                        // 30 × 2 × 1.10 = 66 nguyên liệu cần để sản xuất bù.
                        && r.materials().get(0).quantity().compareTo(new BigDecimal("66")) == 0));
        verify(catalogClient, never()).decrementSellableQuantity(any(), any());
        verify(inventoryClient, never()).reserveMaterials(any());
        verify(inventoryClient, never()).consumeMaterials(any());
        assertEquals(OrderInventoryProcessingStatus.CONSUMED, order.getInventoryProcessingStatus());
        assertEquals(OrderStatus.COMPLETED, order.getStatus());
    }

    @Test
    void posSaleWithoutBomStillDeductsFinishedGoods() {
        UUID orderId = UUID.randomUUID();
        UUID variantId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        order.setOrderType("POS");
        OrderItem item = new OrderItem();
        item.setProductVariantId(variantId);
        item.setQuantity(BigDecimal.ONE);
        order.addItem(item);
        PaymentOrderEventPayload event = event("PAYMENT_SUCCEEDED", orderId);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);
        when(orderPaymentSagaService.completePaymentSaga(order, event, event.getEventId())).thenReturn(UUID.randomUUID());
        when(catalogClient.getBomItemsByVariantId(variantId)).thenThrow(new IllegalStateException("catalog down"));
        when(inventoryClient.fulfillSale(any())).thenReturn(new InventoryClient.FulfillSaleResponse(
                orderId, false, null, List.of()));

        service.handlePaymentEvent(event);

        verify(inventoryClient).fulfillSale(argThat(r -> r.lines().size() == 1 && r.materials().isEmpty()));
        assertEquals(OrderInventoryProcessingStatus.CONSUMED, order.getInventoryProcessingStatus());
    }

    @Test
    void posSaleOutOfStockKeepsPaymentPaidAndStaysRetryableWithoutCompensation() {
        UUID orderId = UUID.randomUUID();
        UUID variantId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        order.setOrderType("POS");
        OrderItem item = new OrderItem();
        item.setProductVariantId(variantId);
        item.setQuantity(new BigDecimal("50"));
        order.addItem(item);
        PaymentOrderEventPayload event = event("PAYMENT_SUCCEEDED", orderId);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);
        when(inventoryClient.fulfillSale(any())).thenThrow(
                new IllegalStateException("Không đủ hàng cho Trà sen: cần 50, trên kệ 30, trong kho 10"));

        service.handlePaymentEvent(event);

        assertEquals(PaymentStatus.PAID, order.getPaymentStatus());
        assertEquals(OrderInventoryProcessingStatus.FAILED, order.getInventoryProcessingStatus());
        assertEquals(OrderStatus.PAYMENT_CONFIRMED, order.getStatus());
        assertEquals("Không đủ hàng cho Trà sen: cần 50, trên kệ 30, trong kho 10", order.getInventoryFailureReason());
        // Inventory tự rollback trong một transaction nên Order không phải bù trừ gì.
        verify(inventoryClient, never()).releaseMaterials(any());
        verify(catalogClient, never()).restoreSellableQuantity(any(), any());
    }

    @Test
    void posSaleReplayedAfterItWasAlreadyDeductedDoesNotAlertAgain() {
        UUID orderId = UUID.randomUUID();
        UUID variantId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        order.setOrderType("POS");
        OrderItem item = new OrderItem();
        item.setProductVariantId(variantId);
        item.setQuantity(BigDecimal.ONE);
        order.addItem(item);
        PaymentOrderEventPayload event = event("PAYMENT_SUCCEEDED", orderId);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);
        when(orderPaymentSagaService.completePaymentSaga(order, event, event.getEventId())).thenReturn(UUID.randomUUID());
        when(inventoryClient.fulfillSale(any())).thenReturn(new InventoryClient.FulfillSaleResponse(
                orderId, true, null, List.of()));

        service.handlePaymentEvent(event);

        assertEquals(OrderInventoryProcessingStatus.CONSUMED, order.getInventoryProcessingStatus());
        verify(inventoryClient, never()).createProductionRequiredAlert(any());
        verify(catalogClient, never()).getVariantStockConfig(any());
    }

    @Test
    void duplicatePaidEventFinishesLegacyCompensationBeforeRetry() {
        UUID orderId = UUID.randomUUID();
        UUID variantId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PAYMENT_CONFIRMED, PaymentStatus.PAID);
        order.setOrderType("ONLINE");
        order.setCustomerId(UUID.randomUUID());
        // Đơn của mô hình cũ: đã trừ sellable_quantity, giữ nguyên liệu lỗi và chưa trả lại sellable.
        order.setInventoryProcessingStatus(OrderInventoryProcessingStatus.FAILED);
        order.setInventoryProcessingAttempt(1);
        order.setInventoryCompensationPending(true);
        OrderItem item = new OrderItem();
        item.setProductVariantId(variantId);
        item.setQuantity(BigDecimal.ONE);
        order.addItem(item);
        PaymentOrderEventPayload event = event("PAYMENT_SUCCEEDED", orderId);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);
        when(orderPaymentSagaService.completePaymentSaga(order, event, event.getEventId())).thenReturn(UUID.randomUUID());
        when(catalogClient.restoreSellableQuantity(eq(variantId), any()))
                .thenThrow(new IllegalStateException("restore timeout")).thenReturn(null);

        service.handlePaymentEvent(event);
        assertEquals(true, order.isInventoryCompensationPending());
        assertEquals(OrderInventoryProcessingStatus.FAILED, order.getInventoryProcessingStatus());
        service.handlePaymentEvent(event);

        assertEquals(OrderInventoryProcessingStatus.RESERVED, order.getInventoryProcessingStatus());
        assertEquals(2, order.getInventoryProcessingAttempt());
        assertEquals(false, order.isInventoryCompensationPending());
        verify(orderBackorderSupport).prepare(order);
        verify(catalogClient, times(2)).restoreSellableQuantity(eq(variantId), any());
    }

    @Test
    void duplicatePaidEventRetriesWhenInventoryStatusFailed() {
        UUID orderId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.PAID);
        order.setCustomerId(UUID.randomUUID());
        order.setInventoryProcessingStatus(OrderInventoryProcessingStatus.FAILED);
        PaymentOrderEventPayload event = event("PAYMENT_SUCCEEDED", orderId);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);
        when(orderPaymentSagaService.completePaymentSaga(order, event, event.getEventId())).thenReturn(UUID.randomUUID());

        service.handlePaymentEvent(event);

        assertEquals(OrderInventoryProcessingStatus.CONSUMED, order.getInventoryProcessingStatus());
        assertEquals(OrderStatus.COMPLETED, order.getStatus());
        verify(orderPaymentSagaService).completePaymentSaga(order, event, event.getEventId());
        verify(orderOutboxPublisher).publishPaymentCompletedOrchestration(any(), any(), any());
    }

    @Test
    void duplicatePaidEventDoesNothingWhenInventoryStatusConsumed() {
        UUID orderId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.COMPLETED, PaymentStatus.PAID);
        order.setInventoryProcessingStatus(OrderInventoryProcessingStatus.CONSUMED);
        PaymentOrderEventPayload event = event("PAYMENT_SUCCEEDED", orderId);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));

        service.handlePaymentEvent(event);

        verify(orderPaymentSagaService).completePaymentSaga(order, event, event.getEventId());
        verify(orderRepository, never()).save(any(Order.class));
        verifyNoInteractions(catalogClient, inventoryClient);
    }

    @Test
    void successfulEventKeepsInvalidAmountExceptionAndStopsWriteFlow() {
        UUID orderId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        PaymentOrderEventPayload event = event("PAYMENT_SUCCEEDED", orderId);
        event.setAmountPaid(new BigDecimal("99.99"));
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));

        InvalidPaymentAmountException exception = assertThrows(
                InvalidPaymentAmountException.class,
                () -> service.handlePaymentEvent(event)
        );

        assertEquals("Số tiền thanh toán nhỏ hơn thành tiền của đơn hàng", exception.getMessage());
        verify(orderRepository, never()).save(any(Order.class));
        verifyNoInteractions(
                orderCustomerService,
                orderOutboxPublisher,
                orderPaymentSagaService,
                orderStatusHistoryWriter,
                orderResponseAssembler
        );
    }

    @Test
    void failedEventKeepsFailureFlowAndReasonOrder() {
        UUID orderId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        PaymentOrderEventPayload event = event("payment.failed", orderId);
        event.setFailureReason("Gateway declined");
        when(orderRepository.findByIdAndIsDeletedFalse(orderId)).thenReturn(Optional.of(order));
        when(orderResponseAssembler.normalizePaymentMethod("BANK")).thenReturn("BANK_TRANSFER");
        when(orderRepository.save(order)).thenReturn(order);

        service.handlePaymentEvent(event);

        assertEquals(OrderStatus.PAYMENT_FAILED, order.getStatus());
        assertEquals(PaymentStatus.FAILED, order.getPaymentStatus());
        assertEquals(BigDecimal.ZERO, order.getPaidAmount());
        assertEquals(new BigDecimal("100.00"), order.getDebtAmount());
        InOrder inOrder = inOrder(
                orderRepository,
                orderResponseAssembler,
                orderStatusHistoryWriter,
                orderPaymentSagaService,
                orderOutboxPublisher
        );
        inOrder.verify(orderRepository).findByIdAndIsDeletedFalse(orderId);
        inOrder.verify(orderResponseAssembler).normalizePaymentMethod("BANK");
        inOrder.verify(orderRepository).save(order);
        inOrder.verify(orderStatusHistoryWriter).write(
                order,
                OrderStatus.PENDING_PAYMENT,
                OrderStatus.PAYMENT_FAILED,
                "Gateway declined",
                null
        );
        inOrder.verify(orderPaymentSagaService).failPaymentSaga(order, event, "Gateway declined");
        inOrder.verify(orderOutboxPublisher).publishOrderPaymentFailedNotification(
                order,
                event,
                OrderStatus.PENDING_PAYMENT,
                OrderStatus.PAYMENT_FAILED,
                event.getSagaId(),
                "Gateway declined"
        );
        verifyNoInteractions(orderCustomerService);
    }

    @Test
    void expiredEventKeepsDefaultReasonAndFailedNotification() {
        UUID orderId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        PaymentOrderEventPayload event = event("PAYMENT_EXPIRED", orderId);
        when(orderRepository.findByIdAndIsDeletedFalse(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);

        service.handlePaymentEvent(event);

        // QR hết hạn: đơn quay về nháp để chọn lại phương thức, không mất giỏ.
        String reason = "Mã QR chuyển khoản đã hết hạn sau 15 phút, vui lòng chọn lại phương thức thanh toán";
        assertEquals(OrderStatus.DRAFT, order.getStatus());
        assertEquals(PaymentStatus.UNPAID, order.getPaymentStatus());
        verify(orderDateTimeHelper).nextDraftExpiresAt();
        verify(orderStatusHistoryWriter).write(order, OrderStatus.PENDING_PAYMENT, OrderStatus.DRAFT, reason, null);
        verify(orderPaymentSagaService).failPaymentSaga(order, event, reason);
        verify(orderOutboxPublisher).publishOrderPaymentFailedNotification(
                order,
                event,
                OrderStatus.PENDING_PAYMENT,
                OrderStatus.DRAFT,
                event.getSagaId(),
                reason
        );
        verify(orderOutboxPublisher, never()).publishOrderCancelledNotification(
                any(), any(), any(), any(), any(), any()
        );
    }

    @Test
    void cancelledEventKeepsCancelledNotificationFlow() {
        UUID orderId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        PaymentOrderEventPayload event = event("PAYMENT_CANCELLED", orderId);
        when(orderRepository.findByIdAndIsDeletedFalse(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);

        service.handlePaymentEvent(event);

        // Thu ngân huỷ phiên chuyển khoản: đơn về nháp, không huỷ đơn.
        String reason = "Thanh toán chuyển khoản đã bị huỷ, vui lòng chọn lại phương thức thanh toán";
        assertEquals(OrderStatus.DRAFT, order.getStatus());
        verify(orderStatusHistoryWriter).write(order, OrderStatus.PENDING_PAYMENT, OrderStatus.DRAFT, reason, null);
        verify(orderPaymentSagaService).failPaymentSaga(order, event, reason);
        verify(orderOutboxPublisher).publishOrderPaymentFailedNotification(
                order,
                event,
                OrderStatus.PENDING_PAYMENT,
                OrderStatus.DRAFT,
                event.getSagaId(),
                reason
        );
        verify(orderOutboxPublisher, never()).publishOrderCancelledNotification(
                any(), any(), any(), any(), any(), any()
        );
    }

    @Test
    void needReviewEventKeepsSaveHistorySagaAndNoExternalCompletionFlow() {
        UUID orderId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        PaymentOrderEventPayload event = event("PAYMENT_NEED_REVIEW", orderId);
        when(orderRepository.findByIdAndIsDeletedFalse(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);

        service.handlePaymentEvent(event);

        // Giữ đơn, gắn cờ kiểm tra tay, báo cho POS; không hoàn tất, không huỷ.
        assertEquals(OrderStatus.PENDING_PAYMENT, order.getStatus());
        assertEquals(PaymentStatus.NEED_REVIEW, order.getPaymentStatus());
        assertEquals(BigDecimal.ZERO, order.getPaidAmount());
        assertEquals(new BigDecimal("100.00"), order.getDebtAmount());
        InOrder inOrder = inOrder(orderRepository, orderStatusHistoryWriter, orderPaymentSagaService, orderOutboxPublisher);
        inOrder.verify(orderRepository).findByIdAndIsDeletedFalse(orderId);
        inOrder.verify(orderRepository).save(order);
        inOrder.verify(orderStatusHistoryWriter).write(
                order,
                OrderStatus.PENDING_PAYMENT,
                OrderStatus.PENDING_PAYMENT,
                "Thanh toán cần kiểm tra thủ công",
                null
        );
        inOrder.verify(orderPaymentSagaService).markPaymentNeedReview(
                order,
                event,
                "Thanh toán cần kiểm tra thủ công"
        );
        inOrder.verify(orderOutboxPublisher).publishOrderPaymentNeedReviewNotification(
                order, event, OrderStatus.PENDING_PAYMENT, OrderStatus.PENDING_PAYMENT, "saga-001",
                "Thanh toán cần kiểm tra thủ công");
        verifyNoInteractions(orderCustomerService, inventoryClient);
    }

    @Test
    void needReviewEventWithReasonKeepsReasonInHistoryAndSaga() {
        UUID orderId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        PaymentOrderEventPayload event = event("PAYMENT_NEED_REVIEW", orderId);
        event.setFailureReason("Manual review");
        when(orderRepository.findByIdAndIsDeletedFalse(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);

        service.handlePaymentEvent(event);

        verify(orderStatusHistoryWriter).write(order, OrderStatus.PENDING_PAYMENT, OrderStatus.PENDING_PAYMENT, "Manual review", null);
        verify(orderPaymentSagaService).markPaymentNeedReview(order, event, "Manual review");
    }

    @Test
    void waitingEventKeepsSaveHistoryAndSagaOrder() {
        UUID orderId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PAYMENT_FAILED, PaymentStatus.FAILED);
        order.setPaymentMethod("CASH");
        PaymentOrderEventPayload event = event("payment.waiting-payment", orderId);
        when(orderRepository.findByIdAndIsDeletedFalse(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);

        service.handlePaymentEvent(event);

        assertEquals(OrderStatus.PENDING_PAYMENT, order.getStatus());
        assertEquals(PaymentStatus.WAITING_PAYMENT, order.getPaymentStatus());
        assertEquals("CASH", order.getPaymentMethod());
        InOrder inOrder = inOrder(orderRepository, orderStatusHistoryWriter, orderPaymentSagaService);
        inOrder.verify(orderRepository).findByIdAndIsDeletedFalse(orderId);
        inOrder.verify(orderRepository).save(order);
        inOrder.verify(orderStatusHistoryWriter).write(
                order,
                OrderStatus.PAYMENT_FAILED,
                OrderStatus.PENDING_PAYMENT,
                "Đang chờ thanh toán",
                null
        );
        inOrder.verify(orderPaymentSagaService).markPaymentWaiting(
                order,
                event,
                "Đang chờ payment event thành công"
        );
        verifyNoInteractions(orderCustomerService, orderOutboxPublisher);
    }

    @Test
    void paymentEventEntryPointsKeepTransactionalBoundariesOnDedicatedService() throws NoSuchMethodException {
        Method eventMethod = OrderPaymentEventServiceImpl.class.getMethod(
                "handlePaymentEvent",
                PaymentOrderEventPayload.class
        );
        Method succeededMethod = OrderPaymentEventServiceImpl.class.getMethod(
                "handlePaymentSucceeded",
                PaymentOrderEventPayload.class
        );
        Transactional eventTransactional = eventMethod.getAnnotation(Transactional.class);
        Transactional succeededTransactional = succeededMethod.getAnnotation(Transactional.class);

        assertNotNull(eventTransactional);
        assertFalse(eventTransactional.readOnly());
        assertEquals(Propagation.REQUIRED, eventTransactional.propagation());
        assertNotNull(succeededTransactional);
        assertFalse(succeededTransactional.readOnly());
        assertEquals(Propagation.REQUIRED, succeededTransactional.propagation());
        assertEquals(0, succeededTransactional.rollbackFor().length);
        assertEquals(0, succeededTransactional.noRollbackFor().length);
    }

    @Test
    void dedicatedPaymentEventServiceDoesNotDependOnOrderFacade() {
        for (Field field : OrderPaymentEventServiceImpl.class.getDeclaredFields()) {
            assertFalse(OrderService.class.isAssignableFrom(field.getType()));
            assertFalse(OrderServiceImpl.class.isAssignableFrom(field.getType()));
        }
    }

    @Test
    void bankTransferPaymentOfBackorderWaitsForStock() {
        UUID orderId = UUID.randomUUID();
        UUID sagaId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        order.setBackorder(true);
        PaymentOrderEventPayload event = event("payment.succeeded", orderId);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderBackorderSupport.isAwaitingStock(order)).thenReturn(true);
        when(orderRepository.save(order)).thenReturn(order);
        when(orderPaymentSagaService.completePaymentSaga(order, event, event.getEventId())).thenReturn(sagaId);

        service.handlePaymentSucceeded(event);

        assertEquals(OrderStatus.PAYMENT_CONFIRMED, order.getStatus());
        assertEquals(PaymentStatus.PAID, order.getPaymentStatus());
        assertEquals(0, order.getDebtAmount().signum());
        verify(orderBackorderSupport).enterWaitingStock(order);
        verify(inventoryClient, org.mockito.Mockito.never()).fulfillSale(any());
        verify(orderOutboxPublisher, org.mockito.Mockito.never()).publishPaymentCompletedOrchestration(any(), any(), any());
    }

    @Test
    void depositTransferPutsTheBackorderIntoWaitingWithTheRestAsDebt() {
        UUID orderId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        order.setBackorder(true);
        PaymentOrderEventPayload event = event("PAYMENT_SUCCEEDED", orderId);
        event.setPaymentStatus("PARTIALLY_PAID");
        event.setAmountPaid(new BigDecimal("30.00"));
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderBackorderSupport.isAwaitingStock(order)).thenReturn(true);
        when(orderRepository.save(order)).thenReturn(order);

        service.handlePaymentSucceeded(event);

        assertEquals(PaymentStatus.PARTIALLY_PAID, order.getPaymentStatus());
        assertEquals(OrderStatus.PAYMENT_CONFIRMED, order.getStatus());
        assertEquals(new BigDecimal("30.00"), order.getDepositAmount());
        assertEquals(new BigDecimal("70.00"), order.getDebtAmount());
        verify(orderBackorderSupport).enterWaitingStock(order);
        verify(inventoryClient, never()).fulfillSale(any());
    }

    @Test
    void remainderTransferCompletesTheBackorderAndDeductsStock() {
        UUID orderId = UUID.randomUUID();
        UUID variantId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PAYMENT_CONFIRMED, PaymentStatus.WAITING_REMAINING);
        order.setBackorder(true);
        order.setOrderType("POS");
        order.setPaidAmount(new BigDecimal("30.00"));
        order.setDebtAmount(new BigDecimal("70.00"));
        order.setInventoryProcessingStatus(OrderInventoryProcessingStatus.WAITING_STOCK);
        OrderItem item = new OrderItem();
        item.setProductVariantId(variantId);
        item.setQuantity(BigDecimal.ONE);
        order.addItem(item);
        PaymentOrderEventPayload event = event("PAYMENT_SUCCEEDED", orderId);
        event.setPaymentStatus("PAID");
        event.setAmountPaid(new BigDecimal("70.00"));
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);
        when(orderPaymentSagaService.completePaymentSaga(order, event, event.getEventId())).thenReturn(UUID.randomUUID());
        when(inventoryClient.fulfillSale(any())).thenReturn(new InventoryClient.FulfillSaleResponse(
                orderId, false, null, List.of()));

        service.handlePaymentSucceeded(event);

        assertEquals(PaymentStatus.PAID, order.getPaymentStatus());
        assertEquals(OrderStatus.COMPLETED, order.getStatus());
        assertEquals(0, order.getDebtAmount().signum());
        verify(inventoryClient).fulfillSale(any());
        verify(orderOutboxPublisher).publishPaymentCompletedOrchestration(any(), any(), any());
    }

    @Test
    void remainderTransferWithoutStockStaysWaitingButFullyPaid() {
        UUID orderId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PAYMENT_CONFIRMED, PaymentStatus.WAITING_REMAINING);
        order.setBackorder(true);
        order.setOrderType("POS");
        order.setPaidAmount(new BigDecimal("30.00"));
        order.setDebtAmount(new BigDecimal("70.00"));
        OrderItem item = new OrderItem();
        item.setProductVariantId(UUID.randomUUID());
        item.setQuantity(BigDecimal.ONE);
        order.addItem(item);
        PaymentOrderEventPayload event = event("PAYMENT_SUCCEEDED", orderId);
        event.setAmountPaid(new BigDecimal("70.00"));
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);
        when(inventoryClient.fulfillSale(any())).thenThrow(new RuntimeException("Không đủ hàng"));

        service.handlePaymentSucceeded(event);

        assertEquals(PaymentStatus.PAID, order.getPaymentStatus());
        assertEquals(OrderStatus.PAYMENT_CONFIRMED, order.getStatus());
        assertEquals(OrderInventoryProcessingStatus.WAITING_STOCK, order.getInventoryProcessingStatus());
        verify(orderOutboxPublisher, never()).publishPaymentCompletedOrchestration(any(), any(), any());
    }

    @Test
    void expiredRemainderQrKeepsTheDeposit() {
        UUID orderId = UUID.randomUUID();
        Order order = order(orderId, OrderStatus.PAYMENT_CONFIRMED, PaymentStatus.WAITING_REMAINING);
        order.setPaidAmount(new BigDecimal("30.00"));
        order.setDebtAmount(new BigDecimal("70.00"));
        when(orderRepository.findByIdAndIsDeletedFalse(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);

        service.handlePaymentEvent(event("PAYMENT_EXPIRED", orderId));

        assertEquals(PaymentStatus.PARTIALLY_PAID, order.getPaymentStatus());
        assertEquals(OrderStatus.PAYMENT_CONFIRMED, order.getStatus());
        assertEquals(new BigDecimal("30.00"), order.getPaidAmount());
    }

    @ParameterizedTest
    @ValueSource(strings = {"PAYMENT_FAILED", "payment.failed", "failed", "PAYMENT_EXPIRED", "expired", "PAYMENT_CANCELLED",
            "PAYMENT_CANCELED", "cancelled", "canceled", "PAYMENT_NEED_REVIEW", "need-review", "PAYMENT_WAITING_PAYMENT",
            "payment.waiting", "WAITING"})
    void lateNonSuccessPaymentEventsCannotDowngradePaidOrder(String type) {
        UUID id = UUID.randomUUID();
        Order order = order(id, OrderStatus.COMPLETED, PaymentStatus.PAID);
        order.setPaidAmount(new BigDecimal("100.00"));
        order.setDebtAmount(BigDecimal.ZERO);
        when(orderRepository.findByIdAndIsDeletedFalse(id)).thenReturn(Optional.of(order));
        service.handlePaymentEvent(event(type, id));
        assertEquals(OrderStatus.COMPLETED, order.getStatus());
        assertEquals(PaymentStatus.PAID, order.getPaymentStatus());
        assertEquals(new BigDecimal("100.00"), order.getPaidAmount());
        assertEquals(BigDecimal.ZERO, order.getDebtAmount());
        verify(orderRepository, never()).save(any());
        verifyNoInteractions(inventoryClient, catalogClient, orderCustomerService, orderStatusHistoryWriter, orderPaymentSagaService, orderOutboxPublisher);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "UNRELATED_EVENT"})
    void missingOrUnknownEventTypeCannotStartPaymentMutation(String type) {
        service.handlePaymentEvent(event(type, UUID.randomUUID()));
        verifyNoInteractions(orderRepository, inventoryClient, catalogClient, orderPaymentSagaService, orderOutboxPublisher);
    }

    @Test
    void missingOrMalformedOrderIdentityCannotStartPaymentMutation() {
        service.handlePaymentEvent(null);
        PaymentOrderEventPayload event = new PaymentOrderEventPayload();
        event.setEventType("PAYMENT_SUCCEEDED");
        service.handlePaymentEvent(event);
        event.setOrderId(" ");
        service.handlePaymentEvent(event);
        event.setOrderId("not-a-uuid");
        assertThrows(IllegalArgumentException.class, () -> service.handlePaymentEvent(event));
        verifyNoInteractions(orderRepository, inventoryClient, catalogClient, orderPaymentSagaService, orderOutboxPublisher);
    }

    @Test
    void expiredOrderReceivingLateMoneyRequiresReviewWithoutConsumingInventory() {
        UUID id = UUID.randomUUID();
        Order order = order(id, OrderStatus.EXPIRED, PaymentStatus.FAILED);
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(id)).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);
        PaymentOrderEventPayload event = event("PAYMENT_SUCCEEDED", id);
        service.handlePaymentEvent(event);
        assertEquals(OrderStatus.EXPIRED, order.getStatus());
        assertEquals(PaymentStatus.NEED_REVIEW, order.getPaymentStatus());
        verify(orderPaymentSagaService).markPaymentNeedReview(eq(order), eq(event), argThat(reason -> reason.contains("hết hạn")));
        verifyNoInteractions(inventoryClient, catalogClient, orderCustomerService);
    }

    @Test
    void endedPaymentSessionCannotResetOrderAlreadyUnderManualReview() {
        UUID id = UUID.randomUUID();
        Order order = order(id, OrderStatus.PENDING_PAYMENT, PaymentStatus.NEED_REVIEW);
        when(orderRepository.findByIdAndIsDeletedFalse(id)).thenReturn(Optional.of(order));
        service.handlePaymentEvent(event("PAYMENT_EXPIRED", id));
        assertEquals(PaymentStatus.NEED_REVIEW, order.getPaymentStatus());
        assertEquals(OrderStatus.PENDING_PAYMENT, order.getStatus());
        order.setStatus(OrderStatus.CANCELLED);
        order.setPaymentStatus(PaymentStatus.FAILED);
        service.handlePaymentEvent(event("PAYMENT_CANCELLED", id));
        assertEquals(OrderStatus.CANCELLED, order.getStatus());
        verify(orderRepository, never()).save(any());
        verifyNoInteractions(orderDateTimeHelper, orderPaymentSagaService, orderOutboxPublisher);
    }

    @Test
    void retryBatchSkipsMissingAndConsumedOrdersContinuesAfterFailureAndCountsOnlyCompletedRetries() {
        Order missing = order(UUID.randomUUID(), OrderStatus.PAYMENT_CONFIRMED, PaymentStatus.PAID);
        Order broken = order(UUID.randomUUID(), OrderStatus.PAYMENT_CONFIRMED, PaymentStatus.PAID);
        Order consumed = order(UUID.randomUUID(), OrderStatus.COMPLETED, PaymentStatus.PAID);
        consumed.setInventoryProcessingStatus(OrderInventoryProcessingStatus.CONSUMED);
        Order successful = order(UUID.randomUUID(), OrderStatus.PAYMENT_CONFIRMED, PaymentStatus.PAID);
        successful.setInventoryProcessingStatus(OrderInventoryProcessingStatus.FAILED);
        successful.setInventoryCompensationPending(true);
        Order blocked = order(UUID.randomUUID(), OrderStatus.PAYMENT_CONFIRMED, PaymentStatus.PAID);
        blocked.setInventoryProcessingStatus(OrderInventoryProcessingStatus.FAILED);
        blocked.setInventoryCompensationPending(true);
        when(orderRepository.findPaidOrdersWithFailedInventory()).thenReturn(List.of(missing, broken, consumed, successful, blocked));
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(missing.getId())).thenReturn(Optional.empty());
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(broken.getId())).thenThrow(new IllegalStateException("lock failed"));
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(consumed.getId())).thenReturn(Optional.of(consumed));
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(successful.getId())).thenReturn(Optional.of(successful));
        when(orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(blocked.getId())).thenReturn(Optional.of(blocked));
        when(orderRepository.save(any())).thenAnswer(call -> call.getArgument(0));
        when(inventoryClient.releaseMaterials(new InventoryClient.ReleaseInventoryReservationOrderRequest(successful.getId())))
                .thenReturn(List.of(new InventoryClient.MaterialReservationResponse("CONFIRMED")));
        when(inventoryClient.releaseMaterials(new InventoryClient.ReleaseInventoryReservationOrderRequest(blocked.getId())))
                .thenThrow(new IllegalStateException("inventory unavailable"));
        when(orderPaymentSagaService.completePaymentSaga(successful, null, "inventory-retry")).thenReturn(UUID.randomUUID());
        assertEquals(1, service.retryFailedInventory());
        assertEquals(OrderStatus.COMPLETED, successful.getStatus());
        assertEquals(OrderInventoryProcessingStatus.CONSUMED, successful.getInventoryProcessingStatus());
        assertFalse(successful.isInventoryCompensationPending());
        assertEquals(OrderStatus.PAYMENT_CONFIRMED, blocked.getStatus());
        assertEquals(PaymentStatus.PAID, blocked.getPaymentStatus());
        assertTrue(blocked.getInventoryFailureReason().startsWith("Compensation pending:"));
        verify(inventoryClient, never()).fulfillSale(any());
        verify(catalogClient, never()).restoreSellableQuantity(any(), any());
        verify(orderRepository, never()).save(consumed);
        verify(orderPaymentSagaService, never()).completePaymentSaga(eq(blocked), any(), any());
    }

    @Test
    void inventoryMethodDoesNothingForAbsentOrAlreadyTerminalInventoryState() {
        service.processPaidOrderInventory(null, null, true);
        Order order = order(UUID.randomUUID(), OrderStatus.COMPLETED, PaymentStatus.PAID);
        order.setInventoryProcessingStatus(OrderInventoryProcessingStatus.CONSUMED);
        service.processPaidOrderInventory(order, null, true);
        assertEquals(OrderInventoryProcessingStatus.CONSUMED, order.getInventoryProcessingStatus());
        verifyNoInteractions(inventoryClient, catalogClient);
    }

    @Test
    void optionalProductionAlertFailureCannotTurnSuccessfulImmediateSaleIntoFailedPayment() {
        Order order = order(UUID.randomUUID(), OrderStatus.PAYMENT_CONFIRMED, PaymentStatus.PAID);
        UUID variantId = UUID.randomUUID();
        order.addItem(OrderItem.builder().productVariantId(variantId).quantity(BigDecimal.ONE).build());
        when(inventoryClient.fulfillSale(any())).thenReturn(new InventoryClient.FulfillSaleResponse(order.getId(), false, null,
                List.of(new InventoryClient.FulfillSaleLineResult(variantId, BigDecimal.ONE, BigDecimal.ZERO, null, null))));
        service.processPaidOrderInventory(order, null, true);
        assertEquals(OrderInventoryProcessingStatus.CONSUMED, order.getInventoryProcessingStatus());
        assertEquals(PaymentStatus.PAID, order.getPaymentStatus());
        assertNull(order.getInventoryFailureReason());
        verify(inventoryClient, never()).createProductionRequiredAlert(any());
    }

    private Order order(UUID orderId, OrderStatus status, PaymentStatus paymentStatus) {
        Order order = Order.builder()
                .status(status)
                .paymentStatus(paymentStatus)
                .inventoryProcessingStatus(OrderInventoryProcessingStatus.NOT_STARTED)
                .finalAmount(new BigDecimal("100.00"))
                .paidAmount(BigDecimal.ZERO)
                .debtAmount(new BigDecimal("100.00"))
                .build();
        order.setId(orderId);
        return order;
    }

    private PaymentOrderEventPayload event(String eventType, UUID orderId) {
        PaymentOrderEventPayload event = new PaymentOrderEventPayload();
        event.setEventId("event-001");
        event.setEventKey("event-key-001");
        event.setEventType(eventType);
        event.setSagaId("saga-001");
        event.setOrderId(orderId.toString());
        event.setPaymentId("payment-001");
        event.setPaymentCode("PAY-001");
        event.setPaymentMethod("BANK");
        event.setAmountPaid(new BigDecimal("100.00"));
        return event;
    }
}
