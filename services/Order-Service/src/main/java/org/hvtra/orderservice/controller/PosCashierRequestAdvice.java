package org.hvtra.orderservice.controller;

import lombok.RequiredArgsConstructor;
import org.hvtra.orderservice.dto.request.AddDraftBundleItemRequest;
import org.hvtra.orderservice.dto.request.AddDraftOrderItemRequest;
import org.hvtra.orderservice.dto.request.CreateOrderRequest;
import org.hvtra.orderservice.service.support.PosCashierResolver;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

import java.lang.reflect.Type;

/**
 * Enriches new POS invoices at the authenticated HTTP boundary.
 * Existing drafts retain their original seller when a different employee checks out.
 */
@RestControllerAdvice(assignableTypes = {OrderController.class, OrderCustomBundleController.class})
@RequiredArgsConstructor
public class PosCashierRequestAdvice extends RequestBodyAdviceAdapter {
    private final PosCashierResolver resolver;

    @Override
    public boolean supports(MethodParameter parameter, Type targetType,
                            Class<? extends HttpMessageConverter<?>> converterType) {
        return targetType == AddDraftOrderItemRequest.class || targetType == AddDraftBundleItemRequest.class
                || targetType == CreateOrderRequest.class;
    }

    @Override
    public Object afterBodyRead(Object body, HttpInputMessage inputMessage, MethodParameter parameter,
                                Type targetType, Class<? extends HttpMessageConverter<?>> converterType) {
        if (body instanceof AddDraftOrderItemRequest request && request.getOrderId() == null) {
            var cashier = resolver.currentCashier();
            request.setCashierId(cashier.id());
            request.setCashierNameSnapshot(cashier.name());
        } else if (body instanceof AddDraftBundleItemRequest request && request.getOrderId() == null) {
            var cashier = resolver.currentCashier();
            request.setCashierId(cashier.id());
            request.setCashierNameSnapshot(cashier.name());
        } else if (body instanceof CreateOrderRequest request && request.getOrderId() == null) {
            var cashier = resolver.currentCashier();
            request.setCashierId(cashier.id());
            request.setCashierNameSnapshot(cashier.name());
        }
        return body;
    }
}
