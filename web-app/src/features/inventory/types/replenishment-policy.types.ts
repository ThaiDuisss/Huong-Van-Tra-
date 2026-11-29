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
    productionBatchQuantity: number | null;
    enabled: boolean;
    createdAt: string;
    updatedAt: string;
}

export interface ReplenishmentPolicyCell {
    id: string;
    minimumStock: number;
    maximumStock: number | null;
    productionBatchQuantity: number | null;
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
    productionBatchQuantity: number | null;
    enabled: boolean;
}

export interface BulkReplenishmentPolicyItem {
    inventoryItemId: string;
    locationType: InventoryLocationType;
    minimumStock: number | null;
    maximumStock: number | null;
    productionBatchQuantity?: number | null;
    enabled: boolean;
}

export interface BulkReplenishmentPolicyRequest {
    items: BulkReplenishmentPolicyItem[];
}

export type MonitoringCellStatus = "OK" | "BELOW_MINIMUM" | "OUT_OF_STOCK" | "UNCONFIGURED" | "DISABLED";

export interface ReplenishmentMonitoringCell {
    availableQuantity: number;
    minimumStock: number | null;
    maximumStock: number | null;
    productionBatchQuantity: number | null;
    policyEnabled: boolean;
    status: MonitoringCellStatus;
    suggestedQuantity: number;
}

export interface ReplenishmentMonitoringRow {
    inventoryItemId: string;
    referenceId: string;
    itemCode: string;
    itemName: string;
    itemType: InventoryItemType;
    warehouse: ReplenishmentMonitoringCell;
    shelf: ReplenishmentMonitoringCell | null;
}

export interface ReplenishmentMonitoringQuery {
    [key: string]: string | number | boolean | undefined;
    itemType?: InventoryItemType;
    branchId?: string;
    onlyBelowThreshold?: boolean;
    search?: string;
    page?: number;
    size?: number;
}

export type ReplenishmentAlertType = "LOW_STOCK" | "OUT_OF_STOCK" | "REORDER_REQUIRED" | "PRODUCTION_REQUIRED";
export type ReplenishmentAlertStatus = "OPEN" | "ACKNOWLEDGED" | "ORDERED" | "RESOLVED";

export interface ReplenishmentAlert {
    id: string;
    inventoryItemId: string;
    referenceId: string;
    itemCode: string;
    itemName: string;
    itemType: InventoryItemType;
    locationId: string;
    locationCode: string;
    locationName: string;
    locationType: InventoryLocationType;
    branchId: string | null;
    alertType: ReplenishmentAlertType;
    status: ReplenishmentAlertStatus;
    availableQuantitySnapshot: number;
    reorderPointSnapshot: number;
    suggestedQuantity: number;
    openedAt: string;
    acknowledgedAt: string | null;
    orderedAt: string | null;
    resolvedAt: string | null;
}

export interface ReplenishmentAlertSummary {
    openCount: number;
    acknowledgedCount: number;
    orderedCount: number;
    totalActiveCount: number;
}

export interface ReplenishmentAlertQuery {
    [key: string]: string | number | boolean | undefined;
    status?: ReplenishmentAlertStatus;
    alertType?: ReplenishmentAlertType;
    itemType?: InventoryItemType;
    search?: string;
    page?: number;
    size?: number;
}
