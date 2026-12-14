package org.hvtra.orderservice.service;

import org.hvtra.orderservice.dto.request.FulfillBackorderRequest;
import org.hvtra.orderservice.dto.response.BackorderAvailabilityResponse;
import org.hvtra.orderservice.dto.response.OrderResponse;
import org.hvtra.orderservice.dto.response.PaymentResponse;
import org.springframework.data.domain.Page;

import java.util.UUID;

/** Đơn chờ hàng: đã thu tiền (đủ hoặc cọc) nhưng giao hàng và trừ tồn sau khi có hàng. */
public interface OrderBackorderService {

    Page<OrderResponse> getWaitingOrders(String keyword, int page, int size);

    BackorderAvailabilityResponse checkAvailability(UUID orderId);

    OrderResponse fulfill(UUID orderId, FulfillBackorderRequest request);

    /**
     * Thu phần còn lại của đơn đã cọc bằng chuyển khoản: kiểm tra đã đủ hàng rồi tạo QR SePay đúng số còn lại.
     * Tiền về thì đơn tự trừ kho và hoàn tất (qua event thanh toán).
     */
    PaymentResponse requestRemainderTransfer(UUID orderId, UUID changedBy);

    /** Huỷ QR thu phần còn lại đang mở; đơn vẫn giữ tiền cọc. */
    OrderResponse cancelRemainderTransfer(UUID orderId, UUID changedBy);
}
