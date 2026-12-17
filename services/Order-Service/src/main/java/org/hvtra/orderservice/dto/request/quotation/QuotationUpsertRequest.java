package org.hvtra.orderservice.dto.request.quotation;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/** Tạo hoặc sửa báo giá nháp. Người nhận để trống thì lấy theo khách hàng. */
public record QuotationUpsertRequest(
        UUID branchId,
        @NotNull(message = "Vui lòng chọn khách hàng") UUID customerId,
        @Size(max = 255, message = "Tên người nhận tối đa 255 ký tự") String recipientName,
        @Size(max = 30, message = "SĐT người nhận tối đa 30 ký tự") String recipientPhone,
        @NotBlank(message = "Vui lòng nhập địa chỉ giao hàng")
        @Size(max = 500, message = "Địa chỉ giao hàng tối đa 500 ký tự") String shippingAddress,
        boolean urgent,
        @Size(max = 1000, message = "Ghi chú tối đa 1000 ký tự") String note,
        @NotEmpty(message = "Báo giá phải có ít nhất một sản phẩm") List<@Valid @NotNull QuotationItemRequest> items
) {
}
