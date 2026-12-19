package org.hvtra.orderservice.service;


import org.hvtra.orderservice.dto.request.CreateOrderRequest;
import org.hvtra.orderservice.dto.request.AddDraftOrderItemRequest;
import org.hvtra.orderservice.dto.request.CheckoutDraftOrderRequest;
import org.hvtra.orderservice.dto.request.CollectOrderPaymentRequest;
import org.hvtra.orderservice.dto.request.MarkOrderPaidRequest;
import org.hvtra.orderservice.dto.request.CancelOrderRequest;
import org.hvtra.orderservice.dto.request.UpdateDraftOrderItemQuantityRequest;
import org.hvtra.orderservice.dto.request.UpdateOrderStatusRequest;
import org.hvtra.orderservice.dto.event.PaymentOrderEventPayload;
import org.hvtra.orderservice.dto.response.OrderLookupResponse;
import org.hvtra.orderservice.dto.response.OrderPaymentInfoResponse;
import org.hvtra.orderservice.dto.response.OrderResponse;
import org.hvtra.orderservice.dto.response.OrderReturnEligibilityStatsResponse;
import org.hvtra.orderservice.dto.response.OrderStatsResponse;
import org.hvtra.orderservice.dto.response.OrderSummaryResponse;
import org.hvtra.orderservice.dto.response.TodaySalesItemResponse;
import org.hvtra.orderservice.dto.response.TodaySalesSummaryResponse;
import org.hvtra.orderservice.domain.enums.OrderReturnEligibility;
import org.hvtra.orderservice.domain.enums.OrderStatus;
import org.hvtra.orderservice.domain.enums.PaymentStatus;
import org.springframework.data.domain.Page;

import java.time.LocalDate;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public interface OrderService {
    OrderResponse createOrder(CreateOrderRequest request);

    /**
     * Tạo đơn với giá chốt đã thoả thuận (đơn từ báo giá Đặt hàng từ xa). Chỉ gọi nội bộ, không mở qua API:
     * agreedUnitPrices phải có đúng một giá cho mỗi dòng, theo thứ tự request.getItems().
     */
    OrderResponse createOrderWithAgreedPrices(CreateOrderRequest request, List<BigDecimal> agreedUnitPrices);

    /**
     * Thu tiền sau cho đơn giao hàng đang chờ thanh toán mà chưa có phiên thanh toán nào (khách trả sau).
     * Dùng cùng quy tắc với lúc tạo đơn: thiếu hàng thì thành đơn chờ hàng và được cọc, đủ hàng thì thu đủ.
     */
    OrderResponse collectPendingPayment(UUID orderId, CollectOrderPaymentRequest request);
    OrderResponse getOrderById(UUID orderId);
    List<OrderLookupResponse> getOrderLookups(List<UUID> orderIds);
    OrderPaymentInfoResponse getPaymentInfo(UUID orderId);
    OrderResponse markOrderPaid(UUID orderId, MarkOrderPaidRequest request);
    OrderResponse cancelPosPayment(UUID orderId);
    Page<OrderSummaryResponse> getOrders(
            String keyword,
            OrderStatus status,
            PaymentStatus paymentStatus,
            String orderType,
            LocalDate fromDate,
            LocalDate toDate,
            OrderReturnEligibility returnEligibility,
            String sort,
            int page,
            int size
    );
    /** Lịch sử mua hàng của một khách: các đơn đã chốt (bỏ đơn nháp), mới nhất trước. */
    Page<OrderSummaryResponse> getOrdersByCustomer(UUID customerId, int page, int size);
    Page<TodaySalesItemResponse> getTodaySales(
            OrderStatus status,
            PaymentStatus paymentStatus,
            String paymentMethod,
            int page,
            int size
    );
    TodaySalesSummaryResponse getTodaySalesSummary();
    OrderReturnEligibilityStatsResponse getOrderReturnEligibilityStats(String keyword);
    OrderStatsResponse getOrderStats(LocalDate fromDate, LocalDate toDate);
    OrderResponse updateOrderStatus(UUID orderId, UpdateOrderStatusRequest request);
    OrderResponse cancelOrder(UUID orderId, CancelOrderRequest request);
    OrderResponse addDraftItem(AddDraftOrderItemRequest request);
    OrderResponse updateDraftItemQuantity(UUID orderId, UUID itemId, UpdateDraftOrderItemQuantityRequest request);
    OrderResponse removeDraftItem(UUID orderId, UUID itemId);
    OrderResponse cancelDraftOrder(UUID orderId);
    OrderResponse checkoutDraftOrder(UUID orderId, CheckoutDraftOrderRequest request);
    void handlePaymentEvent(PaymentOrderEventPayload event);
    void handlePaymentSucceeded(PaymentOrderEventPayload event);
}
