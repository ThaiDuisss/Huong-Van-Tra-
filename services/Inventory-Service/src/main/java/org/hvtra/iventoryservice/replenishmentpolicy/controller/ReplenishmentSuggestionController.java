package org.hvtra.iventoryservice.replenishmentpolicy.controller;

import org.hvtra.iventoryservice.replenishmentpolicy.dto.ReplenishmentSuggestionType;
import org.hvtra.iventoryservice.replenishmentpolicy.dto.response.ReplenishmentSuggestionResponse;
import org.hvtra.iventoryservice.replenishmentpolicy.service.ReplenishmentSuggestionService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Gợi ý số lượng bổ sung hàng theo ngưỡng tồn, dùng để điền sẵn phiếu nhập kệ, lệnh sản xuất, phiếu nhập kho. */
@RestController
@RequestMapping("/api/inventory/replenishment-suggestions")
public class ReplenishmentSuggestionController {

    private final ReplenishmentSuggestionService suggestionService;

    public ReplenishmentSuggestionController(ReplenishmentSuggestionService suggestionService) {
        this.suggestionService = suggestionService;
    }

    @GetMapping
    public List<ReplenishmentSuggestionResponse> suggest(
            @RequestParam("type") ReplenishmentSuggestionType type,
            @RequestParam(name = "branchId", required = false) UUID branchId) {
        return suggestionService.suggest(type, branchId);
    }
}
