package org.hvtra.iventoryservice.transaction.controller;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.hvtra.commonservice.common_core.logging.action.UserAction;
import org.hvtra.iventoryservice.transaction.dto.request.StockAdjustmentRequest;
import org.hvtra.iventoryservice.transaction.dto.request.StockInRequest;
import org.hvtra.iventoryservice.transaction.dto.request.StoreStockAdjustmentRequest;
import org.hvtra.iventoryservice.transaction.dto.request.StoreStockInRequest;
import org.hvtra.iventoryservice.transaction.dto.request.StoreStockOutRequest;
import org.hvtra.iventoryservice.transaction.dto.request.StoreTransferRequest;
import org.hvtra.iventoryservice.transaction.dto.response.InventoryTransactionResponse;
import org.hvtra.iventoryservice.shared.pagination.PageResponse;
import org.hvtra.iventoryservice.domain.enums.InventoryReferenceType;
import org.hvtra.iventoryservice.domain.enums.InventoryTransactionType;
import org.hvtra.iventoryservice.transaction.service.InventoryTransactionService;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.UUID;
import org.springframework.data.domain.Sort;

@RestController
@RequestMapping("/api/inventory/inventory-transactions")
public class InventoryTransactionController {
    private final InventoryTransactionService service;

    public InventoryTransactionController(InventoryTransactionService service) {
        this.service = service;
    }

    @GetMapping
    public PageResponse<InventoryTransactionResponse> findAll(
            @RequestParam(name = "transactionCode", required = false) String transactionCode,
            @RequestParam(name = "type", required = false) InventoryTransactionType type,
            @RequestParam(name = "fromDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime fromDate,
            @RequestParam(name = "toDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime toDate,
            @RequestParam(name = "createdBy", required = false) String createdBy,
            @RequestParam(name = "branchId", required = false) UUID branchId,
            @RequestParam(name = "referenceType", required = false)
            InventoryReferenceType referenceType,
            @RequestParam(name = "referenceId", required = false) String referenceId,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC)
            Pageable pageable) {
        return service.findAll(
                transactionCode,
                type,
                fromDate,
                toDate,
                createdBy,
                branchId,
                referenceType,
                referenceId,
                pageable);
    }

    /**
     * API mới: Trả về biến động kho của Cửa hàng (chỉ SHELF thuộc WAREHOUSE đầu tiên).
     * Không ảnh hưởng đến API cũ ở trên.
     */
    @GetMapping("/store")
    public PageResponse<InventoryTransactionResponse> findAllForStore(
            @RequestParam(name = "transactionCode", required = false) String transactionCode,
            @RequestParam(name = "type", required = false) InventoryTransactionType type,
            @RequestParam(name = "fromDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime fromDate,
            @RequestParam(name = "toDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime toDate,
            @RequestParam(name = "createdBy", required = false) String createdBy,
            @RequestParam(name = "referenceType", required = false)
            InventoryReferenceType referenceType,
            @RequestParam(name = "referenceId", required = false) String referenceId,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC)
            Pageable pageable) {
        return service.findAllForStore(
                transactionCode,
                type,
                fromDate,
                toDate,
                createdBy,
                referenceType,
                referenceId,
                pageable);
    }

    @GetMapping("/{id}")
    public InventoryTransactionResponse findById(@PathVariable("id") UUID id) {
        return service.findById(id);
    }

    @UserAction(value = "STOCK_IN", entityType = "InventoryTransaction", entityId = "#result.id")
    @PostMapping("/stock-in")
    @ResponseStatus(HttpStatus.CREATED)
    public InventoryTransactionResponse stockIn(@Valid @RequestBody StockInRequest request) {
        return service.stockIn(request);
    }

    @UserAction(value = "STOCK_ADJUST", entityType = "InventoryTransaction", entityId = "#result.id")
    @PostMapping("/adjustment")
    @ResponseStatus(HttpStatus.CREATED)
    public InventoryTransactionResponse adjust(
            @Valid @RequestBody StockAdjustmentRequest request) {
        return service.adjust(request);
    }

    @UserAction(value = "STORE_STOCK_IN", entityType = "InventoryTransaction", entityId = "#result.id")
    @PostMapping("/store/stock-in")
    @ResponseStatus(HttpStatus.CREATED)
    public InventoryTransactionResponse storeStockIn(
            @Valid @RequestBody StoreStockInRequest request) {
        return service.storeStockIn(request);
    }

    @UserAction(value = "STORE_STOCK_ADJUST", entityType = "InventoryTransaction", entityId = "#result.id")
    @PostMapping("/store/adjustment")
    @ResponseStatus(HttpStatus.CREATED)
    public InventoryTransactionResponse storeAdjust(
            @Valid @RequestBody StoreStockAdjustmentRequest request) {
        return service.storeAdjust(request);
    }

    @Tag(
            name = "Tạo đơn xuất kho từ cửa hàng hiện tại",
            description = "Thực hiện xuất hàng hóa và tự động cập nhật số dư kho (before/after quantity) trong bảng INVENTORY_BALANCES dựa trên locationId của cửa hàng."
    )
    @UserAction(value = "STORE_STOCK_OUT", entityType = "InventoryTransaction", entityId = "#result.id")
    @PostMapping("/store/stock-out")
    @ResponseStatus(HttpStatus.CREATED)
    public InventoryTransactionResponse storeStockOut(
            @Valid @RequestBody StoreStockOutRequest request) {
        return service.storeStockOut(request);
    }

    @UserAction(value = "STORE_STOCK_TRANSFER", entityType = "InventoryTransaction", entityId = "#result.id")
    @PostMapping("/store/transfer")
    @ResponseStatus(HttpStatus.CREATED)
    public InventoryTransactionResponse storeTransfer(
            @Valid @RequestBody StoreTransferRequest request) {
        return service.storeTransfer(request);
    }
}
