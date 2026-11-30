import { apiClient } from "../../../api/api-client";
import type {
    ReplenishmentSuggestion,
    ReplenishmentSuggestionType
} from "../types/replenishment-policy.types";

export const replenishmentSuggestionApi = {
    /** Mặt hàng đang chạm ngưỡng tối thiểu kèm số gợi ý bổ sung (bù lên tối đa). */
    list(type: ReplenishmentSuggestionType, branchId?: string | null) {
        return apiClient.get<ReplenishmentSuggestion[]>("/inventory/replenishment-suggestions", {
            query: { type, branchId: branchId || undefined }
        });
    }
};
