package org.hvtra.iventoryservice.availability.service;

import org.hvtra.iventoryservice.replenishmentAlert.service.ReplenishmentAlertWriter;
import org.hvtra.iventoryservice.replenishmentAlert.repository.InventoryReplenishmentAlertRepository;
import org.hvtra.iventoryservice.availability.AvailabilityScenario;
import org.hvtra.iventoryservice.availability.dto.AvailabilityEstimateRequest;
import org.hvtra.iventoryservice.availability.dto.AvailabilityEstimateResponse;
import org.hvtra.iventoryservice.availability.dto.AvailabilityEstimateResponse.LineEstimate;
import org.hvtra.iventoryservice.availability.dto.AvailabilityEstimateResponse.MaterialEstimate;
import org.hvtra.iventoryservice.availability.repository.AvailabilityQueryRepository;
import org.hvtra.iventoryservice.availability.service.AvailabilityEstimateService.LinePlan;
import org.hvtra.iventoryservice.availability.service.AvailabilityEstimateService.MaterialNeed;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.InventoryReplenishmentAlert;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrder;
import org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertType;
import org.hvtra.iventoryservice.domain.enums.ProductionOrderStatus;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.production.dto.request.CreateProductionOrderRequest;
import org.hvtra.iventoryservice.production.dto.response.ProductionOrderResponse;
import org.hvtra.iventoryservice.production.repository.ProductionOrderRepository;
import org.hvtra.iventoryservice.production.service.ProductionOrderService;
import org.hvtra.iventoryservice.reservation.service.InventoryReservationService;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BackorderPreparationServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-04T03:00:00Z");

    @Mock
    private AvailabilityEstimateService estimateService;
    @Mock
    private AvailabilityQueryRepository queries;
    @Mock
    private ProductionOrderService productionOrderService;
    @Mock
    private ProductionOrderRepository productionOrderRepository;
    @Mock
    private InventoryLocationRepository locationRepository;
    @Mock
    private InventoryReplenishmentAlertRepository alertRepository;
    @Mock
    private PlatformTransactionManager transactionManager;
    @Mock
    private InventoryReservationService reservationService;

    private BackorderPreparationService service;
    private UUID orderId;
    private UUID variantId;
    private InventoryLocation warehouse;
    private ProductionOrder createdEntity;
    private UUID createdId;

    @BeforeEach
    void setUp() {
        service = new BackorderPreparationService(estimateService, queries, productionOrderService,
                productionOrderRepository, locationRepository,
                new ReplenishmentAlertWriter(alertRepository, transactionManager), transactionManager,
                reservationService);
        orderId = UUID.randomUUID();
        variantId = UUID.randomUUID();
        warehouse = new InventoryLocation();
        warehouse.setId(UUID.randomUUID());
        when(locationRepository.findFirstByTypeAndStatusOrderByCreatedAtAsc(any(), any()))
                .thenReturn(Optional.of(warehouse));
        when(queries.findBySourceOrderAndVariant(orderId, variantId)).thenReturn(List.of());

        createdId = UUID.randomUUID();
        createdEntity = new ProductionOrder();
        createdEntity.setId(createdId);
        when(productionOrderService.create(any())).thenReturn(response(createdId, "LSX-NEW"));
        when(productionOrderService.createDraft(any())).thenReturn(response(createdId, "LSX-NEW"));
        when(productionOrderRepository.findById(createdId)).thenReturn(Optional.of(createdEntity));
        when(estimateService.toResponse(any())).thenAnswer(invocation -> {
            List<LinePlan> plans = invocation.getArgument(0);
            return new AvailabilityEstimateResponse(true, null, plans.stream().map(LinePlan::estimate).toList());
        });
    }

    @Test
    void materialsInStock_createsProductionOrderLinkedToOrderAndSubmitsIt() {
        when(productionOrderService.reserveMaterialsForSourceOrder(createdId)).thenReturn(true);
        when(estimateService.plan(any())).thenReturn(List.of(
                plan(AvailabilityScenario.PRODUCE_FROM_STOCK_MATERIALS, "3", List.of())));

        AvailabilityEstimateResponse response = service.prepare(request());

        ArgumentCaptor<CreateProductionOrderRequest> captor = ArgumentCaptor.forClass(CreateProductionOrderRequest.class);
        verify(productionOrderService).create(captor.capture());
        assertThat(captor.getValue().productVariantId()).isEqualTo(variantId);
        assertThat(captor.getValue().plannedQuantity()).isEqualByComparingTo("3");
        assertThat(captor.getValue().locationId()).isEqualTo(warehouse.getId());
        assertThat(captor.getValue().note()).contains("ORD-1");
        assertThat(createdEntity.getSourceOrderId()).isEqualTo(orderId);
        assertThat(createdEntity.getSourceOrderCode()).isEqualTo("ORD-1");
        verify(productionOrderService).submit(createdId);
        verify(alertRepository, never()).saveAndFlush(any());
        assertThat(response.lines().get(0).productionOrderCode()).isEqualTo("LSX-NEW");
    }

    @Test
    void materialsInStock_locksMaterialsRightAfterLinkingOrder() {
        when(productionOrderService.reserveMaterialsForSourceOrder(createdId)).thenReturn(true);
        when(productionOrderRepository.save(any())).thenAnswer(invocation -> {
            ProductionOrder saved = invocation.getArgument(0);
            assertThat(saved.getSourceOrderId()).isEqualTo(orderId); // khóa chỉ áp dụng cho lệnh đã gắn đơn
            return saved;
        });
        when(estimateService.plan(any())).thenReturn(List.of(
                plan(AvailabilityScenario.PRODUCE_FROM_STOCK_MATERIALS, "5", List.of())));

        service.prepare(request());

        InOrder order = inOrder(productionOrderService, productionOrderRepository);
        order.verify(productionOrderService).create(any());
        order.verify(productionOrderRepository).save(createdEntity);
        order.verify(productionOrderService).reserveMaterialsForSourceOrder(createdId);
        order.verify(productionOrderService).submit(createdId);
    }

    @Test
    void materialsTakenMeanwhile_keepsDraftOrderWithoutSubmitting() {
        when(productionOrderService.reserveMaterialsForSourceOrder(createdId)).thenReturn(false);
        when(estimateService.plan(any())).thenReturn(List.of(
                plan(AvailabilityScenario.PRODUCE_FROM_STOCK_MATERIALS, "5", List.of())));

        AvailabilityEstimateResponse response = service.prepare(request());

        verify(productionOrderService, never()).submit(any());
        assertThat(response.lines().get(0).productionOrderCode()).isEqualTo("LSX-NEW");
    }

    @Test
    void materialsMissing_draftIsNotLockedUntilLaterCheckFindsStock() {
        when(estimateService.plan(any())).thenReturn(List.of(
                plan(AvailabilityScenario.WAIT_MATERIAL_PURCHASE, "10", List.of())));
        when(productionOrderService.reserveMaterialsForSourceOrder(createdId)).thenReturn(false);

        service.prepare(request()); // tạo lệnh nháp, chưa đủ nguyên liệu

        verify(productionOrderService).createDraft(any());
        verify(productionOrderService, never()).submit(any());

        // Nguyên liệu đã về, "Kiểm tra hàng" lại: lệnh đã gắn đơn được khóa nguyên liệu, không tạo lệnh mới.
        createdEntity.setOrderCode("LSX-NEW");
        createdEntity.setStatus(ProductionOrderStatus.DRAFT);
        when(queries.findBySourceOrderAndVariant(orderId, variantId)).thenReturn(List.of(createdEntity));
        when(productionOrderService.reserveMaterialsForSourceOrder(createdId)).thenReturn(true);
        when(estimateService.plan(any())).thenReturn(List.of(
                plan(AvailabilityScenario.PRODUCE_FROM_STOCK_MATERIALS, "10", List.of())));

        AvailabilityEstimateResponse response = service.prepare(request());

        verify(productionOrderService, times(2)).reserveMaterialsForSourceOrder(createdId);
        verify(productionOrderService, times(1)).createDraft(any());
        verify(productionOrderService, never()).create(any());
        assertThat(response.lines().get(0).productionOrderCode()).isEqualTo("LSX-NEW");
    }

    @Test
    void linkedOrderStillShort_doesNotFailTheCheck() {
        ProductionOrder linked = new ProductionOrder();
        linked.setId(UUID.randomUUID());
        linked.setOrderCode("LSX-OLD");
        linked.setStatus(ProductionOrderStatus.DRAFT);
        when(queries.findBySourceOrderAndVariant(orderId, variantId)).thenReturn(List.of(linked));
        when(productionOrderService.reserveMaterialsForSourceOrder(linked.getId())).thenReturn(false);
        when(estimateService.plan(any())).thenReturn(List.of(
                plan(AvailabilityScenario.WAIT_MATERIAL_RECEIPT, "5", List.of())));

        AvailabilityEstimateResponse response = service.prepare(request());

        verify(productionOrderService).reserveMaterialsForSourceOrder(linked.getId());
        assertThat(response.lines().get(0).productionOrderCode()).isEqualTo("LSX-OLD");
    }

    @Test
    void materialsMissingWithoutReceipt_createsDraftOrderAndReorderAlert() {
        InventoryItem material = new InventoryItem();
        material.setId(UUID.randomUUID());
        MaterialNeed need = new MaterialNeed(material, new MaterialEstimate(UUID.randomUUID(), "Trà xanh",
                new BigDecimal("1.0"), new BigDecimal("0.4"), new BigDecimal("0.6"), NOW, "RECEIPT_HISTORY", null));
        when(estimateService.plan(any())).thenReturn(List.of(
                plan(AvailabilityScenario.WAIT_MATERIAL_PURCHASE, "10", List.of(need))));
        when(alertRepository.existsOpenAlert(any(), any(), any())).thenReturn(false);

        service.prepare(request());

        verify(productionOrderService).createDraft(any());
        verify(productionOrderService, never()).create(any());
        verify(productionOrderService, never()).submit(any());
        ArgumentCaptor<InventoryReplenishmentAlert> alert = ArgumentCaptor.forClass(InventoryReplenishmentAlert.class);
        verify(alertRepository).saveAndFlush(alert.capture());
        assertThat(alert.getValue().getAlertType()).isEqualTo(InventoryReplenishmentAlertType.REORDER_REQUIRED);
        assertThat(alert.getValue().getSuggestedQuantity()).isEqualByComparingTo("0.6");
        assertThat(alert.getValue().getInventoryItem()).isSameAs(material);
    }

    @Test
    void materialsMissingWithOpenAlert_addsRequiredQuantityToThatAlert() {
        InventoryItem material = new InventoryItem();
        material.setId(UUID.randomUUID());
        MaterialNeed need = new MaterialNeed(material, new MaterialEstimate(UUID.randomUUID(), "Trà xanh",
                new BigDecimal("1.0"), new BigDecimal("0.4"), new BigDecimal("0.6"), NOW, "RECEIPT_HISTORY", null));
        when(estimateService.plan(any())).thenReturn(List.of(
                plan(AvailabilityScenario.WAIT_MATERIAL_PURCHASE, "10", List.of(need))));
        InventoryReplenishmentAlert open = new InventoryReplenishmentAlert();
        open.setInventoryItem(material);
        open.setLocation(warehouse);
        open.setAlertType(InventoryReplenishmentAlertType.REORDER_REQUIRED);
        open.setSuggestedQuantity(new BigDecimal("0.6"));
        when(alertRepository.findByItemAndLocationAndStatusInForUpdate(eq(material.getId()), eq(warehouse.getId()), any()))
                .thenReturn(List.of(open));

        service.prepare(request());

        assertThat(open.getSuggestedQuantity()).isEqualByComparingTo("1.6");
        verify(alertRepository).save(open);
        verify(alertRepository, never()).saveAndFlush(any());
    }

    @Test
    void materialCoveredByOpenReceipt_doesNotOpenAlert() {
        InventoryItem material = new InventoryItem();
        material.setId(UUID.randomUUID());
        MaterialNeed need = new MaterialNeed(material, new MaterialEstimate(UUID.randomUUID(), "Trà xanh",
                new BigDecimal("1.0"), BigDecimal.ZERO, new BigDecimal("1.0"), NOW, "OPEN_RECEIPT", "PN-001"));
        when(estimateService.plan(any())).thenReturn(List.of(
                plan(AvailabilityScenario.WAIT_MATERIAL_RECEIPT, "10", List.of(need))));

        service.prepare(request());

        verify(productionOrderService).createDraft(any());
        verify(alertRepository, never()).saveAndFlush(any());
    }

    @Test
    void calledAgainForSameOrder_doesNotCreateSecondProductionOrder() {
        ProductionOrder linked = new ProductionOrder();
        linked.setId(UUID.randomUUID());
        linked.setOrderCode("LSX-OLD");
        linked.setStatus(ProductionOrderStatus.PENDING_APPROVAL);
        when(queries.findBySourceOrderAndVariant(orderId, variantId)).thenReturn(List.of(linked));
        when(productionOrderService.reserveMaterialsForSourceOrder(linked.getId())).thenReturn(true);
        when(estimateService.plan(any())).thenReturn(List.of(
                plan(AvailabilityScenario.PRODUCE_FROM_STOCK_MATERIALS, "5", List.of())));

        AvailabilityEstimateResponse response = service.prepare(request());
        service.prepare(request());

        verify(productionOrderService, never()).create(any());
        verify(productionOrderService, never()).submit(any());
        // Idempotent ở phía ProductionOrderService: gọi lại chỉ thử khóa, không giữ chỗ lần hai.
        verify(productionOrderService, times(2)).reserveMaterialsForSourceOrder(linked.getId());
        assertThat(response.lines().get(0).productionOrderCode()).isEqualTo("LSX-OLD");
    }

    @Test
    void runningOrderAlreadyCoversMissing_createsNothing() {
        when(estimateService.plan(any())).thenReturn(List.of(plan(AvailabilityScenario.IN_PRODUCTION, "0", List.of())));

        service.prepare(request());

        verify(productionOrderService, never()).create(any());
    }

    @Test
    void oneLineFailing_doesNotBreakTheResponse() {
        when(estimateService.plan(any())).thenReturn(List.of(
                plan(AvailabilityScenario.PRODUCE_FROM_STOCK_MATERIALS, "5", List.of())));
        when(productionOrderService.create(any())).thenThrow(new BadRequestException("missing inventory item"));

        AvailabilityEstimateResponse response = service.prepare(request());

        assertThat(response.lines()).hasSize(1);
        assertThat(response.lines().get(0).productionOrderCode()).isNull();
    }

    @Test
    void locksAvailableStockForTheOrderBeforePlanningProduction() {
        when(estimateService.plan(any())).thenReturn(List.of(
                plan(AvailabilityScenario.PRODUCE_FROM_STOCK_MATERIALS, "8", List.of())));
        when(reservationService.holdForBackorder(orderId, variantId, null, BigDecimal.TEN))
                .thenReturn(new BigDecimal("2"));

        service.prepare(request());

        // Kế hoạch phải thấy phần vừa giữ cho đơn, nên giữ hàng chạy trước khi lập kế hoạch.
        InOrder order = inOrder(reservationService, estimateService);
        order.verify(reservationService).holdForBackorder(orderId, variantId, null, BigDecimal.TEN);
        order.verify(estimateService).plan(any());
    }

    @Test
    void duplicateLinesOfAVariantAreHeldAsOneTotal() {
        when(estimateService.plan(any())).thenReturn(List.of());

        service.prepare(new AvailabilityEstimateRequest(null, orderId, "ORD-1", List.of(
                new AvailabilityEstimateRequest.Line(variantId, new BigDecimal("2")),
                new AvailabilityEstimateRequest.Line(variantId, new BigDecimal("3")))));

        verify(reservationService).holdForBackorder(eq(orderId), eq(variantId), any(),
                eq(new BigDecimal("5")));
    }

    @Test
    void holdFailure_stillPlansProduction() {
        when(reservationService.holdForBackorder(any(), any(), any(), any()))
                .thenThrow(new BadRequestException("Product reservation requires reconciliation"));
        when(estimateService.plan(any())).thenReturn(List.of(
                plan(AvailabilityScenario.PRODUCE_FROM_STOCK_MATERIALS, "5", List.of())));

        AvailabilityEstimateResponse response = service.prepare(request());

        verify(productionOrderService).create(any());
        assertThat(response.lines().get(0).productionOrderCode()).isEqualTo("LSX-NEW");
    }

    @Test
    void orderIdIsRequired() {
        assertThatThrownBy(() -> service.prepare(new AvailabilityEstimateRequest(null, null, null,
                List.of(new AvailabilityEstimateRequest.Line(variantId, BigDecimal.ONE)))))
                .isInstanceOf(BadRequestException.class);
    }

    private AvailabilityEstimateRequest request() {
        return new AvailabilityEstimateRequest(null, orderId, "ORD-1",
                List.of(new AvailabilityEstimateRequest.Line(variantId, BigDecimal.TEN)));
    }

    private LinePlan plan(AvailabilityScenario scenario, String quantityToProduce, List<MaterialNeed> needs) {
        LineEstimate estimate = new LineEstimate(variantId, "Trà sen", BigDecimal.TEN, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.TEN, scenario, NOW, 0, BigDecimal.ONE, "DEFAULT", null, false,
                needs.stream().map(MaterialNeed::estimate).toList(), "");
        return new LinePlan(estimate, List.of(), new BigDecimal(quantityToProduce), needs);
    }

    private ProductionOrderResponse response(UUID id, String code) {
        return new ProductionOrderResponse(id, code, ProductionOrderStatus.DRAFT, variantId, BigDecimal.TEN, null,
                warehouse.getId(), null, List.of(), null, null, null, null, null, null, null, null, null, null,
                null, null);
    }
}
