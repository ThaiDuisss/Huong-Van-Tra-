package org.hvtra.commonservice.common_importing.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.criteria.Predicate;
import org.hvtra.commonservice.common_core.exception.BusinessException;
import org.hvtra.commonservice.common_core.exception.ResourceNotFoundException;
import org.hvtra.commonservice.common_importing.enums.ImportBatchStatus;
import org.hvtra.commonservice.common_importing.enums.ImportMode;
import org.hvtra.commonservice.common_importing.enums.ImportType;
import org.hvtra.commonservice.common_importing.dto.request.SaveImportDraftRequest;
import org.hvtra.commonservice.common_importing.dto.response.ImportBatchItemResponse;
import org.hvtra.commonservice.common_importing.dto.response.ImportBatchResponse;
import org.hvtra.commonservice.common_importing.dto.response.ImportPreviewItemResponse;
import org.hvtra.commonservice.common_importing.dto.response.ImportPreviewResponse;
import org.hvtra.commonservice.common_importing.dto.response.ValidationErrorResponse;
import org.hvtra.commonservice.common_importing.entity.ImportBatch;
import org.hvtra.commonservice.common_importing.entity.ImportBatchItem;
import org.hvtra.commonservice.common_core.entity.BusinessSequence;
import org.hvtra.commonservice.common_importing.handler.ImportTypeHandler;
import org.hvtra.commonservice.common_importing.handler.ParsedImportRow;
import org.hvtra.commonservice.common_importing.repository.ImportBatchRepository;
import org.hvtra.commonservice.common_core.repository.BusinessSequenceRepository;
import org.hvtra.commonservice.common_importing.service.ImportBatchService;
import lombok.extern.slf4j.Slf4j;
import org.hvtra.commonservice.common_core.client.FileClient;
import org.hvtra.commonservice.common_core.domain.constants.Role;
import org.hvtra.commonservice.common_core.utils.SecurityUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@Transactional(readOnly = true)
public class ImportBatchServiceImpl implements ImportBatchService {

    private static final String SEQUENCE_KEY = "IMPORT_BATCH";
    private static final TypeReference<List<ValidationErrorResponse>> ERRORS_TYPE = new TypeReference<>() {};
    private static final TypeReference<Map<String, Object>> PAYLOAD_TYPE = new TypeReference<>() {};
    /** Các role được xem toàn bộ phiếu import; role khác chỉ được xem phiếu do chính mình tạo. */
    private static final Role[] ELEVATED_ROLES = {Role.SUPER_ADMIN, Role.MANAGER};

    private final ImportBatchRepository repository;
    private final BusinessSequenceRepository sequenceRepository;
    private final ObjectMapper objectMapper;
    private final Map<ImportType, ImportTypeHandler> handlers;
    private final FileClient fileClient;

    public ImportBatchServiceImpl(
            ImportBatchRepository repository,
            BusinessSequenceRepository sequenceRepository,
            ObjectMapper objectMapper,
            List<ImportTypeHandler> handlerList,
            FileClient fileClient) {
        this.repository = repository;
        this.sequenceRepository = sequenceRepository;
        this.objectMapper = objectMapper;
        this.handlers = handlerList.stream().collect(Collectors.toMap(ImportTypeHandler::type, Function.identity()));
        this.fileClient = fileClient;
    }

    @Override
    public ImportPreviewResponse preview(ImportType type, ImportMode mode, MultipartFile file) {
        ImportTypeHandler handler = handlerFor(type);
        List<ParsedImportRow> rows = handler.parseExcel(file, mode != null ? mode : ImportMode.CREATE);
        if (rows.isEmpty()) {
            throw new BusinessException("EMPTY_IMPORT_FILE", "File Excel không có dòng dữ liệu hợp lệ nào để import.");
        }

        List<List<ValidationErrorResponse>> allErrors =
                handler.validateAll(rows.stream().map(ParsedImportRow::payload).toList());

        List<ImportPreviewItemResponse> items = new ArrayList<>(rows.size());
        int validCount = 0;
        int errorCount = 0;

        for (int i = 0; i < rows.size(); i++) {
            ParsedImportRow row = rows.get(i);
            List<ValidationErrorResponse> errors = allErrors.get(i);
            if (errors == null || errors.isEmpty()) {
                validCount++;
            } else {
                errorCount++;
            }
            items.add(new ImportPreviewItemResponse(
                    UUID.randomUUID().toString(),
                    row.rowIndex(),
                    row.payload(),
                    errors != null ? errors : Collections.emptyList(),
                    row.occurrenceCount()
            ));
        }

        return new ImportPreviewResponse(
                type,
                mode != null ? mode : ImportMode.CREATE,
                file.getOriginalFilename(),
                rows.size(),
                validCount,
                errorCount,
                items
        );
    }

    @Override
    @Transactional
    public ImportBatchResponse saveDraft(SaveImportDraftRequest request) {
        ImportTypeHandler handler = handlerFor(request.type());
        if (request.items() == null || request.items().isEmpty()) {
            throw new BusinessException("EMPTY_BATCH", "Phiếu import chưa có dòng dữ liệu nào.");
        }

        ImportBatch batch = new ImportBatch();
        batch.setImportType(request.type());
        batch.setImportMode(request.mode() != null ? request.mode() : ImportMode.CREATE);
        batch.setBatchCode(generateBatchCode());
        batch.setStatus(ImportBatchStatus.DRAFT);
        batch.setSourceFileName(request.sourceFileName());

        List<List<ValidationErrorResponse>> allErrors =
                handler.validateAll(request.items().stream().map(SaveImportDraftRequest.DraftItem::payload).toList());

        for (int i = 0; i < request.items().size(); i++) {
            SaveImportDraftRequest.DraftItem draftItem = request.items().get(i);
            ImportBatchItem item = new ImportBatchItem();
            item.setRowIndex(draftItem.rowIndex() != null ? draftItem.rowIndex() : (i + 1));
            item.setPayload(writeJson(draftItem.payload()));
            item.setValidationErrors(writeJson(allErrors.get(i)));
            item.setOccurrenceCount(draftItem.occurrenceCount() != null ? draftItem.occurrenceCount() : 1);
            batch.addItem(item);
        }

        ImportBatch savedBatch = repository.saveAndFlush(batch);

        if (request.fileId() != null && fileClient != null) {
            try {
                fileClient.attachFile(FileClient.FileAttach.builder()
                        .fieldId(request.fileId())
                        .refId(savedBatch.getId())
                        .build());
            } catch (Exception e) {
                log.error("Failed to attach file {} to import batch {}: {}", request.fileId(), savedBatch.getId(), e.getMessage());
            }
        }

        return toResponse(savedBatch);
    }

    @Override
    @Transactional
    public ImportBatchResponse createFromExcel(ImportType type, ImportMode mode, MultipartFile file) {
        ImportTypeHandler handler = handlerFor(type);
        List<ParsedImportRow> rows = handler.parseExcel(file, mode != null ? mode : ImportMode.CREATE);
        if (rows.isEmpty()) {
            throw new BusinessException("EMPTY_IMPORT_FILE", "File Excel không có dòng dữ liệu hợp lệ nào để import.");
        }

        ImportBatch batch = new ImportBatch();
        batch.setImportType(type);
        batch.setImportMode(mode != null ? mode : ImportMode.CREATE);
        batch.setBatchCode(generateBatchCode());
        batch.setStatus(ImportBatchStatus.DRAFT);
        batch.setSourceFileName(file.getOriginalFilename());

        // Validate cả loạt 1 lần (không lặp handler.validate() từng dòng) để handler có thể gộp
        // tra cứu tồn tại theo id (product/unit/ingredient...) thành vài query thay vì N query riêng lẻ.
        List<List<ValidationErrorResponse>> allErrors = handler.validateAll(rows.stream().map(ParsedImportRow::payload).toList());
        for (int i = 0; i < rows.size(); i++) {
            ParsedImportRow row = rows.get(i);
            ImportBatchItem item = new ImportBatchItem();
            item.setRowIndex(row.rowIndex());
            item.setPayload(writeJson(row.payload()));
            item.setValidationErrors(writeJson(allErrors.get(i)));
            item.setOccurrenceCount(row.occurrenceCount());
            batch.addItem(item);
        }

        return toResponse(repository.saveAndFlush(batch));
    }

    @Override
    public ImportBatchResponse findById(UUID id) {
        return toResponse(getBatchWithItems(id));
    }

    @Override
    public Page<ImportBatchResponse> findAll(ImportType type, ImportBatchStatus status, Pageable pageable) {
        boolean viewAll = canViewAllBatches();
        UUID currentUserId = getCurrentUserId();
        Specification<ImportBatch> spec = (root, query, cb) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(cb.equal(root.get("isDeleted"), false));
            if (type != null) predicates.add(cb.equal(root.get("importType"), type));
            if (status != null) predicates.add(cb.equal(root.get("status"), status));
            if (!viewAll) {
                predicates.add(currentUserId != null ? cb.equal(root.get("createdBy"), currentUserId) : cb.disjunction());
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        // Dùng bản summary (không đọc batch.getItems()) để tránh N+1 khi map danh sách phân trang.
        return repository.findAll(spec, pageable).map(this::toSummaryResponse);
    }

    @Override
    @Transactional
    public ImportBatchResponse updateItem(UUID batchId, UUID itemId, Map<String, Object> payload) {
        ImportBatch batch = getBatchWithItems(batchId);
        requireEditableOrReopen(batch);
        ImportBatchItem item = findItem(batch, itemId);
        ImportTypeHandler handler = handlerFor(batch.getImportType());

        item.setValidationErrors(writeJson(handler.validate(payload)));
        item.setPayload(writeJson(payload));

        return toResponse(repository.saveAndFlush(batch));
    }

    @Override
    @Transactional
    public ImportBatchResponse deleteItem(UUID batchId, UUID itemId) {
        ImportBatch batch = getBatchWithItems(batchId);
        requireEditableOrReopen(batch);
        ImportBatchItem item = findItem(batch, itemId);
        batch.getItems().remove(item);
        return toResponse(repository.saveAndFlush(batch));
    }

    @Override
    @Transactional
    public void deleteBatch(UUID batchId) {
        ImportBatch batch = getBatchWithItems(batchId);
        if (batch.getStatus() != ImportBatchStatus.DRAFT && batch.getStatus() != ImportBatchStatus.REJECTED) {
            throw new BusinessException("INVALID_STATE",
                    "Chỉ có thể xóa phiếu import ở trạng thái Nháp hoặc Bị từ chối (hiện tại: " + batch.getStatus() + ")");
        }
        UUID currentUserId = getCurrentUserId();
        if (currentUserId == null || !currentUserId.equals(batch.getCreatedBy())) {
            throw new BusinessException("FORBIDDEN", "Bạn chỉ có thể xóa phiếu import do chính mình tạo.", HttpStatus.FORBIDDEN);
        }
        batch.setIsDeleted(true);
        repository.saveAndFlush(batch);
    }

    @Override
    // Lỗi validate phải được lưu lại cho người dùng thấy dù submit bị chặn — không rollback khi BusinessException
    @Transactional(noRollbackFor = BusinessException.class)
    public ImportBatchResponse submit(UUID batchId, Long expectedVersion) {
        ImportBatch batch = getBatchWithItems(batchId);
        checkVersion(batch, expectedVersion);
        if (batch.getStatus() != ImportBatchStatus.DRAFT) {
            throw new BusinessException("INVALID_STATE",
                    "Chỉ có thể gửi duyệt phiếu import ở trạng thái DRAFT (hiện tại: " + batch.getStatus() + ")");
        }
        if (batch.getItems().isEmpty()) {
            throw new BusinessException("EMPTY_BATCH", "Phiếu import chưa có dòng dữ liệu nào");
        }
        // Validate lại toàn bộ lúc gửi duyệt (dữ liệu hệ thống có thể đã đổi từ lúc lưu nháp, vd mã đã bị
        // phiếu khác tạo trước) — lỗi được ghi vào từng dòng để người dùng sửa, thay vì chỉ lộ ra lúc admin duyệt.
        ImportTypeHandler handler = handlerFor(batch.getImportType());
        List<ImportBatchItem> items = batch.getItems();
        List<Map<String, Object>> payloads = items.stream().map(this::readPayload).toList();
        List<List<ValidationErrorResponse>> allErrors = handler.validateAll(payloads);
        long invalidCount = 0;
        for (int i = 0; i < items.size(); i++) {
            List<ValidationErrorResponse> errors = allErrors.get(i);
            items.get(i).setValidationErrors(writeJson(errors));
            items.get(i).setPayload(writeJson(payloads.get(i)));
            if (!errors.isEmpty()) invalidCount++;
        }
        if (invalidCount > 0) {
            repository.saveAndFlush(batch);
            throw new BusinessException("HAS_INVALID_ITEMS",
                    "Còn " + invalidCount + " dòng dữ liệu chưa hợp lệ — vui lòng sửa hết lỗi trước khi gửi duyệt");
        }

        // Nếu người gửi là Admin hoặc Manager -> tự động duyệt và áp dụng dữ liệu luôn, không cần bước chờ duyệt
        if (canApproveBatch()) {
            batch.setSubmittedBy(getCurrentUserId());
            batch.setSubmittedAt(Instant.now());
            return approveBatchInternal(batch, "Tự động duyệt khi gửi phiếu bởi người có quyền quản lý");
        }

        batch.setStatus(ImportBatchStatus.PENDING_APPROVAL);
        batch.setSubmittedBy(getCurrentUserId());
        batch.setSubmittedAt(Instant.now());
        return toResponse(repository.saveAndFlush(batch));
    }

    @Override
    @Transactional
    public ImportBatchResponse approve(UUID batchId, String note, Long expectedVersion) {
        ImportBatch batch = getBatchWithItems(batchId);
        checkVersion(batch, expectedVersion);
        if (batch.getStatus() != ImportBatchStatus.PENDING_APPROVAL && batch.getStatus() != ImportBatchStatus.DRAFT) {
            throw new BusinessException("INVALID_STATE",
                    "Chỉ có thể duyệt phiếu import ở trạng thái DRAFT hoặc PENDING_APPROVAL (hiện tại: " + batch.getStatus() + ")");
        }

        return approveBatchInternal(batch, note);
    }

    private ImportBatchResponse approveBatchInternal(ImportBatch batch, String note) {
        ImportTypeHandler handler = handlerFor(batch.getImportType());

        // 1. Validate lại toàn bộ trước — nếu còn bất kỳ lỗi nào thì dừng ngay, KHÔNG commit dòng nào cả.
        //    Gọi validateAll() 1 lần cho cả batch (không lặp validate() từng item) để tránh N+1 khi
        //    handler cần tra cứu tồn tại theo id (product/unit/ingredient...).
        List<ImportBatchItem> items = batch.getItems();
        List<Map<String, Object>> payloads = items.stream().map(this::readPayload).toList();
        List<List<ValidationErrorResponse>> allErrors = handler.validateAll(payloads);
        for (int i = 0; i < items.size(); i++) {
            ImportBatchItem item = items.get(i);
            List<ValidationErrorResponse> errors = allErrors.get(i);
            item.setValidationErrors(writeJson(errors));
            if (!errors.isEmpty()) {
                throw new BusinessException("ITEM_INVALID",
                        "Dòng " + item.getRowIndex() + " không còn hợp lệ (" + errors.get(0).message()
                                + ") — vui lòng sửa lại trước khi duyệt. Chưa có dữ liệu nào được ghi.");
            }
        }

        // 2. Tất cả hợp lệ -> commit từng dòng thật, cùng transaction với approve() này
        //    (service.create() ở handler cũng @Transactional, mặc định Propagation.REQUIRED nên sẽ tham gia
        //     transaction hiện tại — 1 dòng lỗi giữa chừng sẽ rollback toàn bộ batch, không ghi nửa vời).
        for (int i = 0; i < items.size(); i++) {
            ImportBatchItem item = items.get(i);
            Map<String, Object> payload = payloads.get(i);
            item.setCreatedEntityId(handler.commit(payload));
            item.setPayload(writeJson(payload));
        }

        batch.setStatus(ImportBatchStatus.APPROVED);
        batch.setApprovedBy(getCurrentUserId());
        batch.setApprovedAt(Instant.now());
        if (note != null && !note.isBlank()) {
            batch.setNote(note);
        }
        return toResponse(repository.saveAndFlush(batch));
    }

    @Override
    @Transactional
    public ImportBatchResponse reject(UUID batchId, String reason, Long expectedVersion) {
        ImportBatch batch = getBatchWithItems(batchId);
        checkVersion(batch, expectedVersion);
        if (batch.getStatus() != ImportBatchStatus.PENDING_APPROVAL) {
            throw new BusinessException("INVALID_STATE",
                    "Chỉ có thể từ chối phiếu import ở trạng thái PENDING_APPROVAL (hiện tại: " + batch.getStatus() + ")");
        }

        batch.setStatus(ImportBatchStatus.REJECTED);
        batch.setRejectedBy(getCurrentUserId());
        batch.setRejectedAt(Instant.now());
        batch.setRejectionReason(reason);
        return toResponse(repository.saveAndFlush(batch));
    }

    // ---------------------------------------------------------------------

    private ImportTypeHandler handlerFor(ImportType type) {
        ImportTypeHandler handler = handlers.get(type);
        if (handler == null) {
            throw new BusinessException("UNSUPPORTED_IMPORT_TYPE", "Loại import chưa được hỗ trợ: " + type);
        }
        return handler;
    }

    private ImportBatch getBatchWithItems(UUID id) {
        return repository.findByIdWithItems(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiếu import: " + id));
    }

    private ImportBatchItem findItem(ImportBatch batch, UUID itemId) {
        return batch.getItems().stream()
                .filter(i -> i.getId().equals(itemId))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy dòng import: " + itemId));
    }

    /**
     * Chỉ DRAFT/REJECTED được sửa. Nếu đang REJECTED, tự chuyển về DRAFT trước khi
     * áp dụng thay đổi (chuyển trạng thái tường minh, không phải side-effect ngầm).
     */
    private void requireEditableOrReopen(ImportBatch batch) {
        if (batch.getStatus() == ImportBatchStatus.REJECTED) {
            batch.setStatus(ImportBatchStatus.DRAFT);
            return;
        }
        if (batch.getStatus() != ImportBatchStatus.DRAFT) {
            throw new BusinessException("INVALID_STATE",
                    "Không thể chỉnh sửa phiếu import đang ở trạng thái " + batch.getStatus());
        }
    }

    private void checkVersion(ImportBatch batch, Long expectedVersion) {
        if (expectedVersion != null && !expectedVersion.equals(batch.getVersion())) {
            log.warn("ImportBatch version mismatch for id {}: expectedVersion={}, entityVersion={}",
                    batch.getId(), expectedVersion, batch.getVersion());
            throw new BusinessException("CONFLICT",
                    "Phiếu import đã bị thay đổi bởi người khác, vui lòng tải lại trang trước khi thao tác.",
                    HttpStatus.CONFLICT);
        }
    }

    private String generateBatchCode() {
        sequenceRepository.insertIfAbsent(SEQUENCE_KEY);
        BusinessSequence seq = sequenceRepository.findBySequenceKeyWithLock(SEQUENCE_KEY)
                .orElseThrow(() -> new IllegalStateException("Không khởi tạo được bộ đếm: " + SEQUENCE_KEY));
        String code;
        do {
            long nextVal = seq.getCurrentValue() + 1;
            seq.setCurrentValue(nextVal);
            code = String.format("IMP-%05d", nextVal);
        } while (repository.existsByBatchCode(code));

        sequenceRepository.saveAndFlush(seq);
        return code;
    }

    private UUID getCurrentUserId() {
        try {
            String userId = SecurityUtils.currentUserId();
            return userId == null || userId.isBlank() ? null : UUID.fromString(userId);
        } catch (AccessDeniedException | IllegalArgumentException ignored) {
            return null;
        }
    }

    /** ADMIN/BRANCH_MANAGER/INVENTORY_MANAGER xem toàn bộ; role khác chỉ xem phiếu do chính mình tạo. */
    private boolean canViewAllBatches() {
        try {
            return SecurityUtils.hasAnyRole(ELEVATED_ROLES);
        } catch (AccessDeniedException ignored) {
            return false;
        }
    }

    private boolean canApproveBatch() {
        try {
            return SecurityUtils.hasAnyRole(ELEVATED_ROLES);
        } catch (AccessDeniedException ignored) {
            return false;
        }
    }

    private Map<String, Object> readPayload(ImportBatchItem item) {
        try {
            return objectMapper.readValue(item.getPayload(), PAYLOAD_TYPE);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Không đọc được payload của dòng import: " + e.getMessage(), e);
        }
    }

    private List<ValidationErrorResponse> readErrors(ImportBatchItem item) {
        String json = item.getValidationErrors();
        if (json == null || json.isBlank()) {
            return Collections.emptyList();
        }
        try {
            return objectMapper.readValue(json, ERRORS_TYPE);
        } catch (JsonProcessingException e) {
            return Collections.emptyList();
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Không serialize được dữ liệu import: " + e.getMessage(), e);
        }
    }

    private ImportBatchItemResponse toItemResponse(ImportBatchItem item) {
        return new ImportBatchItemResponse(
                item.getId(),
                item.getRowIndex(),
                readPayload(item),
                readErrors(item),
                item.getOccurrenceCount(),
                item.getCreatedEntityId()
        );
    }

    private ImportBatchResponse toResponse(ImportBatch batch) {
        List<ImportBatchItemResponse> items = batch.getItems().stream().map(this::toItemResponse).toList();
        return build(batch, items);
    }

    private ImportBatchResponse toSummaryResponse(ImportBatch batch) {
        return build(batch, Collections.emptyList());
    }

    private ImportBatchResponse build(ImportBatch batch, List<ImportBatchItemResponse> items) {
        return new ImportBatchResponse(
                batch.getId(),
                batch.getImportType(),
                batch.getImportMode(),
                batch.getBatchCode(),
                batch.getStatus(),
                batch.getVersion(),
                batch.getSourceFileName(),
                batch.getNote(),
                batch.getCreatedBy(),
                batch.getSubmittedBy(),
                batch.getSubmittedAt(),
                batch.getApprovedBy(),
                batch.getApprovedAt(),
                batch.getRejectedBy(),
                batch.getRejectedAt(),
                batch.getRejectionReason(),
                items,
                batch.getCreatedAt(),
                batch.getUpdatedAt()
        );
    }
}
