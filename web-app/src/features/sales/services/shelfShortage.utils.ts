/**
 * Số nên đưa từ kho lên kệ để bán xong kệ còn đúng mức tối đa theo ngưỡng tồn:
 * kệ sau khi bán = trên kệ + chuyển lên − khách đặt, nên cần chuyển = số thiếu + mức tối đa (không vượt số trong kho).
 * Trả 0 khi không có mức mục tiêu.
 */
export function shelfTopUpQuantity(input: {
    missingQuantity: number;
    warehouseQuantity: number;
    shelfTargetStock?: number | null;
}): number {
    const target = input.shelfTargetStock;
    if (target == null || target <= 0) return 0;
    return Math.min(Math.ceil(input.missingQuantity + target), Math.max(input.warehouseQuantity, 0));
}
