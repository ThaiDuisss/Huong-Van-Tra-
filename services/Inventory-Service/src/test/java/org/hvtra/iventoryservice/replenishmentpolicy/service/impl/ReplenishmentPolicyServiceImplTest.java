package org.hvtra.iventoryservice.replenishmentpolicy.service.impl;

import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryReplenishmentPolicy;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryLocationType;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.replenishmentpolicy.dto.request.BulkReplenishmentPolicyRequest;
import org.hvtra.iventoryservice.replenishmentpolicy.dto.response.ReplenishmentPolicyResponse;
import org.hvtra.iventoryservice.replenishmentpolicy.repository.InventoryReplenishmentPolicyRepository;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReplenishmentPolicyServiceImplTest {

    @Mock
    private InventoryReplenishmentPolicyRepository policyRepository;
    @Mock
    private InventoryItemRepository itemRepository;

    @InjectMocks
    private ReplenishmentPolicyServiceImpl service;

    @Test
    void bulkUpsert_CreatesUpdatesAndSoftDeletesInOneBatch() {
        UUID itemAId = UUID.randomUUID();
        InventoryItem itemA = new InventoryItem();
        itemA.setId(itemAId);
        itemA.setItemType(InventoryItemType.PRODUCT_VARIANT);
        itemA.setName("Trà Oolong 100g");
        itemA.setIsDeleted(false);

        UUID itemBId = UUID.randomUUID();
        InventoryItem itemB = new InventoryItem();
        itemB.setId(itemBId);
        itemB.setItemType(InventoryItemType.INGREDIENT);
        itemB.setName("Lá trà tươi");
        itemB.setIsDeleted(false);

        InventoryReplenishmentPolicy existingAWh = new InventoryReplenishmentPolicy();
        existingAWh.setId(UUID.randomUUID());
        existingAWh.setInventoryItem(itemA);
        existingAWh.setLocationType(InventoryLocationType.WAREHOUSE);
        existingAWh.setMinimumStock(new BigDecimal("5"));
        existingAWh.setEnabled(true);

        InventoryReplenishmentPolicy existingBWh = new InventoryReplenishmentPolicy();
        existingBWh.setId(UUID.randomUUID());
        existingBWh.setInventoryItem(itemB);
        existingBWh.setLocationType(InventoryLocationType.WAREHOUSE);
        existingBWh.setMinimumStock(new BigDecimal("10"));
        existingBWh.setEnabled(true);

        when(itemRepository.findAllById(Set.of(itemAId, itemBId))).thenReturn(List.of(itemA, itemB));
        when(policyRepository.findByInventoryItemIdInAndIsDeletedFalse(Set.of(itemAId, itemBId)))
                .thenReturn(List.of(existingAWh, existingBWh));
        when(policyRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        BulkReplenishmentPolicyRequest request = new BulkReplenishmentPolicyRequest(List.of(
                new BulkReplenishmentPolicyRequest.BulkReplenishmentPolicyItem(
                        itemAId, InventoryLocationType.WAREHOUSE, new BigDecimal("20"), new BigDecimal("50"), new BigDecimal("30"), true),
                new BulkReplenishmentPolicyRequest.BulkReplenishmentPolicyItem(
                        itemAId, InventoryLocationType.SHELF, new BigDecimal("5"), new BigDecimal("15"), null, true),
                new BulkReplenishmentPolicyRequest.BulkReplenishmentPolicyItem(
                        itemBId, InventoryLocationType.WAREHOUSE, null, null, null, true)
        ));

        List<ReplenishmentPolicyResponse> responses = service.bulkUpsert(request);

        assertEquals(2, responses.size());
        assertEquals(new BigDecimal("20"), existingAWh.getMinimumStock());
        assertTrue(Boolean.TRUE.equals(existingBWh.getIsDeleted()));
        verify(policyRepository).saveAll(anyList());
    }

    @Test
    void bulkUpsert_RejectsShelfPolicyForIngredient() {
        UUID ingId = UUID.randomUUID();
        InventoryItem ing = new InventoryItem();
        ing.setId(ingId);
        ing.setItemType(InventoryItemType.INGREDIENT);
        ing.setIsDeleted(false);

        when(itemRepository.findAllById(Set.of(ingId))).thenReturn(List.of(ing));
        when(policyRepository.findByInventoryItemIdInAndIsDeletedFalse(Set.of(ingId))).thenReturn(List.of());

        BulkReplenishmentPolicyRequest request = new BulkReplenishmentPolicyRequest(List.of(
                new BulkReplenishmentPolicyRequest.BulkReplenishmentPolicyItem(
                        ingId, InventoryLocationType.SHELF, new BigDecimal("5"), null, null, true)
        ));

        assertThrows(BadRequestException.class, () -> service.bulkUpsert(request));
    }
}
