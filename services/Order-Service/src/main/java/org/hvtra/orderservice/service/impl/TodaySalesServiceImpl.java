package org.hvtra.orderservice.service.impl;

import lombok.RequiredArgsConstructor;
import org.hvtra.orderservice.domain.entity.Order;
import org.hvtra.orderservice.domain.enums.OrderStatus;
import org.hvtra.orderservice.domain.enums.PaymentStatus;
import org.hvtra.orderservice.dto.response.TodaySalesItemResponse;
import org.hvtra.orderservice.dto.response.TodaySalesSummaryResponse;
import org.hvtra.orderservice.dto.response.TodaySalesPageResponse;
import org.hvtra.orderservice.repository.OrderRepository;
import org.hvtra.orderservice.service.TodaySalesService;
import org.hvtra.orderservice.service.helper.OrderAmountCalculator;
import org.hvtra.orderservice.service.helper.OrderDateTimeHelper;
import org.hvtra.orderservice.service.query.OrderQueryCriteriaBuilder;
import org.hvtra.orderservice.service.support.OrderResponseAssembler;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class TodaySalesServiceImpl implements TodaySalesService {

    private final OrderRepository orderRepository;
    private final OrderQueryCriteriaBuilder orderQueryCriteriaBuilder;
    private final OrderDateTimeHelper orderDateTimeHelper;
    private final OrderAmountCalculator orderAmountCalculator;
    private final OrderResponseAssembler orderResponseAssembler;

    @Override
    @Transactional(readOnly = true)
    public Page<TodaySalesItemResponse> getTodaySales(
            OrderStatus status,
            PaymentStatus paymentStatus,
            String paymentMethod,
            int page,
            int size
    ) {
        LocalDate today = orderDateTimeHelper.today();
        Pageable pageable = PageRequest.of(
                Math.max(page, 0),
                Math.min(Math.max(size, 1), 200),
                Sort.by(Sort.Direction.DESC, "createdAt")
        );

        List<Order> dayOrders = orderRepository.findAll(
                        orderQueryCriteriaBuilder.build(null, null, paymentStatus, null, today, today),
                        Sort.by(Sort.Direction.DESC, "createdAt")
                )
                .stream()
                .filter(order -> order.getStatus() != OrderStatus.DRAFT)
                .toList();
        Map<String, Long> statusCounts = new LinkedHashMap<>(Map.of(
                "ALL", 0L, "PENDING_PAYMENT", 0L, "COMPLETED", 0L, "CANCELLED", 0L));
        Map<String, Long> paymentCounts = new LinkedHashMap<>(Map.of(
                "ALL", 0L, "CASH", 0L, "BANK_TRANSFER", 0L, "DEBT", 0L));
        List<TodaySalesItemResponse> filteredItems = new ArrayList<>();
        for (Order order : dayOrders) {
            TodaySalesItemResponse item = orderResponseAssembler.toTodaySalesItemResponse(order);
            boolean matchesMethod = orderResponseAssembler.paymentMethodMatches(item, paymentMethod);
            boolean matchesStatus = matchesSalesStatus(order, status);
            if (matchesMethod) {
                statusCounts.merge("ALL", 1L, Long::sum);
                if (orderAmountCalculator.isPendingPaymentSale(order)) statusCounts.merge("PENDING_PAYMENT", 1L, Long::sum);
                if (orderAmountCalculator.isCompletedSale(order)) statusCounts.merge("COMPLETED", 1L, Long::sum);
                if (order.getStatus() == OrderStatus.CANCELLED) statusCounts.merge("CANCELLED", 1L, Long::sum);
            }
            if (matchesStatus) {
                paymentCounts.merge("ALL", 1L, Long::sum);
                String method = orderResponseAssembler.normalizePaymentMethod(item.getPaymentMethod());
                if (method != null) paymentCounts.merge(method, 1L, Long::sum);
            }
            if (matchesStatus && matchesMethod) filteredItems.add(item);
        }
        int start = (int) Math.min(pageable.getOffset(), filteredItems.size());
        int end = Math.min(start + pageable.getPageSize(), filteredItems.size());

        return new TodaySalesPageResponse(filteredItems.subList(start, end), pageable, filteredItems.size(),
                statusCounts, paymentCounts);
    }

    // Today-sales uses these two tabs for financial groups, matching its summary and POS labels.
    // Other order-list endpoints retain their exact lifecycle-status filtering.
    private boolean matchesSalesStatus(Order order, OrderStatus status) {
        if (status == OrderStatus.COMPLETED) return orderAmountCalculator.isCompletedSale(order);
        if (status == OrderStatus.PENDING_PAYMENT) return orderAmountCalculator.isPendingPaymentSale(order);
        return status == null || order.getStatus() == status;
    }

    @Override
    @Transactional(readOnly = true)
    public TodaySalesSummaryResponse getTodaySalesSummary() {
        LocalDate today = orderDateTimeHelper.today();
        List<Order> todayOrders = orderRepository.findAll(
                orderQueryCriteriaBuilder.build(null, null, null, null, today, today)
        );
        return orderAmountCalculator.calculateTodaySalesSummary(todayOrders);
    }
}
