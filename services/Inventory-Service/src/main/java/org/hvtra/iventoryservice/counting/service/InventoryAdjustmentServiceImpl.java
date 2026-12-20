package org.hvtra.iventoryservice.counting.service;

import jakarta.persistence.criteria.Predicate;
import org.hvtra.iventoryservice.stock.service.InventoryStockMutationService;
import org.hvtra.iventoryservice.reservation.service.InventoryReservationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.hvtra.iventoryservice.counting.dto.response.AdjustmentResponse;
import org.hvtra.iventoryservice.counting.mapper.AdjustmentMapper;
import org.hvtra.iventoryservice.counting.repository.InventoryAdjustmentRepository;
import org.hvtra.iventoryservice.domain.entity.InventoryBalance;
import org.hvtra.iventoryservice.domain.entity.counting.InventoryCount;
import org.hvtra.iventoryservice.domain.entity.counting.InventoryCountLine;
import org.hvtra.iventoryservice.domain.entity.document.InventoryAdjustment;
import org.hvtra.iventoryservice.domain.entity.document.InventoryDocumentLine;
import org.hvtra.iventoryservice.domain.entity.document.InventoryDocumentBatchAllocation;
import org.hvtra.iventoryservice.domain.entity.transaction.InventoryTransaction;
import org.hvtra.iventoryservice.domain.entity.transaction.InventoryTransactionLine;
import org.hvtra.iventoryservice.domain.entity.transaction.InventoryTransactionBatchAllocation;
import org.hvtra.iventoryservice.domain.enums.InventoryDocumentStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryReferenceType;
import org.hvtra.iventoryservice.domain.enums.InventoryTransactionType;
import org.hvtra.iventoryservice.transaction.repository.InventoryTransactionRepository;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.hvtra.iventoryservice.shared.exception.ResourceNotFoundException;
import org.hvtra.iventoryservice.shared.pagination.PageResponse;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.hvtra.iventoryservice.shared.QuantityFormatter.formatQuantity;

@Service
@Transactional(readOnly = true)
public class InventoryAdjustmentServiceImpl implements InventoryAdjustmentService {
    @Autowired(required = false)
    private InventoryStockMutationService stockMutationService;

    @Autowired(required = false)
    private InventoryReservationService reservationService;

    private static final DateTimeFormatter CODE_DATE = DateTimeFormatter.BASIC_ISO_DATE;

    private final InventoryAdjustmentRepository adjustmentRepository;
    private final InventoryBalanceRepository balanceRepository;
    private final InventoryTransactionRepository transactionRepository;
    private final AdjustmentMapper mapper;

    public InventoryAdjustmentServiceImpl(
            InventoryAdjustmentRepository adjustmentRepository,
            InventoryBalanceRepository balanceRepository,
            InventoryTransactionRepository transactionRepository,
            AdjustmentMapper mapper) {
        this.adjustmentRepository = adjustmentRepository;
        this.balanceRepository = balanceRepository;
        this.transactionRepository = transactionRepository;
        this.mapper = mapper;
    }

    @Override
    public PageResponse<AdjustmentResponse> findAll(
            UUID branchId, InventoryDocumentStatus status, String keyword, Pageable pageable) {
        Specification<InventoryAdjustment> spec = (root, query, cb) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(cb.isFalse(root.get("isDeleted")));
            if (branchId != null) predicates.add(cb.equal(root.get("branchId"), branchId));
            if (status != null) predicates.add(cb.equal(root.get("status"), status));
            if (keyword != null && !keyword.isBlank()) {
                predicates.add(cb.like(
                        cb.lower(root.get("documentCode")),
                        "%" + keyword.trim().toLowerCase() + "%"));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return PageResponse.from(
                adjustmentRepository.findAll(spec, pageable).map(mapper::toResponse));
    }

    @Override
    public AdjustmentResponse findById(UUID id) {
        InventoryAdjustment document = findDocumentOrThrow(id);
        return mapper.toResponse(document);
    }

    /**
     * Tạo phiếu điều chỉnh từ các dòng chênh lệch của kỳ kiểm kê, duyệt và ghi sổ ngay.
     * Phải chạy trong transaction của thao tác approve kiểm kê: nếu ghi sổ lỗi thì rollback cả kỳ kiểm kê.
     */
    @Override
    @Transactional
    public InventoryAdjustment createAndPostFromCount(InventoryCount count, UUID approvedBy, String approvalNote) {
        List<InventoryCountLine> varianceLines = count.getLinesWithVariance();
        if (varianceLines.isEmpty()) {
            throw new BadRequestException("Không có chênh lệch cần điều chỉnh");
        }

        List<InventoryDocumentLine> lines = new ArrayList<>();
        AtomicInteger lineNo = new AtomicInteger(1);
        for (InventoryCountLine countLine : varianceLines) {
            InventoryDocumentLine docLine = new InventoryDocumentLine();
            docLine.setLineNo(lineNo.getAndIncrement());
            docLine.setInventoryItem(countLine.getInventoryItem());
            docLine.setSourceLocation(countLine.getLocation());
            docLine.setUnitId(countLine.getInventoryItem().getUnitId());
            docLine.setOrderedQuantity(countLine.getVarianceQuantity());
            if (countLine.getInventoryBatch() != null) {
                InventoryDocumentBatchAllocation allocation = new InventoryDocumentBatchAllocation();
                allocation.setInventoryBatch(countLine.getInventoryBatch());
                allocation.setQuantity(countLine.getVarianceQuantity());
                docLine.addBatchAllocation(allocation);
            }
            lines.add(docLine);
        }

        InventoryAdjustment document = newDocument(lines);
        document.setBranchId(count.getBranchId());
        document.setReasonCode(InventoryReferenceType.STOCK_COUNT.name());
        String note = "Điều chỉnh từ kỳ kiểm kê " + count.getCountCode();
        if (approvalNote != null && !approvalNote.isBlank()) {
            note += " · Ghi chú duyệt: " + approvalNote.trim();
        }
        document.setNote(note);
        document.setReferenceType(InventoryReferenceType.STOCK_COUNT);
        document.setReferenceId(count.getId().toString());
        document.approve(approvedBy);

        InventoryAdjustment saved = adjustmentRepository.save(document);
        applyToStock(saved);
        saved.post();
        return adjustmentRepository.save(saved);
    }

    // ====== Private Helpers ======

    private InventoryAdjustment newDocument(List<InventoryDocumentLine> lines) {
        // Loại phiếu (tăng / giảm) phụ thuộc tổng điều chỉnh
        BigDecimal netQuantity = lines.stream()
                .map(InventoryDocumentLine::getOrderedQuantity)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        InventoryAdjustment document = InventoryAdjustment.forNetQuantity(netQuantity);
        document.setDocumentCode(generateDocumentCode());
        lines.forEach(document::addLine);
        return document;
    }

    /**
     * Cập nhật tồn theo các dòng của phiếu và ghi transaction. Lỗi nếu tồn sau điều chỉnh âm.
     */
    private void applyToStock(InventoryAdjustment document) {
        // Orchestration: update balances and create transaction
        InventoryTransaction transaction = new InventoryTransaction();
        transaction.setTransactionCode(generateTransactionCode());
        transaction.setType(document.isIncrease()
                ? InventoryTransactionType.ADJUSTMENT_IN
                : InventoryTransactionType.ADJUSTMENT_OUT);
        transaction.setBranchId(document.getBranchId());
        transaction.setReferenceType(InventoryReferenceType.INVENTORY_DOCUMENT);
        transaction.setReferenceId(document.getId().toString());

        for (InventoryDocumentLine docLine : document.getLines()) {
            UUID itemId = docLine.getInventoryItem().getId();
            UUID locationId = docLine.getSourceLocation().getId();
            List<InventoryBalance> balances = balanceRepository
                    .findByInventoryItem_IdAndLocation_IdAndIsDeletedFalseOrderById(itemId, locationId);
            if (balances.isEmpty()) {
                throw new BadRequestException("Không tìm thấy tồn kho cho mặt hàng " + itemId
                        + " tại vị trí " + locationId);
            }
            BigDecimal before = balances.stream().map(InventoryBalance::getQuantityOnHand)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal after = before.add(docLine.getOrderedQuantity());
            Map<InventoryBalance, BigDecimal> changes = adjustmentChanges(docLine, balances);

            // Validate all targeted batches before mutating any of them.
            changes.forEach((balance, delta) -> validateAdjustment(balance, delta));
            InventoryTransactionLine txLine = new InventoryTransactionLine();
            txLine.setInventoryItem(docLine.getInventoryItem());
            txLine.setLocation(docLine.getSourceLocation());
            txLine.setQuantity(docLine.getOrderedQuantity());
            txLine.setBeforeQuantity(before);
            txLine.setAfterQuantity(after);
            changes.forEach((balance, delta) -> {
                BigDecimal beforeBatch = balance.getQuantityOnHand();
                BigDecimal afterBatch = beforeBatch.add(delta);
                balance.setQuantityOnHand(afterBatch);
                saveBalance(balance);
                if (balance.getInventoryBatch() != null) {
                    InventoryTransactionBatchAllocation txAllocation = new InventoryTransactionBatchAllocation();
                    txAllocation.setInventoryBatch(balance.getInventoryBatch());
                    txAllocation.setQuantity(delta);
                    txAllocation.setBeforeBatchQuantity(beforeBatch);
                    txAllocation.setAfterBatchQuantity(afterBatch);
                    txLine.addBatchAllocation(txAllocation);
                }
            });
            docLine.markProcessed();
            transaction.addLine(txLine);
        }

        transactionRepository.saveAndFlush(transaction);
    }

    private Map<InventoryBalance, BigDecimal> adjustmentChanges(
            InventoryDocumentLine line, List<InventoryBalance> balances) {
        Map<InventoryBalance, BigDecimal> changes = new LinkedHashMap<>();
        if (line.getBatchAllocations().isEmpty()) {
            if (balances.size() != 1) {
                throw new BadRequestException("Điều chỉnh nhiều lô cần chỉ rõ phân bổ theo lô");
            }
            changes.put(balances.getFirst(), line.getOrderedQuantity());
            return changes;
        }
        Map<UUID, BigDecimal> deltas = new LinkedHashMap<>();
        for (InventoryDocumentBatchAllocation allocation : line.getBatchAllocations()) {
            if (allocation.getInventoryBatch() == null || allocation.getQuantity() == null
                    || Boolean.TRUE.equals(allocation.getIsDeleted())
                    || (allocation.getQuantity().signum() != 0
                        && allocation.getQuantity().signum() != line.getOrderedQuantity().signum())) {
                throw new BadRequestException("Phân bổ lô điều chỉnh không hợp lệ");
            }
            deltas.merge(allocation.getInventoryBatch().getId(), allocation.getQuantity(), BigDecimal::add);
        }
        BigDecimal total = deltas.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.compareTo(line.getOrderedQuantity()) != 0) {
            throw new BadRequestException("Tổng phân bổ lô không khớp số lượng điều chỉnh");
        }
        // Iterate in the same deterministic order in which the balance rows were locked.
        for (InventoryBalance balance : balances) {
            if (balance.getInventoryBatch() != null) {
                BigDecimal delta = deltas.remove(balance.getInventoryBatch().getId());
                if (delta != null) {
                    changes.put(balance, delta);
                }
            }
        }
        if (!deltas.isEmpty()) {
            throw new BadRequestException("Không tìm thấy tồn kho lô tại mặt hàng và vị trí điều chỉnh");
        }
        return changes;
    }

    private void validateAdjustment(InventoryBalance balance, BigDecimal delta) {
        BigDecimal after = balance.getQuantityOnHand().add(delta);
        if (after.signum() < 0) {
            if (balance.getInventoryBatch() != null) {
                throw new BadRequestException("Tồn kho lô không đủ để điều chỉnh giảm: "
                        + balance.getInventoryBatch().getBatchCode());
            }
            throw new BadRequestException("Tồn kho không đủ để điều chỉnh giảm cho mặt hàng "
                    + balance.getInventoryItem().getId());
        }
        if (balance.getQuantityReserved().signum() < 0 || balance.getQuantityBlocked().signum() < 0) {
            throw new BadRequestException("Tồn kho đang giữ chỗ hoặc bị khóa không hợp lệ");
        }
        if (after.compareTo(balance.getQuantityReserved().add(balance.getQuantityBlocked())) < 0) {
            BigDecimal relocatableDeficit = balance.getQuantityReserved().min(
                    balance.getQuantityReserved().add(balance.getQuantityBlocked()).subtract(after));
            if (relocatableDeficit.signum() > 0 && reservationService != null && balance.getInventoryBatch() != null) {
                reservationService.relocateReservedFromBatch(balance.getInventoryBatch().getId(),
                        balance.getLocation().getId(), relocatableDeficit);
            }
            if (after.compareTo(balance.getQuantityReserved().add(balance.getQuantityBlocked())) < 0) {
                BigDecimal shortfall = balance.getQuantityReserved().add(balance.getQuantityBlocked()).subtract(after);
                String itemName = balance.getInventoryItem().getName() != null
                        ? balance.getInventoryItem().getName() : balance.getInventoryItem().getReferenceCode();
                String batchCode = balance.getInventoryBatch() == null ? "không rõ lô"
                        : balance.getInventoryBatch().getBatchCode();
                throw new BadRequestException("Không thể điều chỉnh mặt hàng " + itemName + " lô " + batchCode
                        + ": còn thiếu " + formatQuantity(shortfall)
                        + " đơn vị do tồn đang giữ chỗ hoặc bị khóa");
            }
        }
    }

    private InventoryAdjustment findDocumentOrThrow(UUID id) {
        return adjustmentRepository.findByIdAndIsDeletedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("Inventory adjustment", id));
    }

    private String generateDocumentCode() {
        return "ADJ-" + LocalDate.now().format(CODE_DATE) + "-"
                + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private String generateTransactionCode() {
        return "ADJT-" + LocalDate.now().format(CODE_DATE) + "-"
                + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private InventoryBalance saveBalance(InventoryBalance balance) {
        return stockMutationService != null
                ? stockMutationService.saveBalance(balance)
                : balanceRepository.save(balance);
    }
}
