import { apiClient } from "../../../api/api-client";
import type { PageResponse } from "../types/inventory.types";
import type {
    ReplenishmentAlert,
    ReplenishmentAlertQuery,
    ReplenishmentAlertStatus,
    ReplenishmentAlertSummary
} from "../types/replenishment-policy.types";

export const replenishmentAlertApi = {
    list(query: ReplenishmentAlertQuery = {}) {
        return apiClient.get<PageResponse<ReplenishmentAlert>>(
            "/inventory/replenishment-alerts",
            { query }
        );
    },
    summary() {
        return apiClient.get<ReplenishmentAlertSummary>(
            "/inventory/replenishment-alerts/summary"
        );
    },
    updateStatus(id: string, status: ReplenishmentAlertStatus) {
        return apiClient.patch<ReplenishmentAlert>(
            `/inventory/replenishment-alerts/${id}/status`,
            undefined,
            { query: { status } }
        );
    }
};
