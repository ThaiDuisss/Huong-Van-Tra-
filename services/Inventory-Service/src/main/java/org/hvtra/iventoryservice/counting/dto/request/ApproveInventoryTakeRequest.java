package org.hvtra.iventoryservice.counting.dto.request;

import jakarta.validation.constraints.Size;

/** Ghi chú duyệt: bắt buộc khi giá trị chênh lệch vượt ngưỡng {@code inventory.counting.large-variance-value}. */
public record ApproveInventoryTakeRequest(@Size(max = 500) String note) {
}
