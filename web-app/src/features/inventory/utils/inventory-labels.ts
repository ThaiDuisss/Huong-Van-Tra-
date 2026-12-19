import type {
    InventoryItemType,
    InventoryLocationType,
    InventoryReferenceType,
    InventoryStatus,
    InventoryTransactionType
} from "../types/inventory.types";
import type { DisposalRequest } from "../types/quality.types";

export const DAMAGED_RETURN_DISPOSAL_SOURCE = "CUSTOMER_RETURN_DAMAGED";

/** Phiếu tiêu hủy cũ cho dòng QC WRITE_OFF: tự hoàn tất khi QC xác nhận phiếu kiểm định. */
export function isCustomerReturnDisposal(request: DisposalRequest | null | undefined): boolean {
    return request?.sourceType === "CUSTOMER_RETURN_INSPECTION"
        || (!request?.sourceType && Boolean(request?.sourceInspectionId));
}

/** Phiếu tiêu hủy hàng lỗi (DAMAGED) khách trả: quản lý phê duyệt để xuất hủy khỏi vị trí hàng lỗi. */
export function isDamagedReturnDisposal(request: DisposalRequest | null | undefined): boolean {
    return request?.sourceType === DAMAGED_RETURN_DISPOSAL_SOURCE;
}

export function disposalSourceLabel(request: DisposalRequest | null | undefined): string {
    if (isDamagedReturnDisposal(request)) return "Hàng lỗi khách trả";
    if (isCustomerReturnDisposal(request)) return "Khách trả hàng";
    return "Hàng hỏng / hết hạn";
}

export const locationTypeLabels: Record<InventoryLocationType, string> = {
    WAREHOUSE: "Kho tổng",
    SHELF: "Kệ hàng",
    DAMAGED: "Khu hàng lỗi",
    QUARANTINE: "Khu cách ly"
};

export function getLocationTypeLabel(type?: string | null): string {
    if (!type) return "Chưa xác định";
    return locationTypeLabels[type as InventoryLocationType] ?? type;
}

export const inventoryStatusLabels: Record<InventoryStatus, string> = {
    ACTIVE: "Đang hoạt động",
    INACTIVE: "Ngừng hoạt động"
};

export const inventoryItemTypeLabels: Record<InventoryItemType, string> = {
    PRODUCT_VARIANT: "Mặt hàng",
    INGREDIENT: "Nguyên liệu",
    PACKAGING: "Bao bì",
    COMBO: "Combo"
};

export const transactionTypeLabels: Record<
    InventoryTransactionType,
    string
> = {
    STOCK_IN: "Nhập kho",
    SALE_OUT: "Xuất bán",
    RETURN_IN: "Hoàn hàng nhập lại",
    ADJUSTMENT: "Điều chỉnh tồn kho",
    TRANSFER: "Chuyển kho",
    GOODS_RECEIPT: "Nhập mua hàng",
    PRODUCTION_RECEIPT: "Nhập thành phẩm sản xuất",
    CUSTOMER_RETURN_RECEIPT: "Nhập hàng khách trả",
    PRODUCTION_ISSUE: "Xuất nguyên liệu sản xuất",
    CUSTOM_BUNDLE_ISSUE: "Xuất đóng gói combo",
    TRANSFER_ISSUE: "Xuất chuyển kho",
    TRANSFER_RECEIPT: "Nhập chuyển kho",
    SUPPLIER_RETURN: "Xuất trả nhà cung cấp",
    ADJUSTMENT_IN: "Điều chỉnh tăng",
    ADJUSTMENT_OUT: "Điều chỉnh giảm",
    WRITE_OFF: "Xuất hủy hàng"
};

export const referenceTypeLabels: Record<
    InventoryReferenceType,
    string
> = {
    MANUAL: "Thao tác thủ công",
    ORDER: "Đơn hàng",
    RETURN_ORDER: "Đơn hoàn trả",
    STOCK_TRANSFER: "Chuyển tồn kho",
    STOCK_COUNT: "Kiểm kê tồn kho",
    PURCHASE_ORDER: "Đơn mua hàng",
    GOODS_RECEIPT: "Phiếu nhập mua",
    PRODUCTION_ORDER: "Lệnh sản xuất",
    CUSTOMER_RETURN: "Khách trả hàng",
    SUPPLIER_RETURN: "Trả nhà cung cấp",
    INVENTORY_DOCUMENT: "Chứng từ kho"
};

/** Loại tham chiếu được chọn khi tạo giao dịch thủ công — các loại còn lại do hệ thống sinh. */
export const manualReferenceTypes: InventoryReferenceType[] = [
    "MANUAL",
    "ORDER",
    "RETURN_ORDER",
    "STOCK_TRANSFER",
    "STOCK_COUNT"
];

export function formatReferenceType(value?: string | null) {
    if (!value) return "-";
    return referenceTypeLabels[value as InventoryReferenceType] ?? value;
}

export function formatInventoryDate(value: string) {
    return new Intl.DateTimeFormat("vi-VN", {
        dateStyle: "short",
        timeStyle: "short"
    }).format(new Date(value));
}

export function formatQuantity(value: number) {
    return new Intl.NumberFormat("vi-VN", {
        maximumFractionDigits: 3
    }).format(value);
}

const stockQuantityFormatter = new Intl.NumberFormat("vi-VN", {
    minimumFractionDigits: 1,
    maximumFractionDigits: 1
});

export function formatStockQuantity(value: number | null | undefined) {
    return stockQuantityFormatter.format(value ?? 0);
}
