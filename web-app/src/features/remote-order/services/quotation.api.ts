import { apiClient } from "../../../api/api-client";
import type {
    Quotation,
    QuotationConvertInput,
    QuotationConvertResult,
    QuotationFinalizeInput,
    QuotationPage,
    QuotationPricingPreview,
    QuotationStatus,
    QuotationUpsertInput
} from "../types/quotation.types";

const BASE = "/orders/quotations";

function path(id: string, action?: string) {
    return `${BASE}/${encodeURIComponent(id)}${action ? `/${action}` : ""}`;
}

export interface QuotationSearchParams {
    keyword?: string;
    status?: QuotationStatus | "";
    fromDate?: string;
    toDate?: string;
    page?: number;
    size?: number;
}

export const quotationApi = {
    search(params: QuotationSearchParams) {
        return apiClient.get<QuotationPage>(BASE, {
            query: {
                keyword: params.keyword?.trim() || undefined,
                status: params.status || undefined,
                fromDate: params.fromDate || undefined,
                toDate: params.toDate || undefined,
                page: params.page ?? 0,
                size: params.size ?? 20
            }
        });
    },

    getById(id: string) {
        return apiClient.get<Quotation>(path(id));
    },

    /** Báo giá gốc của đơn hàng; đơn không tạo từ báo giá thì backend trả 404. */
    getByOrderId(orderId: string) {
        return apiClient.get<Quotation>(`${BASE}/by-order/${encodeURIComponent(orderId)}`, {
            retry: false
        });
    },

    create(input: QuotationUpsertInput) {
        return apiClient.post<Quotation, QuotationUpsertInput>(BASE, input);
    },

    update(id: string, input: QuotationUpsertInput) {
        return apiClient.put<Quotation, QuotationUpsertInput>(path(id), input);
    },

    previewFinalize(id: string, input: QuotationFinalizeInput) {
        return apiClient.post<QuotationPricingPreview, QuotationFinalizeInput>(path(id, "finalize-preview"), input);
    },

    finalize(id: string, input: QuotationFinalizeInput) {
        return apiClient.post<Quotation, QuotationFinalizeInput>(path(id, "finalize"), input);
    },

    markSent(id: string) {
        return apiClient.post<Quotation, Record<string, never>>(path(id, "send"), {});
    },

    reopen(id: string, reason: string) {
        return apiClient.post<Quotation, { reason: string }>(path(id, "reopen"), { reason });
    },

    reject(id: string, reason: string) {
        return apiClient.post<Quotation, { reason: string }>(path(id, "reject"), { reason });
    },

    cancel(id: string, reason: string) {
        return apiClient.post<Quotation, { reason: string }>(path(id, "cancel"), { reason });
    },

    copy(id: string) {
        return apiClient.post<Quotation, Record<string, never>>(path(id, "copy"), {});
    },

    convert(id: string, input: QuotationConvertInput) {
        return apiClient.post<QuotationConvertResult, QuotationConvertInput>(path(id, "convert"), input);
    }
};
