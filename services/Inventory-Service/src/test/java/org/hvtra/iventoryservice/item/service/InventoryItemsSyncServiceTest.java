package org.hvtra.iventoryservice.item.service;

import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryStatus;
import org.hvtra.iventoryservice.integration.catalog.client.CatalogClient;
import org.hvtra.iventoryservice.integration.catalog.client.CatalogClient.Entry;
import org.hvtra.iventoryservice.integration.catalog.consumer.CatalogItemSyncInboxService;
import org.hvtra.iventoryservice.integration.catalog.dto.CatalogItemSyncPayload;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class InventoryItemsSyncServiceTest {
    private final InventoryItemRepository items = mock(InventoryItemRepository.class);
    private final CatalogClient catalog = mock(CatalogClient.class);
    private final UUID id = UUID.randomUUID();
    private final Entry row = new Entry(id, "INGREDIENT", "TEST", "Trà", UUID.randomUUID(), "ACTIVE", false);
    private final InventoryItemsSyncService service = new InventoryItemsSyncService(catalog, items, new TransactionTemplate() {
        @Override
        public void executeWithoutResult(Consumer<TransactionStatus> action) {
            action.accept(mock(TransactionStatus.class));
        }
    });

    @Test
    void bulkReadsCatalogOnceAndReportsStaleRows() {
        when(catalog.inventoryItems()).thenReturn(List.of(row));
        var first = new InventoryItemsSyncService.Request("INVENTORY", id, row.type(), null, null, null, null, null);
        var missing = new InventoryItemsSyncService.Request("INVENTORY", UUID.randomUUID(), row.type(), null, null, null, null, null);
        var results = service.bulk(List.of(missing, first));
        assertFalse(results.getFirst().success());
        assertTrue(results.getLast().success());
        verify(catalog).inventoryItems();
        verify(items).saveAndFlush(any());
        assertThrows(BadRequestException.class, () -> service.bulk(List.of(first, first)));
    }

    private void sync(String target) {
        service.sync(new InventoryItemsSyncService.Request(target, id, row.type(), null, null, null, null, 1));
    }

    private void kafka(UUID ref) {
        var consumer = new CatalogItemSyncInboxService(null, items, null, null, null, null);
        var event = new CatalogItemSyncPayload();
        event.setReferenceId(ref.toString());
        event.setItemType(row.type());
        event.setEventType("INGREDIENT_CREATED");
        event.setReferenceCode(row.code());
        event.setName("Tên cũ");
        ReflectionTestUtils.invokeMethod(consumer, "processItemSync", event);
    }

    @Test
    void kafkaAfterManualCreationDoesNotOverwriteOrDuplicate() {
        when(catalog.inventoryItems()).thenReturn(List.of(row));
        assertEquals("INVENTORY", service.preview().getFirst().target());
        sync("INVENTORY");
        var item = ArgumentCaptor.forClass(InventoryItem.class);
        verify(items).saveAndFlush(item.capture());
        InventoryItem saved = item.getValue();
        when(items.findAll()).thenReturn(List.of(saved));
        when(items.findByReferenceIdAndItemTypeForUpdate(id, InventoryItemType.INGREDIENT)).thenReturn(Optional.of(saved));
        when(items.findByItemTypeAndReferenceCode(InventoryItemType.INGREDIENT, "TEST")).thenReturn(List.of(saved));
        kafka(id);
        verify(items, never()).save(any());
        assertEquals("Trà", saved.getName());
        assertTrue(service.preview().isEmpty());
        assertThrows(BadRequestException.class, () -> sync("INVENTORY"));
        assertThrows(IllegalStateException.class, () -> kafka(UUID.randomUUID()));
    }

    @Test
    void reverseCreationKeepsWarehouseIdentityAndRejectsCodeCollision() {
        var item = new InventoryItem();
        item.setId(UUID.randomUUID());
        item.setReferenceId(id);
        item.setReferenceCode(row.code());
        item.setName(row.name());
        item.setUnitId(row.unitId());
        item.setItemType(InventoryItemType.INGREDIENT);
        item.setStatus(InventoryStatus.ACTIVE);
        when(items.findAll()).thenReturn(List.of(item));
        when(items.findByReferenceIdAndItemTypeForUpdate(id, item.getItemType())).thenReturn(Optional.of(item));
        when(items.findByItemTypeAndReferenceCode(item.getItemType(), "TEST")).thenReturn(List.of(item));
        var created = new Entry(UUID.randomUUID(), row.type(), row.code(), row.name(), row.unitId(), row.status(), false);
        when(catalog.inventoryItems()).thenReturn(List.of(created));
        assertThrows(BadRequestException.class, () -> sync("CATALOG"));
        when(catalog.inventoryItems()).thenReturn(List.of());
        when(catalog.createInventoryItem(any())).thenReturn(created);
        sync("CATALOG");
        verify(items).saveAndFlush(same(item));
        assertEquals(created.id(), item.getReferenceId());
    }
}
