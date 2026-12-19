package org.hvtra.orderservice.dto.response;

import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Map;

/** Facet counts cover the entire day, before pagination, with the other facet applied. */
public class TodaySalesPageResponse extends PageImpl<TodaySalesItemResponse> {
    private final Map<String, Long> statusCounts;
    private final Map<String, Long> paymentCounts;

    public TodaySalesPageResponse(List<TodaySalesItemResponse> content, Pageable pageable, long total,
                                  Map<String, Long> statusCounts, Map<String, Long> paymentCounts) {
        super(content, pageable, total);
        this.statusCounts = Map.copyOf(statusCounts);
        this.paymentCounts = Map.copyOf(paymentCounts);
    }

    public Map<String, Long> getStatusCounts() { return statusCounts; }
    public Map<String, Long> getPaymentCounts() { return paymentCounts; }
}
