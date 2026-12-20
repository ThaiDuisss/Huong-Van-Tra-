package org.hvtra.iventoryservice.production.event;

import org.hvtra.iventoryservice.domain.enums.ProductionOrderStatus;
import org.hvtra.iventoryservice.goodsreceipt.event.MaterialReceiptPostedEvent;
import org.hvtra.iventoryservice.production.repository.ProductionOrderRepository;
import org.hvtra.iventoryservice.production.service.ProductionOrderService;
import org.hvtra.iventoryservice.shared.exception.OutOfStockException;
import org.hvtra.iventoryservice.reservation.service.PendingMaterialService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SourceOrderMaterialLockListenerTest {

    @Mock
    private ProductionOrderRepository productionOrderRepository;
    @Mock
    private ProductionOrderService productionOrderService;
    @Mock
    private PendingMaterialService pendingMaterialService;
    @InjectMocks
    private SourceOrderMaterialLockListener listener;

    @Test
    void receiptOfMaterial_locksWaitingBackorderOrdersOldestFirst_andContinuesPastFailures() {
        UUID warehouse = UUID.randomUUID();
        UUID material = UUID.randomUUID();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        when(productionOrderRepository.findSourceOrderIdsUsingIngredients(
                List.of(ProductionOrderStatus.DRAFT, ProductionOrderStatus.PENDING_APPROVAL), Set.of(material)))
                .thenReturn(List.of(first, second));
        when(productionOrderService.reserveMaterialsForSourceOrder(first))
                .thenThrow(new OutOfStockException("lô vừa bị chuyển"));

        listener.onMaterialReceiptPosted(new MaterialReceiptPostedEvent(UUID.randomUUID(), warehouse, Set.of(material)));

        verify(productionOrderService).reserveMaterialsForSourceOrder(first);
        verify(productionOrderService).reserveMaterialsForSourceOrder(second);
        verify(pendingMaterialService).reservePendingMaterials(warehouse, Set.of(material));
    }

    @Test
    void receiptWithoutMaterials_doesNothing() {
        listener.onMaterialReceiptPosted(new MaterialReceiptPostedEvent(UUID.randomUUID(), UUID.randomUUID(), Set.of()));

        verify(productionOrderRepository, never()).findSourceOrderIdsUsingIngredients(any(), any());
        verify(productionOrderService, never()).reserveMaterialsForSourceOrder(any());
    }
}
