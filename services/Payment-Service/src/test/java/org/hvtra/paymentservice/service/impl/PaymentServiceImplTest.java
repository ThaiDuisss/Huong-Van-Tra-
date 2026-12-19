package org.hvtra.paymentservice.service.impl;

import org.hvtra.commonservice.common_core.exception.BusinessException;
import org.hvtra.paymentservice.config.SepayProperties;
import org.hvtra.paymentservice.domain.entity.Payment;
import org.hvtra.paymentservice.domain.entity.PaymentTransaction;
import org.hvtra.paymentservice.domain.enums.PaymentMethod;
import org.hvtra.paymentservice.domain.enums.PaymentProvider;
import org.hvtra.paymentservice.domain.enums.PaymentStatus;
import org.hvtra.paymentservice.domain.enums.PaymentTransactionStatus;
import org.hvtra.paymentservice.domain.enums.PaymentTransactionType;
import org.hvtra.paymentservice.dto.request.CheckoutRequest;
import org.hvtra.paymentservice.dto.request.RefundPaymentRequest;
import org.hvtra.paymentservice.dto.request.RefundSummaryLookupRequest;
import org.hvtra.paymentservice.dto.request.RefundSummaryLookupRequest.RefundSummaryLookupItem;
import org.hvtra.paymentservice.dto.response.PaymentCheckoutResponse;
import org.hvtra.paymentservice.dto.response.PaymentRefundResponse;
import org.hvtra.paymentservice.repository.PaymentAttemptRepository;
import org.hvtra.paymentservice.repository.PaymentRepository;
import org.hvtra.paymentservice.repository.PaymentTransactionRepository;
import org.hvtra.paymentservice.service.SepayQrCodeGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.hvtra.paymentservice.outbox.service.PaymentOutboxPublisher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.TimeZone;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentServiceImplTest {

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private PaymentAttemptRepository paymentAttemptRepository;

    @Mock
    private PaymentTransactionRepository paymentTransactionRepository;

    @Mock
    private SepayQrCodeGenerator sepayQrCodeGenerator;

    @Mock
    private SepayProperties sepayProperties;

    @Mock
    private PaymentOutboxPublisher paymentOutboxPublisher;

    private PaymentServiceImpl service;
    private UUID orderId;
    private UUID returnId;

    @BeforeEach
    void setUp() {
        service = new PaymentServiceImpl(
                paymentRepository,
                paymentAttemptRepository,
                paymentTransactionRepository,
                sepayQrCodeGenerator,
                sepayProperties,
                paymentOutboxPublisher
        );
        orderId = UUID.randomUUID();
        returnId = UUID.randomUUID();
    }

    @Test
    void refundOrderReturnCreatesCashRefundAndMarksPartiallyRefunded() {
        Payment payment = payment(PaymentMethod.CASH, PaymentStatus.PAID, "200000", "0");
        RefundPaymentRequest request = refundRequest("80000");
        when(paymentRepository.findByOrderIdForUpdate(orderId)).thenReturn(Optional.of(payment));
        when(paymentTransactionRepository.findByRefundReference(returnId.toString())).thenReturn(Optional.empty());
        when(paymentTransactionRepository.save(any())).thenAnswer(invocation -> {
            PaymentTransaction transaction = invocation.getArgument(0);
            transaction.setId(UUID.randomUUID());
            return transaction;
        });
        when(paymentRepository.save(payment)).thenReturn(payment);

        PaymentRefundResponse response = service.refundOrderReturn(orderId, request);

        assertEquals(new BigDecimal("80000"), response.getRefundAmount());
        assertEquals(new BigDecimal("80000"), response.getTotalAmountRefunded());
        assertEquals("PARTIALLY_REFUNDED", response.getPaymentStatus());
        assertEquals(PaymentStatus.PARTIALLY_REFUNDED, payment.getStatus());
        assertEquals(new BigDecimal("80000"), payment.getAmountRefunded());

        ArgumentCaptor<PaymentTransaction> captor = ArgumentCaptor.forClass(PaymentTransaction.class);
        verify(paymentTransactionRepository).save(captor.capture());
        PaymentTransaction savedTransaction = captor.getValue();
        assertEquals(PaymentTransactionType.REFUND, savedTransaction.getTransactionType());
        assertEquals(PaymentTransactionStatus.SUCCEEDED, savedTransaction.getStatus());
        assertEquals(returnId.toString(), savedTransaction.getRefundReference());
    }

    @Test
    void refundOrderReturnReturnsExistingSucceededRefundForSameReturnId() {
        Payment payment = payment(PaymentMethod.CASH, PaymentStatus.PARTIALLY_REFUNDED, "200000", "80000");
        PaymentTransaction existingTransaction = PaymentTransaction.builder()
                .payment(payment)
                .transactionType(PaymentTransactionType.REFUND)
                .method(PaymentMethod.CASH)
                .provider(PaymentProvider.INTERNAL)
                .status(PaymentTransactionStatus.SUCCEEDED)
                .amount(new BigDecimal("80000"))
                .refundReference(returnId.toString())
                .build();
        existingTransaction.setId(UUID.randomUUID());
        when(paymentRepository.findByOrderIdForUpdate(orderId)).thenReturn(Optional.of(payment));
        when(paymentTransactionRepository.findByRefundReference(returnId.toString()))
                .thenReturn(Optional.of(existingTransaction));

        PaymentRefundResponse response = service.refundOrderReturn(orderId, refundRequest("80000"));

        assertSame(existingTransaction.getId(), response.getRefundTransactionId());
        assertEquals(new BigDecimal("80000"), response.getRefundAmount());
        verify(paymentTransactionRepository, never()).save(any());
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void refundOrderReturnRejectsBankTransfer() {
        Payment payment = payment(PaymentMethod.BANK_TRANSFER, PaymentStatus.PAID, "200000", "0");
        when(paymentRepository.findByOrderIdForUpdate(orderId)).thenReturn(Optional.of(payment));
        when(paymentTransactionRepository.findByRefundReference(returnId.toString())).thenReturn(Optional.empty());

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> service.refundOrderReturn(orderId, refundRequest("80000"))
        );

        assertEquals("Refund method is not supported yet", exception.getMessage());
        verify(paymentTransactionRepository, never()).save(any());
    }

    @Test
    void refundOrderReturnRejectsAmountAboveRemainingRefundable() {
        Payment payment = payment(PaymentMethod.CASH, PaymentStatus.PARTIALLY_REFUNDED, "200000", "150000");
        when(paymentRepository.findByOrderIdForUpdate(orderId)).thenReturn(Optional.of(payment));
        when(paymentTransactionRepository.findByRefundReference(returnId.toString())).thenReturn(Optional.empty());

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> service.refundOrderReturn(orderId, refundRequest("60000"))
        );

        assertEquals("Refund amount exceeds remaining refundable amount", exception.getMessage());
        verify(paymentTransactionRepository, never()).save(any());
    }

    @Test
    void lookupRefundSummariesReturnsNotFoundWhenPaymentDoesNotExist() {
        org.hvtra.paymentservice.dto.request.RefundSummaryLookupRequest request =
                new org.hvtra.paymentservice.dto.request.RefundSummaryLookupRequest(
                        java.util.List.of(new org.hvtra.paymentservice.dto.request.RefundSummaryLookupRequest.RefundSummaryLookupItem(returnId, orderId))
                );
        when(paymentRepository.findByOrderIdInAndIsDeletedFalse(java.util.List.of(orderId))).thenReturn(java.util.List.of());
        when(paymentTransactionRepository.findRefundTransactions(
                java.util.List.of(returnId.toString()),
                PaymentTransactionType.REFUND,
                PaymentTransactionStatus.SUCCEEDED
        )).thenReturn(java.util.List.of());

        java.util.List<org.hvtra.paymentservice.dto.response.PaymentRefundSummaryResponse> responses =
                service.lookupRefundSummaries(request);

        assertEquals(1, responses.size());
        org.hvtra.paymentservice.dto.response.PaymentRefundSummaryResponse summary = responses.get(0);
        assertEquals("NOT_FOUND", summary.getRefundStatus());
        org.junit.jupiter.api.Assertions.assertNull(summary.getPaymentId());
        org.junit.jupiter.api.Assertions.assertNull(summary.getAmountPaid());
    }

    @Test
    void lookupDoesNotAssignAnotherOrdersSuccessfulRefundToTheRequestedPayment() {
        Payment own = payment(PaymentMethod.CASH, PaymentStatus.PAID, "500000", "0");
        Payment other = payment(PaymentMethod.CASH, PaymentStatus.REFUNDED, "50000", "50000");
        other.setOrderId(UUID.randomUUID());
        PaymentTransaction transaction = PaymentTransaction.builder()
                .id(UUID.randomUUID()).payment(other).transactionType(PaymentTransactionType.REFUND)
                .status(PaymentTransactionStatus.SUCCEEDED).amount(new BigDecimal("50000"))
                .refundReference(returnId.toString()).build();
        when(paymentRepository.findByOrderIdInAndIsDeletedFalse(List.of(orderId))).thenReturn(List.of(own));
        when(paymentTransactionRepository.findRefundTransactions(List.of(returnId.toString()),
                PaymentTransactionType.REFUND, PaymentTransactionStatus.SUCCEEDED)).thenReturn(List.of(transaction));
        var summary = service.lookupRefundSummaries(new RefundSummaryLookupRequest(
                List.of(new RefundSummaryLookupItem(returnId, orderId)))).getFirst();
        assertEquals(own.getId(), summary.getPaymentId());
        assertNull(summary.getRefundTransactionId());
        assertNull(summary.getRefundAmount());
    }

    @Test
    void lookupDoesNotAttachTransactionWhenRequestedOrderHasNoPayment() {
        Payment other = payment(PaymentMethod.CASH, PaymentStatus.REFUNDED, "50000", "50000");
        other.setOrderId(UUID.randomUUID());
        PaymentTransaction transaction = PaymentTransaction.builder()
                .id(UUID.randomUUID()).payment(other).transactionType(PaymentTransactionType.REFUND)
                .status(PaymentTransactionStatus.SUCCEEDED).amount(new BigDecimal("50000"))
                .refundReference(returnId.toString()).build();
        when(paymentRepository.findByOrderIdInAndIsDeletedFalse(List.of(orderId))).thenReturn(List.of());
        when(paymentTransactionRepository.findRefundTransactions(List.of(returnId.toString()),
                PaymentTransactionType.REFUND, PaymentTransactionStatus.SUCCEEDED)).thenReturn(List.of(transaction));

        var summary = service.lookupRefundSummaries(new RefundSummaryLookupRequest(
                List.of(new RefundSummaryLookupItem(returnId, orderId)))).getFirst();

        assertEquals("NOT_FOUND", summary.getRefundStatus());
        assertNull(summary.getPaymentId());
        assertNull(summary.getRefundTransactionId());
        assertNull(summary.getRefundAmount());
    }

    @Test
    void refundOrderReturnRecordsPaidAtInVietnamBusinessTimezoneUnderUtcJvm() {
        TimeZone previous = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            Payment payment = payment(PaymentMethod.CASH, PaymentStatus.PAID, "200000", "0");
            when(paymentRepository.findByOrderIdForUpdate(orderId)).thenReturn(Optional.of(payment));
            when(paymentTransactionRepository.findByRefundReference(returnId.toString())).thenReturn(Optional.empty());
            when(paymentTransactionRepository.save(any(PaymentTransaction.class))).thenAnswer(invocation -> {
                PaymentTransaction saved = invocation.getArgument(0);
                saved.setId(UUID.randomUUID());
                return saved;
            });
            when(paymentRepository.save(any(Payment.class))).thenAnswer(invocation -> invocation.getArgument(0));

            LocalDateTime beforeVn = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"));
            PaymentRefundResponse response = service.refundOrderReturn(orderId, refundRequest("50000"));
            LocalDateTime afterVn = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"));

            assertEquals(true, !response.getRefundedAt().isBefore(beforeVn.minusSeconds(2))
                    && !response.getRefundedAt().isAfter(afterVn.plusSeconds(2)));
            assertEquals(true, Math.abs(Duration.between(LocalDateTime.now(ZoneId.of("UTC")), response.getRefundedAt()).toHours()) >= 6);
        } finally {
            TimeZone.setDefault(previous);
        }
    }

    @Test
    void lookupRefundSummariesDistinguishesPartiallyRefundedVsFullRefunded() {
        Payment partialPayment = payment(PaymentMethod.CASH, PaymentStatus.PARTIALLY_REFUNDED, "500000", "200000");
        PaymentTransaction transaction = PaymentTransaction.builder()
                .payment(partialPayment)
                .transactionType(PaymentTransactionType.REFUND)
                .method(PaymentMethod.CASH)
                .provider(PaymentProvider.INTERNAL)
                .status(PaymentTransactionStatus.SUCCEEDED)
                .amount(new BigDecimal("200000"))
                .refundReference(returnId.toString())
                .build();
        transaction.setId(UUID.randomUUID());

        org.hvtra.paymentservice.dto.request.RefundSummaryLookupRequest request =
                new org.hvtra.paymentservice.dto.request.RefundSummaryLookupRequest(
                        java.util.List.of(new org.hvtra.paymentservice.dto.request.RefundSummaryLookupRequest.RefundSummaryLookupItem(returnId, orderId))
                );
        when(paymentRepository.findByOrderIdInAndIsDeletedFalse(java.util.List.of(orderId))).thenReturn(java.util.List.of(partialPayment));
        when(paymentTransactionRepository.findRefundTransactions(
                java.util.List.of(returnId.toString()),
                PaymentTransactionType.REFUND,
                PaymentTransactionStatus.SUCCEEDED
        )).thenReturn(java.util.List.of(transaction));

        java.util.List<org.hvtra.paymentservice.dto.response.PaymentRefundSummaryResponse> responses =
                service.lookupRefundSummaries(request);

        assertEquals(1, responses.size());
        org.hvtra.paymentservice.dto.response.PaymentRefundSummaryResponse summary = responses.get(0);
        assertEquals("PARTIALLY_REFUNDED", summary.getRefundStatus());
        assertEquals(new BigDecimal("500000"), summary.getAmountPaid());
        assertEquals(new BigDecimal("200000"), summary.getTotalAmountRefunded());
        assertEquals(new BigDecimal("200000"), summary.getRefundAmount());
    }

    @Test
    void lookupRefundSummariesReturnsPendingWhenPaymentPaidAndNoRefundTransaction() {
        Payment paidPayment = payment(PaymentMethod.CASH, PaymentStatus.PAID, "500000", "0");

        org.hvtra.paymentservice.dto.request.RefundSummaryLookupRequest request =
                new org.hvtra.paymentservice.dto.request.RefundSummaryLookupRequest(
                        java.util.List.of(new org.hvtra.paymentservice.dto.request.RefundSummaryLookupRequest.RefundSummaryLookupItem(returnId, orderId))
                );
        when(paymentRepository.findByOrderIdInAndIsDeletedFalse(java.util.List.of(orderId))).thenReturn(java.util.List.of(paidPayment));
        when(paymentTransactionRepository.findRefundTransactions(
                java.util.List.of(returnId.toString()),
                PaymentTransactionType.REFUND,
                PaymentTransactionStatus.SUCCEEDED
        )).thenReturn(java.util.List.of());

        java.util.List<org.hvtra.paymentservice.dto.response.PaymentRefundSummaryResponse> responses =
                service.lookupRefundSummaries(request);

        assertEquals(1, responses.size());
        org.hvtra.paymentservice.dto.response.PaymentRefundSummaryResponse summary = responses.get(0);
        assertEquals("PENDING", summary.getRefundStatus());
        assertEquals("PAID", summary.getPaymentStatus());
        assertEquals(new BigDecimal("500000"), summary.getAmountPaid());
        org.junit.jupiter.api.Assertions.assertNull(summary.getRefundTransactionId());
    }

    private RefundPaymentRequest refundRequest(String amount) {
        RefundPaymentRequest request = new RefundPaymentRequest();
        request.setReturnId(returnId);
        request.setAmount(new BigDecimal(amount));
        return request;
    }

    @Test
    void cashCheckoutWithoutDepositPaysInFull() {
        stubCashCheckout(null);

        PaymentCheckoutResponse response = service.checkout(cashRequest("200000", "250000", null));

        assertEquals("PAID", response.getStatus());
        assertEquals(new BigDecimal("200000"), response.getAmountPaid());
        assertEquals(new BigDecimal("50000"), response.getChangeAmount());
        assertEquals(new BigDecimal("200000"), savedTransaction().getAmount());
    }

    @Test
    void cashCheckoutWithDepositMarksPartiallyPaid() {
        stubCashCheckout(null);

        PaymentCheckoutResponse response = service.checkout(cashRequest("200000", "100000", "60000"));

        assertEquals("PARTIALLY_PAID", response.getStatus());
        assertEquals(new BigDecimal("200000"), response.getAmountRequired());
        assertEquals(new BigDecimal("60000"), response.getAmountPaid());
        assertEquals(new BigDecimal("40000"), response.getChangeAmount());
        assertEquals(new BigDecimal("60000"), savedTransaction().getAmount());
    }

    @Test
    void cashCheckoutAfterDepositCollectsOnlyTheRemainder() {
        Payment deposited = payment(PaymentMethod.CASH, PaymentStatus.PARTIALLY_PAID, "60000", "0");
        deposited.setAmountRequired(new BigDecimal("200000"));
        stubCashCheckout(deposited);

        PaymentCheckoutResponse response = service.checkout(cashRequest("200000", "150000", null));

        assertEquals("PAID", response.getStatus());
        assertEquals(new BigDecimal("200000"), response.getAmountPaid());
        assertEquals(new BigDecimal("10000"), response.getChangeAmount());
        assertEquals(new BigDecimal("140000"), savedTransaction().getAmount());
        assertEquals(PaymentStatus.PAID, deposited.getStatus());
    }

    @Test
    void cashCheckoutAfterDepositRejectsWhenReceivedLessThanRemainder() {
        Payment deposited = payment(PaymentMethod.CASH, PaymentStatus.PARTIALLY_PAID, "60000", "0");
        deposited.setAmountRequired(new BigDecimal("200000"));
        when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.of(deposited));

        assertThrows(IllegalArgumentException.class,
                () -> service.checkout(cashRequest("200000", "100000", null)));
        verify(paymentTransactionRepository, never()).save(any());
    }

    @Test
    void cashDepositRejectsWhenReceivedLessThanDeposit() {
        when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class,
                () -> service.checkout(cashRequest("200000", "50000", "60000")));
    }

    @Test
    void bankTransferDepositCreatesQrForTheDepositOnly() {
        stubBankCheckout(null);
        CheckoutRequest request = cashRequest("200000", null, "60000");
        request.setPaymentMethod(PaymentMethod.BANK_TRANSFER);

        PaymentCheckoutResponse response = service.checkout(request);

        assertEquals("WAITING_PAYMENT", response.getStatus());
        assertEquals(new BigDecimal("200000"), response.getAmountRequired());
        assertEquals(new BigDecimal("60000"), response.getAmountDue());
        verify(sepayQrCodeGenerator).generate(any(), org.mockito.ArgumentMatchers.eq(new BigDecimal("60000")));
        assertEquals(new BigDecimal("60000"), savedAttempt().getAmountExpected());
    }

    @Test
    void bankTransferAfterDepositCreatesQrForTheRemainderAndKeepsTheDeposit() {
        Payment deposited = payment(PaymentMethod.CASH, PaymentStatus.PARTIALLY_PAID, "60000", "0");
        deposited.setAmountRequired(new BigDecimal("200000"));
        stubBankCheckout(deposited);
        CheckoutRequest request = cashRequest("200000", null, null);
        request.setPaymentMethod(PaymentMethod.BANK_TRANSFER);

        PaymentCheckoutResponse response = service.checkout(request);

        assertEquals("WAITING_REMAINING", response.getStatus());
        assertEquals(new BigDecimal("140000"), response.getAmountDue());
        assertEquals(new BigDecimal("60000"), deposited.getAmountPaid());
        assertEquals(new BigDecimal("140000"), savedAttempt().getAmountExpected());
    }

    @Test
    void cashCheckoutWhileRemainderQrIsOpenClosesTheQr() {
        Payment waiting = payment(PaymentMethod.BANK_TRANSFER, PaymentStatus.WAITING_REMAINING, "60000", "0");
        waiting.setAmountRequired(new BigDecimal("200000"));
        org.hvtra.paymentservice.domain.entity.PaymentAttempt attempt =
                org.hvtra.paymentservice.domain.entity.PaymentAttempt.builder()
                        .status(org.hvtra.paymentservice.domain.enums.PaymentAttemptStatus.WAITING).build();
        stubCashCheckout(waiting);
        when(paymentAttemptRepository.findTopByPaymentIdOrderByAttemptNoDesc(any())).thenReturn(Optional.of(attempt));

        PaymentCheckoutResponse response = service.checkout(cashRequest("200000", "140000", null));

        assertEquals("PAID", response.getStatus());
        assertEquals(new BigDecimal("140000"), savedTransaction().getAmount());
        assertEquals(org.hvtra.paymentservice.domain.enums.PaymentAttemptStatus.CANCELLED, attempt.getStatus());
    }

    private void stubBankCheckout(Payment existing) {
        when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.ofNullable(existing));
        when(paymentRepository.existsByOrderIdAndStatus(orderId, PaymentStatus.PAID)).thenReturn(false);
        when(paymentRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(paymentAttemptRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private org.hvtra.paymentservice.domain.entity.PaymentAttempt savedAttempt() {
        ArgumentCaptor<org.hvtra.paymentservice.domain.entity.PaymentAttempt> captor =
                ArgumentCaptor.forClass(org.hvtra.paymentservice.domain.entity.PaymentAttempt.class);
        verify(paymentAttemptRepository).save(captor.capture());
        return captor.getValue();
    }

    private void stubCashCheckout(Payment existing) {
        when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.ofNullable(existing));
        when(paymentRepository.existsByOrderIdAndStatus(orderId, PaymentStatus.PAID)).thenReturn(false);
        when(paymentRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(paymentTransactionRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private PaymentTransaction savedTransaction() {
        ArgumentCaptor<PaymentTransaction> captor = ArgumentCaptor.forClass(PaymentTransaction.class);
        verify(paymentTransactionRepository).save(captor.capture());
        return captor.getValue();
    }

    private CheckoutRequest cashRequest(String finalAmount, String receivedAmount, String depositAmount) {
        CheckoutRequest request = new CheckoutRequest();
        request.setOrderId(orderId);
        request.setOrderCode("ORD-001");
        request.setSagaId(UUID.randomUUID());
        request.setPaymentMethod(PaymentMethod.CASH);
        request.setFinalAmount(new BigDecimal(finalAmount));
        request.setReceivedAmount(receivedAmount == null ? null : new BigDecimal(receivedAmount));
        request.setDepositAmount(depositAmount == null ? null : new BigDecimal(depositAmount));
        return request;
    }

    @Test
    void cancelPendingPaymentClosesWaitingBankTransferWithoutEvent() {
        Payment payment = payment(PaymentMethod.BANK_TRANSFER, PaymentStatus.WAITING_PAYMENT, "200000", "0");
        when(paymentRepository.findByOrderIdForUpdate(orderId)).thenReturn(Optional.of(payment));
        when(paymentRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        var response = service.cancelPendingPayment(orderId);

        assertEquals("CANCELLED", response.getStatus());
        assertEquals(PaymentStatus.CANCELLED, payment.getStatus());
        org.junit.jupiter.api.Assertions.assertNotNull(payment.getCancelledAt());
        verifyNoInteractions(paymentOutboxPublisher);
    }

    @Test
    void cancelPendingPaymentRejectsPaidPayment() {
        Payment payment = payment(PaymentMethod.BANK_TRANSFER, PaymentStatus.PAID, "200000", "200000");
        when(paymentRepository.findByOrderIdForUpdate(orderId)).thenReturn(Optional.of(payment));

        assertThrows(IllegalArgumentException.class, () -> service.cancelPendingPayment(orderId));
    }

    @Test
    void confirmManualPaymentMarksNeedReviewPaymentAsPaid() {
        Payment payment = payment(PaymentMethod.BANK_TRANSFER, PaymentStatus.NEED_REVIEW, "200000", "150000");
        when(paymentRepository.findByOrderIdForUpdate(orderId)).thenReturn(Optional.of(payment));
        when(paymentRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        var response = service.confirmManualPayment(orderId,
                new org.hvtra.paymentservice.dto.request.ManualPaymentConfirmRequest("PAY-1", "đã nhận đủ"));

        assertEquals("PAID", response.getStatus());
        assertEquals(0, new BigDecimal("200000").compareTo(payment.getAmountPaid()));
        org.junit.jupiter.api.Assertions.assertNotNull(payment.getCompletedAt());
        verifyNoInteractions(paymentOutboxPublisher);
    }

    @Test
    void expireOverduePaymentsClosesWaitingBankTransfersAndPublishesExpired() {
        Payment payment = payment(PaymentMethod.BANK_TRANSFER, PaymentStatus.WAITING_PAYMENT, "200000", "0");
        when(paymentRepository.findByStatusAndMethodAndExpiresAtBefore(
                org.mockito.ArgumentMatchers.eq(PaymentStatus.WAITING_PAYMENT),
                org.mockito.ArgumentMatchers.eq(PaymentMethod.BANK_TRANSFER), any()))
                .thenReturn(java.util.List.of(payment));
        when(paymentRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        int expired = service.expireOverduePayments();

        assertEquals(1, expired);
        assertEquals(PaymentStatus.EXPIRED, payment.getStatus());
        verify(paymentOutboxPublisher).publishExpired(payment, null);
    }

    @Test
    void expiredRemainderQrKeepsTheDepositAndReturnsToPartiallyPaid() {
        Payment payment = payment(PaymentMethod.BANK_TRANSFER, PaymentStatus.WAITING_REMAINING, "60000", "0");
        payment.setAmountRequired(new BigDecimal("200000"));
        when(paymentRepository.findByStatusAndMethodAndExpiresAtBefore(
                org.mockito.ArgumentMatchers.eq(PaymentStatus.WAITING_PAYMENT),
                org.mockito.ArgumentMatchers.eq(PaymentMethod.BANK_TRANSFER), any()))
                .thenReturn(java.util.List.of());
        when(paymentRepository.findByStatusAndMethodAndExpiresAtBefore(
                org.mockito.ArgumentMatchers.eq(PaymentStatus.WAITING_REMAINING),
                org.mockito.ArgumentMatchers.eq(PaymentMethod.BANK_TRANSFER), any()))
                .thenReturn(java.util.List.of(payment));
        when(paymentRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        assertEquals(1, service.expireOverduePayments());

        assertEquals(PaymentStatus.PARTIALLY_PAID, payment.getStatus());
        assertEquals(new BigDecimal("60000"), payment.getAmountPaid());
        verify(paymentOutboxPublisher).publishExpired(payment, null);
    }

    @Test
    void cancelRemainderQrKeepsTheDeposit() {
        Payment payment = payment(PaymentMethod.BANK_TRANSFER, PaymentStatus.WAITING_REMAINING, "60000", "0");
        payment.setAmountRequired(new BigDecimal("200000"));
        when(paymentRepository.findByOrderIdForUpdate(orderId)).thenReturn(Optional.of(payment));
        when(paymentRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        var response = service.cancelPendingPayment(orderId);

        assertEquals("PARTIALLY_PAID", response.getStatus());
        assertEquals(new BigDecimal("60000"), payment.getAmountPaid());
        verifyNoInteractions(paymentOutboxPublisher);
    }

    private Payment payment(
            PaymentMethod method,
            PaymentStatus status,
            String amountPaid,
            String amountRefunded
    ) {
        Payment value = Payment.builder()
                .paymentCode("PAY-001")
                .orderId(orderId)
                .sagaId(UUID.randomUUID())
                .method(method)
                .provider(method == PaymentMethod.CASH ? PaymentProvider.INTERNAL : PaymentProvider.SEPAY)
                .status(status)
                .amountRequired(new BigDecimal(amountPaid))
                .amountPaid(new BigDecimal(amountPaid))
                .amountRefunded(new BigDecimal(amountRefunded))
                .currency("VND")
                .build();
        value.setId(UUID.randomUUID());
        value.setIsDeleted(false);
        return value;
    }
}
