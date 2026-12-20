import type {
  AdjustmentStatus,
  StocktakeScopeType,
  StocktakeStatus,
} from "../types/stocktake.types";

export const stocktakeStatusLabels: Record<StocktakeStatus, string> = {
  CANCELLED: "Đã hủy",
  COMPLETED: "Hoàn tất",
  COUNTING: "Đang kiểm kê",
  DRAFT: "Chưa bắt đầu",
  PENDING_APPROVAL: "Chờ duyệt",
};

export const stocktakeScopeLabels: Record<StocktakeScopeType, string> = {
  FULL: "Toàn bộ kho",
  LOCATION: "Theo vị trí",
  PARTIAL: "Theo mặt hàng",
};

export const adjustmentStatusLabels: Record<AdjustmentStatus, string> = {
  APPROVED: "Đã duyệt",
  DRAFT: "Chờ duyệt",
  POSTED: "Đã cập nhật tồn kho",
  REJECTED: "Đã từ chối",
};

export const stocktakeStatusFilterOptions: Array<{
  label: string;
  value: StocktakeStatus;
}> = [
  { label: "Chưa bắt đầu", value: "DRAFT" },
  { label: "Đang kiểm kê", value: "COUNTING" },
  { label: "Chờ duyệt", value: "PENDING_APPROVAL" },
  { label: "Hoàn tất", value: "COMPLETED" },
  { label: "Đã hủy", value: "CANCELLED" },
];
export const stocktakeScopeOptions: StocktakeScopeType[] = ["FULL", "LOCATION", "PARTIAL"];

/** Lý do chênh lệch kiểm kê. "OTHER" bắt buộc kèm ghi chú (backend cũng kiểm tra). */
export const OTHER_VARIANCE_REASON = "OTHER";

export const stocktakeVarianceReasonOptions: Array<{ value: string; label: string }> = [
  { value: "DAMAGED", label: "Hư hỏng" },
  { value: "EXPIRED", label: "Hết hạn" },
  { value: "LOST", label: "Mất mát / thất thoát" },
  { value: "RECEIPT_ERROR", label: "Nhập kho sai số lượng" },
  { value: "ISSUE_ERROR", label: "Xuất / bán nhầm" },
  { value: "MISPLACED", label: "Để nhầm vị trí" },
  { value: OTHER_VARIANCE_REASON, label: "Khác (ghi rõ ở ghi chú)" },
];

/** Nhãn hiển thị; lý do nhập tự do từ dữ liệu cũ thì giữ nguyên chữ. */
export function stocktakeVarianceReasonLabel(code: string | null | undefined): string | null {
  if (!code) return null;
  return stocktakeVarianceReasonOptions.find((option) => option.value === code)?.label ?? code;
}
