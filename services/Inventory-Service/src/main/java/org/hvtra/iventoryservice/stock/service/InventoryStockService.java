package org.hvtra.iventoryservice.stock.service;

import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.stock.dto.request.StockBatchRequest;
import org.hvtra.iventoryservice.stock.dto.request.StockVariantBatchRequest;
import org.hvtra.iventoryservice.stock.dto.response.StockBatchResponse;
import org.hvtra.iventoryservice.stock.dto.response.StockVariantBatchResponse;

import java.util.List;
import java.util.UUID;

public interface InventoryStockService {
    List<StockBatchResponse> getStocksByProductIds(StockBatchRequest request);
    List<StockVariantBatchResponse> getStocksByVariantIds(StockVariantBatchRequest request);
    boolean hasPositiveStock(UUID referenceId, InventoryItemType itemType);
}
