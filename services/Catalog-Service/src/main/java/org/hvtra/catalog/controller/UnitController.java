package org.hvtra.catalog.controller;

import jakarta.validation.Valid;
import org.hvtra.catalog.dto.request.StatusRequest;
import org.hvtra.catalog.dto.request.UnitRequest;
import org.hvtra.catalog.dto.response.PageResponse;
import org.hvtra.catalog.dto.response.UnitResponse;
import org.hvtra.catalog.dto.response.LookupResponse;
import org.hvtra.catalog.enums.Status;
import org.hvtra.catalog.enums.UnitType;
import org.hvtra.catalog.service.UnitService;
import org.hvtra.catalog.taste.TasteComposition;
import org.hvtra.commonservice.common_core.logging.action.UserAction;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/catalog/units")
public class UnitController {
    private final UnitService service;
    private final TasteComposition composition;

    public UnitController(UnitService service, TasteComposition composition) {
        this.service = service;
        this.composition = composition;
    }

    @GetMapping("/{id}/taste-impact")
    public ResponseEntity<TasteComposition.UnitImpact> tasteImpact(@PathVariable UUID id) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(composition.unitImpact(id));
    }

    @GetMapping
    public PageResponse<UnitResponse> findAll(
            @RequestParam(name = "name", required = false) String name,
            @RequestParam(name = "status", required = false) Status status,
            @RequestParam(name = "type", required = false) UnitType type,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return service.findAll(name, status, type, pageable);
    }

    @GetMapping("/bases")
    public List<UnitResponse> findBases() {
        return service.findBases();
    }

    @GetMapping("/lookup")
    public PageResponse<LookupResponse> lookup(
            @RequestParam(name = "search", required = false) String search,
            @RequestParam(name = "baseOnly", defaultValue = "false") boolean baseOnly,
            @RequestParam(name = "ids", required = false) List<UUID> ids,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return service.lookup(search, baseOnly, ids, pageable);
    }

    @PostMapping("/batch")
    public List<UnitResponse> findByIds(@RequestBody List<UUID> ids) {
        return service.findAllByIds(ids);
    }

    @UserAction(value = "UNIT_CREATE", entityType = "Unit", entityId = "#result.id")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public UnitResponse create(@Valid @RequestBody UnitRequest request) {
        return service.create(request);
    }

    @UserAction(value = "UNIT_UPDATE", entityType = "Unit", entityId = "#id")
    @PutMapping("/{id}")
    public UnitResponse update(
            @PathVariable("id") UUID id, @Valid @RequestBody UnitRequest request) {
        return service.update(id, request);
    }

    @UserAction(value = "UNIT_STATUS_UPDATE", entityType = "Unit", entityId = "#id", detail = "#request.status")
    @PatchMapping("/{id}/status")
    public UnitResponse updateStatus(
            @PathVariable("id") UUID id, @Valid @RequestBody StatusRequest request) {
        return service.updateStatus(id, request.status());
    }

    @UserAction(value = "UNIT_DELETE", entityType = "Unit", entityId = "#id")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable("id") UUID id) {
        service.delete(id);
    }

    @GetMapping("/export")
    public ResponseEntity<Resource> exportUnits(
            @RequestParam(name = "search", required = false) String search,
            @RequestParam(name = "status", required = false) Status status,
            @RequestParam(name = "type", required = false) UnitType type) {
        byte[] excelBytes = service.exportToExcel(search, status, type);
        ByteArrayResource resource = new ByteArrayResource(excelBytes);
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");
        String timestamp = LocalDateTime.now().format(formatter);
        String rawFilename = "Danh_sach_don_vi_tinh_" + timestamp + ".xlsx";
        String encodedFilename = "";
        try {
            encodedFilename = URLEncoder.encode(rawFilename, StandardCharsets.UTF_8).replace("+", "%20");
        } catch (Exception ignored) {
        }

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + rawFilename + "\"; filename*=UTF-8''" + encodedFilename)
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(resource);
    }

    @UserAction(value = "UNIT_IMPORT", entityType = "Unit", detail = "#file.originalFilename")
    @PostMapping("/import")
    @ResponseStatus(HttpStatus.OK)
    public void importUnits(@RequestParam("file") MultipartFile file) {
        service.importFromExcel(file);
    }

    @GetMapping("/import/template")
    public ResponseEntity<Resource> downloadTemplate() {
        byte[] excelBytes = service.getImportTemplate();
        ByteArrayResource resource = new ByteArrayResource(excelBytes);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"mau_nhap_don_vi.xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(resource);
    }
}
