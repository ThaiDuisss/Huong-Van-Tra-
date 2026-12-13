import { apiClient } from "../../../api/api-client";
import type { BomItemResponse } from "../types/bom.types";

export const bomApi = {
    listByVariant(productVariantId: string) {
        return apiClient.get<BomItemResponse[]>(
            `/catalog/product-variants/${encodeURIComponent(productVariantId)}/bom-items`
        );
    }
};
