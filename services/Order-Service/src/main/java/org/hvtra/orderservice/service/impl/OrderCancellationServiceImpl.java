package org.hvtra.orderservice.service.impl;

import lombok.extern.slf4j.Slf4j;
import org.hvtra.orderservice.client.PaymentClient;
import org.hvtra.orderservice.domain.entity.Order;
import org.hvtra.orderservice.domain.enums.OrderStatus;
import org.hvtra.orderservice.domain.enums.PaymentStatus;
import org.hvtra.orderservice.dto.request.CancelOrderRequest;
import org.hvtra.orderservice.dto.response.OrderResponse;
import org.hvtra.orderservice.exception.OrderNotFoundException;
import org.hvtra.orderservice.repository.OrderRepository;
import org.hvtra.orderservice.service.OrderCancellationService;
import org.hvtra.orderservice.service.OrderInventoryReservationService;
import org.hvtra.orderservice.service.support.OrderBackorderSupport;
import org.hvtra.orderservice.service.support.OrderResponseAssembler;
import org.hvtra.orderservice.service.support.OrderStatusHistoryWriter;
import org.hvtra.orderservice.service.validator.OrderValidator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@Slf4j
public class OrderCancellationServiceImpl implements OrderCancellationService {

    private final OrderRepository orderRepository;
    private final OrderValidator orderValidator;
    private final OrderStatusHistoryWriter orderStatusHistoryWriter;
    private final OrderResponseAssembler orderResponseAssembler;
    private final PaymentClient paymentClient;
    private final OrderInventoryReservationService inventoryReservationService;
    private final OrderBackorderSupport orderBackorderSupport;

    public OrderCancellationServiceImpl(
            OrderRepository orderRepository,
            OrderValidator orderValidator,
            OrderStatusHistoryWriter orderStatusHistoryWriter,
            OrderResponseAssembler orderResponseAssembler,
            PaymentClient paymentClient,
            OrderInventoryReservationService inventoryReservationService) {
        this(orderRepository, orderValidator, orderStatusHistoryWriter, orderResponseAssembler,
                paymentClient, inventoryReservationService, null);
    }

    @Autowired
    public OrderCancellationServiceImpl(
            OrderRepository orderRepository,
            OrderValidator orderValidator,
            OrderStatusHistoryWriter orderStatusHistoryWriter,
            OrderResponseAssembler orderResponseAssembler,
            PaymentClient paymentClient,
            OrderInventoryReservationService inventoryReservationService,
            OrderBackorderSupport orderBackorderSupport) {
        this.orderRepository = orderRepository;
        this.orderValidator = orderValidator;
        this.orderStatusHistoryWriter = orderStatusHistoryWriter;
        this.orderResponseAssembler = orderResponseAssembler;
        this.paymentClient = paymentClient;
        this.inventoryReservationService = inventoryReservationService;
        this.orderBackorderSupport = orderBackorderSupport;
    }

    @Override
    @Transactional
    public OrderResponse cancelOrder(UUID orderId, CancelOrderRequest request) {
        Order order = getExistingOrder(orderId);
        orderValidator.validateCancellation(order);

        if (orderBackorderSupport != null && orderBackorderSupport.hasBundle(order)) {
            // Hủy yêu cầu đóng gói chưa đóng và nhả nguyên liệu theo packingId; nếu đã PACKED sẽ chặn hủy.
            orderBackorderSupport.cancelBundlePacking(order, request == null ? null : request.getReason());
        }

        // A cancellation must remain retryable if releasing stock fails. Do not report CANCELLED
        // or close the payment session until Inventory has acknowledged the idempotent release.
        inventoryReservationService.releaseOrderReservation(order.getId());

        OrderStatus oldStatus = order.getStatus();
        if (order.getPaymentStatus() == PaymentStatus.WAITING_PAYMENT) {
            // Đóng phiên chuyển khoản để tiền về sau đó bị gắn cờ kiểm tra thay vì tự hoàn tất đơn đã huỷ.
            try {
                paymentClient.cancelPendingPayment(order.getId());
            } catch (RuntimeException exception) {
                log.warn("Không đóng được phiên thanh toán của đơn {} khi huỷ: {}",
                        order.getOrderCode(), exception.getMessage());
            }
            order.setPaymentStatus(PaymentStatus.FAILED);
        }
        order.setStatus(OrderStatus.CANCELLED);
        Order savedOrder = orderRepository.save(order);
        orderStatusHistoryWriter.write(
                savedOrder,
                oldStatus,
                OrderStatus.CANCELLED,
                request == null ? null : request.getReason(),
                null);
        return orderResponseAssembler.toResponse(savedOrder);
    }

    private Order getExistingOrder(UUID orderId) {
        return orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)
                .orElseThrow(() -> new OrderNotFoundException("Không tìm thấy đơn hàng: " + orderId));
    }
}
