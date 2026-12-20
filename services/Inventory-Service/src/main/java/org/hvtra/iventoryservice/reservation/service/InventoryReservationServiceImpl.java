package org.hvtra.iventoryservice.reservation.service;

import lombok.extern.slf4j.Slf4j;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrder;
import org.hvtra.iventoryservice.reservation.dto.request.ApplyInventoryReservationRequest;
import org.hvtra.iventoryservice.reservation.dto.request.ConfirmInventoryReservationOrderRequest;
import org.hvtra.iventoryservice.reservation.dto.request.ExtendMaterialReservationRequest;
import org.hvtra.iventoryservice.reservation.dto.request.ReleaseInventoryReservationItemRequest;
import org.hvtra.iventoryservice.reservation.dto.request.ReleaseInventoryReservationOrderRequest;
import org.hvtra.iventoryservice.reservation.dto.request.ReserveMaterialLineRequest;
import org.hvtra.iventoryservice.reservation.dto.request.ReserveMaterialOrderRequest;
import org.hvtra.iventoryservice.reservation.dto.response.InventoryReservationResponse;
import org.hvtra.iventoryservice.domain.entity.InventoryBalance;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.InventoryReservation;
import org.hvtra.iventoryservice.domain.entity.InventoryReservationBatchAllocation;
import org.hvtra.iventoryservice.domain.entity.batch.InventoryBatch;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryLocationType;
import org.hvtra.iventoryservice.domain.enums.InventoryStatus;
import org.hvtra.iventoryservice.domain.enums.ReservationStatus;
import org.hvtra.iventoryservice.domain.enums.ReservationReferenceType;
import org.hvtra.iventoryservice.domain.enums.ReservationType;
import org.hvtra.iventoryservice.domain.enums.InventoryReferenceType;
import org.hvtra.iventoryservice.domain.enums.InventoryTransactionType;
import org.hvtra.iventoryservice.domain.entity.movement.InventoryTransaction;
import org.hvtra.iventoryservice.domain.entity.movement.InventoryTransactionLine;
import org.hvtra.iventoryservice.domain.entity.movement.InventoryTransactionBatchAllocation;
import org.hvtra.iventoryservice.movement.repository.InventoryTransactionRepository;
import org.hvtra.iventoryservice.domain.support.InventoryLocationSaleability;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.hvtra.iventoryservice.shared.exception.OutOfStockException;
import org.hvtra.iventoryservice.shared.exception.MissingInventoryReservationException;
import org.hvtra.iventoryservice.domain.enums.InventoryBatchStatus;
import org.hvtra.iventoryservice.shared.exception.ResourceNotFoundException;
import org.hvtra.iventoryservice.stock.repository.InventoryBalanceRepository;
import org.hvtra.iventoryservice.stock.service.InventoryStockMutationService;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.location.repository.InventoryLocationRepository;
import org.hvtra.iventoryservice.bundle.repository.CustomBundlePackingRepository;
import org.hvtra.iventoryservice.reservation.repository.InventoryReservationRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@Slf4j
@Transactional(readOnly = true)
public class InventoryReservationServiceImpl implements InventoryReservationService {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private static final Instant NO_EXPIRY = Instant.parse("9999-12-31T00:00:00Z");
    private static final int MAX_QUANTITY_SCALE = 4;

    private final InventoryReservationRepository reservationRepository;
    private final InventoryItemRepository itemRepository;
    private final InventoryLocationRepository locationRepository;
    private final InventoryBalanceRepository balanceRepository;
    private final InventoryTransactionRepository transactionRepository;
    private final CustomBundlePackingRepository customBundlePackingRepository;
    @Autowired(required = false)
    private InventoryStockMutationService stockMutationService;

    public InventoryReservationServiceImpl(
            InventoryReservationRepository reservationRepository,
            InventoryItemRepository itemRepository,
            InventoryLocationRepository locationRepository,
            InventoryBalanceRepository balanceRepository,
            InventoryTransactionRepository transactionRepository) {
        this(reservationRepository, itemRepository, locationRepository, balanceRepository, transactionRepository, null);
    }

    @Autowired
    public InventoryReservationServiceImpl(
            InventoryReservationRepository reservationRepository,
            InventoryItemRepository itemRepository,
            InventoryLocationRepository locationRepository,
            InventoryBalanceRepository balanceRepository,
            InventoryTransactionRepository transactionRepository,
            CustomBundlePackingRepository customBundlePackingRepository) {
        this.reservationRepository = reservationRepository;
        this.itemRepository = itemRepository;
        this.locationRepository = locationRepository;
        this.balanceRepository = balanceRepository;
        this.transactionRepository = transactionRepository;
        this.customBundlePackingRepository = customBundlePackingRepository;
    }

    @Override
    @Transactional
    public BigDecimal relocateReservedFromBatch(UUID batchId, UUID locationId, BigDecimal quantity) {
        if (quantity == null || quantity.signum() <= 0) return BigDecimal.ZERO;
        List<InventoryReservation> reservations = reservationRepository.findReservedForBatchForUpdate(
                batchId, locationId, ReservationStatus.RESERVED);
        if (reservations.isEmpty()) return BigDecimal.ZERO;

        InventoryReservationBatchAllocation source = reservations.stream()
                .flatMap(reservation -> reservation.getBatchAllocations().stream())
                .filter(allocation -> batchId.equals(allocation.getInventoryBatch().getId()))
                .filter(allocation -> allocation.getStatus() == ReservationStatus.RESERVED)
                .findFirst().orElse(null);
        if (source == null) return BigDecimal.ZERO;

        InventoryBatch sourceBatch = source.getInventoryBatch();
        InventoryReservation owner = source.getReservation();
        InventoryItem item = owner.getEffectiveInventoryItem();
        List<InventoryBalance> balances = balanceRepository
                .findByInventoryItem_IdAndLocation_IdAndIsDeletedFalseOrderById(item.getId(), locationId);
        InventoryBalance sourceBalance = balances.stream()
                .filter(balance -> sourceBatch.getId().equals(balance.getInventoryBatch().getId()))
                .findFirst().orElse(null);
        if (sourceBalance == null) return BigDecimal.ZERO;

        Comparator<InventoryBalance> fefo = Comparator
                .comparing((InventoryBalance balance) -> balance.getInventoryBatch().getExpiryDate(),
                        Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(balance -> balance.getInventoryBatch().getId());
        List<InventoryBalance> destinations = balances.stream()
                .filter(balance -> !sourceBatch.getId().equals(balance.getInventoryBatch().getId()))
                .filter(balance -> balance.getAvailableQuantity().signum() > 0)
                // Không dời giữ chỗ sang lô đã hết hạn.
                .filter(balance -> balance.getInventoryBatch().getExpiryDate() == null
                        || !balance.getInventoryBatch().getExpiryDate().isBefore(LocalDate.now(BUSINESS_ZONE)))
                .sorted(fefo).toList();

        BigDecimal remaining = quantity;
        BigDecimal relocated = BigDecimal.ZERO;
        List<InventoryReservationBatchAllocation> allocations = reservations.stream()
                .flatMap(reservation -> reservation.getBatchAllocations().stream())
                .filter(allocation -> batchId.equals(allocation.getInventoryBatch().getId()))
                .filter(allocation -> allocation.getStatus() == ReservationStatus.RESERVED)
                .sorted(Comparator.comparing(allocation -> allocation.getReservation().getCreatedAt(),
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        for (InventoryReservationBatchAllocation allocation : allocations) {
            for (InventoryBalance destination : destinations) {
                if (remaining.signum() <= 0) break;
                BigDecimal free = destination.getAvailableQuantity();
                if (free.signum() <= 0) continue;
                BigDecimal amount = allocation.getQuantity().min(remaining).min(free);
                if (amount.signum() <= 0) continue;
                InventoryReservationBatchAllocation target = allocation.getReservation().getBatchAllocations().stream()
                        .filter(existing -> destination.getInventoryBatch().getId()
                                .equals(existing.getInventoryBatch().getId()))
                        .findFirst().orElse(null);
                if (target == null) {
                    target = new InventoryReservationBatchAllocation();
                    target.setInventoryBatch(destination.getInventoryBatch());
                    target.setStatus(ReservationStatus.RESERVED);
                    allocation.getReservation().addBatchAllocation(target);
                }
                target.setStatus(ReservationStatus.RESERVED);
                target.setQuantity(target.getQuantity().add(amount));
                allocation.setQuantity(allocation.getQuantity().subtract(amount));
                sourceBalance.setQuantityReserved(sourceBalance.getQuantityReserved().subtract(amount));
                destination.setQuantityReserved(destination.getQuantityReserved().add(amount));
                balanceRepository.save(sourceBalance);
                balanceRepository.save(destination);
                remaining = remaining.subtract(amount);
                relocated = relocated.add(amount);
            }
            if (remaining.signum() <= 0) break;
        }
        return relocated;
    }

    @Override
    @Transactional
    public InventoryReservationResponse apply(ApplyInventoryReservationRequest request) {
        BigDecimal targetQuantity = normalizeQuantity(request.targetQuantity());
        InventoryItem item = activeProductVariantItem(request.productVariantId());
        InventoryLocation location = resolveApplyLocation(request);
        // Lock the existing item before a current/locking scope read, including the first claim.
        List<InventoryReservation> scope = reservationRepository.findProductScopeForUpdate(
                request.orderId(), request.productVariantId(), location.getId());
        if (scope.size() > 1) {
            throw new BadRequestException("Product reservation scope requires reconciliation");
        }
        InventoryReservation reservation = scope.isEmpty()
                ? newReservation(request.orderId(), request.productVariantId(), item, location) : scope.getFirst();
        if (reservation.getStatus() == ReservationStatus.CONFIRMED) {
            if (targetQuantity.compareTo(reservation.getQuantity()) != 0) {
                throw new BadRequestException("Confirmed reservation cannot be changed");
            }
            return toResponse(reservation);
        }
        ProductClaim claim = productClaim(reservation);
        BigDecimal delta = targetQuantity.subtract(reservation.getQuantity());
        if (delta.signum() > 0) {
            increaseProductClaim(reservation, claim, delta);
        } else if (delta.signum() < 0) {
            decreaseProductClaim(reservation, claim, delta.negate(), false);
        }
        reservation.setQuantity(targetQuantity);
        reservation.setStatus(targetQuantity.signum() == 0 ? ReservationStatus.RELEASED : ReservationStatus.RESERVED);
        reservation.setExpiresAt(request.expiresAt());

        return toResponse(reservationRepository.save(reservation));
    }

    // Kể cả khi toàn bộ lượng giữ đã chuyển sang sản xuất, đơn vẫn có thể bị hủy.
    private void markReleasedSalesMaterials(UUID orderId, UUID variantId, UUID locationId) {
        reservationRepository.findSaleMaterialsByOrderIdForUpdate(orderId,
                        List.of(ReservationStatus.RESERVED, ReservationStatus.RELEASED)).stream()
                .filter(r -> variantId == null || variantId.equals(r.getProductVariantId()))
                .filter(r -> locationId == null || locationId.equals(r.getLocation().getId()))
                .forEach(r -> r.setReleasedByOrder(true));
    }

    @Override
    @Transactional
    public InventoryReservationResponse releaseItem(ReleaseInventoryReservationItemRequest request) {
        markReleasedSalesMaterials(request.orderId(), request.productVariantId(), request.locationId());
        InventoryLocation location = request.locationId() == null ? null : activeLocation(request.locationId(), null);
        List<InventoryReservation> reservations = reservationRepository
                .findOrderClaimsForUpdate(request.orderId(), ReservationStatus.RESERVED).stream()
                .filter(reservation -> request.productVariantId().equals(reservation.getProductVariantId()))
                .filter(reservation -> location == null || location.getId().equals(reservation.getLocation().getId()))
                .sorted(claimOrder()).toList();

        if (reservations.isEmpty()) {
            return new InventoryReservationResponse(
                    null,
                    request.orderId(),
                    request.productVariantId(),
                    null,
                    null,
                    null,
                    request.locationId(),
                    BigDecimal.ZERO,
                    ReservationStatus.RELEASED,
                    null);
        }

        reservations.forEach(this::releaseReservation);
        return toResponse(reservationRepository.save(reservations.get(0)));
    }

    @Override
    @Transactional
    public List<InventoryReservationResponse> releaseOrder(ReleaseInventoryReservationOrderRequest request) {
        markReleasedSalesMaterials(request.orderId(), null, null);
        return reservationRepository.findOrderClaimsForUpdate(request.orderId(), ReservationStatus.RESERVED)
                .stream().sorted(claimOrder())
                .map(reservation -> {
                    releaseReservation(reservation);
                    return toResponse(reservationRepository.save(reservation));
                })
                .toList();
    }

    @Override
    // Không có reservation thì ném lỗi trước mọi thao tác ghi; không đánh dấu rollback để consumer Kafka
    // vẫn commit được inbox FAILED thay vì retry vô hạn.
    @Transactional(noRollbackFor = MissingInventoryReservationException.class)
    public List<InventoryReservationResponse> confirmOrder(ConfirmInventoryReservationOrderRequest request) {
        // Chỉ xác nhận (trừ tồn) thành phẩm đã giữ chỗ. Nguyên liệu giữ để sản xuất bù sau khi bán
        // (reserveMaterialsForRestock) phải còn RESERVED cho tới khi lệnh sản xuất được duyệt.
        List<InventoryReservation> reservations = reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                request.orderId(), ReservationType.PRODUCT_VARIANT, ReservationStatus.RESERVED);
        if (reservations.isEmpty()) {
            List<InventoryReservation> confirmed = reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                    request.orderId(), ReservationType.PRODUCT_VARIANT, ReservationStatus.CONFIRMED);
            if (!confirmed.isEmpty()) {
                return confirmed.stream().map(this::toResponse).toList();
            }
            List<InventoryReservation> restockMaterials = reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                    request.orderId(), ReservationType.MATERIAL, ReservationStatus.RESERVED);
            if (!restockMaterials.isEmpty()
                    || transactionRepository.existsByTransactionCode("SALE-" + request.orderId())) {
                // Đơn bán tại quầy: thành phẩm đã trừ thẳng qua fulfillSale (có thể không giữ chỗ nguyên liệu nào
                // khi mặt hàng không có BOM), không có gì để xác nhận thêm.
                return List.of();
            }
            if (customBundlePackingRepository != null
                    && customBundlePackingRepository.existsByOrderId(request.orderId())) {
                // Packing also exists on mixed orders and does not prove that product stock was handled.
                // New producers omit bundle-only confirms; ambiguous legacy events require reconciliation.
                log.warn("Packing exists but product reservation or sale evidence is missing. orderId={}", request.orderId());
            }
            throw new MissingInventoryReservationException(request.orderId());
        }

        return reservations.stream().sorted(claimOrder()).map(reservation -> {
            validateSaleableLocation(reservation.getLocation());
            if (reservation.getLocation().getStatus() != InventoryStatus.ACTIVE) {
                throw new BadRequestException("Reservation location is inactive");
            }
            ProductClaim claim = productClaim(reservation);
            for (InventoryReservationBatchAllocation allocation : claim.allocations()) {
                InventoryBalance balance = claim.balances().get(allocation.getInventoryBatch().getId());
                if (!eligibleProductBatch(balance) || balance.getQuantityOnHand().subtract(
                        balance.getQuantityBlocked()).compareTo(allocation.getQuantity()) < 0) {
                    throw new OutOfStockException("Reserved product batch cannot be confirmed");
                }
            }
            decreaseProductClaim(reservation, claim, reservation.getQuantity(), true);
            reservation.setStatus(ReservationStatus.CONFIRMED);
            return toResponse(reservationRepository.save(reservation));
        }).toList();
    }

    @Override
    @Transactional
    public List<InventoryReservationResponse> reserveMaterials(ReserveMaterialOrderRequest request) {
        return reserveMaterials(request, ReservationReferenceType.SALE);
    }

    @Override
    @Transactional
    public List<InventoryReservationResponse> reserveCustomBundleMaterials(ReserveMaterialOrderRequest request) {
        return reserveMaterials(request, ReservationReferenceType.CUSTOM_BUNDLE);
    }

    private List<InventoryReservationResponse> reserveMaterials(
            ReserveMaterialOrderRequest request, ReservationReferenceType referenceType) {
        if (request.lines() == null || request.lines().isEmpty()) {
            throw new BadRequestException("Material reservation lines are required");
        }
        List<InventoryReservation> alreadyReserved = reservationRepository
                .findByOrderIdAndReservationTypeAndStatus(
                        request.orderId(),
                        ReservationType.MATERIAL,
                        ReservationStatus.RESERVED).stream()
                .filter(r -> r.getReferenceType() != ReservationReferenceType.PRODUCTION_ORDER)
                .toList();
        if (!alreadyReserved.isEmpty()) {
            if (alreadyReserved.stream().anyMatch(reservation -> reservation.getProcessingAttempt() != request.processingAttempt())) {
                throw new BadRequestException("Another material reservation attempt is still active");
            }
            return alreadyReserved.stream().map(this::toResponse).toList();
        }
        List<InventoryReservation> alreadyConsumed = reservationRepository
                .findByOrderIdAndReservationTypeAndStatus(request.orderId(), ReservationType.MATERIAL, ReservationStatus.CONFIRMED);
        if (!alreadyConsumed.isEmpty()) {
            return alreadyConsumed.stream().map(this::toResponse).toList();
        }

        Map<MaterialKey, MaterialRequirement> requirements = new LinkedHashMap<>();
        for (ReserveMaterialLineRequest line : request.lines()) {
            BigDecimal requiredQuantity = normalizeQuantity(line.quantity());
            if (requiredQuantity.compareTo(BigDecimal.ZERO) == 0) {
                continue;
            }
            InventoryItem item = line.inventoryItemId() == null
                    ? activeMaterialItemByIngredient(line.ingredientId())
                    : activeMaterialItem(line.inventoryItemId());
            InventoryLocation location = line.locationId() == null
                    ? resolveLocation(null, request.branchId())
                    : activeSaleableLocation(line.locationId(), request.branchId());
            MaterialKey key = new MaterialKey(item.getId(), location.getId());
            requirements.merge(key, new MaterialRequirement(line, item, location, requiredQuantity),
                    (existing, next) -> new MaterialRequirement(existing.line(), item, location,
                            existing.quantity().add(next.quantity())));
        }

        List<PendingMaterialReservation> pendingReservations = new ArrayList<>();
        for (MaterialRequirement requirement : requirements.values()) {
            List<InventoryBalance> candidates = balanceRepository.findFefoAvailableForUpdate(
                    requirement.item().getId(),
                    requirement.location().getId(),
                    InventoryStatus.ACTIVE,
                    LocalDate.now());
            pendingReservations.add(allocateMaterialReservation(
                    referenceType,
                    request.orderId(),
                    request.processingAttempt(),
                    request.expiresAt(),
                    requirement.line(),
                    requirement.item(),
                    requirement.location(),
                    candidates,
                    requirement.quantity()));
        }

        pendingReservations.forEach(PendingMaterialReservation::applyToBalances);
        return reservationRepository.saveAll(
                        pendingReservations.stream()
                                .map(PendingMaterialReservation::reservation)
                                .toList())
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Override
    @Transactional
    public List<InventoryReservationResponse> consumeMaterials(ReleaseInventoryReservationOrderRequest request) {
        return consumeMaterials(request.orderId(), InventoryTransactionType.SALE_OUT, InventoryReferenceType.ORDER,
                request.orderId().toString(), "SALE-" + request.orderId());
    }

    @Override
    @Transactional
    public List<InventoryReservationResponse> consumeMaterials(UUID reservationKey, InventoryTransactionType type,
            InventoryReferenceType referenceType, String referenceId, String transactionCode) {
        List<InventoryReservation> reservations = reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                reservationKey,
                ReservationType.MATERIAL,
                ReservationStatus.RESERVED).stream()
                .filter(r -> r.getReferenceType() != ReservationReferenceType.PRODUCTION_ORDER)
                .toList();
        if (reservations.isEmpty()) {
            return reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                            reservationKey,
                            ReservationType.MATERIAL,
                            ReservationStatus.CONFIRMED)
                    .stream()
                    .map(this::toResponse)
                    .toList();
        }
        InventoryTransaction transaction = new InventoryTransaction();
        transaction.setTransactionCode(transactionCode);
        transaction.setType(type);
        transaction.setReferenceType(referenceType);
        transaction.setReferenceId(referenceId);
        InventoryLocation firstLocation = reservations.getFirst().getLocation();
        transaction.setBranchId(firstLocation.getBranchId() == null ? firstLocation.getId() : firstLocation.getBranchId());
        reservations.forEach(reservation -> {
            reservation.getBatchAllocations().forEach(allocation -> {
                InventoryBalance balance = balanceRepository.findForUpdateByBatchId(
                                allocation.getInventoryBatch().getId(),
                                reservation.getLocation().getId())
                        .orElseThrow(() -> new BadRequestException("Reserved batch balance not found"));
                BigDecimal quantity = normalizeQuantity(allocation.getQuantity());
                if (balance.getQuantityReserved().compareTo(quantity) < 0
                        || balance.getQuantityOnHand().subtract(balance.getQuantityBlocked()).compareTo(quantity) < 0) {
                    throw new BadRequestException("Reserved material cannot be consumed");
                }
                balance.setQuantityReserved(balance.getQuantityReserved().subtract(quantity));
                balance.setQuantityOnHand(balance.getQuantityOnHand().subtract(quantity));
                InventoryTransactionLine movementLine = new InventoryTransactionLine();
                movementLine.setInventoryItem(reservation.getInventoryItem());
                movementLine.setLocation(reservation.getLocation());
                movementLine.setQuantity(quantity.negate());
                movementLine.setBeforeQuantity(balance.getQuantityOnHand().add(quantity));
                movementLine.setAfterQuantity(balance.getQuantityOnHand());
                InventoryTransactionBatchAllocation movementAllocation = new InventoryTransactionBatchAllocation();
                movementAllocation.setInventoryBatch(allocation.getInventoryBatch());
                movementAllocation.setQuantity(quantity.negate());
                movementAllocation.setBeforeBatchQuantity(movementLine.getBeforeQuantity());
                movementAllocation.setAfterBatchQuantity(movementLine.getAfterQuantity());
                movementLine.addBatchAllocation(movementAllocation);
                transaction.addLine(movementLine);
                allocation.setStatus(ReservationStatus.CONFIRMED);
            });
            reservation.setStatus(ReservationStatus.CONFIRMED);
        });
        transactionRepository.save(transaction);
        return reservationRepository.saveAll(reservations).stream().map(this::toResponse).toList();
    }

    @Override
    @Transactional
    public List<InventoryReservationResponse> releaseMaterials(ReleaseInventoryReservationOrderRequest request) {
        markReleasedSalesMaterials(request.orderId(), null, null);
        List<InventoryReservation> reservations = reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                request.orderId(),
                ReservationType.MATERIAL,
                ReservationStatus.RESERVED);
        if (reservations.isEmpty()) {
            List<InventoryReservation> consumed = reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                    request.orderId(), ReservationType.MATERIAL, ReservationStatus.CONFIRMED);
            if (!consumed.isEmpty()) {
                return consumed.stream().map(this::toResponse).toList();
            }
            return reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                            request.orderId(), ReservationType.MATERIAL, ReservationStatus.RELEASED)
                    .stream()
                    .map(this::toResponse)
                    .toList();
        }
        reservations.forEach(this::releaseMaterialReservation);
        return reservationRepository.saveAll(reservations).stream().map(this::toResponse).toList();
    }

    @Override
    @Transactional
    public void releaseRestockedMaterials(UUID orderId, UUID variantId, BigDecimal previouslyRestocked,
                                          BigDecimal quantity) {
        if (quantity.signum() <= 0) {
            return;
        }
        List<UUID> batches = reservationRepository.findSalePlanBatchIds(orderId, variantId);
        BigDecimal sold = transactionRepository.soldQuantity("SALE-" + orderId, orderId.toString(), variantId);
        if (sold == null || sold.compareTo(previouslyRestocked) <= 0) {
            return;
        }
        BigDecimal outstanding = sold.subtract(previouslyRestocked);
        // Production locks balances before taking over planned claims. Re-read the claims under lock
        // after waiting so a concurrent transfer to a production order cannot be released again.
        if (!batches.isEmpty()) {
            balanceRepository.findForUpdateByBatchIdIn(batches);
        }
        for (InventoryReservation plan : reservationRepository.findSalePlansForUpdate(orderId, variantId)) {
            // Plans can be underfunded. Prorate the actual hold, never today's BOM. The last return
            // takes any rounding remainder at the stock ledger's four-decimal precision.
            boolean lastReturn = quantity.compareTo(outstanding) >= 0;
            BigDecimal pending = plan.getQuantityPending();
            BigDecimal cancelPending = lastReturn ? pending
                    : pending.multiply(quantity).divide(outstanding, MAX_QUANTITY_SCALE, RoundingMode.DOWN);
            plan.setQuantityPending(pending.subtract(cancelPending));
            BigDecimal release = lastReturn ? plan.getQuantity()
                    : plan.getQuantity().multiply(quantity).divide(outstanding, MAX_QUANTITY_SCALE, RoundingMode.DOWN);
            if (release.signum() > 0) {
                releaseMaterialReservation(plan, release);
            }
            if (lastReturn) {
                plan.setReleasedByOrder(true);
                plan.setStatus(ReservationStatus.RELEASED);
            }
        }
    }

    @Override
    @Transactional
    public BigDecimal releasePlannedMaterials(UUID productVariantId, UUID inventoryItemId, BigDecimal quantity) {
        BigDecimal target = normalizeQuantity(quantity);
        BigDecimal released = BigDecimal.ZERO;
        if (productVariantId == null || inventoryItemId == null || target.compareTo(BigDecimal.ZERO) <= 0) {
            return released;
        }
        List<InventoryReservation> planned = reservationRepository
                .findByProductVariantIdAndInventoryItem_IdAndReservationTypeAndStatusOrderByCreatedAtAsc(
                        productVariantId, inventoryItemId, ReservationType.MATERIAL, ReservationStatus.RESERVED);
        for (InventoryReservation reservation : planned) {
            if (released.compareTo(target) >= 0) {
                break;
            }
            // Chỉ nhả phần lệnh sản xuất cần: phần dư của giữ chỗ cuối vẫn giữ cho các gói bán sau (RISK-04).
            BigDecimal releasedNow = releaseMaterialReservation(reservation, target.subtract(released));
            reservationRepository.save(reservation);
            released = released.add(releasedNow);
        }
        return released;
    }

    @Override
    @Transactional
    public void reserveBackorderOutput(UUID orderId, UUID productVariantId, InventoryBalance balance, BigDecimal quantity) {
        BigDecimal requested = normalizeQuantity(quantity);
        if (orderId == null || productVariantId == null || balance == null || requested.signum() <= 0) {
            return;
        }
        UUID batchId = balance.getInventoryBatch().getId();
        boolean alreadyHeld = reservationRepository
                .findByOrderIdAndReservationTypeAndStatus(orderId, ReservationType.PRODUCT_VARIANT, ReservationStatus.RESERVED)
                .stream()
                .flatMap(reservation -> reservation.getBatchAllocations().stream())
                .anyMatch(allocation -> allocation.getInventoryBatch().getId().equals(batchId));
        if (alreadyHeld) {
            return;
        }
        BigDecimal held = balance.getAvailableQuantity().min(requested);
        if (held.signum() <= 0) {
            return;
        }
        balance.setQuantityReserved(normalizeQuantity(balance.getQuantityReserved()).add(held));
        balanceRepository.save(balance);

        InventoryReservation reservation = newReservation(orderId, productVariantId, balance.getInventoryItem(),
                balance.getLocation());
        reservation.setQuantity(held);
        reservation.setExpiresAt(NO_EXPIRY);
        InventoryReservationBatchAllocation allocation = new InventoryReservationBatchAllocation();
        allocation.setInventoryBatch(balance.getInventoryBatch());
        allocation.setQuantity(held);
        allocation.setStatus(ReservationStatus.RESERVED);
        reservation.addBatchAllocation(allocation);
        reservationRepository.save(reservation);
    }

    @Override
    @Transactional
    public InventoryReservationResponse holdUpTo(UUID orderId, UUID productVariantId, InventoryLocation location,
                                                 BigDecimal targetQuantity, Instant expiresAt) {
        BigDecimal target = normalizeQuantity(targetQuantity);
        InventoryItem item = activeProductVariantItem(productVariantId);
        List<InventoryReservation> scope = reservationRepository.findProductScopeForUpdate(
                orderId, productVariantId, location.getId());
        if (scope.size() > 1) {
            throw new BadRequestException("Product reservation scope requires reconciliation");
        }
        InventoryReservation reservation = scope.isEmpty()
                ? newReservation(orderId, productVariantId, item, location) : scope.getFirst();
        if (reservation.getStatus() == ReservationStatus.CONFIRMED) {
            return toResponse(reservation);
        }
        ProductClaim claim = productClaim(reservation);
        BigDecimal held = reservation.getStatus() == ReservationStatus.RESERVED
                ? reservation.getQuantity() : BigDecimal.ZERO;
        BigDecimal free = claim.balances().values().stream()
                .filter(this::eligibleProductBatch)
                .map(balance -> balance.getAvailableQuantity().max(BigDecimal.ZERO))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal holdTarget = target.min(held.add(free));
        if (scope.isEmpty() && holdTarget.signum() == 0) {
            return new InventoryReservationResponse(null, orderId, productVariantId, item.getId(), location.getId(),
                    BigDecimal.ZERO, ReservationStatus.RELEASED, expiresAt);
        }
        BigDecimal delta = holdTarget.subtract(held);
        if (delta.signum() > 0) {
            increaseProductClaim(reservation, claim, delta);
        } else if (delta.signum() < 0) {
            decreaseProductClaim(reservation, claim, delta.negate(), false);
        }
        reservation.setQuantity(holdTarget);
        reservation.setStatus(holdTarget.signum() == 0 ? ReservationStatus.RELEASED : ReservationStatus.RESERVED);
        reservation.setExpiresAt(expiresAt);
        return toResponse(reservationRepository.save(reservation));
    }

    @Override
    @Transactional
    public BigDecimal holdForBackorder(UUID orderId, UUID productVariantId, UUID branchId,
                                       BigDecimal targetQuantity) {
        if (orderId == null || productVariantId == null) {
            throw new BadRequestException("orderId and productVariantId are required");
        }
        BigDecimal target = normalizeQuantity(targetQuantity);
        // Khóa mặt hàng trước mọi lần đọc (như holdUpTo/hold nháp): hai lượt giữ cùng mặt hàng chạy lần lượt,
        // lượt sau thấy phần lượt trước đã giữ nên không giành cùng một đơn vị hàng.
        InventoryItem item = activeProductVariantItem(productVariantId);

        // Phần đơn đã giữ (giữ nháp trên kệ, thành phẩm sản xuất cho đơn): tính vào và bỏ thời hạn.
        BigDecimal held = BigDecimal.ZERO;
        for (InventoryReservation owned : reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                orderId, ReservationType.PRODUCT_VARIANT, ReservationStatus.RESERVED)) {
            if (!productVariantId.equals(owned.getProductVariantId())) {
                continue;
            }
            held = held.add(owned.getQuantity() == null ? BigDecimal.ZERO : owned.getQuantity());
            if (!NO_EXPIRY.equals(owned.getExpiresAt())) {
                owned.setExpiresAt(NO_EXPIRY);
                reservationRepository.save(owned);
            }
        }
        BigDecimal missing = target.subtract(held);
        if (missing.signum() <= 0) {
            return held;
        }

        // Một phần giữ cho mỗi vị trí; khóa tồn từng vị trí theo thứ tự id rồi mới chọn lô theo FEFO chung.
        Map<UUID, LocationHold> holds = new LinkedHashMap<>();
        for (InventoryLocation location : backorderLocations(branchId)) {
            InventoryReservation reservation = backorderScopeReservation(orderId, productVariantId, item, location);
            holds.put(location.getId(), new LocationHold(reservation, productClaim(reservation)));
        }
        List<InventoryBalance> candidates = holds.values().stream()
                .flatMap(hold -> hold.claim().balances().values().stream())
                .filter(this::eligibleProductBatch)
                .filter(balance -> balance.getAvailableQuantity().signum() > 0)
                .sorted(productFefo())
                .toList();
        Map<UUID, BigDecimal> takeByLocation = new LinkedHashMap<>();
        BigDecimal remaining = missing;
        for (InventoryBalance balance : candidates) {
            BigDecimal take = balance.getAvailableQuantity().min(remaining);
            takeByLocation.merge(balance.getLocation().getId(), take, BigDecimal::add);
            remaining = remaining.subtract(take);
            if (remaining.signum() == 0) {
                break;
            }
        }

        for (Map.Entry<UUID, BigDecimal> entry : takeByLocation.entrySet()) {
            LocationHold hold = holds.get(entry.getKey());
            InventoryReservation reservation = hold.reservation();
            BigDecimal before = reservation.getStatus() == ReservationStatus.RESERVED
                    ? reservation.getQuantity() : BigDecimal.ZERO;
            increaseProductClaim(reservation, hold.claim(), entry.getValue());
            reservation.setQuantity(before.add(entry.getValue()));
            reservation.setStatus(ReservationStatus.RESERVED);
            reservation.setExpiresAt(NO_EXPIRY);
            reservationRepository.save(reservation);
            held = held.add(entry.getValue());
        }
        return held;
    }

    /** Kho của chi nhánh (như lúc giao hàng) và các kệ trực thuộc, chỉ vị trí bán được, theo id để khóa ổn định. */
    private List<InventoryLocation> backorderLocations(UUID branchId) {
        Optional<InventoryLocation> warehouse = branchId == null
                ? Optional.empty()
                : locationRepository.findFirstByBranchIdAndTypeAndStatus(
                        branchId, InventoryLocationType.WAREHOUSE, InventoryStatus.ACTIVE);
        if (warehouse.isEmpty()) {
            warehouse = locationRepository.findFirstByTypeAndStatusOrderByCreatedAtAsc(
                    InventoryLocationType.WAREHOUSE, InventoryStatus.ACTIVE);
        }
        if (warehouse.isEmpty()) {
            return List.of();
        }
        List<InventoryLocation> locations = new ArrayList<>(locationRepository
                .findByParentLocation_IdAndTypeAndStatusAndIsDeletedFalseOrderByCreatedAtAsc(
                        warehouse.get().getId(), InventoryLocationType.SHELF, InventoryStatus.ACTIVE));
        locations.add(warehouse.get());
        return locations.stream()
                .filter(InventoryLocationSaleability::isSaleable)
                .sorted(Comparator.comparing(InventoryLocation::getId))
                .toList();
    }

    /** Phần giữ của đơn tại vị trí: dùng tiếp phần đang giữ, hoặc dòng đã nhả, hoặc tạo mới. */
    private InventoryReservation backorderScopeReservation(UUID orderId, UUID productVariantId, InventoryItem item,
                                                           InventoryLocation location) {
        List<InventoryReservation> scope = reservationRepository.findProductScopeForUpdate(
                orderId, productVariantId, location.getId());
        return scope.stream()
                .filter(reservation -> reservation.getStatus() == ReservationStatus.RESERVED)
                .findFirst()
                .or(() -> scope.stream()
                        .filter(reservation -> reservation.getStatus() != ReservationStatus.CONFIRMED
                                && reservation.getQuantity() != null && reservation.getQuantity().signum() == 0)
                        .findFirst())
                .orElseGet(() -> newReservation(orderId, productVariantId, item, location));
    }

    private record LocationHold(InventoryReservation reservation, ProductClaim claim) {
    }

    @Override
    @Transactional
    public int extendMaterials(ExtendMaterialReservationRequest request) {
        List<InventoryReservation> extended = new ArrayList<>();
        for (UUID reservationKey : new LinkedHashSet<>(request.reservationKeys())) {
            for (InventoryReservation reservation : reservationRepository.findByOrderIdAndReservationTypeAndStatus(
                    reservationKey, ReservationType.MATERIAL, ReservationStatus.RESERVED)) {
                if (reservation.getExpiresAt() == null || reservation.getExpiresAt().isBefore(request.expiresAt())) {
                    reservation.setExpiresAt(request.expiresAt());
                    extended.add(reservation);
                }
            }
        }
        reservationRepository.saveAll(extended);
        return extended.size();
    }

    @Override
    @Transactional
    public int expireReservations() {
        List<InventoryReservation> reservations = reservationRepository
                .findByReservationTypeAndStatusAndExpiresAtBeforeAndIsDeletedFalseOrderById(
                        ReservationType.PRODUCT_VARIANT, ReservationStatus.RESERVED, Instant.now());
        List<InventoryReservation> expiredMaterials = reservationRepository
                .findByReservationTypeAndStatusAndExpiresAtBeforeAndIsDeletedFalseOrderById(
                        ReservationType.MATERIAL, ReservationStatus.RESERVED, Instant.now());
        int expired = 0;
        for (InventoryReservation reservation : reservations) {
            if (releaseExpiredProductReservation(reservation)) {
                reservation.setQuantity(BigDecimal.ZERO);
                reservation.setStatus(ReservationStatus.EXPIRED);
                expired++;
            }
        }
        for (InventoryReservation reservation : expiredMaterials) {
            try {
                releaseMaterialReservation(reservation);
                reservation.setQuantity(BigDecimal.ZERO);
                reservation.setStatus(ReservationStatus.EXPIRED);
                expired++;
            } catch (RuntimeException exception) {
                log.warn("Kept expired material reservation {} for inventory reconciliation", reservation.getId(), exception);
            }
        }
        if (expired < reservations.size()) {
            log.warn("Kept {} expired product reservations for inventory reconciliation", reservations.size() - expired);
        }
        return expired;
    }

    private boolean releaseExpiredProductReservation(InventoryReservation reservation) {
        try {
            releaseProductReservation(reservation);
            return true;
        } catch (BadRequestException ex) {
            // Historical claims without batch evidence stay reserved for explicit reconciliation.
            return false;
        }
    }

    private InventoryReservation newReservation(
            UUID orderId,
            UUID productVariantId,
            InventoryItem item,
            InventoryLocation location) {
        InventoryReservation reservation = new InventoryReservation();
        reservation.setOrderId(orderId);
        reservation.setProductVariantId(productVariantId);
        reservation.setInventoryItemProduct(item);
        reservation.setLocation(location);
        reservation.setReservationType(ReservationType.PRODUCT_VARIANT);
        reservation.setReferenceType(ReservationReferenceType.SALE);
        reservation.setQuantity(BigDecimal.ZERO);
        reservation.setStatus(ReservationStatus.RESERVED);
        return reservation;
    }

    private void releaseReservation(InventoryReservation reservation) {
        if (reservation.getReservationType() == ReservationType.MATERIAL) {
            reservation.setQuantityPending(BigDecimal.ZERO);
            releaseMaterialReservation(reservation);
            reservation.setStatus(ReservationStatus.RELEASED);
        } else if (reservation.getReservationType() == ReservationType.PRODUCT_VARIANT) {
            releaseProductReservation(reservation);
        } else {
            throw new BadRequestException("Unsupported reservation type");
        }
    }

    private Comparator<InventoryReservation> claimOrder() {
        return Comparator.comparing((InventoryReservation r) -> r.getLocation().getId())
                .thenComparing(r -> r.getEffectiveInventoryItem().getId());
    }

    private Comparator<InventoryBalance> productFefo() {
        return Comparator.comparing((InventoryBalance b) -> b.getInventoryBatch().getExpiryDate(),
                        Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(b -> b.getInventoryBatch().getReceivedAt(),
                        Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(b -> b.getInventoryBatch().getId());
    }

    private boolean eligibleProductBatch(InventoryBalance balance) {
        return balance.getInventoryBatch() != null
                && !Boolean.TRUE.equals(balance.getInventoryBatch().getIsDeleted())
                && balance.getInventoryBatch().getStatus() == InventoryBatchStatus.AVAILABLE
                && (balance.getInventoryBatch().getExpiryDate() == null
                    || !balance.getInventoryBatch().getExpiryDate().isBefore(LocalDate.now()));
    }

    /** Current allocation evidence is mandatory; never infer legacy ownership from totals. */
    private ProductClaim productClaim(InventoryReservation reservation) {
        InventoryItem item = reservation.getEffectiveInventoryItem();
        if (reservation.getReservationType() != ReservationType.PRODUCT_VARIANT || item == null
                || item.getItemType() != InventoryItemType.PRODUCT_VARIANT
                || Boolean.TRUE.equals(item.getIsDeleted()) || Boolean.TRUE.equals(reservation.getIsDeleted())
                || !item.getReferenceId().equals(reservation.getProductVariantId())
                || reservation.getQuantity() == null || reservation.getQuantity().signum() < 0
                || (reservation.getStatus() != ReservationStatus.RESERVED
                    && reservation.getQuantity().signum() != 0)) {
            throw new BadRequestException("Product reservation requires reconciliation");
        }
        Map<UUID, InventoryBalance> balances = new LinkedHashMap<>();
        // Lock in balance ID order; select FEFO only after all rows in this scope are locked.
        for (InventoryBalance balance : balanceRepository
                .findByInventoryItem_IdAndLocation_IdAndIsDeletedFalseOrderById(
                        item.getId(), reservation.getLocation().getId())) {
            if (balance.getInventoryBatch() == null) continue;
            if (!item.getId().equals(balance.getInventoryItem().getId())
                    || !item.getId().equals(balance.getInventoryBatch().getInventoryItem().getId())
                    || !reservation.getLocation().getId().equals(balance.getLocation().getId())
                    || Boolean.TRUE.equals(balance.getIsDeleted())
                    || balance.getQuantityReserved().signum() < 0 || balance.getQuantityBlocked().signum() < 0
                    || balances.put(balance.getInventoryBatch().getId(), balance) != null) {
                throw new BadRequestException("Product batch balances require reconciliation");
            }
        }
        List<InventoryReservationBatchAllocation> active = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        BigDecimal total = BigDecimal.ZERO;
        for (InventoryReservationBatchAllocation allocation : reservation.getBatchAllocations()) {
            if (Boolean.TRUE.equals(allocation.getIsDeleted()) || allocation.getInventoryBatch() == null
                    || allocation.getQuantity() == null || allocation.getQuantity().signum() < 0
                    || allocation.getInventoryBatch().getInventoryItem() == null
                    || !item.getId().equals(allocation.getInventoryBatch().getInventoryItem().getId())
                    || !seen.add(allocation.getInventoryBatch().getId())
                    || (allocation.getStatus() != ReservationStatus.RESERVED
                        && allocation.getStatus() != ReservationStatus.RELEASED)) {
                throw new BadRequestException("Product allocations require reconciliation");
            }
            if (allocation.getStatus() == ReservationStatus.RESERVED) {
                InventoryBalance balance = balances.get(allocation.getInventoryBatch().getId());
                if (balance == null || balance.getQuantityReserved().compareTo(allocation.getQuantity()) < 0) {
                    throw new BadRequestException("Owned product reservation cannot be reconciled");
                }
                total = total.add(allocation.getQuantity());
                active.add(allocation);
            }
        }
        if (total.compareTo(reservation.getQuantity()) != 0) {
            throw new BadRequestException("Product allocation evidence does not match reservation");
        }
        return new ProductClaim(balances, active);
    }

    private void increaseProductClaim(InventoryReservation reservation, ProductClaim claim, BigDecimal quantity) {
        List<InventoryBalance> candidates = claim.balances().values().stream()
                .filter(this::eligibleProductBatch).sorted(productFefo()).toList();
        Map<InventoryBalance, BigDecimal> additions = new LinkedHashMap<>();
        BigDecimal remaining = quantity;
        for (InventoryBalance balance : candidates) {
            BigDecimal take = balance.getAvailableQuantity().max(BigDecimal.ZERO).min(remaining);
            if (take.signum() > 0) {
                additions.put(balance, take);
                remaining = remaining.subtract(take);
            }
            if (remaining.signum() == 0) break;
        }
        if (remaining.signum() > 0) {
            throw new OutOfStockException("OUT_OF_STOCK productVariantId=" + reservation.getProductVariantId());
        }
        additions.forEach((balance, take) -> {
            InventoryReservationBatchAllocation allocation = reservation.getBatchAllocations().stream()
                    .filter(a -> a.getInventoryBatch().getId().equals(balance.getInventoryBatch().getId()))
                    .findFirst().orElseGet(() -> {
                        InventoryReservationBatchAllocation created = new InventoryReservationBatchAllocation();
                        created.setInventoryBatch(balance.getInventoryBatch());
                        reservation.addBatchAllocation(created);
                        return created;
                    });
            BigDecimal held = allocation.getStatus() == ReservationStatus.RESERVED
                    ? allocation.getQuantity() : BigDecimal.ZERO;
            allocation.setQuantity(held.add(take));
            allocation.setStatus(ReservationStatus.RESERVED);
            balance.setQuantityReserved(balance.getQuantityReserved().add(take));
        });
    }

    private void decreaseProductClaim(InventoryReservation reservation, ProductClaim claim,
                                      BigDecimal quantity, boolean consume) {
        BigDecimal remaining = quantity;
        // Keep the earliest FEFO stock held when reducing a target.
        List<InventoryReservationBatchAllocation> allocations = claim.allocations().stream()
                .sorted(Comparator.comparing((InventoryReservationBatchAllocation a) ->
                        claim.balances().get(a.getInventoryBatch().getId()), productFefo()).reversed()).toList();
        for (InventoryReservationBatchAllocation allocation : allocations) {
            BigDecimal take = allocation.getQuantity().min(remaining);
            if (take.signum() == 0) continue;
            InventoryBalance balance = claim.balances().get(allocation.getInventoryBatch().getId());
            balance.setQuantityReserved(balance.getQuantityReserved().subtract(take));
            if (consume) balance.setQuantityOnHand(balance.getQuantityOnHand().subtract(take));
            BigDecimal held = allocation.getQuantity().subtract(take);
            if (held.signum() == 0) {
                allocation.setStatus(consume ? ReservationStatus.CONFIRMED : ReservationStatus.RELEASED);
            } else {
                allocation.setQuantity(held);
            }
            remaining = remaining.subtract(take);
            if (remaining.signum() == 0) break;
        }
        if (remaining.signum() != 0) {
            throw new BadRequestException("Product allocation quantity requires reconciliation");
        }
    }

    private void releaseProductReservation(InventoryReservation reservation) {
        if (reservation.getStatus() != ReservationStatus.RESERVED) return;
        ProductClaim claim = productClaim(reservation);
        decreaseProductClaim(reservation, claim, reservation.getQuantity(), false);
        reservation.setQuantity(BigDecimal.ZERO);
        reservation.setStatus(ReservationStatus.RELEASED);
    }

    private record ProductClaim(Map<UUID, InventoryBalance> balances,
                                List<InventoryReservationBatchAllocation> allocations) {
    }

    private InventoryItem activeProductVariantItem(UUID productVariantId) {
        InventoryItem item = itemRepository
                .findByReferenceIdAndItemTypeForUpdate(productVariantId, InventoryItemType.PRODUCT_VARIANT)
                .orElseThrow(() -> new ResourceNotFoundException("Inventory item for product variant", productVariantId));
        if (item.getStatus() != InventoryStatus.ACTIVE || Boolean.TRUE.equals(item.getIsDeleted())) {
            throw new BadRequestException("Inventory item is inactive: " + item.getId());
        }
        return item;
    }

    private InventoryItem activeMaterialItem(UUID inventoryItemId) {
        InventoryItem item = itemRepository.findById(inventoryItemId)
                .orElseThrow(() -> new ResourceNotFoundException("Inventory item", inventoryItemId));
        if (item.getStatus() != InventoryStatus.ACTIVE) {
            throw new BadRequestException("Inventory item is inactive: " + inventoryItemId);
        }
        if (item.getItemType() != InventoryItemType.INGREDIENT) {
            throw new BadRequestException("Inventory item is not an ingredient: " + inventoryItemId);
        }
        return item;
    }

    private InventoryItem activeMaterialItemByIngredient(UUID ingredientId) {
        InventoryItem item = itemRepository.findByReferenceIdAndItemType(ingredientId, InventoryItemType.INGREDIENT)
                .orElseThrow(() -> new ResourceNotFoundException("Inventory item for ingredient", ingredientId));
        return activeMaterialItem(item.getId());
    }

    private InventoryLocation resolveApplyLocation(ApplyInventoryReservationRequest request) {
        if (request.locationId() != null) {
            return activeSaleableLocation(request.locationId(), request.branchId());
        }

        List<InventoryReservation> existingReservations =
                reservationRepository.findByOrderIdAndStatus(request.orderId(), ReservationStatus.RESERVED)
                        .stream()
                        .filter(reservation -> reservation.getReservationType() == ReservationType.PRODUCT_VARIANT
                                && request.productVariantId().equals(reservation.getProductVariantId()))
                        .toList();
        if (existingReservations.size() == 1) {
            InventoryLocation location = existingReservations.get(0).getLocation();
            validateSaleableLocation(location);
            return location;
        }
        if (existingReservations.size() > 1) {
            throw new BadRequestException(
                    "Multiple active reservations found; locationId is required for productVariantId "
                            + request.productVariantId());
        }

        return resolveLocation(null, request.branchId());
    }

    private InventoryLocation resolveLocation(UUID locationId, UUID branchId) {
        if (locationId != null) {
            return activeSaleableLocation(locationId, branchId);
        }
        return branchId == null
                ? locationRepository.findFirstByTypeAndStatus(InventoryLocationType.WAREHOUSE, InventoryStatus.ACTIVE)
                        .orElseThrow(() -> new BadRequestException("No active WAREHOUSE location found"))
                : locationRepository.findFirstByBranchIdAndTypeAndStatus(
                        branchId,
                        InventoryLocationType.WAREHOUSE,
                        InventoryStatus.ACTIVE)
                        .orElseThrow(() -> new BadRequestException("No active WAREHOUSE location found for branch " + branchId));
    }

    private InventoryLocation activeLocation(UUID locationId, UUID branchId) {
        InventoryLocation location = locationRepository.findById(locationId)
                .orElseThrow(() -> new ResourceNotFoundException("Inventory location", locationId));
        if (location.getStatus() != InventoryStatus.ACTIVE) {
            throw new BadRequestException("Inventory location is inactive: " + locationId);
        }
        if (branchId != null && !branchId.equals(location.getBranchId())) {
            throw new BadRequestException("Inventory location " + locationId + " does not belong to branch " + branchId);
        }
        return location;
    }

    private InventoryLocation activeSaleableLocation(UUID locationId, UUID branchId) {
        InventoryLocation location = activeLocation(locationId, branchId);
        validateSaleableLocation(location);
        return location;
    }

    private void validateSaleableLocation(InventoryLocation location) {
        if (!InventoryLocationSaleability.isSaleable(location)) {
            throw new BadRequestException("Inventory location is not saleable");
        }
    }

    private BigDecimal normalizeQuantity(BigDecimal quantity) {
        if (quantity == null) {
            return BigDecimal.ZERO;
        }
        if (quantity.compareTo(BigDecimal.ZERO) < 0) {
            throw new BadRequestException("targetQuantity cannot be negative");
        }
        if (quantity.stripTrailingZeros().scale() > MAX_QUANTITY_SCALE) {
            throw new BadRequestException("Quantity supports at most 4 decimal places");
        }
        return quantity;
    }

    private InventoryReservationResponse toResponse(InventoryReservation reservation) {
        return new InventoryReservationResponse(
                reservation.getId(),
                reservation.getOrderId(),
                reservation.getProductVariantId(),
                reservation.getIngredientId(),
                reservation.getInventoryItemProduct() != null ? reservation.getInventoryItemProduct().getId() : null,
                reservation.getInventoryItemIngredient() != null ? reservation.getInventoryItemIngredient().getId() : null,
                reservation.getLocation().getId(),
                reservation.getQuantity(),
                reservation.getStatus(),
                reservation.getExpiresAt());
    }

    private PendingMaterialReservation allocateMaterialReservation(
            ReservationReferenceType referenceType,
            UUID orderId,
            int processingAttempt,
            Instant expiresAt,
            ReserveMaterialLineRequest line,
            InventoryItem item,
            InventoryLocation location,
            List<InventoryBalance> candidates,
            BigDecimal requiredQuantity) {
        InventoryReservation reservation = new InventoryReservation();
        reservation.setOrderId(orderId);
        reservation.setOrderItemId(line.orderItemId());
        reservation.setProductVariantId(line.productVariantId());
        reservation.setIngredientId(line.ingredientId());
        reservation.setInventoryItemIngredient(item);
        if (line.productVariantId() != null) {
            itemRepository.findByReferenceIdAndItemType(line.productVariantId(), InventoryItemType.PRODUCT_VARIANT)
                    .ifPresent(reservation::setInventoryItemProduct);
        }
        reservation.setLocation(location);
        reservation.setQuantity(requiredQuantity);
        reservation.setStatus(ReservationStatus.RESERVED);
        reservation.setReservationType(ReservationType.MATERIAL);
        reservation.setReferenceType(referenceType);
        reservation.setProcessingAttempt(processingAttempt);
        reservation.setExpiresAt(expiresAt == null ? Instant.parse("9999-12-31T00:00:00Z") : expiresAt);

        BigDecimal remaining = requiredQuantity;
        List<PendingMaterialAllocation> allocations = new ArrayList<>();
        for (InventoryBalance balance : candidates) {
            if (remaining.compareTo(BigDecimal.ZERO) <= 0) {
                break;
            }
            BigDecimal available = balance.getAvailableQuantity();
            if (available.compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            BigDecimal allocatedQuantity = available.min(remaining);
            InventoryReservationBatchAllocation allocation = new InventoryReservationBatchAllocation();
            allocation.setInventoryBatch(balance.getInventoryBatch());
            allocation.setQuantity(allocatedQuantity);
            allocation.setStatus(ReservationStatus.RESERVED);
            reservation.addBatchAllocation(allocation);
            allocations.add(new PendingMaterialAllocation(balance, allocatedQuantity));
            remaining = remaining.subtract(allocatedQuantity);
        }
        if (remaining.compareTo(BigDecimal.ZERO) > 0) {
            throw new OutOfStockException("OUT_OF_STOCK materialInventoryItemId=" + item.getId());
        }
        return new PendingMaterialReservation(reservation, allocations);
    }

    private void releaseMaterialReservation(InventoryReservation reservation) {
        releaseMaterialReservation(reservation, null);
    }

    /**
     * Nhả giữ chỗ nguyên liệu. {@code maxQuantity} null hoặc không nhỏ hơn số đang giữ: nhả hết (RELEASED).
     * Nhỏ hơn: chỉ nhả đúng số đó, giữ chỗ vẫn RESERVED với phần còn lại.
     *
     * @return số lượng đã nhả
     */
    private BigDecimal releaseMaterialReservation(InventoryReservation reservation, BigDecimal maxQuantity) {
        InventoryItem item = reservation.getEffectiveInventoryItem();
        if (reservation.getReservationType() != ReservationType.MATERIAL
                || item == null || item.getItemType() != InventoryItemType.INGREDIENT
                || Boolean.TRUE.equals(reservation.getIsDeleted())) {
            throw new BadRequestException("Invalid material reservation");
        }
        if (reservation.getStatus() != ReservationStatus.RESERVED) {
            return BigDecimal.ZERO;
        }
        // Lô đã nhả hết ở lần nhả một phần trước (RELEASED, số lượng 0) không còn tham gia.
        List<InventoryReservationBatchAllocation> activeAllocations = reservation.getBatchAllocations().stream()
                .filter(allocation -> !isDrainedAllocation(allocation))
                .toList();
        if (reservation.getQuantity() == null || reservation.getQuantity().signum() < 0
                || activeAllocations.stream().anyMatch(allocation ->
                    allocation.getStatus() != ReservationStatus.RESERVED
                        || Boolean.TRUE.equals(allocation.getIsDeleted())
                        || allocation.getQuantity() == null
                        || allocation.getQuantity().signum() < 0
                        || allocation.getInventoryBatch() == null
                        || allocation.getInventoryBatch().getInventoryItem() == null
                        || !item.getId().equals(allocation.getInventoryBatch().getInventoryItem().getId()))) {
            throw new BadRequestException("Material reservation allocations require reconciliation");
        }
        BigDecimal allocated = activeAllocations.stream()
                .map(InventoryReservationBatchAllocation::getQuantity)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (allocated.compareTo(reservation.getQuantity()) != 0) {
            throw new BadRequestException("Material reservation allocations require reconciliation");
        }
        BigDecimal reservedQuantity = normalizeQuantity(reservation.getQuantity());
        boolean releaseAll = maxQuantity == null || normalizeQuantity(maxQuantity).compareTo(reservedQuantity) >= 0;
        BigDecimal toRelease = releaseAll ? reservedQuantity : normalizeQuantity(maxQuantity);
        if (toRelease.signum() <= 0) {
            return BigDecimal.ZERO;
        }

        Map<InventoryBalance, BigDecimal> releases = new LinkedHashMap<>();
        Map<InventoryReservationBatchAllocation, BigDecimal> allocationReleases = new LinkedHashMap<>();
        BigDecimal left = toRelease;
        for (InventoryReservationBatchAllocation allocation : activeAllocations.stream()
                .sorted(Comparator.comparing(a -> a.getInventoryBatch().getId(),
                        InventoryReservationServiceImpl::compareUuidUnsigned)).toList()) {
            if (left.signum() <= 0) {
                break;
            }
            InventoryBalance balance = balanceRepository.findForUpdateByBatchId(
                            allocation.getInventoryBatch().getId(),
                            reservation.getLocation().getId())
                    .orElseThrow(() -> new BadRequestException("Reserved batch balance not found"));
            BigDecimal quantity = normalizeQuantity(allocation.getQuantity()).min(left);
            releases.merge(balance, quantity, BigDecimal::add);
            allocationReleases.put(allocation, quantity);
            left = left.subtract(quantity);
        }
        if (left.signum() != 0) {
            throw new BadRequestException("Material reservation allocations require reconciliation");
        }
        releases.forEach((balance, quantity) -> {
            if (!item.getId().equals(balance.getInventoryItem().getId())
                    || balance.getQuantityReserved().compareTo(quantity) < 0) {
                throw new BadRequestException("Reserved material cannot be released");
            }
        });
        releases.forEach((balance, quantity) ->
                balance.setQuantityReserved(balance.getQuantityReserved().subtract(quantity)));

        if (releaseAll && reservation.getQuantityPending().signum() == 0) {
            activeAllocations.forEach(allocation -> allocation.setStatus(ReservationStatus.RELEASED));
            reservation.setStatus(ReservationStatus.RELEASED);
            reservation.setQuantity(BigDecimal.ZERO);
            return reservedQuantity;
        }
        allocationReleases.forEach((allocation, quantity) -> {
            BigDecimal remaining = normalizeQuantity(allocation.getQuantity()).subtract(quantity);
            allocation.setQuantity(remaining);
            if (remaining.signum() == 0) {
                allocation.setStatus(ReservationStatus.RELEASED);
            }
        });
        reservation.setQuantity(reservedQuantity.subtract(toRelease));
        return toRelease;
    }

    private static int compareUuidUnsigned(UUID left, UUID right) {
        int msb = Long.compareUnsigned(left.getMostSignificantBits(), right.getMostSignificantBits());
        return msb != 0 ? msb : Long.compareUnsigned(left.getLeastSignificantBits(), right.getLeastSignificantBits());
    }

    private static boolean isDrainedAllocation(InventoryReservationBatchAllocation allocation) {
        return allocation.getStatus() == ReservationStatus.RELEASED
                && allocation.getQuantity() != null
                && allocation.getQuantity().signum() == 0;
    }

    private record PendingMaterialReservation(
            InventoryReservation reservation,
            List<PendingMaterialAllocation> allocations
    ) {
        private void applyToBalances() {
            allocations.forEach(allocation -> allocation.balance().setQuantityReserved(
                    allocation.balance().getQuantityReserved().add(allocation.quantity())));
        }
    }

    private record PendingMaterialAllocation(InventoryBalance balance, BigDecimal quantity) {
    }

    private record MaterialKey(UUID inventoryItemId, UUID locationId) {
    }

    private record MaterialRequirement(ReserveMaterialLineRequest line, InventoryItem item,
                                       InventoryLocation location, BigDecimal quantity) {
    }

    @Override
    public List<InventoryReservationResponse> getExpiringReservations(int withinMinutes) {
        java.time.Instant deadline = java.time.Instant.now().plus(withinMinutes > 0 ? withinMinutes : 60, java.time.temporal.ChronoUnit.MINUTES);
        return reservationRepository.findByStatusAndExpiresAtBefore(ReservationStatus.RESERVED, deadline)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Override
    @Transactional
    public void syncProductionMaterialPending(ProductionOrder order) {
        if (order == null || order.getSourceOrderId() == null) {
            return;
        }
        UUID orderId = order.getSourceOrderId();
        UUID productVariantId = order.getProductVariant().getReferenceId();
        UUID locationId = order.getLocationId();

        // Lấy các reservation pending hiện tại của đơn.
        List<InventoryReservation> reservations = reservationRepository
                .findProductionMaterialsByOrderIdAndProductVariantIdAndLocationIdForUpdate(
                        orderId, productVariantId, locationId);
        Map<UUID, BigDecimal> pendingByItem = new LinkedHashMap<>();
        Map<UUID, InventoryItem> ingredientById = new LinkedHashMap<>();

        for (var line : order.getLines()) {
            InventoryItem ingredient = line.getIngredient();
            BigDecimal pending = line.getRequiredQuantity()
                    .subtract(normalizeQuantity(line.getReservedQuantity()))
                    .max(BigDecimal.ZERO);
            // Cộng dồn các dòng định mức dùng chung nguyên liệu.
            pendingByItem.merge(ingredient.getId(), pending, BigDecimal::add);
            ingredientById.putIfAbsent(ingredient.getId(), ingredient);
        }
        for (InventoryReservation reservation : reservations) {
            UUID itemId = reservation.getInventoryItemIngredient().getId();
            BigDecimal pending = pendingByItem.getOrDefault(itemId, BigDecimal.ZERO);

            reservation.setQuantityPending(pending);

            if (pending.signum() == 0 && reservation.getQuantity().signum() == 0) {
                reservation.setStatus(ReservationStatus.RELEASED);
            }

            pendingByItem.remove(itemId);
        }
        List<InventoryReservation> newReservations = new ArrayList<>();

        for (var entry : pendingByItem.entrySet()) {
            if (entry.getValue().signum() <= 0) {
                continue;
            }

            InventoryItem ingredient = ingredientById.get(entry.getKey());

            InventoryReservation reservation = new InventoryReservation();
            reservation.setOrderId(orderId);
            reservation.setProductVariantId(productVariantId);
            reservation.setIngredientId(ingredient.getReferenceId());
            reservation.setInventoryItemIngredient(ingredient);
            reservation.setLocation(locationRepository.getReferenceById(locationId));
            reservation.setReservationType(ReservationType.MATERIAL);
            reservation.setReferenceType(ReservationReferenceType.PRODUCTION_ORDER);
            reservation.setQuantity(BigDecimal.ZERO);
            reservation.setQuantityPending(entry.getValue());
            reservation.setStatus(ReservationStatus.RESERVED);
            reservation.setExpiresAt(NO_EXPIRY);

            newReservations.add(reservation);
        }

        reservationRepository.saveAll(newReservations);
    }

    @Override
    @Transactional
    public void releaseProductionMaterialPending(ProductionOrder order) {
        if (order == null || order.getSourceOrderId() == null) {
            return;
        }

        List<InventoryReservation> reservations = reservationRepository
                .findProductionMaterialsByOrderIdAndProductVariantIdAndLocationIdForUpdate(
                        order.getSourceOrderId(), order.getProductVariant().getReferenceId(), order.getLocationId());

        for (InventoryReservation reservation : reservations) {
            reservation.setQuantityPending(BigDecimal.ZERO);

            if (reservation.getQuantity().signum() == 0) {
                reservation.setStatus(ReservationStatus.RELEASED);
            }
        }

        reservationRepository.saveAll(reservations);
    }

    @Override
    @Transactional
    public void reservePendingSaleMaterial(UUID locationId, UUID inventoryItemId) {
        // Khóa tồn trước rồi mới khóa các nhu cầu, cùng thứ tự với lúc lập lệnh sản xuất.
        var balances = balanceRepository.findFefoAvailableForUpdate(
                inventoryItemId, locationId, InventoryStatus.ACTIVE, LocalDate.now(BUSINESS_ZONE));
        if (balances.isEmpty()) return;

        var pending = reservationRepository.findPendingSaleMaterialsForUpdate(Set.of(inventoryItemId), locationId);
        for (var claim : pending) {
            if (claim.getExpiresAt() != null && !claim.getExpiresAt().isAfter(Instant.now())) continue;
            for (var balance : balances) {
                if (claim.getQuantityPending().signum() <= 0) break;
                BigDecimal take = balance.getAvailableQuantity().min(claim.getQuantityPending());
                if (take.signum() <= 0) continue;

                var batch = balance.getInventoryBatch();
                var allocation = claim.getBatchAllocations().stream()
                        .filter(a -> batch.getId().equals(a.getInventoryBatch().getId()))
                        .findFirst().orElse(null);
                if (allocation == null) {
                    allocation = new InventoryReservationBatchAllocation();
                    allocation.setInventoryBatch(batch);
                    claim.addBatchAllocation(allocation);
                } else if (Boolean.TRUE.equals(allocation.getIsDeleted())
                        || (allocation.getStatus() != ReservationStatus.RESERVED && !isDrainedAllocation(allocation))) {
                    throw new BadRequestException("Phân bổ nguyên liệu bán hàng không hợp lệ");
                }
                allocation.setStatus(ReservationStatus.RESERVED);
                allocation.setQuantity(allocation.getQuantity().add(take));
                if (stockMutationService != null) {
                    stockMutationService.reserve(balance, take);
                } else {
                    balance.setQuantityReserved(balance.getQuantityReserved().add(take));
                }
                claim.setQuantity(claim.getQuantity().add(take));
                claim.setQuantityPending(claim.getQuantityPending().subtract(take));
            }
        }
    }
}
