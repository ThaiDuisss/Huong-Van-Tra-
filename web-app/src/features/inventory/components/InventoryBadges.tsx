import { StatusBadge, type BadgeTone } from "@/components/ui/StatusBadge";

import type {
    InventoryLocationType,
    InventoryStatus,
    InventoryTransactionType
} from "../types/inventory.types";
import {
    inventoryStatusLabels,
    locationTypeLabels,
    transactionTypeLabels
} from "../utils/inventory-labels";

export function InventoryStatusBadge({ status }: { status: InventoryStatus }) {
    return (
        <StatusBadge dot tone={status === "ACTIVE" ? "success" : "neutral"}>
            {inventoryStatusLabels[status]}
        </StatusBadge>
    );
}

const locationTone: Record<InventoryLocationType, BadgeTone> = {
    WAREHOUSE: "success",
    DAMAGED: "danger",
    SHELF: "info",
    QUARANTINE: "violet"
};

export function LocationTypeBadge({ type }: { type: InventoryLocationType }) {
    return (
        <StatusBadge shape="tag" tone={locationTone[type] ?? "neutral"}>
            {locationTypeLabels[type]}
        </StatusBadge>
    );
}

const transactionTone: Record<InventoryTransactionType, BadgeTone> = {
    STOCK_IN: "success",
    SALE_OUT: "info",
    RETURN_IN: "warning",
    ADJUSTMENT: "violet",
    TRANSFER: "neutral",
    GOODS_RECEIPT: "success",
    PRODUCTION_RECEIPT: "success",
    CUSTOMER_RETURN_RECEIPT: "warning",
    PRODUCTION_ISSUE: "info",
    CUSTOM_BUNDLE_ISSUE: "info",
    TRANSFER_ISSUE: "neutral",
    TRANSFER_RECEIPT: "success",
    SUPPLIER_RETURN: "warning",
    ADJUSTMENT_IN: "success",
    ADJUSTMENT_OUT: "danger",
    WRITE_OFF: "danger"
};

export function TransactionTypeBadge({ type }: { type: InventoryTransactionType }) {
    const label = transactionTypeLabels[type] ?? type;
    const tone = transactionTone[type] ?? "neutral";

    return (
        <StatusBadge shape="tag" tone={tone}>
            {label}
        </StatusBadge>
    );
}
