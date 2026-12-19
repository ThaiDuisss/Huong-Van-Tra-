package org.hvtra.orderservice.outbox.polling;

import org.hvtra.orderservice.outbox.event.OrderEventType;

import java.time.Instant;

public record PollingOrderEvent(
        String outboxId,
        String claimToken,
        int attempts,
        String eventId,
        String eventType,
        int eventVersion,
        String aggregateType,
        String aggregateId,
        String key,
        String businessKey,
        String topic,
        String source,
        String payload,
        Instant occurredAt,
        String sagaId,
        String correlationId,
        String causationId
) {
    public static boolean supports(String eventType, String topic) {
        return (OrderEventType.ORDER_COMPLETED.equals(eventType) && "order.completed".equals(topic))
                || (OrderEventType.RETURN_COMPLETED.equals(eventType) && "notification.return.completed".equals(topic))
                || supportsRefundSideEffect(eventType, topic)
                || supportsReturnLifecycleNotification(eventType, topic)
                || supportsPaymentNotification(eventType, topic)
                || supportsPromotionUsageCommit(eventType, topic)
                || (OrderEventType.RETURN_INVENTORY_DISPOSITION_REQUESTED.equals(eventType)
                        && "order.event.RETURN_INVENTORY_DISPOSITION_REQUESTED".equals(topic));
    }

    static boolean supportsPromotionUsageCommit(String eventType, String topic) {
        return OrderEventType.PROMOTION_USAGE_COMMIT_REQUESTED.equals(eventType)
                && "promotion.usage-commit.requested".equals(topic);
    }

    /** Thông báo thanh toán cho thu ngân: chỉ để hiển thị, không kéo theo nghiệp vụ ở dịch vụ khác. */
    static boolean supportsPaymentNotification(String eventType, String topic) {
        return paymentNotificationAction(eventType, topic) != null;
    }

    static String paymentNotificationAction(String eventType, String topic) {
        if (OrderEventType.ORDER_PAYMENT_SUCCEEDED.equals(eventType)
                && "notification.order.payment-succeeded".equals(topic)) {
            return "payment-succeeded";
        }
        if (OrderEventType.ORDER_PAYMENT_FAILED.equals(eventType)
                && "notification.order.payment-failed".equals(topic)) {
            return "payment-failed";
        }
        if (OrderEventType.ORDER_PAYMENT_NEED_REVIEW.equals(eventType)
                && "notification.order.payment-need-review".equals(topic)) {
            return "payment-need-review";
        }
        return null;
    }

    static boolean supportsReturnLifecycleNotification(String eventType, String topic) {
        return (OrderEventType.RETURN_CREATED.equals(eventType) && "notification.return.created".equals(topic))
                || (OrderEventType.RETURN_RECEIVED.equals(eventType) && "notification.return.received".equals(topic))
                || (OrderEventType.RETURN_CANCELLED.equals(eventType) && "notification.return.cancelled".equals(topic));
    }

    static boolean supportsRefundSideEffect(String eventType, String topic) {
        return (OrderEventType.RETURN_REFUND_COMPLETED.equals(eventType)
                && "notification.return.refund-completed".equals(topic))
                || (OrderEventType.ORDER_REFUNDED.equals(eventType) && "customer.order-refunded".equals(topic));
    }
}
