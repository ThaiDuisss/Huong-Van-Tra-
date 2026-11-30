import type {
    InventoryItemType,
    InventoryLocationType
} from "./inventory.types";

export interface ReplenishmentPolicy {
    id: string;
    inventoryItemId: string;
    itemCode: string;
    itemName: string;
    itemType: InventoryItemType;
    locationType: InventoryLocationType;
    minimumStock: number;
    maximumStock: number | null;
    enabled: boolean;
    createdAt: string;
    updatedAt: string;
}

export interface ReplenishmentPolicyCell {
    id: string;
    minimumStock: number;
    maximumStock: number | null;
    enabled: boolean;
}

export interface ReplenishmentPolicyMatrixRow {
    inventoryItemId: string;
    itemCode: string;
    itemName: string;
    itemType: InventoryItemType;
    warehousePolicy: ReplenishmentPolicyCell | null;
    shelfPolicy: ReplenishmentPolicyCell | null;
}

export interface ReplenishmentPolicyQuery {
    [key: string]: string | number | boolean | undefined;
    inventoryItemId?: string;
    locationType?: InventoryLocationType;
    itemType?: InventoryItemType;
    enabled?: boolean;
    search?: string;
    page?: number;
    size?: number;
}

export interface ReplenishmentPolicyMatrixQuery {
    [key: string]: string | number | boolean | undefined;
    itemType?: InventoryItemType;
    search?: string;
    page?: number;
    size?: number;
}

export interface ReplenishmentPolicyRequest {
    inventoryItemId: string;
    locationType: InventoryLocationType;
    minimumStock: number;
    maximumStock: number | null;
    enabled: boolean;
}

/** Loại phiếu mà gợi ý bổ sung hàng phục vụ (khớp ReplenishmentSuggestionType ở Inventory-Service). */
export type ReplenishmentSuggestionType = "SHELF" | "PRODUCTION" | "PURCHASE";

/**
 * Số nên bổ sung cho một mặt hàng đang chạm ngưỡng tối thiểu.
 * projectedStock = currentStock + incomingQuantity − committedQuantity; suggestedQuantity = targetStock − projectedStock.
 */
export interface ReplenishmentSuggestion {
    type: ReplenishmentSuggestionType;
    inventoryItemId: string;
    /** Chỉ có với thành phẩm. */
    productVariantId: string | null;
    itemCode: string | null;
    itemName: string;
    itemType: InventoryItemType;
    unitId: string | null;
    minimumStock: number;
    maximumStock: number | null;
    targetStock: number;
    currentStock: number;
    incomingQuantity: number;
    committedQuantity: number;
    projectedStock: number;
    suggestedQuantity: number;
    /** Phiếu nhập kệ: tồn khả dụng trong kho để chuyển lên. */
    sourceAvailable: number | null;
    limitedBySource: boolean;
    /** Phiếu nhập nguyên liệu: nhà cung cấp của lần nhập gần nhất. */
    lastSupplierId: string | null;
    note: string | null;
}
