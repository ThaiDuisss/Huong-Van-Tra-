package org.hvtra.paymentservice.outbox.polling;

import org.hvtra.commonservice.common_core.kafka.outbox.dto.OutboxSaveCommand;
import org.hvtra.commonservice.common_core.kafka.outbox.service.OutboxEventService;
import org.hvtra.paymentservice.outbox.entity.OutboxEvent;
import org.hvtra.paymentservice.outbox.factory.PaymentOutboxEventFactory;
import org.hvtra.paymentservice.outbox.repository.OutboxEventRepository;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

public class TransactionalPaymentOutboxEventService extends OutboxEventService<OutboxEvent> {
    private final PaymentOutboxPublicationStore publications;

    public TransactionalPaymentOutboxEventService(OutboxEventRepository repository,
                                                  PaymentOutboxEventFactory factory,
                                                  PaymentOutboxPublicationStore publications) {
        super(repository, factory);
        this.publications = publications;
    }

    @Override
    public void saveEvent(OutboxSaveCommand command) {
        if (!StringUtils.hasText(command.eventId())
                || !TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Payment event requires its business transaction and event ID");
        }
        super.saveEvent(command);
        publications.enqueue(command.eventId());
    }
}
