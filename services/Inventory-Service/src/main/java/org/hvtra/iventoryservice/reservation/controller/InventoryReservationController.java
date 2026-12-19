package org.hvtra.iventoryservice.reservation.controller;

import jakarta.validation.Valid;
import org.hvtra.iventoryservice.reservation.dto.request.ApplyInventoryReservationRequest;
import org.hvtra.iventoryservice.reservation.dto.request.ConfirmInventoryReservationOrderRequest;
import org.hvtra.iventoryservice.reservation.dto.request.ExtendMaterialReservationRequest;
import org.hvtra.iventoryservice.reservation.dto.request.HoldDraftStockRequest;
import org.hvtra.iventoryservice.reservation.dto.request.ReleaseInventoryReservationItemRequest;
import org.hvtra.iventoryservice.reservation.dto.request.ReleaseInventoryReservationOrderRequest;
import org.hvtra.iventoryservice.reservation.dto.request.ReserveMaterialOrderRequest;
import org.hvtra.iventoryservice.reservation.dto.response.InventoryReservationResponse;
import org.hvtra.iventoryservice.reservation.service.DraftStockHoldService;
import org.hvtra.iventoryservice.reservation.service.InventoryReservationService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/inventory/reservations")
public class InventoryReservationController {

    private final InventoryReservationService service;
    private final DraftStockHoldService draftStockHoldService;

    public InventoryReservationController(InventoryReservationService service,
                                          DraftStockHoldService draftStockHoldService) {
        this.service = service;
        this.draftStockHoldService = draftStockHoldService;
    }

    /** Hóa đơn nháp POS: giữ hàng trên kệ theo tổng số lượng của mặt hàng trong hóa đơn. */
    @PostMapping("/draft-hold")
    public InventoryReservationResponse holdDraftStock(@Valid @RequestBody HoldDraftStockRequest request) {
        return draftStockHoldService.hold(request);
    }

    @PostMapping("/apply")
    public InventoryReservationResponse apply(@Valid @RequestBody ApplyInventoryReservationRequest request) {
        return service.apply(request);
    }

    @PostMapping("/release-item")
    public InventoryReservationResponse releaseItem(@Valid @RequestBody ReleaseInventoryReservationItemRequest request) {
        return service.releaseItem(request);
    }

    @PostMapping("/release-order")
    public List<InventoryReservationResponse> releaseOrder(@Valid @RequestBody ReleaseInventoryReservationOrderRequest request) {
        return service.releaseOrder(request);
    }

    @PostMapping("/confirm-order")
    public List<InventoryReservationResponse> confirmOrder(@Valid @RequestBody ConfirmInventoryReservationOrderRequest request) {
        return service.confirmOrder(request);
    }

    @PostMapping("/materials/reserve-order")
    public List<InventoryReservationResponse> reserveMaterials(@Valid @RequestBody ReserveMaterialOrderRequest request) {
        return service.reserveMaterials(request);
    }

    @PostMapping("/materials/consume-order")
    public List<InventoryReservationResponse> consumeMaterials(
            @Valid @RequestBody ReleaseInventoryReservationOrderRequest request) {
        return service.consumeMaterials(request);
    }

    @PostMapping("/materials/release-order")
    public List<InventoryReservationResponse> releaseMaterials(
            @Valid @RequestBody ReleaseInventoryReservationOrderRequest request) {
        return service.releaseMaterials(request);
    }

    @PostMapping("/materials/extend")
    public int extendMaterials(@Valid @RequestBody ExtendMaterialReservationRequest request) {
        return service.extendMaterials(request);
    }

    @PostMapping("/expire")
    public int expire() {
        return service.expireReservations();
    }

    @org.springframework.web.bind.annotation.GetMapping("/expiring-soon")
    public List<InventoryReservationResponse> getExpiringSoon(
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "60") int withinMinutes) {
        return service.getExpiringReservations(withinMinutes);
    }
}
