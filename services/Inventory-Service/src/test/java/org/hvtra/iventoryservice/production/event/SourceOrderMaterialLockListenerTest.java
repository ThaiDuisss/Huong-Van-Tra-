package org.hvtra.iventoryservice.production.event;

import org.hvtra.iventoryservice.domain.enums.ProductionOrderStatus;
import org.hvtra.iventoryservice.goodsreceipt.event.MaterialReceiptPostedEvent;
import org.hvtra.iventoryservice.production.repository.ProductionOrderRepository;
import org.hvtra.iventoryservice.production.service.ProductionOrderService;
import org.hvtra.iventoryservice.shared.exception.OutOfStockException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.hvtra.iventoryservice.domain.entity.document.GoodsReceipt;
import org.hvtra.iventoryservice.domain.enums.InventoryDocumentStatus;
import org.hvtra.iventoryservice.goodsreceipt.repository.GoodsReceiptRepository;
import org.hvtra.iventoryservice.reservation.service.InventoryReservationService;

import java.util.Optional;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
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
    private GoodsReceiptRepository goodsReceiptRepository;
    @Mock
    private InventoryReservationService reservationService;
    @InjectMocks
    private SourceOrderMaterialLockListener listener;

    @Test
    void receiptOfMaterial_locksWaitingBackorderOrdersOldestFirst_andContinuesPastFailures() {
        UUID material = UUID.randomUUID();
        var receipt = postedReceipt();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        when(productionOrderRepository.findSourceOrderIdsUsingIngredients(
                receipt.getLocationId(), List.of(ProductionOrderStatus.DRAFT, ProductionOrderStatus.PENDING_APPROVAL), Set.of(material)))
                .thenReturn(List.of(first, second));
        when(productionOrderService.reserveMaterialsForSourceOrder(first))
                .thenThrow(new OutOfStockException("lô vừa bị chuyển"));

        listener.onMaterialReceiptPosted(new MaterialReceiptPostedEvent(receipt.getId(), Set.of(material)));

        verify(productionOrderService).reserveMaterialsForSourceOrder(first);
        verify(productionOrderService).reserveMaterialsForSourceOrder(second);
        verify(reservationService, never()).reservePendingSaleMaterial(any(), any());
    }

    private GoodsReceipt postedReceipt() {
        GoodsReceipt receipt = new GoodsReceipt();
        receipt.setId(UUID.randomUUID());
        receipt.setLocationId(UUID.randomUUID());
        receipt.setStatus(InventoryDocumentStatus.POSTED);
        when(goodsReceiptRepository.findByIdAndIsDeletedFalse(receipt.getId())).thenReturn(Optional.of(receipt));
        return receipt;
    }

    @Test
    void postedReceiptAllocatesToBackordersBeforeSalesInItsWarehouse() {
        var receipt = postedReceipt();
        UUID material = UUID.randomUUID();
        UUID order = UUID.randomUUID();
        when(productionOrderRepository.findSourceOrderIdsUsingIngredients(any(), any(), any()))
                .thenReturn(List.of(order));

        listener.onMaterialReceiptPosted(new MaterialReceiptPostedEvent(receipt.getId(), Set.of(material)));

        var calls = inOrder(productionOrderService, reservationService);
        calls.verify(productionOrderService).reserveMaterialsForSourceOrder(order);
        calls.verify(reservationService).reservePendingSaleMaterial(receipt.getLocationId(), material);
    }

    @Test
    void ignoresReceiptsThatAreNotPosted() {
        var receipt = postedReceipt();
        receipt.setStatus(InventoryDocumentStatus.DRAFT);
        listener.onMaterialReceiptPosted(new MaterialReceiptPostedEvent(receipt.getId(), Set.of(UUID.randomUUID())));
        verify(productionOrderRepository, never()).findSourceOrderIdsUsingIngredients(any(), any(), any());
        verify(reservationService, never()).reservePendingSaleMaterial(any(), any());
    }

    @Test
    void receiptWithoutMaterials_doesNothing() {
        listener.onMaterialReceiptPosted(new MaterialReceiptPostedEvent(UUID.randomUUID(), Set.of()));

        verify(productionOrderRepository, never()).findSourceOrderIdsUsingIngredients(any(), any(), any());
        verify(productionOrderService, never()).reserveMaterialsForSourceOrder(any());
    }
}
