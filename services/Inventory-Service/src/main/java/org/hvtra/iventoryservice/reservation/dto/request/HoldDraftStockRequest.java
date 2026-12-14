package org.hvtra.iventoryservice.reservation.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Giữ hàng trên kệ cho hóa đơn nháp POS.
 *
 * @param targetQuantity   tổng số lượng của mặt hàng trong hóa đơn nháp
 * @param requireAvailable true: báo OUT_OF_STOCK nếu kệ + kho không đủ; false (khách đồng ý chờ): giữ được bao nhiêu thì giữ
 */
public record HoldDraftStockRequest(
        @NotNull UUID orderId,
        UUID branchId,
        @NotNull UUID productVariantId,
        @NotNull @PositiveOrZero BigDecimal targetQuantity,
        @NotNull Instant expiresAt,
        boolean requireAvailable
) {}
