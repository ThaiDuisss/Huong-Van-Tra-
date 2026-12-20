package org.hvtra.catalog.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.hvtra.catalog.dto.request.PriceConfigUpdate;
import org.hvtra.catalog.dto.request.PriceConfigQuoteRequest;
import org.hvtra.catalog.dto.response.PageResponse;
import org.hvtra.catalog.dto.response.PriceConfigRow;
import org.hvtra.catalog.dto.response.PriceConfigQuote;
import org.hvtra.catalog.event.ImportedPriceConfigEvent;
import org.hvtra.catalog.service.PriceConfigService;
import org.hvtra.catalog.service.PriceConfigService.ItemType;
import org.hvtra.catalog.service.PriceConfigWorkbook;
import org.hvtra.catalog.service.PriceConfigQuoteService;
import org.hvtra.commonservice.common_importing.event.ImportedEventPublisher;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/catalog")
public class PriceConfigController {

    private static final String PRICE_CONFIG = "/price-config";

    private final PriceConfigService service;
    private final PriceConfigQuoteService priceConfigQuoteService;
    private final PriceConfigWorkbook workbook;
    private final ImportedEventPublisher importedEventPublisher;

    @PostMapping("/product-variants/pricing-quote")
    public PriceConfigQuote quote(@Valid @RequestBody PriceConfigQuoteRequest request) {
        return priceConfigQuoteService.quote(request);
    }

    @GetMapping(PRICE_CONFIG)
    public PageResponse<PriceConfigRow> list(@RequestParam("type") ItemType type,
                                                @RequestParam(name = "search", required = false) String search,
                                                @PageableDefault(size = 20) Pageable pageable) {
        return service.list(type, search, pageable.getPageNumber(), Math.min(100, pageable.getPageSize()));
    }

    @PutMapping(PRICE_CONFIG)
    public UpdateResult update(@RequestParam("type") ItemType type, @Valid @RequestBody UpdateRequest request) {
        return new UpdateResult(service.update(type, request.rows()));
    }

    @GetMapping(PRICE_CONFIG + "/template")
    public ResponseEntity<byte[]> template(@RequestParam("type") ItemType type) throws IOException {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=cap_nhat_gia.xlsx")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(workbook.template(type));
    }

    @PostMapping(value = PRICE_CONFIG + "/import/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public List<ImportPreviewRow> previewWorkbook(@RequestParam("type") ItemType type,
                                                   @RequestParam("file") MultipartFile file) {
        return workbook.readRows(type, file).stream().map(row -> {
            var update = row.update();
            return new ImportPreviewRow(row.rowNumber(), update.id(),
                    update.id() == null ? update.code() : PriceConfigWorkbook.DEFAULT_SKU, asText(row.productionCost()),
                    asText(row.profitPercent()), asText(row.sellingPrice()), asText(row.purchasePrice()),
                    update.sellingPrice() == null ? asText(row.sellingPrice()) : "",
                    update.purchasePrice() == null ? asText(row.purchasePrice()) : "",
                    update.productionCost() == null ? asText(row.productionCost()) : "",
                    update.profitPercent() == null ? asText(row.profitPercent()) : "");
        }).toList();
    }

    private static String asText(BigDecimal value) {
        return value == null ? "" : value.toString();
    }

    @PostMapping(value = PRICE_CONFIG + "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public UpdateResult importWorkbook(@RequestParam("type") ItemType type, @RequestParam("file") MultipartFile file) {
        return importRows(type, workbook.read(type, file));
    }

    @PutMapping(PRICE_CONFIG + "/import")
    public UpdateResult importPreview(@RequestParam("type") ItemType type, @Valid @RequestBody UpdateRequest request) {
        return importRows(type, request.rows());
    }

    private UpdateResult importRows(ItemType type, List<PriceConfigUpdate> rows) {
        int updated = service.update(type, rows);
        importedEventPublisher.publishAfterCommit(new ImportedPriceConfigEvent(type, rows));
        return new UpdateResult(updated);
    }

    public record UpdateRequest(
            @NotNull @Size(min = 1, max = PriceConfigService.MAX_ROWS) List<@NotNull @Valid PriceConfigUpdate> rows
    ) {}

    public record ImportPreviewRow(int rowNumber, UUID id, String code, String productionCost,
                                   String profitPercent, String sellingPrice, String purchasePrice,
                                   String unchangedSellingPrice, String unchangedPurchasePrice,
                                   String unchangedProductionCost, String unchangedProfitPercent) {}

    public record UpdateResult(int updated) {}
}
