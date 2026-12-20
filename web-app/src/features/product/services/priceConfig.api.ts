import { apiClient } from "../../../api/api-client";
import type { PageResult } from "../types/product.types";

export type PricingItemType = "PRODUCT_VARIANT" | "INGREDIENT";
export type PricingField = "purchasePrice" | "productionCost" | "profitPercent" | "sellingPrice";

export interface PricingRow {
    id: string;
    code: string | null;
    name: string;
    unit: string | null;
    costPrice: number | null;
    sellingPrice: number | null;
    productionCost: number | null;
    profitPercent: number | null;
}

export type PricingValues = Partial<Record<PricingField, string>>;
export type PricingTarget = { code: string } | { id: string };
export type PricingUpdate = PricingTarget & PricingValues;
export type PricingImportRow = {
    rowNumber: number;
    code: string;
    id?: string | null;
    unchangedSellingPrice: string;
    unchangedPurchasePrice: string;
    unchangedProductionCost: string;
    unchangedProfitPercent: string;
} & Record<PricingField, string>;

const path = "/catalog/price-config";

export const priceConfigApi = {
    list(type: PricingItemType, search: string, page: number, size: number) {
        return apiClient.get<PageResult<PricingRow>>(path, { query: { type, search, page, size } });
    },
    update(type: PricingItemType, rows: PricingUpdate[]) {
        return apiClient.put<{ updated: number }, { rows: PricingUpdate[] }>(path, { rows }, { query: { type } });
    },
    importPrices(type: PricingItemType, rows: PricingUpdate[]) {
        return apiClient.put<{ updated: number }, { rows: PricingUpdate[] }>(`${path}/import`, { rows }, { query: { type } });
    },
    template(type: PricingItemType) {
        return apiClient.download(`${path}/template`, { query: { type } });
    },
    previewImport(type: PricingItemType, file: File) {
        const data = new FormData();
        data.append("file", file);
        return apiClient.upload<PricingImportRow[]>(`${path}/import/preview`, data, { query: { type } });
    }
};
