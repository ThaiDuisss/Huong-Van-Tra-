package org.hvtra.catalog.controller;

import org.hvtra.commonservice.common_core.domain.constants.Role;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.hvtra.catalog.dto.request.ProductVariantRequest;
import org.hvtra.catalog.dto.request.SellableConfigRequest;
import org.hvtra.catalog.dto.request.StatusRequest;
import org.hvtra.catalog.dto.response.BomItemResponse;
import org.hvtra.catalog.dto.response.LookupResponse;
import org.hvtra.catalog.dto.response.PageResponse;
import org.hvtra.catalog.dto.response.ProductResponse;
import org.hvtra.catalog.enums.Status;
import org.hvtra.catalog.service.BomItemService;
import org.hvtra.catalog.service.ProductVariantService;
import org.hvtra.commonservice.common_core.exception.BusinessException;
import org.hvtra.commonservice.common_core.logging.action.UserAction;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

@Slf4j
@RestController
@RequestMapping("/api/catalog/product-variants")
public class ProductVariantController {
    private final ProductVariantService service;
    private final BomItemService bomItemService;

    public ProductVariantController(ProductVariantService service, BomItemService bomItemService) {
        this.service = service;
        this.bomItemService = bomItemService;
    }

    @GetMapping
    public PageResponse<ProductResponse.VariantSummaryResponse> findAll(
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "sku", required = false) String sku,
            @RequestParam(name = "variantName", required = false) String variantName,
            @RequestParam(name = "barcode", required = false) String barcode,
            @RequestParam(name = "productId", required = false) UUID productId,
            @RequestParam(name = "categoryId", required = false) UUID categoryId,
            @RequestParam(name = "status", required = false) Status status,
            @RequestParam(name = "sellableOnly", defaultValue = "false") boolean sellableOnly,
            @RequestParam(name = "includeCustomer", defaultValue = "false") boolean includeCustomer,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return service.findAll(keyword, sku, variantName, barcode, productId, categoryId, status, sellableOnly,
                includeCustomer, pageable);
    }

    @GetMapping("/{id}")
    public ProductResponse.VariantResponse findById(@PathVariable("id") UUID id) {
        return service.findById(id);
    }

    @GetMapping("/by-barcode/{barcode}")
    public ProductResponse.VariantResponse findByBarcode(@PathVariable("barcode") String barcode) {
        return service.findByBarcode(barcode);
    }

    @PostMapping("/batch")
    public List<ProductResponse.VariantResponse> findByIds(@RequestBody List<UUID> ids) {
        return service.findAllByIds(ids);
    }

    @GetMapping("/search-ids")
    public List<UUID> searchIds(
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "sku", required = false) String sku,
            @RequestParam(name = "productCode", required = false) String productCode,
            @RequestParam(name = "productName", required = false) String productName,
            @RequestParam(name = "categoryCode", required = false) String categoryCode,
            @RequestParam(name = "categoryId", required = false) UUID categoryId,
            @RequestParam(name = "unitId", required = false) UUID unitId) {
        return service.searchVariantIds(keyword, sku, productCode, productName, categoryCode, categoryId, unitId);
    }

    @UserAction(value = "PRODUCT_VARIANT_UPDATE", entityType = "ProductVariant", entityId = "#id")
    @PutMapping("/{id}")
    public ProductResponse.VariantResponse update(
            @PathVariable("id") UUID id, @Valid @RequestBody ProductVariantRequest request) {
        return service.update(id, request);
    }

    @UserAction(value = "PRODUCT_VARIANT_STATUS_UPDATE", entityType = "ProductVariant", entityId = "#id", detail = "#request.status")
    @PatchMapping("/{id}/status")
    public ProductResponse.VariantResponse updateStatus(
            @PathVariable("id") UUID id, @Valid @RequestBody StatusRequest request) {
        return service.updateStatus(id, request.status());
    }

    /** Cấu hình số lượng có thể bán và ngưỡng sản xuất. Chỉ SUPER_ADMIN. */
    @UserAction(value = "PRODUCT_VARIANT_SELLABLE_CONFIG_UPDATE", entityType = "ProductVariant", entityId = "#id", detail = "#request")
    @PatchMapping("/{id}/sellable-config")
    public ProductResponse.VariantResponse updateSellableConfig(
            @PathVariable("id") UUID id, @Valid @RequestBody SellableConfigRequest request) {
        requireSuperAdmin();
        return service.updateSellableConfig(id, request);
    }


    @GetMapping("/export")
    public ResponseEntity<Resource> exportVariants(
            @RequestParam(name = "productId", required = false) UUID productId) {
        byte[] excelBytes = service.exportToExcel(productId);
        ByteArrayResource resource = new ByteArrayResource(excelBytes);

        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");
        String timestamp = LocalDateTime.now().format(formatter);
        String rawFilename = "Danh_sach_bien_the_san_pham_" + timestamp + ".xlsx";
        String encodedFilename = "";
        try {
            encodedFilename = URLEncoder.encode(rawFilename, StandardCharsets.UTF_8)
                    .replace("+", "%20");
        } catch (Exception ignored) {
        }

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + rawFilename + "\"; filename*=UTF-8''" + encodedFilename)
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(resource);
    }

    @GetMapping("/import/template")
    public ResponseEntity<Resource> downloadTemplate() {
        byte[] excelBytes = service.getImportTemplate();
        ByteArrayResource resource = new ByteArrayResource(excelBytes);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"mau_nhap_bien_the.xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(resource);
    }

    @GetMapping("/import/update-template")
    public ResponseEntity<Resource> downloadUpdateTemplate(
            @RequestParam(name = "missingBomOnly", defaultValue = "false") boolean missingBomOnly) {
        byte[] excelBytes = service.getImportUpdateTemplate(missingBomOnly);
        ByteArrayResource resource = new ByteArrayResource(excelBytes);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"cap_nhat_mat_hang.xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(resource);
    }

    @GetMapping("/lookup")
    public PageResponse<LookupResponse> lookup(
            @RequestParam(name = "search", required = false) String search,
            @RequestParam(name = "ids", required = false) List<UUID> ids,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return service.lookup(search, ids, pageable);
    }

    @UserAction(value = "PRODUCT_VARIANT_DELETE", entityType = "ProductVariant", entityId = "#id")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable("id") UUID id) {
        service.delete(id);
    }

    @GetMapping("/{variantId}/bom-items")
    public List<BomItemResponse> findBomItemsByVariant(@PathVariable("variantId") UUID variantId) {
        return bomItemService.findByVariant(variantId);
    }

    private void requireSuperAdmin() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()) {
            boolean allowed = authentication.getAuthorities().stream()
                    .map(GrantedAuthority::getAuthority)
                    .anyMatch(Role.SUPER_ADMIN.authority()::equals);
            if (allowed) {
                return;
            }
            log.warn("Sellable config access denied. user={} authorities={}",
                    authentication.getName(), authentication.getAuthorities());
        }
        throw new BusinessException(
                "FORBIDDEN", "Chỉ SUPER_ADMIN được cấu hình số lượng bán và ngưỡng sản xuất.", HttpStatus.FORBIDDEN);
    }
}
