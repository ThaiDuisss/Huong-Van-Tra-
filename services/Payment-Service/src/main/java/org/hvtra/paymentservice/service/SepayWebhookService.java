package org.hvtra.paymentservice.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hvtra.paymentservice.config.SepayProperties;
import org.hvtra.paymentservice.domain.entity.Payment;
import org.hvtra.paymentservice.domain.entity.PaymentAttempt;
import org.hvtra.paymentservice.domain.entity.PaymentTransaction;
import org.hvtra.paymentservice.domain.entity.PaymentWebhookEvent;
import org.hvtra.paymentservice.domain.enums.PaymentAttemptStatus;
import org.hvtra.paymentservice.domain.enums.PaymentMethod;
import org.hvtra.paymentservice.domain.enums.PaymentProvider;
import org.hvtra.paymentservice.domain.enums.PaymentStatus;
import org.hvtra.paymentservice.domain.enums.PaymentTransactionStatus;
import org.hvtra.paymentservice.domain.enums.PaymentTransactionType;
import org.hvtra.paymentservice.domain.enums.SepayWebhookStatus;
import org.hvtra.paymentservice.dto.request.SepayWebhookRequest;
import org.hvtra.paymentservice.dto.response.SepayWebhookResponse;
import org.hvtra.paymentservice.outbox.service.PaymentOutboxPublisher;
import org.hvtra.paymentservice.repository.PaymentAttemptRepository;
import org.hvtra.paymentservice.repository.PaymentRepository;
import org.hvtra.paymentservice.repository.PaymentTransactionRepository;
import org.hvtra.paymentservice.repository.PaymentWebhookEventRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
@RequiredArgsConstructor
@Slf4j
public class SepayWebhookService {

    private static final String CURRENCY_VND = "VND";
    private static final String TRANSFER_IN = "in";
    private static final DateTimeFormatter SEPAY_DATE_TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * Payment code hiện tại generate dạng HVTRA + yyMMddHHmmssSSS.
     * Dùng fallback khi SePay không truyền field code.
     */
    private static final Pattern PAYMENT_CODE_PATTERN =
            Pattern.compile("\\bHVTRA[A-Z0-9]{6,30}\\b", Pattern.CASE_INSENSITIVE);

    private final SepayProperties properties;
    private final ObjectMapper objectMapper;

    private final PaymentRepository paymentRepository;
    private final PaymentAttemptRepository paymentAttemptRepository;
    private final PaymentTransactionRepository paymentTransactionRepository;
    private final PaymentWebhookEventRepository paymentWebhookEventRepository;
    private final PaymentOutboxPublisher paymentOutboxPublisher;

    @Transactional
    public SepayWebhookResponse handle(
            String rawBody,
            String signature,
            String timestamp,
            String authorization
    ) {
        verifyAuthorization(authorization);

        SepayWebhookRequest request = parseRequest(rawBody);
        String providerEventId = validateAndGetProviderEventId(request);

        if (paymentWebhookEventRepository.existsByProviderAndProviderEventId(
                PaymentProvider.SEPAY,
                providerEventId
        )) {
            return SepayWebhookResponse.of(true);
        }

        PaymentWebhookEvent webhookEvent = createWebhookEvent(request, rawBody, providerEventId);
        paymentWebhookEventRepository.save(webhookEvent);

        if (!TRANSFER_IN.equalsIgnoreCase(request.getTransferType())) {
            webhookEvent.markFailed("Bỏ qua giao dịch tiền ra: " + request.getTransferType());
            paymentWebhookEventRepository.save(webhookEvent);
            return SepayWebhookResponse.of(true);
        }

        String paymentCode = resolvePaymentCode(request);
        webhookEvent.setPaymentCode(paymentCode);

        if (!StringUtils.hasText(paymentCode)) {
            webhookEvent.markNeedReview("Không tìm thấy paymentCode trong webhook", null);
            paymentWebhookEventRepository.save(webhookEvent);
            return SepayWebhookResponse.of(true);
        }

        PaymentAttempt attempt = paymentAttemptRepository
                .findTopByTransferContentAndProviderOrderByCreatedAtDesc(
                        paymentCode,
                        PaymentProvider.SEPAY
                )
                .orElse(null);

        if (attempt == null) {
            webhookEvent.markNeedReview("Không tìm thấy payment attempt với paymentCode=" + paymentCode, null);
            paymentWebhookEventRepository.save(webhookEvent);
            return SepayWebhookResponse.of(true);
        }

        Payment payment = attempt.getPayment();
        webhookEvent.setMatchedPaymentId(payment.getId());

        String externalTransactionId = providerEventId;

        if (paymentTransactionRepository.existsByProviderAndExternalTransactionId(
                PaymentProvider.SEPAY,
                externalTransactionId
        )) {
            webhookEvent.markProcessed(payment.getId());
            paymentWebhookEventRepository.save(webhookEvent);
            return SepayWebhookResponse.of(true);
        }

        BigDecimal paidAmount = normalizeMoney(request.getTransferAmount());
        BigDecimal expectedAmount = normalizeMoney(attempt.getAmountExpected());
        LocalDateTime paidAt = parseTransactionDate(request.getTransactionDate());

        PaymentTransaction transaction = PaymentTransaction.builder()
                .payment(payment)
                .attempt(attempt)
                .transactionType(PaymentTransactionType.PAYMENT)
                .method(PaymentMethod.BANK_TRANSFER)
                .provider(PaymentProvider.SEPAY)
                .status(PaymentTransactionStatus.RECEIVED)
                .amount(paidAmount)
                .currency(CURRENCY_VND)
                .externalTransactionId(externalTransactionId)
                .referenceCode(request.getReferenceCode())
                .gateway(request.getGateway())
                .bankAccountNumber(request.getAccountNumber())
                .transferContent(request.getContent())
                .paidAt(paidAt)
                .rawPayload(rawBody)
                .build();

        // Đã đủ tiền, hoặc QR này đã được trả rồi (vd khách quét lại QR tiền cọc): không cộng tiền lần nữa.
        if (payment.getStatus() == PaymentStatus.PAID || attempt.getStatus() == PaymentAttemptStatus.SUCCEEDED) {
            transaction.setStatus(PaymentTransactionStatus.DUPLICATE);
            transaction.setReviewReason(payment.getStatus() == PaymentStatus.PAID
                    ? "Payment đã PAID trước đó"
                    : "QR này đã được thanh toán trước đó");
            PaymentTransaction savedTransaction = paymentTransactionRepository.save(transaction);
            webhookEvent.markProcessed(payment.getId());
            paymentWebhookEventRepository.save(webhookEvent);
            return SepayWebhookResponse.of(true);
        }

        // Tiền về sau khi QR hết hạn hoặc thu ngân đã huỷ phiên: không tự ghi PAID, giữ lại để đối soát tay.
        boolean sessionClosed = payment.getStatus() == PaymentStatus.EXPIRED
                || payment.getStatus() == PaymentStatus.CANCELLED
                || attempt.getStatus() == PaymentAttemptStatus.EXPIRED
                || attempt.getStatus() == PaymentAttemptStatus.CANCELLED;

        if (paidAmount.compareTo(expectedAmount) == 0 && !sessionClosed) {
            markPaymentSucceeded(payment, attempt, transaction, paidAmount, paidAt);
            webhookEvent.markProcessed(payment.getId());

            PaymentTransaction savedTransaction = paymentTransactionRepository.save(transaction);
            paymentAttemptRepository.save(attempt);
            Payment savedPayment = paymentRepository.save(payment);
            paymentWebhookEventRepository.save(webhookEvent);

            paymentOutboxPublisher.publishSucceeded(savedPayment, savedTransaction);
            return SepayWebhookResponse.of(true);
        }

        String reason = sessionClosed
                ? "Tiền về sau khi phiên thanh toán đã " + (payment.getStatus() == PaymentStatus.CANCELLED
                        || attempt.getStatus() == PaymentAttemptStatus.CANCELLED ? "huỷ" : "hết hạn 15 phút")
                        + ". Số tiền=" + paidAmount
                : "Số tiền chuyển khoản không khớp. Expected="
                        + expectedAmount
                        + ", actual="
                        + paidAmount;

        markPaymentNeedReview(payment, attempt, transaction, paidAmount, reason);
        webhookEvent.markNeedReview(reason, payment.getId());

        PaymentTransaction savedTransaction = paymentTransactionRepository.save(transaction);
        paymentAttemptRepository.save(attempt);
        Payment savedPayment = paymentRepository.save(payment);
        paymentWebhookEventRepository.save(webhookEvent);

        paymentOutboxPublisher.publishNeedReview(savedPayment, attempt, savedTransaction, reason);
        return SepayWebhookResponse.of(true);
    }

    /**
     * Chỉ chấp nhận webhook mang đúng API key đã cấu hình ở SePay ({@code payment.sepay.secret}).
     * Chưa cấu hình secret thì bỏ qua (môi trường dev) nhưng ghi cảnh báo.
     */
    private void verifyAuthorization(String authorization) {
        String secret = properties.getSecret();

        if (!StringUtils.hasText(secret)) {
            log.warn("payment.sepay.secret chưa cấu hình: webhook SePay không được xác thực");
            return;
        }

        String expectedApiKeyHeader = "Apikey " + secret;
        String expectedBearerHeader = "Bearer " + secret;

        if (!expectedApiKeyHeader.equals(authorization)
                && !expectedBearerHeader.equals(authorization)) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Invalid SePay webhook authorization"
            );
        }
    }

    private SepayWebhookRequest parseRequest(String rawBody) {
        try {
            return objectMapper.readValue(rawBody, SepayWebhookRequest.class);
        } catch (Exception ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid SePay webhook payload",
                    ex
            );
        }
    }

    private String validateAndGetProviderEventId(SepayWebhookRequest request) {
        if (request == null || request.getId() == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "SePay webhook id không được null"
            );
        }

        if (request.getTransferAmount() == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "SePay transferAmount không được null"
            );
        }

        return String.valueOf(request.getId());
    }

    private PaymentWebhookEvent createWebhookEvent(
            SepayWebhookRequest request,
            String rawBody,
            String providerEventId
    ) {
        return PaymentWebhookEvent.builder()
                .provider(PaymentProvider.SEPAY)
                .providerEventId(providerEventId)
                .referenceCode(request.getReferenceCode())
                .paymentCode(resolvePaymentCode(request))
                .status(SepayWebhookStatus.RECEIVED)
                .transferType(request.getTransferType())
                .transferAmount(normalizeMoney(request.getTransferAmount()))
                .transactionDate(parseTransactionDate(request.getTransactionDate()))
                .rawPayload(rawBody)
                .build();
    }

    /**
     * Cộng số vừa nhận vào số đã thu trước đó (tiền cọc khi đang chờ phần còn lại): đủ thì PAID, chưa đủ (vừa trả
     * cọc) thì PARTIALLY_PAID.
     */
    private void markPaymentSucceeded(
            Payment payment,
            PaymentAttempt attempt,
            PaymentTransaction transaction,
            BigDecimal paidAmount,
            LocalDateTime paidAt
    ) {
        BigDecimal paidBefore = payment.getStatus() == PaymentStatus.WAITING_REMAINING
                ? normalizeMoney(payment.getAmountPaid())
                : BigDecimal.ZERO;
        BigDecimal totalPaid = paidBefore.add(paidAmount);
        boolean fullyPaid = totalPaid.compareTo(normalizeMoney(payment.getAmountRequired())) >= 0;
        payment.setStatus(fullyPaid ? PaymentStatus.PAID : PaymentStatus.PARTIALLY_PAID);
        payment.setAmountPaid(totalPaid);
        payment.setFailureReason(null);
        payment.setReviewReason(null);
        payment.setExpiresAt(null);
        payment.setCompletedAt(fullyPaid ? (paidAt == null ? LocalDateTime.now() : paidAt) : null);

        attempt.setStatus(PaymentAttemptStatus.SUCCEEDED);
        attempt.setCompletedAt(LocalDateTime.now());

        transaction.setStatus(PaymentTransactionStatus.MATCHED);
        transaction.setReviewReason(null);
    }

    private void markPaymentNeedReview(
            Payment payment,
            PaymentAttempt attempt,
            PaymentTransaction transaction,
            BigDecimal paidAmount,
            String reason
    ) {
        BigDecimal paidBefore = payment.getStatus() == PaymentStatus.WAITING_REMAINING
                || payment.getStatus() == PaymentStatus.PARTIALLY_PAID
                ? normalizeMoney(payment.getAmountPaid())
                : BigDecimal.ZERO;
        payment.setStatus(PaymentStatus.NEED_REVIEW);
        payment.setAmountPaid(paidBefore.add(paidAmount));
        payment.setReviewReason(reason);

        attempt.setStatus(PaymentAttemptStatus.NEED_REVIEW);

        transaction.setStatus(PaymentTransactionStatus.NEED_REVIEW);
        transaction.setReviewReason(reason);
    }

    private String resolvePaymentCode(SepayWebhookRequest request) {
        if (request == null) {
            return null;
        }

        if (StringUtils.hasText(request.getCode())) {
            return request.getCode().trim().toUpperCase();
        }

        return extractPaymentCodeFromContent(request.getContent());
    }

    private String extractPaymentCodeFromContent(String content) {
        if (!StringUtils.hasText(content)) {
            return null;
        }

        Matcher matcher = PAYMENT_CODE_PATTERN.matcher(content.toUpperCase());
        if (!matcher.find()) {
            return null;
        }

        return matcher.group();
    }

    private LocalDateTime parseTransactionDate(String transactionDate) {
        if (!StringUtils.hasText(transactionDate)) {
            return LocalDateTime.now();
        }

        try {
            return LocalDateTime.parse(transactionDate, SEPAY_DATE_TIME_FORMAT);
        } catch (Exception ex) {
            return LocalDateTime.now();
        }
    }

    private BigDecimal normalizeMoney(BigDecimal value) {
        if (value == null) {
            return BigDecimal.ZERO;
        }

        return value.setScale(0, RoundingMode.HALF_UP);
    }
}
