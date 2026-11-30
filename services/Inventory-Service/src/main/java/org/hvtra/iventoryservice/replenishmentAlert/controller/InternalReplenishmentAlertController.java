package org.hvtra.iventoryservice.replenishmentAlert.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.hvtra.iventoryservice.replenishmentAlert.dto.request.ProductionRequiredAlertRequest;
import org.hvtra.iventoryservice.replenishmentAlert.service.ReplenishmentAlertService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/internal/inventory/production-alerts")
public class InternalReplenishmentAlertController {

    private final ReplenishmentAlertService alertService;

    @PostMapping
    public void createIfAbsent(@Valid @RequestBody ProductionRequiredAlertRequest request) {
        alertService.createProductionAlertIfAbsent(request);
    }
}
