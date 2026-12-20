import { apiClient } from "../../../api/api-client";
import type { BackorderPage, FulfillBackorderResponse } from "./posBackorder.api";
import type { PosOrderDto } from "./posOrder.api";

/** Nguyên liệu bán lẻ cho trà đóng theo yêu cầu (Catalog bundle-lookup). */
export interface BundleIngredientOption {
    id: string;
    ingredientCode: string;
    name: string;
    imageUrl?: string | null;
    unitSymbol?: string | null;
    retailPricePerUnit: number;
}

interface BundleLineInput {
    ingredientId: string;
    ingredientName?: string;
    quantity: number;
}

interface BundleBomInput {
    variantId: string;
    bomSku?: string | null;
    bomName: string;
    note?: string | null;
    lines: BundleLineInput[];
}

interface BundleMaterialAvailability {
    ingredientId: string;
    ingredientCode?: string | null;
    ingredientName?: string | null;
    requiredQuantity: number;
    availableQuantity: number;
    missingQuantity: number;
    expectedArrivalAt?: string | null;
    arrivalSource?: string | null;
}

export interface BundleAvailability {
    enough: boolean;
    estimatedAvailableAt?: string | null;
    estimatedWaitDays?: number | null;
    lines: BundleMaterialAvailability[];
}

export type BundlePackingStatus = "WAITING_MATERIAL" | "AWAITING_PACKING" | "PACKED" | "CANCELLED";

interface IngredientPage {
    content: BundleIngredientOption[];
}

const uuidPattern =
    /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

function optionalUuid(value?: string | null) {
    return value && uuidPattern.test(value) ? value : undefined;
}

/** Giới hạn mặc định của backend (order.custom-bundle.*), dùng để báo lỗi sớm trên POS. */
export const bundleLimits = {
    maxIngredients: 10
};

/** Khối lượng prefill mặc định hợp lệ theo đơn vị bán lẻ; tuyệt đối không dùng 10 kg khi bán theo kg. */
export function defaultBundleQuantity(unitSymbol?: string | null): number {
    return unitSymbol?.trim().toLowerCase() === "kg" ? 0.1 : 10;
}

export const posCustomBundleApi = {
    searchIngredients(search: string) {
        return apiClient
            .get<IngredientPage>("/catalog/ingredients/bundle-lookup", {
                query: { search: search.trim() || undefined, size: 50 }
            })
            .then((page) => page.content ?? []);
    },

    /**
     * Chỉ ước tính tồn, không giữ chỗ. Bundle đã nằm trong hóa đơn thì truyền id dòng vào excludeReservationKeys:
     * phần nguyên liệu đang giữ cho chính các dòng đó được cộng lại, không bị tính là thiếu.
     */
    checkAvailability(input: {
        branchId?: string | null;
        lines: BundleLineInput[];
        excludeReservationKeys?: string[];
        signal?: AbortSignal;
    }) {
        return apiClient.post<
            BundleAvailability,
            { branchId?: string; lines: BundleLineInput[]; excludeReservationKeys?: string[] }
        >(
            "/inventory/custom-bundles/availability",
            {
                branchId: optionalUuid(input.branchId),
                lines: input.lines,
                excludeReservationKeys: input.excludeReservationKeys?.length ? input.excludeReservationKeys : undefined
            },
            input.signal ? { signal: input.signal } : undefined
        );
    },

    addDraftBundleItem(input: {
        orderId: string | null;
        requestId?: string;
        branchId?: string | null;
        customerId: string | null;
        bundleName?: string;
        note?: string;
        lines?: BundleLineInput[];
        boms?: BundleBomInput[];
    }) {
        const mappedLines = (input.lines ?? []).map((line) => ({
            ingredientId: line.ingredientId,
            quantity: line.quantity
        }));
        const mappedBoms = input.boms?.map((bom) => ({
            variantId: bom.variantId,
            bomSku: bom.bomSku?.trim() || undefined,
            bomName: bom.bomName.trim(),
            note: bom.note?.trim() || undefined,
            lines: bom.lines.map((line) => ({
                ingredientId: line.ingredientId,
                quantity: line.quantity
            }))
        }));
        return apiClient.post<PosOrderDto, Record<string, unknown>>("/orders/pos/draft/bundle-items", {
            orderId: input.orderId ?? undefined,
            requestId: input.requestId,
            branchId: optionalUuid(input.branchId),
            customerId: optionalUuid(input.customerId),
            bundleName: input.bundleName?.trim() || undefined,
            note: input.note?.trim() || undefined,
            lines: mappedLines.length > 0 ? mappedLines : undefined,
            boms: mappedBoms && mappedBoms.length > 0 ? mappedBoms : undefined
        });
    },

    updateDraftBundleItem(
        orderId: string,
        itemId: string,
        input: { bundleName?: string; note?: string; lines?: BundleLineInput[]; boms?: BundleBomInput[] }
    ) {
        const mappedLines = (input.lines ?? []).map((line) => ({
            ingredientId: line.ingredientId,
            quantity: line.quantity
        }));
        const mappedBoms = input.boms?.map((bom) => ({
            variantId: bom.variantId,
            bomSku: bom.bomSku?.trim() || undefined,
            bomName: bom.bomName.trim(),
            note: bom.note?.trim() || undefined,
            lines: bom.lines.map((line) => ({
                ingredientId: line.ingredientId,
                quantity: line.quantity
            }))
        }));
        return apiClient.put<PosOrderDto, Record<string, unknown>>(
            `/orders/pos/draft/${encodeURIComponent(orderId)}/bundle-items/${encodeURIComponent(itemId)}`,
            {
                bundleName: input.bundleName?.trim() || undefined,
                note: input.note?.trim() || undefined,
                lines: mappedLines.length > 0 ? mappedLines : undefined,
                boms: mappedBoms && mappedBoms.length > 0 ? mappedBoms : undefined
            }
        );
    },

    /** Đơn đã thu tiền có trà đóng theo yêu cầu, chưa giao. */
    getAwaitingHandover(params: { keyword?: string; packingStatus?: BundlePackingStatus; page?: number; size?: number }) {
        return apiClient.get<BackorderPage>("/orders/custom-bundles", {
            query: {
                keyword: params.keyword?.trim() || undefined,
                packingStatus: params.packingStatus,
                page: params.page ?? 0,
                size: params.size ?? 20
            }
        });
    },

    refreshPacking(orderId: string) {
        return apiClient.post<PosOrderDto, Record<string, never>>(
            `/orders/${encodeURIComponent(orderId)}/custom-bundle/refresh`,
            {}
        );
    },

    handover(orderId: string, receivedAmount?: number) {
        return apiClient.post<FulfillBackorderResponse, { receivedAmount?: number }>(
            `/orders/${encodeURIComponent(orderId)}/custom-bundle/handover`,
            receivedAmount === undefined ? {} : { receivedAmount }
        );
    }
};

export const bundlePackingStatusLabels: Record<BundlePackingStatus, string> = {
    WAITING_MATERIAL: "Chờ nguyên liệu",
    AWAITING_PACKING: "Chờ đóng gói",
    PACKED: "Đã đóng gói",
    CANCELLED: "Đã huỷ"
};
