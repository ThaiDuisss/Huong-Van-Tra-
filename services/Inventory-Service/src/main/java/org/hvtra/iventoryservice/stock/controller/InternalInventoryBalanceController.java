package org.hvtra.iventoryservice.stock.controller;

import jakarta.validation.Valid;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.reservation.service.DraftStockHoldService;
import org.hvtra.iventoryservice.stock.dto.request.StockBatchRequest;
import org.hvtra.iventoryservice.stock.dto.request.StockVariantBatchRequest;
import org.hvtra.iventoryservice.stock.dto.response.StockBatchResponse;
import org.hvtra.iventoryservice.stock.dto.response.StockVariantBatchResponse;
import org.hvtra.iventoryservice.stock.service.InventoryStockService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/internal/inventory/stocks")
public class InternalInventoryBalanceController {
    private final InventoryStockService service;
    private final DraftStockHoldService draftStockHoldService;

    public InternalInventoryBalanceController(InventoryStockService service,
                                            DraftStockHoldService draftStockHoldService) {
        this.service = service;
        this.draftStockHoldService = draftStockHoldService;
    }

    @PostMapping("/batch")
    public List<StockBatchResponse> getStocksByProductIds(@Valid @RequestBody StockBatchRequest request) {
        return service.getStocksByProductIds(request);
    }

    @PostMapping("/variants/batch")
    public List<StockVariantBatchResponse> getStocksByVariantIds(
            @Valid @RequestBody StockVariantBatchRequest request) {
        return draftStockHoldService.includeOrderShelfHold(service.getStocksByVariantIds(request), request.orderId());
    }

    @GetMapping("/has-stock")
    public boolean hasPositiveStock(
            @RequestParam("referenceId") UUID referenceId,
            @RequestParam("itemType") InventoryItemType itemType) {
        return service.hasPositiveStock(referenceId, itemType);
    }
}
