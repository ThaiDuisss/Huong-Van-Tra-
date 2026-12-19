package org.hvtra.orderservice.service.impl;

import lombok.RequiredArgsConstructor;
import org.hvtra.orderservice.domain.entity.Order;
import org.hvtra.orderservice.client.CatalogClient;
import org.hvtra.orderservice.client.InventoryClient;
import org.hvtra.orderservice.domain.enums.OrderInventoryProcessingStatus;
import org.hvtra.orderservice.domain.enums.PaymentStatus;
import org.hvtra.orderservice.domain.enums.OrderStatus;
import org.hvtra.orderservice.dto.request.UpdateOrderStatusRequest;
import org.hvtra.orderservice.dto.response.OrderResponse;
import org.hvtra.orderservice.exception.InvalidOrderStatusException;
import org.hvtra.orderservice.exception.OrderNotFoundException;
import org.hvtra.orderservice.repository.OrderRepository;
import org.hvtra.orderservice.outbox.service.OrderOutboxPublisher;
import org.hvtra.orderservice.service.OrderPaymentEventService;
import org.hvtra.orderservice.service.OrderStatusManagementService;
import org.hvtra.orderservice.service.support.OrderBackorderSupport;
import org.hvtra.orderservice.service.support.OrderResponseAssembler;
import org.hvtra.orderservice.service.support.OrderStatusHistoryWriter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.time.Instant;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class OrderStatusManagementServiceImpl implements OrderStatusManagementService {

    private final OrderRepository orderRepository;
    private final OrderStatusHistoryWriter orderStatusHistoryWriter;
    private final OrderResponseAssembler orderResponseAssembler;
    private final CatalogClient catalogClient;
    private final InventoryClient inventoryClient;
    private final OrderBackorderSupport orderBackorderSupport;
    private final OrderOutboxPublisher orderOutboxPublisher;
    private final OrderPaymentEventService orderPaymentEventService;

    @Override
    @Transactional
    public OrderResponse updateOrderStatus(UUID orderId, UpdateOrderStatusRequest request) {
        Order order = getExistingOrder(orderId);
        if ((request.getStatus() == OrderStatus.COMPLETED || request.getStatus() == OrderStatus.CANCELLED)
                && order.isFulfillmentRequired() && order.getPaymentStatus() == PaymentStatus.PAID) {
            order = orderRepository.findByIdAndIsDeletedFalseWithItemsForUpdate(orderId)
                    .orElseThrow(() -> new OrderNotFoundException("Không tìm thấy đơn hàng: " + orderId));
        }
        OrderStatus oldStatus = order.getStatus();

        if (oldStatus == request.getStatus()) {
            return orderResponseAssembler.toResponse(order);
        }

        if (order.isBackorder()
                && order.getInventoryProcessingStatus() == OrderInventoryProcessingStatus.WAITING_STOCK) {
            throw new InvalidOrderStatusException(
                    "Đơn đang chờ hàng. Vui lòng dùng chức năng giao hàng ở màn hình Đơn chờ hàng để hoàn tất đơn.");
        }

        if (orderBackorderSupport.hasBundle(order)) {
            if (request.getStatus() == OrderStatus.COMPLETED) {
                orderBackorderSupport.refreshBundles(order);
                orderBackorderSupport.requireBundlesPacked(order);
            } else if (request.getStatus() == OrderStatus.CANCELLED) {
                orderBackorderSupport.cancelBundlePacking(order, request.getNote());
            }
        }

        if (order.isFulfillmentRequired() && order.getPaymentStatus() == PaymentStatus.PAID) {
            if (request.getStatus() == OrderStatus.COMPLETED) {
                if (order.getInventoryProcessingStatus() != OrderInventoryProcessingStatus.RESERVED) {
                    throw new InvalidOrderStatusException(
                            "Đơn chưa xử lý kho xong (chưa giữ được hàng) nên chưa hoàn tất được. Vui lòng thử lại sau");
                }
                releaseLegacyReservation(order, "ORDER_COMPLETE_LEGACY");
                // Giao hàng: nhả thành phẩm đã giữ cho đơn rồi trừ thành phẩm (cùng luồng bán tại quầy / giao đơn chờ hàng).
                order.setInventoryProcessingStatus(OrderInventoryProcessingStatus.NOT_STARTED);
                orderPaymentEventService.processPaidOrderInventory(order, null, true);
                if (order.getInventoryProcessingStatus() != OrderInventoryProcessingStatus.CONSUMED) {
                    throw new InvalidOrderStatusException(
                            "Không trừ được tồn kho khi hoàn tất đơn: " + order.getInventoryFailureReason());
                }
            } else if (request.getStatus() == OrderStatus.CANCELLED) {
                if (order.getInventoryProcessingStatus() == OrderInventoryProcessingStatus.CONSUMED) {
                    throw new IllegalStateException("Consumed online order cannot be cancelled");
                }
                if (order.getInventoryProcessingStatus() == OrderInventoryProcessingStatus.FAILED
                        && order.getSellableCompensatedAt() == null) {
                    throw new IllegalStateException("Inventory compensation is pending; retry processing before cancellation");
                }
                if (order.getInventoryProcessingStatus() == OrderInventoryProcessingStatus.RESERVED) {
                    inventoryClient.releaseOrder(InventoryClient.ReleaseInventoryReservationOrderRequest.builder()
                            .orderId(orderId)
                            .build());
                    if (releaseLegacyReservation(order, "ORDER_CANCEL")) {
                        order.setSellableCompensatedAt(Instant.now());
                    }
                    order.setInventoryProcessingStatus(OrderInventoryProcessingStatus.RELEASED);
                } else if (order.getInventoryProcessingStatus() == OrderInventoryProcessingStatus.FAILED) {
                    order.setInventoryProcessingStatus(OrderInventoryProcessingStatus.RELEASED);
                }
            }
        }

        order.setStatus(request.getStatus());
        Order savedOrder = orderRepository.save(order);
        orderStatusHistoryWriter.write(savedOrder, oldStatus, request.getStatus(), request.getNote(), null);
        if (request.getStatus() == OrderStatus.COMPLETED && savedOrder.getPaymentStatus() == PaymentStatus.PAID) {
            orderOutboxPublisher.publishOrderCompleted(savedOrder, null, null);
        }

        return orderResponseAssembler.toResponse(savedOrder);
    }

    /**
     * Đơn giữ hàng theo mô hình cũ (trước khi đơn giao hàng giữ thành phẩm): đã trừ sellable_quantity của Catalog
     * và giữ nguyên liệu theo BOM. Trả lại cả hai. Mô hình mới không giữ nguyên liệu theo mã đơn trước khi giao,
     * nên không có gì để nhả thì không làm gì.
     *
     * @return true nếu đơn thuộc mô hình cũ
     */
    private boolean releaseLegacyReservation(Order order, String reason) {
        var released = inventoryClient.releaseMaterials(
                new InventoryClient.ReleaseInventoryReservationOrderRequest(order.getId()));
        if (released == null || released.isEmpty()) {
            return false;
        }
        if (released.stream().anyMatch(item -> "CONFIRMED".equals(item.status()))) {
            throw new InvalidOrderStatusException("Nguyên liệu giữ cho đơn đã bị trừ, không xử lý lại được");
        }
        restoreSellable(order, reason);
        return true;
    }

    private void restoreSellable(Order order, String reason) {
        Map<UUID, BigDecimal> quantities = new LinkedHashMap<>();
        order.getItems().stream()
                .filter(item -> !item.isCustomBundle())
                .forEach(item -> quantities.merge(item.getProductVariantId(), item.getQuantity(), BigDecimal::add));
        quantities.forEach((variantId, quantity) -> catalogClient.restoreSellableQuantity(variantId,
                new CatalogClient.SellableQuantityAdjustmentRequest(quantity, null, reason,
                        reason + ":" + order.getId())));
    }

    private Order getExistingOrder(UUID orderId) {
        return orderRepository.findByIdAndIsDeletedFalse(orderId)
                .orElseThrow(() -> new OrderNotFoundException("Không tìm thấy đơn hàng: " + orderId));
    }
}
