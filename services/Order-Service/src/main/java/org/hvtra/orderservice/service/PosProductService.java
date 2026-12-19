package org.hvtra.orderservice.service;

import org.hvtra.orderservice.dto.request.PosProductSearchRequest;
import org.hvtra.orderservice.dto.response.PageResponse;
import org.hvtra.orderservice.dto.response.PosProductVariantBomResponse;
import org.hvtra.orderservice.dto.response.PosProductVariantResponse;

import java.util.UUID;

public interface PosProductService {

    PageResponse<PosProductVariantResponse> searchVariants(PosProductSearchRequest request);

    default PosProductVariantResponse getPosView(UUID variantId) {
        return getPosView(variantId, null);
    }

    /** @param draftOrderId hóa đơn nháp đang bán (tùy chọn): "Trên kệ" gồm cả phần hóa đơn này đang giữ. */
    PosProductVariantResponse getPosView(UUID variantId, UUID draftOrderId);

    PosProductVariantBomResponse getCustomerBundleBom(UUID variantId);
}

