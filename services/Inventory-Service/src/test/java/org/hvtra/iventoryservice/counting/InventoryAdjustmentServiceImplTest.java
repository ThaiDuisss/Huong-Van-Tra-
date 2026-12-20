package org.hvtra.iventoryservice.counting;

import org.hvtra.iventoryservice.counting.dto.response.AdjustmentLineResponse;
import org.hvtra.iventoryservice.counting.dto.response.AdjustmentResponse;
import org.hvtra.iventoryservice.counting.mapper.AdjustmentMapper;
import org.hvtra.iventoryservice.counting.repository.InventoryAdjustmentRepository;
import org.hvtra.iventoryservice.counting.service.InventoryAdjustmentServiceImpl;
import org.hvtra.iventoryservice.domain.entity.InventoryBalance;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.batch.InventoryBatch;
import org.hvtra.iventoryservice.domain.entity.counting.InventoryCount;
import org.hvtra.iventoryservice.domain.entity.counting.InventoryCountLine;
import org.hvtra.iventoryservice.domain.entity.document.InventoryAdjustment;
import org.hvtra.iventoryservice.domain.entity.document.InventoryDocumentBatchAllocation;
import org.hvtra.iventoryservice.domain.entity.document.InventoryDocumentLine;
import org.hvtra.iventoryservice.domain.entity.transaction.InventoryTransaction;
import org.hvtra.iventoryservice.domain.entity.transaction.InventoryTransactionLine;
import org.hvtra.iventoryservice.domain.enums.InventoryCountScopeType;
import org.hvtra.iventoryservice.domain.enums.InventoryCountStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryDocumentStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryDocumentType;
import org.hvtra.iventoryservice.domain.enums.InventoryReferenceType;
import org.hvtra.iventoryservice.domain.enums.InventoryStatus;
import org.hvtra.iventoryservice.domain.enums.InventoryTransactionType;
import org.hvtra.iventoryservice.transaction.repository.InventoryTransactionRepository;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.hvtra.iventoryservice.shared.exception.ResourceNotFoundException;
import org.hvtra.iventoryservice.shared.pagination.PageResponse;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("InventoryAdjustmentServiceImpl Unit Tests")
class InventoryAdjustmentServiceImplTest {

    private static final UUID DOCUMENT_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440500");
    private static final UUID COUNT_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
    private static final UUID BRANCH_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440010");
    private static final UUID MANAGER_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440021");
    private static final UUID ITEM_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440100");
    private static final UUID UNIT_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440102");
    private static final UUID LOCATION_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440200");
    private static final UUID BATCH_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440300");
    private static final UUID UNKNOWN_ID = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Mock
    private InventoryAdjustmentRepository adjustmentRepository;
    @Mock
    private InventoryBalanceRepository balanceRepository;
    @Mock
    private InventoryTransactionRepository transactionRepository;

    private InventoryAdjustmentServiceImpl service;
    private InventoryItem item;
    private InventoryLocation location;
    private InventoryBatch batch;

    @BeforeEach
    void setUp() {
        service = new InventoryAdjustmentServiceImpl(adjustmentRepository, balanceRepository,
                transactionRepository, new AdjustmentMapper());

        item = new InventoryItem();
        item.setId(ITEM_ID);
        item.setUnitId(UNIT_ID);
        item.setName("Trà Shan Tuyết hộp 100g");
        item.setStatus(InventoryStatus.ACTIVE);
        location = new InventoryLocation();
        location.setId(LOCATION_ID);
        location.setBranchId(BRANCH_ID);
        location.setStatus(InventoryStatus.ACTIVE);
        batch = new InventoryBatch();
        batch.setId(BATCH_ID);
        batch.setBatchCode("LOT-20261103-001");
        batch.setInventoryItem(item);

        when(adjustmentRepository.save(any(InventoryAdjustment.class))).thenAnswer(invocation -> {
            InventoryAdjustment document = invocation.getArgument(0);
            if (document.getId() == null) {
                document.setId(DOCUMENT_ID);
            }
            return document;
        });
    }

    @Nested
    @DisplayName("findAll / findById")
    class QueryTests {

        @Test
        @DisplayName("findAll maps matching adjustments to a page")
        void findAll_WhenDocumentsMatch_ShouldReturnPage() {
            PageRequest pageable = PageRequest.of(0, 20);
            when(adjustmentRepository.findAll(any(Specification.class), eq(pageable)))
                    .thenReturn(new PageImpl<>(List.of(manualDocument("5.00", InventoryDocumentStatus.DRAFT)), pageable, 1));

            PageResponse<AdjustmentResponse> page = service.findAll(BRANCH_ID, InventoryDocumentStatus.DRAFT, "ADJ-2026", pageable);

            assertThat(page.content()).singleElement()
                    .extracting(AdjustmentResponse::documentCode)
                    .isEqualTo("ADJ-20261103-9F8E7D6C");
        }

        @Test
        @DisplayName("findAll returns an empty page when nothing matches")
        void findAll_WhenNothingMatches_ShouldReturnEmptyPage() {
            PageRequest pageable = PageRequest.of(0, 20);
            when(adjustmentRepository.findAll(any(Specification.class), eq(pageable)))
                    .thenReturn(new PageImpl<>(List.of(), pageable, 0));

            assertThat(service.findAll(null, null, null, pageable).content()).isEmpty();
        }

        @Test
        @DisplayName("findById returns the adjustment with its lines")
        void findById_WhenDocumentExists_ShouldReturnResponse() {
            stubDocument(manualDocument("5.00", InventoryDocumentStatus.DRAFT));

            AdjustmentResponse response = service.findById(DOCUMENT_ID);

            assertThat(response.id()).isEqualTo(DOCUMENT_ID);
            assertThat(response.lines()).singleElement()
                    .extracting(AdjustmentLineResponse::adjustmentQuantity)
                    .isEqualTo(new BigDecimal("5.00"));
        }

        @Test
        @DisplayName("findById throws ResourceNotFoundException for unknown id")
        void findById_WhenMissing_ShouldThrowNotFound() {
            when(adjustmentRepository.findByIdAndIsDeletedFalse(UNKNOWN_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.findById(UNKNOWN_ID))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .hasMessage("Inventory adjustment not found: " + UNKNOWN_ID);
        }
    }

    @Nested
    @DisplayName("createAndPostFromCount")
    class CreateAndPostFromCountTests {

        @Test
        @DisplayName("createAndPostFromCount builds a POSTED stock-count adjustment from variance lines")
        void createAndPostFromCount_WhenVariance_ShouldCreatePostedAdjustment() {
            InventoryCount count = varianceCount();
            InventoryBalance balance = balance(secondBatch(), "10.00");
            InventoryBalance batchBalance = balance(batch, "6.00");
            when(balanceRepository.findByInventoryItem_IdAndLocation_IdAndIsDeletedFalseOrderById(ITEM_ID, LOCATION_ID))
                    .thenReturn(List.of(balance, batchBalance));

            InventoryAdjustment document = service.createAndPostFromCount(count, MANAGER_ID, null);

            assertThat(document.getStatus()).isEqualTo(InventoryDocumentStatus.POSTED);
            assertThat(document.getApprovedBy()).isEqualTo(MANAGER_ID);
            assertThat(document.getDocumentType()).isEqualTo(InventoryDocumentType.ADJUSTMENT_OUT);
            assertThat(document.getReferenceType()).isEqualTo(InventoryReferenceType.STOCK_COUNT);
            assertThat(document.getReferenceId()).isEqualTo(COUNT_ID.toString());
            assertThat(document.getReasonCode()).isEqualTo("STOCK_COUNT");
            assertThat(document.getLines()).extracting(InventoryDocumentLine::getOrderedQuantity)
                    .containsExactly(new BigDecimal("-2.00"), new BigDecimal("1.00"));
            assertThat(document.getLines().get(0).getBatchAllocations()).singleElement()
                    .extracting(InventoryDocumentBatchAllocation::getQuantity)
                    .isEqualTo(new BigDecimal("-2.00"));
            assertThat(balance.getQuantityOnHand()).isEqualByComparingTo("11.00");
            assertThat(batchBalance.getQuantityOnHand()).isEqualByComparingTo("4.00");
            assertThat(capturedTransaction().getType()).isEqualTo(InventoryTransactionType.ADJUSTMENT_OUT);
        }

        @Test
        @DisplayName("createAndPostFromCount without variance throws BadRequestException")
        void createAndPostFromCount_WhenNoVariance_ShouldThrow() {
            InventoryCount count = count(InventoryCountStatus.PENDING_APPROVAL);
            count.addLine(countLine(null, "10.00", "10.00"));

            assertThatThrownBy(() -> service.createAndPostFromCount(count, MANAGER_ID, null))
                    .isInstanceOf(BadRequestException.class)
                    .hasMessage("Không có chênh lệch cần điều chỉnh");
            verify(adjustmentRepository, never()).save(any());
        }

        @Test
        @DisplayName("createAndPostFromCount fails when the decrease would make stock negative")
        void createAndPostFromCount_WhenStockWouldGoNegative_ShouldThrow() {
            InventoryCount count = count(InventoryCountStatus.PENDING_APPROVAL);
            count.addLine(countLine(null, "10.00", "7.00"));
            when(balanceRepository.findByInventoryItem_IdAndLocation_IdAndIsDeletedFalseOrderById(ITEM_ID, LOCATION_ID)).thenReturn(List.of(balance(null, "2.00")));

            assertThatThrownBy(() -> service.createAndPostFromCount(count, MANAGER_ID, null))
                    .isInstanceOf(BadRequestException.class)
                    .hasMessage("Tồn kho không đủ để điều chỉnh giảm cho mặt hàng " + ITEM_ID);
            verify(transactionRepository, never()).saveAndFlush(any());
        }
    }

    /** Logic cập nhật tồn kho khi ghi sổ phiếu điều chỉnh từ kiểm kê. */
    @Nested
    @DisplayName("createAndPostFromCount: cập nhật tồn kho")
    class StockPostingTests {

        @Test
        @DisplayName("increase without batch updates the balance and writes ADJUSTMENT_IN")
        void increase_ShouldUpdateBalanceAndWriteAdjustmentIn() {
            InventoryCount count = singleLineCount(null, "10.00", "15.00");
            InventoryBalance balance = balance(null, "10.00");
            stubBalances(balance);

            InventoryAdjustment document = service.createAndPostFromCount(count, MANAGER_ID, null);

            assertThat(document.getStatus()).isEqualTo(InventoryDocumentStatus.POSTED);
            assertThat(document.getPostedAt()).isNotNull();
            assertThat(balance.getQuantityOnHand()).isEqualByComparingTo("15.00");
            InventoryTransaction transaction = capturedTransaction();
            assertThat(transaction.getType()).isEqualTo(InventoryTransactionType.ADJUSTMENT_IN);
            assertThat(transaction.getTransactionCode()).matches("^ADJT-\\d{8}-[0-9A-F]{8}$");
            assertThat(transaction.getReferenceId()).isEqualTo(DOCUMENT_ID.toString());
            InventoryTransactionLine line = transaction.getLines().get(0);
            assertThat(line.getBeforeQuantity()).isEqualByComparingTo("10.00");
            assertThat(line.getAfterQuantity()).isEqualByComparingTo("15.00");
        }

        @Test
        @DisplayName("decrease to exactly zero stock is allowed")
        void decreaseToZero_ShouldPost() {
            InventoryCount count = singleLineCount(null, "10.00", "0.00");
            InventoryBalance balance = balance(null, "10.00");
            stubBalances(balance);

            assertThat(service.createAndPostFromCount(count, MANAGER_ID, null).getStatus())
                    .isEqualTo(InventoryDocumentStatus.POSTED);
            assertThat(balance.getQuantityOnHand()).isEqualByComparingTo("0");
        }

        @Test
        @DisplayName("batch decrease below zero throws BadRequestException")
        void batchBelowZero_ShouldThrow() {
            InventoryCount count = singleLineCount(batch, "3.00", "1.00");
            stubBalances(balance(batch, "1.00"));

            assertThatThrownBy(() -> service.createAndPostFromCount(count, MANAGER_ID, null))
                    .isInstanceOf(BadRequestException.class)
                    .hasMessage("Tồn kho lô không đủ để điều chỉnh giảm: LOT-20261103-001");
        }

        @Test
        @DisplayName("missing balance row throws BadRequestException")
        void balanceMissing_ShouldThrow() {
            InventoryCount count = singleLineCount(null, "10.00", "15.00");
            when(balanceRepository.findByInventoryItem_IdAndLocation_IdAndIsDeletedFalseOrderById(ITEM_ID, LOCATION_ID))
                    .thenReturn(List.of());

            assertThatThrownBy(() -> service.createAndPostFromCount(count, MANAGER_ID, null))
                    .isInstanceOf(BadRequestException.class)
                    .hasMessage("Không tìm thấy tồn kho cho mặt hàng " + ITEM_ID + " tại vị trí " + LOCATION_ID);
        }

        @Test
        @DisplayName("line without batch over several batch balances is ambiguous")
        void ambiguousMultipleBatches_ShouldThrowWithoutChangingStock() {
            InventoryCount count = singleLineCount(null, "150", "120");
            InventoryBalance first = balance(batch, "50");
            InventoryBalance second = balance(secondBatch(), "100");
            stubBalances(first, second);

            assertThatThrownBy(() -> service.createAndPostFromCount(count, MANAGER_ID, null))
                    .isInstanceOf(BadRequestException.class)
                    .hasMessage("Điều chỉnh nhiều lô cần chỉ rõ phân bổ theo lô");
            assertThat(first.getQuantityOnHand()).isEqualByComparingTo("50");
            assertThat(second.getQuantityOnHand()).isEqualByComparingTo("100");
            verify(balanceRepository, never()).save(any());
            verify(transactionRepository, never()).saveAndFlush(any());
        }

        @ParameterizedTest
        @ValueSource(strings = {"-30", "30"})
        @DisplayName("batch adjustment changes only on-hand quantity of the real balance")
        void batchAdjustment_ShouldKeepReservedAndBlocked(String delta) {
            BigDecimal expected = new BigDecimal("150").add(new BigDecimal(delta));
            InventoryCount count = singleLineCount(batch, "150", expected.toPlainString());
            InventoryBalance stock = balance(batch, "150");
            stock.setQuantityReserved(new BigDecimal("20"));
            stock.setQuantityBlocked(new BigDecimal("10"));
            stubBalances(stock);

            service.createAndPostFromCount(count, MANAGER_ID, null);

            assertThat(stock.getQuantityOnHand()).isEqualByComparingTo(expected);
            assertThat(stock.getQuantityReserved()).isEqualByComparingTo("20");
            assertThat(stock.getQuantityBlocked()).isEqualByComparingTo("10");
            verify(balanceRepository).save(stock);
            InventoryTransactionLine movement = capturedTransaction().getLines().getFirst();
            assertThat(movement.getBeforeQuantity()).isEqualByComparingTo("150");
            assertThat(movement.getAfterQuantity()).isEqualByComparingTo(expected);
            assertThat(movement.getBatchAllocations()).singleElement().satisfies(allocation -> {
                assertThat(allocation.getBeforeBatchQuantity()).isEqualByComparingTo("150");
                assertThat(allocation.getAfterBatchQuantity()).isEqualByComparingTo(expected);
            });
        }

        @Test
        @DisplayName("decrease cannot eat into reserved or blocked stock")
        void decreaseCannotUseReservedOrBlockedStock() {
            InventoryCount count = singleLineCount(batch, "150", "120");
            InventoryBalance stock = balance(batch, "150");
            stock.setQuantityReserved(new BigDecimal("80"));
            stock.setQuantityBlocked(new BigDecimal("50"));
            stubBalances(stock);

            assertThatThrownBy(() -> service.createAndPostFromCount(count, MANAGER_ID, null))
                    .isInstanceOf(BadRequestException.class)
                    .hasMessageContaining("còn thiếu 10,0 đơn vị do tồn đang giữ chỗ hoặc bị khóa");
            assertThat(stock.getQuantityOnHand()).isEqualByComparingTo("150");
            verify(transactionRepository, never()).saveAndFlush(any());
        }
    }

    // ====== Fixtures ======

    private void stubDocument(InventoryAdjustment document) {
        when(adjustmentRepository.findByIdAndIsDeletedFalse(DOCUMENT_ID)).thenReturn(Optional.of(document));
        when(adjustmentRepository.findForUpdate(DOCUMENT_ID)).thenReturn(Optional.of(document));
    }

    private InventoryTransaction capturedTransaction() {
        ArgumentCaptor<InventoryTransaction> captor = ArgumentCaptor.forClass(InventoryTransaction.class);
        verify(transactionRepository).saveAndFlush(captor.capture());
        return captor.getValue();
    }

    private InventoryAdjustment manualDocument(String quantity, InventoryDocumentStatus status) {
        InventoryAdjustment document = InventoryAdjustment.forNetQuantity(new BigDecimal(quantity));
        document.setId(DOCUMENT_ID);
        document.setDocumentCode("ADJ-20261103-9F8E7D6C");
        document.setBranchId(BRANCH_ID);
        document.setStatus(status);
        document.setReferenceType(InventoryReferenceType.MANUAL);
        document.addLine(documentLine(quantity));
        return document;
    }

    private InventoryDocumentLine documentLine(String quantity) {
        InventoryDocumentLine line = new InventoryDocumentLine();
        line.setLineNo(1);
        line.setInventoryItem(item);
        line.setSourceLocation(location);
        line.setOrderedQuantity(new BigDecimal(quantity));
        return line;
    }

    private InventoryCount count(InventoryCountStatus status) {
        InventoryCount count = new InventoryCount();
        count.setId(COUNT_ID);
        count.setCountCode("CT-20261104-1A2B3C4D");
        count.setBranchId(BRANCH_ID);
        count.setScopeType(InventoryCountScopeType.FULL);
        count.setStatus(status);
        return count;
    }

    private InventoryCount varianceCount() {
        InventoryCount count = count(InventoryCountStatus.PENDING_APPROVAL);
        count.addLine(countLine(batch, "6.00", "4.00"));
        count.addLine(countLine(secondBatch(), "10.00", "11.00"));
        count.addLine(countLine(null, "3.00", "3.00"));
        return count;
    }

    private InventoryCountLine countLine(InventoryBatch lineBatch, String snapshot, String counted) {
        InventoryCountLine line = new InventoryCountLine();
        line.setInventoryItem(item);
        line.setLocation(location);
        line.setInventoryBatch(lineBatch);
        line.takeSnapshot(new BigDecimal(snapshot));
        line.recordCount(new BigDecimal(counted), "COUNT", null);
        return line;
    }

    private InventoryBalance balance(InventoryBatch balanceBatch, String quantity) {
        InventoryBalance balance = new InventoryBalance();
        balance.setInventoryItem(item);
        balance.setInventoryBatch(balanceBatch);
        balance.setLocation(location);
        balance.setQuantityOnHand(new BigDecimal(quantity));
        return balance;
    }

    private InventoryBatch secondBatch() {
        InventoryBatch other = new InventoryBatch();
        other.setId(UUID.fromString("550e8400-e29b-41d4-a716-446655440301"));
        other.setInventoryItem(item);
        other.setBatchCode("LOT-20261103-002");
        return other;
    }

    private InventoryCount singleLineCount(InventoryBatch lineBatch, String snapshot, String counted) {
        InventoryCount count = count(InventoryCountStatus.PENDING_APPROVAL);
        count.addLine(countLine(lineBatch, snapshot, counted));
        return count;
    }

    private void stubBalances(InventoryBalance... balances) {
        when(balanceRepository.findByInventoryItem_IdAndLocation_IdAndIsDeletedFalseOrderById(ITEM_ID, LOCATION_ID))
                .thenReturn(List.of(balances));
    }
}
