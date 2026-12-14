package org.hvtra.iventoryservice.reservation.service;

import org.hvtra.iventoryservice.domain.entity.InventoryBalance;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.InventoryReservation;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryLocationType;
import org.hvtra.iventoryservice.domain.enums.InventoryStatus;
import org.hvtra.iventoryservice.domain.enums.ReservationStatus;
import org.hvtra.iventoryservice.domain.enums.ReservationType;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.reservation.dto.request.HoldDraftStockRequest;
import org.hvtra.iventoryservice.reservation.dto.response.InventoryReservationResponse;
import org.hvtra.iventoryservice.reservation.repository.InventoryReservationRepository;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.hvtra.iventoryservice.shared.exception.OutOfStockException;
import org.hvtra.iventoryservice.shared.exception.ResourceNotFoundException;
import org.hvtra.iventoryservice.stock.dto.request.StockVariantBatchRequest;
import org.hvtra.iventoryservice.stock.dto.response.StockVariantBatchResponse;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.hvtra.iventoryservice.stock.service.InventoryStockService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Hóa đơn nháp POS giữ hàng trên kệ ngay khi thêm vào giỏ: số "Trên kệ" giảm và quầy khác không bán được
 * phần đã giữ. Khi thanh toán, SaleFulfillmentServiceImpl nhả phần giữ rồi trừ tồn trong cùng giao dịch.
 * Hủy hóa đơn nhả qua release-order; hóa đơn hết hạn thì InventoryReservationExpirationJob nhả.
 */
@Service
public class DraftStockHoldService {

    private final InventoryReservationService reservationService;
    private final InventoryReservationRepository reservationRepository;
    private final InventoryItemRepository itemRepository;
    private final InventoryLocationRepository locationRepository;
    private final InventoryBalanceRepository balanceRepository;
    private final InventoryStockService stockService;

    public DraftStockHoldService(InventoryReservationService reservationService,
                                 InventoryReservationRepository reservationRepository,
                                 InventoryItemRepository itemRepository,
                                 InventoryLocationRepository locationRepository,
                                 InventoryBalanceRepository balanceRepository,
                                 InventoryStockService stockService) {
        this.reservationService = reservationService;
        this.reservationRepository = reservationRepository;
        this.itemRepository = itemRepository;
        this.locationRepository = locationRepository;
        this.balanceRepository = balanceRepository;
        this.stockService = stockService;
    }

    @Transactional
    public InventoryReservationResponse hold(HoldDraftStockRequest request) {
        // Khóa mặt hàng trước mọi lần đọc: hai quầy giữ cùng mặt hàng chạy lần lượt, quầy sau thấy phần quầy trước đã giữ.
        InventoryItem item = itemRepository
                .findByReferenceIdAndItemTypeForUpdate(request.productVariantId(), InventoryItemType.PRODUCT_VARIANT)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Inventory item for product variant", request.productVariantId()));

        List<InventoryReservation> held = reservationRepository
                .findByOrderIdAndStatus(request.orderId(), ReservationStatus.RESERVED).stream()
                .filter(reservation -> reservation.getReservationType() == ReservationType.PRODUCT_VARIANT
                        && request.productVariantId().equals(reservation.getProductVariantId()))
                .toList();
        if (held.size() > 1) {
            throw new BadRequestException("Draft hold requires reconciliation for productVariantId "
                    + request.productVariantId());
        }
        BigDecimal alreadyHeld = held.isEmpty() ? BigDecimal.ZERO : held.getFirst().getQuantity();

        if (request.requireAvailable()) {
            BigDecimal available = availableToSell(request.productVariantId()).add(alreadyHeld);
            if (request.targetQuantity().compareTo(available) > 0) {
                throw new OutOfStockException("OUT_OF_STOCK productVariantId=" + request.productVariantId());
            }
        }

        Optional<InventoryLocation> location = held.isEmpty()
                ? bestShelf(item, request.branchId())
                : Optional.of(held.getFirst().getLocation());
        if (location.isEmpty()) {
            // Kệ hết hàng: không có gì để giữ, phần còn lại lấy từ kho lúc thanh toán.
            return new InventoryReservationResponse(null, request.orderId(), request.productVariantId(),
                    item.getId(), null, BigDecimal.ZERO, ReservationStatus.RELEASED, request.expiresAt());
        }
        return reservationService.holdUpTo(request.orderId(), request.productVariantId(), location.get(),
                request.targetQuantity(), request.expiresAt());
    }

    private BigDecimal availableToSell(UUID productVariantId) {
        return stockService.getStocksByVariantIds(new StockVariantBatchRequest(List.of(productVariantId), null))
                .stream()
                .filter(stock -> productVariantId.equals(stock.variantId()) && stock.availableQuantity() != null)
                .map(StockVariantBatchResponse::availableQuantity)
                .findFirst()
                .orElse(BigDecimal.ZERO);
    }

    /** Kệ (trực tiếp dưới kho của chi nhánh, như lúc bán) còn nhiều mặt hàng này nhất. */
    private Optional<InventoryLocation> bestShelf(InventoryItem item, UUID branchId) {
        Optional<InventoryLocation> warehouse = branchId == null
                ? Optional.empty()
                : locationRepository.findFirstByBranchIdAndTypeAndStatus(
                        branchId, InventoryLocationType.WAREHOUSE, InventoryStatus.ACTIVE);
        if (warehouse.isEmpty()) {
            warehouse = locationRepository.findFirstByTypeAndStatusOrderByCreatedAtAsc(
                    InventoryLocationType.WAREHOUSE, InventoryStatus.ACTIVE);
        }
        if (warehouse.isEmpty()) {
            return Optional.empty();
        }
        return locationRepository.findByParentLocation_IdAndTypeAndStatusAndIsDeletedFalseOrderByCreatedAtAsc(
                        warehouse.get().getId(), InventoryLocationType.SHELF, InventoryStatus.ACTIVE)
                .stream()
                .map(shelf -> new ShelfStock(shelf, shelfAvailable(item, shelf)))
                .filter(stock -> stock.available().signum() > 0)
                .max(Comparator.comparing(ShelfStock::available))
                .map(ShelfStock::shelf);
    }

    private BigDecimal shelfAvailable(InventoryItem item, InventoryLocation shelf) {
        return balanceRepository.findFefoAvailableForUpdate(
                        item.getId(), shelf.getId(), InventoryStatus.ACTIVE, LocalDate.now())
                .stream()
                .map(InventoryBalance::getAvailableQuantity)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private record ShelfStock(InventoryLocation shelf, BigDecimal available) {
    }
}
