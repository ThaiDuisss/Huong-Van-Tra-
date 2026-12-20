package org.hvtra.catalog.outbox.publisher;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.UUID;
import org.hvtra.catalog.entity.ProductVariant;
import org.hvtra.catalog.enums.ProductType;
import org.hvtra.catalog.enums.Status;
import org.hvtra.catalog.outbox.entity.CatalogOutboxEvent;
import org.hvtra.catalog.outbox.resolver.CatalogOutboxTopicResolver;
import org.hvtra.commonservice.common_core.kafka.outbox.service.OutboxEventService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CatalogOutboxPublisherTest {

    @Mock
    private OutboxEventService<CatalogOutboxEvent> outboxEventService;

    @Mock
    private CatalogOutboxTopicResolver topicResolver;

    private CatalogOutboxPublisher publisher;

    @BeforeEach
    void setUp() {
        publisher = new CatalogOutboxPublisher(outboxEventService, topicResolver);
        when(topicResolver.resolveTopic(any())).thenReturn("catalog.event.ITEM_SYNC");
    }

    @Test
    void customerVariantCreateAndUpdateAreNotSyncedToInventory() {
        ProductVariant variant = variant(ProductType.CUSTOMER);

        publisher.publishVariantCreated(variant);
        publisher.publishVariantUpdated(variant);

        verify(outboxEventService, never()).saveEventIfAbsent(any());
    }

    @Test
    void customerVariantDeleteIsStillSyncedToInventory() {
        publisher.publishVariantDeleted(variant(ProductType.CUSTOMER));

        verify(outboxEventService).saveEventIfAbsent(any());
    }

    @Test
    void finishedProductVariantUpdateIsSyncedToInventory() {
        publisher.publishVariantUpdated(variant(ProductType.FINISHED_PRODUCT));

        verify(outboxEventService).saveEventIfAbsent(any());
    }

    private ProductVariant variant(ProductType productType) {
        ProductVariant variant = new ProductVariant();
        variant.setId(UUID.randomUUID());
        variant.setSku("SKU-1");
        variant.setVariantName("Trà");
        variant.setStatus(Status.ACTIVE);
        variant.setProductType(productType);
        return variant;
    }
}
