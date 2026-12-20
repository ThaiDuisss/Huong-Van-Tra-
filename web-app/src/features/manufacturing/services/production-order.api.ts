import { apiClient } from "../../../api/api-client";
import type { PageResult } from "../../product/types/product.types";
import type {
    ProductionMaterialCheck,
    ProductionOrder,
    ProductionOrderCreateInput,
    ProductionOrderQuery
} from "../types/production-order.types";

export const productionOrderApi = {
    getStatusCounts() {
        return apiClient.get<Record<string, number>>("/inventory/production-orders/status-counts");
    },
    getStatuses() {
        return apiClient.get<string[]>("/inventory/production-orders/statuses");
    },
    list(query: ProductionOrderQuery = {}) {
        return apiClient.get<PageResult<ProductionOrder>>("/inventory/production-orders", {
            query: {
                status: query.status,
                productVariantId: query.productVariantId,
                search: query.search,
                page: query.page,
                size: query.size
            }
        });
    },
    detail(id: string) {
        return apiClient.get<ProductionOrder>(`/inventory/production-orders/${encodeURIComponent(id)}`);
    },
    create(input: ProductionOrderCreateInput) {
        return apiClient.post<ProductionOrder, ProductionOrderCreateInput>(
            "/inventory/production-orders",
            input
        );
    },
    checkOrderMaterials(id: string) {
        return apiClient.get<ProductionMaterialCheck[]>(`/inventory/production-orders/${encodeURIComponent(id)}/material-check`);
    },
    checkMaterials(input: ProductionOrderCreateInput) {
        return apiClient.post<ProductionMaterialCheck[], ProductionOrderCreateInput>(
            "/inventory/production-orders/material-check",
            input
        );
    },
    submit(id: string) {
        return apiClient.post<ProductionOrder>(`/inventory/production-orders/${encodeURIComponent(id)}/submit`);
    },
    approve(id: string) {
        return apiClient.post<ProductionOrder>(`/inventory/production-orders/${encodeURIComponent(id)}/approve`);
    },
    reject(id: string) {
        return apiClient.post<ProductionOrder>(`/inventory/production-orders/${encodeURIComponent(id)}/reject`);
    },
    cancel(id: string, reason: string) {
        return apiClient.post<ProductionOrder, { reason: string }>(
            `/inventory/production-orders/${encodeURIComponent(id)}/cancel`,
            { reason }
        );
    },
    delete(id: string) {
        return apiClient.delete<void>(`/inventory/production-orders/${encodeURIComponent(id)}`);
    }
};
