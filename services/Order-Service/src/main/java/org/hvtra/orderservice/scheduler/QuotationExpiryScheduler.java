package org.hvtra.orderservice.scheduler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hvtra.orderservice.service.QuotationService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Báo giá đã gửi khách mà quá hạn hiệu lực thì chuyển sang Hết hạn. Chạy mỗi giờ (mặc định). */
@Component
@RequiredArgsConstructor
@Slf4j
public class QuotationExpiryScheduler {

    private final QuotationService quotationService;

    @Scheduled(fixedDelayString = "${order.quotation-expiry.delay-ms:3600000}",
            initialDelayString = "${order.quotation-expiry.initial-delay-ms:120000}")
    public void expireOverdueQuotations() {
        try {
            int expired = quotationService.expireOverdue();
            if (expired > 0) {
                log.info("Đã chuyển {} báo giá quá hạn sang Hết hạn", expired);
            }
        } catch (RuntimeException ex) {
            log.warn("Lỗi khi quét báo giá quá hạn: {}", ex.getMessage(), ex);
        }
    }
}
