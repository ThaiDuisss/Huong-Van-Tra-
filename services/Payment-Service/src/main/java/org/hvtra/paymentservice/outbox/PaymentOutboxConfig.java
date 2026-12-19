package org.hvtra.paymentservice.outbox;

import org.hvtra.commonservice.common_core.kafka.outbox.service.OutboxEventService;
import org.hvtra.paymentservice.outbox.entity.OutboxEvent;
import org.hvtra.paymentservice.outbox.factory.PaymentOutboxEventFactory;
import org.hvtra.paymentservice.outbox.polling.PaymentOutboxPollingProperties;
import org.hvtra.paymentservice.outbox.polling.PaymentOutboxPublicationStore;
import org.hvtra.paymentservice.outbox.polling.TransactionalPaymentOutboxEventService;
import org.hvtra.paymentservice.outbox.repository.OutboxEventRepository;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(PaymentOutboxPollingProperties.class)
public class PaymentOutboxConfig {

    @Bean
    public OutboxEventService<OutboxEvent> paymentOutboxEventService(
            OutboxEventRepository outboxEventRepository,
            PaymentOutboxEventFactory paymentOutboxEventFactory,
            PaymentOutboxPublicationStore publications
    ) {
        return new TransactionalPaymentOutboxEventService(
                outboxEventRepository, paymentOutboxEventFactory, publications);
    }
}
