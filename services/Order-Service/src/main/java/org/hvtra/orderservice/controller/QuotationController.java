package org.hvtra.orderservice.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.hvtra.commonservice.common_core.domain.constants.Role;
import org.hvtra.commonservice.common_core.utils.SecurityUtils;
import org.hvtra.commonservice.common_core.logging.action.UserAction;
import org.hvtra.orderservice.domain.enums.QuotationStatus;
import org.hvtra.orderservice.dto.request.quotation.QuotationConvertRequest;
import org.hvtra.orderservice.dto.request.quotation.QuotationFinalizeRequest;
import org.hvtra.orderservice.dto.request.quotation.QuotationReasonRequest;
import org.hvtra.orderservice.dto.request.quotation.QuotationUpsertRequest;
import org.hvtra.orderservice.dto.response.quotation.QuotationConvertResponse;
import org.hvtra.orderservice.dto.response.quotation.QuotationPricingPreviewResponse;
import org.hvtra.orderservice.dto.response.quotation.QuotationResponse;
import org.hvtra.orderservice.dto.response.quotation.QuotationSummaryResponse;
import org.hvtra.orderservice.service.QuotationService;
import org.springframework.data.domain.Page;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Báo giá của luồng Đặt hàng từ xa. Nhân viên bán hàng lập / gửi / ghi nhận kết quả; chốt giá và mở lại
 * chỉ Manager (kiểm tra trong service). Không API nào trả giá vốn.
 */
@Tag(name = "Quotation", description = "Báo giá - Đặt hàng từ xa")
@RestController
@RequestMapping("/api/orders/quotations")
@RequiredArgsConstructor
public class QuotationController {

    private static final String PERMISSION_ORDER_CREATE = OrderController.PERMISSION_ORDER_CREATE;
    private static final Role[] SALES_ROLES = {Role.SALE_STAFF, Role.MANAGER, Role.SUPER_ADMIN};

    private final QuotationService quotationService;

    @Operation(summary = "Danh sách báo giá")
    @GetMapping
    public Page<QuotationSummaryResponse> search(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) QuotationStatus status,
            @RequestParam(required = false) UUID customerId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        requireSales();
        return quotationService.search(keyword, status, customerId, fromDate, toDate, page, size);
    }

    @Operation(summary = "Chi tiết báo giá (cũng dùng làm dữ liệu in / xuất báo giá)")
    @GetMapping("/{id:[0-9a-fA-F\\-]{36}}")
    public QuotationResponse getById(@PathVariable UUID id) {
        requireSales();
        return quotationService.getById(id);
    }

    @Operation(summary = "Báo giá gốc của một đơn hàng")
    @GetMapping("/by-order/{orderId:[0-9a-fA-F\\-]{36}}")
    public QuotationResponse getByOrderId(@PathVariable UUID orderId) {
        requireSales();
        return quotationService.getByOrderId(orderId);
    }

    @Operation(summary = "Tạo báo giá nháp, giá lấy theo giá sản phẩm")
    @UserAction(value = "QUOTATION_CREATE", entityType = "Quotation", entityId = "#result.id")
    @PostMapping
    public QuotationResponse create(@Valid @RequestBody QuotationUpsertRequest request) {
        requireSales();
        return quotationService.create(request);
    }

    @Operation(summary = "Sửa báo giá nháp")
    @UserAction(value = "QUOTATION_UPDATE", entityType = "Quotation", entityId = "#id")
    @PutMapping("/{id:[0-9a-fA-F\\-]{36}}")
    public QuotationResponse update(@PathVariable UUID id, @Valid @RequestBody QuotationUpsertRequest request) {
        requireSales();
        return quotationService.update(id, request);
    }

    @Operation(summary = "Xem trước hộp thoại xác nhận chốt giá (Manager)")
    @PostMapping("/{id:[0-9a-fA-F\\-]{36}}/finalize-preview")
    public QuotationPricingPreviewResponse previewFinalize(
            @PathVariable UUID id, @Valid @RequestBody(required = false) QuotationFinalizeRequest request) {
        return quotationService.previewFinalize(id, request);
    }

    @Operation(summary = "Chốt giá báo giá (Manager)")
    @UserAction(value = "QUOTATION_FINALIZE", entityType = "Quotation", entityId = "#id")
    @PostMapping("/{id:[0-9a-fA-F\\-]{36}}/finalize")
    public QuotationResponse finalizePrice(
            @PathVariable UUID id, @Valid @RequestBody(required = false) QuotationFinalizeRequest request) {
        return quotationService.finalizePrice(id, request);
    }

    @Operation(summary = "Đánh dấu đã gửi báo giá cho khách")
    @UserAction(value = "QUOTATION_SEND", entityType = "Quotation", entityId = "#id")
    @PostMapping("/{id:[0-9a-fA-F\\-]{36}}/send")
    public QuotationResponse markSent(@PathVariable UUID id) {
        requireSales();
        return quotationService.markSent(id);
    }

    @Operation(summary = "Mở lại báo giá để cập nhật (Manager)")
    @UserAction(value = "QUOTATION_REOPEN", entityType = "Quotation", entityId = "#id")
    @PostMapping("/{id:[0-9a-fA-F\\-]{36}}/reopen")
    public QuotationResponse reopen(@PathVariable UUID id, @Valid @RequestBody QuotationReasonRequest request) {
        return quotationService.reopen(id, request);
    }

    @Operation(summary = "Ghi nhận khách từ chối báo giá")
    @UserAction(value = "QUOTATION_REJECT", entityType = "Quotation", entityId = "#id")
    @PostMapping("/{id:[0-9a-fA-F\\-]{36}}/reject")
    public QuotationResponse reject(@PathVariable UUID id, @Valid @RequestBody QuotationReasonRequest request) {
        requireSales();
        return quotationService.reject(id, request);
    }

    @Operation(summary = "Huỷ báo giá")
    @UserAction(value = "QUOTATION_CANCEL", entityType = "Quotation", entityId = "#id")
    @PostMapping("/{id:[0-9a-fA-F\\-]{36}}/cancel")
    public QuotationResponse cancel(@PathVariable UUID id, @Valid @RequestBody QuotationReasonRequest request) {
        requireSales();
        return quotationService.cancel(id, request);
    }

    @Operation(summary = "Sao chép báo giá đã từ chối / hết hạn / huỷ thành báo giá nháp mới")
    @UserAction(value = "QUOTATION_COPY", entityType = "Quotation", entityId = "#result.id")
    @PostMapping("/{id:[0-9a-fA-F\\-]{36}}/copy")
    public QuotationResponse copy(@PathVariable UUID id) {
        requireSales();
        return quotationService.copy(id);
    }

    @Operation(summary = "Khách đồng ý: tạo đơn hàng từ báo giá với giá chốt")
    @UserAction(value = "QUOTATION_CONVERT", entityType = "Quotation", entityId = "#id")
    @PostMapping("/{id:[0-9a-fA-F\\-]{36}}/convert")
    public QuotationConvertResponse convert(
            @PathVariable UUID id, @Valid @RequestBody(required = false) QuotationConvertRequest request) {
        SecurityUtils.requirePermission(PERMISSION_ORDER_CREATE, SALES_ROLES);
        return quotationService.convertToOrder(id, request);
    }

    private void requireSales() {
        SecurityUtils.requirePermission(PERMISSION_ORDER_CREATE, SALES_ROLES);
    }
}
