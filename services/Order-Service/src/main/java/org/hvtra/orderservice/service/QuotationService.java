package org.hvtra.orderservice.service;

import org.hvtra.orderservice.domain.enums.QuotationStatus;
import org.hvtra.orderservice.dto.request.quotation.QuotationConvertRequest;
import org.hvtra.orderservice.dto.request.quotation.QuotationFinalizeRequest;
import org.hvtra.orderservice.dto.request.quotation.QuotationReasonRequest;
import org.hvtra.orderservice.dto.request.quotation.QuotationUpsertRequest;
import org.hvtra.orderservice.dto.response.quotation.QuotationConvertResponse;
import org.hvtra.orderservice.dto.response.quotation.QuotationPricingPreviewResponse;
import org.hvtra.orderservice.dto.response.quotation.QuotationResponse;
import org.hvtra.orderservice.dto.response.quotation.QuotationSummaryResponse;
import org.springframework.data.domain.Page;

import java.time.LocalDate;
import java.util.UUID;

/** Báo giá của luồng Đặt hàng từ xa. */
public interface QuotationService {

    Page<QuotationSummaryResponse> search(String keyword, QuotationStatus status, UUID customerId,
                                          LocalDate fromDate, LocalDate toDate, int page, int size);

    QuotationResponse getById(UUID id);

    QuotationResponse getByOrderId(UUID orderId);

    QuotationResponse create(QuotationUpsertRequest request);

    QuotationResponse update(UUID id, QuotationUpsertRequest request);

    /** Xem trước hộp thoại xác nhận chốt giá, không lưu gì. */
    QuotationPricingPreviewResponse previewFinalize(UUID id, QuotationFinalizeRequest request);

    QuotationResponse finalizePrice(UUID id, QuotationFinalizeRequest request);

    QuotationResponse markSent(UUID id);

    QuotationResponse reopen(UUID id, QuotationReasonRequest request);

    QuotationResponse reject(UUID id, QuotationReasonRequest request);

    QuotationResponse cancel(UUID id, QuotationReasonRequest request);

    QuotationResponse copy(UUID id);

    QuotationConvertResponse convertToOrder(UUID id, QuotationConvertRequest request);

    /** Chuyển các báo giá đã gửi mà quá hạn hiệu lực sang EXPIRED. Trả về số báo giá đã chuyển. */
    int expireOverdue();
}
