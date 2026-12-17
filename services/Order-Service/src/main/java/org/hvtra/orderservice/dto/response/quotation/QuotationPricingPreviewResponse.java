package org.hvtra.orderservice.dto.response.quotation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Nội dung hộp thoại xác nhận chốt giá: tổng tiền, các dòng đổi giá, tên sản phẩm bị bán dưới giá vốn
 * (chỉ tên, không có số giá vốn), cùng ngày giao / hạn hiệu lực sẽ được lưu.
 */
public record QuotationPricingPreviewResponse(
        BigDecimal totalAmount,
        List<ChangedLine> changedLines,
        List<String> belowCostProducts,
        LocalDate expectedDeliveryDate,
        LocalDate validUntil
) {
    public record ChangedLine(String productName, BigDecimal productPrice, BigDecimal finalUnitPrice) {
    }
}
