package org.hvtra.catalog.outbox.polling;

import org.hvtra.catalog.outbox.entity.CatalogOutboxEvent;
import org.hvtra.catalog.outbox.factory.CatalogOutboxEventFactory;
import org.hvtra.catalog.outbox.repository.CatalogOutboxEventRepository;
import org.hvtra.commonservice.common_core.kafka.outbox.dto.OutboxSaveCommand;
import org.hvtra.commonservice.common_core.kafka.outbox.service.OutboxEventService;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public class TransactionalCatalogOutboxEventService extends OutboxEventService<CatalogOutboxEvent> {
    private final CatalogItemSyncPublicationStore publications;

    public TransactionalCatalogOutboxEventService(CatalogOutboxEventRepository repository,
                                                   CatalogOutboxEventFactory factory,
                                                   CatalogItemSyncPublicationStore publications) {
        super(repository, factory);
        this.publications = publications;
    }

    @Override
    public void saveEvent(OutboxSaveCommand command) {
        if (!CatalogItemSyncEvent.supports(command.eventType())
                || !CatalogItemSyncEvent.TOPIC.equals(command.topic())
                || !CatalogItemSyncEvent.SOURCE.equals(command.sourceService())
                || command.messageKey() == null || !command.messageKey().equals(command.aggregateId())
                || command.eventId() == null || command.eventId().isBlank()
                || !TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("ITEM_SYNC capture requires the configured route, event identity and business transaction");
        }
        publications.lockStream(command.messageKey());
        super.saveEvent(command);
        publications.enqueue(command.eventId(), command.messageKey());
    }
}
