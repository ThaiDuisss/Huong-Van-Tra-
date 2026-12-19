package org.hvtra.paymentservice.repository;

import jakarta.persistence.EntityManager;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.hvtra.paymentservice.domain.entity.CashCollection;
import org.hvtra.paymentservice.domain.entity.Payment;
import org.hvtra.paymentservice.domain.entity.PaymentAttempt;
import org.hvtra.paymentservice.domain.entity.PaymentTransaction;
import org.hvtra.paymentservice.domain.enums.PaymentMethod;
import org.hvtra.paymentservice.domain.enums.PaymentProvider;
import org.hvtra.paymentservice.domain.enums.PaymentStatus;
import org.hvtra.paymentservice.domain.enums.PaymentTransactionStatus;
import org.hvtra.paymentservice.domain.enums.PaymentTransactionType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Verifies real JPQL of PaymentTransactionRepository.findRefundTransactions on isolated H2. */
class PaymentTransactionRepositoryTest {
    private static SessionFactory factory;
    private EntityManager entityManager;
    private PaymentTransactionRepository repository;

    @BeforeAll
    static void createLocalDatabase() {
        factory = new Configuration()
                .addAnnotatedClass(Payment.class)
                .addAnnotatedClass(PaymentAttempt.class)
                .addAnnotatedClass(PaymentTransaction.class)
                .addAnnotatedClass(CashCollection.class)
                .setProperty("hibernate.connection.driver_class", "org.h2.Driver")
                .setProperty("hibernate.connection.url", "jdbc:h2:mem:payment-refund-lookup;MODE=MySQL;DB_CLOSE_DELAY=-1")
                .setProperty("hibernate.hbm2ddl.auto", "create-drop")
                .setProperty("hibernate.show_sql", "false")
                .buildSessionFactory();
    }

    @AfterAll
    static void closeDatabase() {
        if (factory != null) {
            factory.close();
        }
    }

    @BeforeEach
    void beginTransaction() {
        entityManager = factory.createEntityManager();
        entityManager.getTransaction().begin();
        repository = new JpaRepositoryFactory(entityManager).getRepository(PaymentTransactionRepository.class);
    }

    @AfterEach
    void rollbackTransaction() {
        entityManager.getTransaction().rollback();
        entityManager.close();
    }

    @Test
    void findRefundTransactionsReturnsOnlySucceededRefundsWithFetchedPayment() {
        Payment payment = Payment.builder()
                .paymentCode("PAY-REFUND-TEST-1")
                .orderId(UUID.randomUUID())
                .orderCode("ORD-TEST-1")
                .sagaId(UUID.randomUUID())
                .method(PaymentMethod.CASH)
                .provider(PaymentProvider.INTERNAL)
                .status(PaymentStatus.PARTIALLY_REFUNDED)
                .amountRequired(new BigDecimal("200000.00"))
                .amountPaid(new BigDecimal("200000.00"))
                .amountRefunded(new BigDecimal("95000.00"))
                .currency("VND")
                .build();
        entityManager.persist(payment);

        UUID settledOne = UUID.randomUUID();
        UUID settledTwo = UUID.randomUUID();
        UUID failedRef = UUID.randomUUID();
        UUID pendingRef = UUID.randomUUID();
        UUID paymentTxRef = UUID.randomUUID();

        persistTx(payment, PaymentTransactionType.REFUND, PaymentTransactionStatus.SUCCEEDED, "50000.00", settledOne);
        persistTx(payment, PaymentTransactionType.REFUND, PaymentTransactionStatus.SUCCEEDED, "45000.00", settledTwo);
        persistTx(payment, PaymentTransactionType.REFUND, PaymentTransactionStatus.FAILED, "10000.00", failedRef);
        persistTx(payment, PaymentTransactionType.REFUND, PaymentTransactionStatus.RECEIVED, "10000.00", pendingRef);
        persistTx(payment, PaymentTransactionType.PAYMENT, PaymentTransactionStatus.SUCCEEDED, "200000.00", paymentTxRef);
        entityManager.flush();
        entityManager.clear();

        List<PaymentTransaction> found = repository.findRefundTransactions(
                List.of(settledOne.toString(), settledTwo.toString(), failedRef.toString(),
                        pendingRef.toString(), paymentTxRef.toString()),
                PaymentTransactionType.REFUND,
                PaymentTransactionStatus.SUCCEEDED);

        assertEquals(2, found.size());
        BigDecimal sum = found.stream().map(PaymentTransaction::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, sum.compareTo(new BigDecimal("95000.00")));
        assertEquals(payment.getId(), found.getFirst().getPayment().getId());
    }

    private void persistTx(Payment payment, PaymentTransactionType type, PaymentTransactionStatus status,
                           String amount, UUID ref) {
        PaymentTransaction tx = PaymentTransaction.builder()
                .id(UUID.randomUUID())
                .payment(payment)
                .transactionType(type)
                .method(PaymentMethod.CASH)
                .provider(PaymentProvider.INTERNAL)
                .status(status)
                .amount(new BigDecimal(amount))
                .currency("VND")
                .referenceCode("RETURN-" + ref)
                .refundReference(ref.toString())
                .paidAt(LocalDateTime.of(2026, 12, 18, 10, 0))
                .build();
        entityManager.persist(tx);
    }
}
