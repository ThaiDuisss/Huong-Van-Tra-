package org.hvtra.iventoryservice.integration.order.consumer;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.hvtra.commonservice.common_core.kafka.inbox.InboxStatus;
import org.hvtra.iventoryservice.domain.entity.InventoryInbox;
import org.hvtra.iventoryservice.integration.order.dto.OrderInventoryEventPayload;
import org.hvtra.iventoryservice.integration.order.repository.InventoryInboxRepository;
import org.hvtra.iventoryservice.reservation.dto.request.ConfirmInventoryReservationOrderRequest;
import org.hvtra.iventoryservice.reservation.service.InventoryReservationService;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.hvtra.iventoryservice.shared.exception.MissingInventoryReservationException;
import org.hvtra.iventoryservice.bundle.repository.CustomBundlePackingRepository;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.transaction.repository.InventoryTransactionRepository;
import org.hvtra.iventoryservice.reservation.repository.InventoryReservationRepository;
import org.hvtra.iventoryservice.reservation.service.InventoryReservationServiceImpl;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;

@ExtendWith(MockitoExtension.class)
class InventoryReservationConfirmInboxServiceTest {

    @Mock
    private InventoryReservationService inventoryReservationService;
    @Mock
    private InventoryInboxRepository inventoryInboxRepository;
    @Mock
    private OrderInventoryEventPayloadParser payloadParser;
    @Mock
    private OrderInventoryEventMetadataResolver metadataResolver;

    private InventoryReservationConfirmInboxService inboxService;

    @BeforeEach
    void setUp() {
        inboxService = new InventoryReservationConfirmInboxService(
                inventoryReservationService,
                inventoryInboxRepository,
                payloadParser,
                metadataResolver);
        ReflectionTestUtils.setField(inboxService, "consumerGroup", "Inventory-Service-order-events");
    }

    @Test
    void handle_keepsMissingProductReservationFailedEvenWhenBundlePackingExists() {
        UUID orderId = UUID.randomUUID();
        String eventId = "evt-mixed-missing-product";
        ConsumerRecord<String, String> record = new ConsumerRecord<>(
                "inventory.reservation-confirm.requested", 0, 14L, orderId.toString(), "{}");
        OrderInventoryEventPayload event = payload(orderId, "INVENTORY_RESERVATION_CONFIRM_REQUESTED");
        InventoryInbox persisted = new InventoryInbox();
        persisted.setStatus(InboxStatus.RECEIVED);
        when(payloadParser.parseCreateEvent("{}")).thenReturn(Optional.of(event));
        when(metadataResolver.resolveEventId(record, event)).thenReturn(eventId);
        when(inventoryInboxRepository.findByEventIdAndConsumerGroup(eventId, "Inventory-Service-order-events"))
                .thenReturn(Optional.empty());
        when(inventoryInboxRepository.saveAndFlush(any(InventoryInbox.class))).thenReturn(persisted);
        var packings = mock(CustomBundlePackingRepository.class);
        when(packings.existsByOrderId(orderId)).thenReturn(true);
        // Exercise the actual confirm decision, rather than stubbing confirmOrder to return success.
        var reservations = new InventoryReservationServiceImpl(mock(InventoryReservationRepository.class),
                mock(InventoryItemRepository.class), mock(InventoryLocationRepository.class),
                mock(InventoryBalanceRepository.class), mock(InventoryTransactionRepository.class), packings);
        var actualInbox = new InventoryReservationConfirmInboxService(reservations, inventoryInboxRepository,
                payloadParser, metadataResolver);
        ReflectionTestUtils.setField(actualInbox, "consumerGroup", "Inventory-Service-order-events");

        actualInbox.handle(record);

        assertEquals(InboxStatus.FAILED, persisted.getStatus());
        assertEquals("No active reservation found for order " + orderId, persisted.getLastError());
    }

    @Test
    void handle_marksProcessedWhenConfirmOrderSucceedsForBundleOnlyReplay() {
        UUID orderId = UUID.randomUUID();
        String eventId = "evt-bundle-replay-1";
        ConsumerRecord<String, String> record = new ConsumerRecord<>(
                "inventory.reservation-confirm.requested", 0, 10L, orderId.toString(), "{}");
        OrderInventoryEventPayload payload = payload(orderId, "INVENTORY_RESERVATION_CONFIRM_REQUESTED");
        InventoryInbox persisted = new InventoryInbox();
        persisted.setStatus(InboxStatus.RECEIVED);

        when(payloadParser.parseCreateEvent("{}")).thenReturn(Optional.of(payload));
        when(metadataResolver.resolveEventId(record, payload)).thenReturn(eventId);
        when(inventoryInboxRepository.findByEventIdAndConsumerGroup(eventId, "Inventory-Service-order-events"))
                .thenReturn(Optional.empty());
        when(inventoryInboxRepository.saveAndFlush(any(InventoryInbox.class))).thenReturn(persisted);
        when(inventoryReservationService.confirmOrder(new ConfirmInventoryReservationOrderRequest(orderId)))
                .thenReturn(List.of());

        inboxService.handle(record);

        assertEquals(InboxStatus.PROCESSED, persisted.getStatus());
        assertNull(persisted.getLastError());
        verify(inventoryReservationService).confirmOrder(new ConfirmInventoryReservationOrderRequest(orderId));
    }

    @Test
    void handle_skipsDuplicateProcessedEventWithoutCallingConfirmTwice() {
        UUID orderId = UUID.randomUUID();
        String eventId = "evt-duplicate-1";
        ConsumerRecord<String, String> record = new ConsumerRecord<>(
                "inventory.reservation-confirm.requested", 0, 11L, orderId.toString(), "{}");
        OrderInventoryEventPayload payload = payload(orderId, "INVENTORY_RESERVATION_CONFIRM_REQUESTED");
        InventoryInbox existing = new InventoryInbox();
        existing.setStatus(InboxStatus.PROCESSED);

        when(payloadParser.parseCreateEvent("{}")).thenReturn(Optional.of(payload));
        when(metadataResolver.resolveEventId(record, payload)).thenReturn(eventId);
        when(inventoryInboxRepository.findByEventIdAndConsumerGroup(eventId, "Inventory-Service-order-events"))
                .thenReturn(Optional.of(existing));

        inboxService.handle(record);

        verifyNoInteractions(inventoryReservationService);
    }

    @Test
    void handle_marksFailedWhenGenuineMissingReservationIsThrown() {
        UUID orderId = UUID.randomUUID();
        String eventId = "evt-missing-1";
        ConsumerRecord<String, String> record = new ConsumerRecord<>(
                "inventory.reservation-confirm.requested", 0, 12L, orderId.toString(), "{}");
        OrderInventoryEventPayload payload = payload(orderId, "INVENTORY_RESERVATION_CONFIRM_REQUESTED");
        InventoryInbox persisted = new InventoryInbox();
        persisted.setStatus(InboxStatus.RECEIVED);

        when(payloadParser.parseCreateEvent("{}")).thenReturn(Optional.of(payload));
        when(metadataResolver.resolveEventId(record, payload)).thenReturn(eventId);
        when(inventoryInboxRepository.findByEventIdAndConsumerGroup(eventId, "Inventory-Service-order-events"))
                .thenReturn(Optional.empty());
        when(inventoryInboxRepository.saveAndFlush(any(InventoryInbox.class))).thenReturn(persisted);
        when(inventoryReservationService.confirmOrder(new ConfirmInventoryReservationOrderRequest(orderId)))
                .thenThrow(new MissingInventoryReservationException(orderId));

        inboxService.handle(record);

        assertEquals(InboxStatus.FAILED, persisted.getStatus());
        assertEquals("No active reservation found for order " + orderId, persisted.getLastError());
    }

    @Test
    void handle_propagatesNonMissingBadRequestForRetry() {
        UUID orderId = UUID.randomUUID();
        String eventId = "evt-other-err-1";
        ConsumerRecord<String, String> record = new ConsumerRecord<>(
                "inventory.reservation-confirm.requested", 0, 13L, orderId.toString(), "{}");
        OrderInventoryEventPayload payload = payload(orderId, "INVENTORY_RESERVATION_CONFIRM_REQUESTED");
        InventoryInbox persisted = new InventoryInbox();
        persisted.setStatus(InboxStatus.RECEIVED);

        when(payloadParser.parseCreateEvent("{}")).thenReturn(Optional.of(payload));
        when(metadataResolver.resolveEventId(record, payload)).thenReturn(eventId);
        when(inventoryInboxRepository.findByEventIdAndConsumerGroup(eventId, "Inventory-Service-order-events"))
                .thenReturn(Optional.empty());
        when(inventoryInboxRepository.saveAndFlush(any(InventoryInbox.class))).thenReturn(persisted);
        when(inventoryReservationService.confirmOrder(new ConfirmInventoryReservationOrderRequest(orderId)))
                .thenThrow(new BadRequestException("Reservation location is inactive"));

        assertThrows(BadRequestException.class, () -> inboxService.handle(record));
    }

    private OrderInventoryEventPayload payload(UUID orderId, String eventType) {
        OrderInventoryEventPayload payload = new OrderInventoryEventPayload();
        payload.setOrderId(orderId.toString());
        payload.setEventType(eventType);
        return payload;
    }
}
