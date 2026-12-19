package org.hvtra.orderservice.service.impl;

import feign.FeignException;
import org.hvtra.commonservice.common_core.exception.FeignClientException;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hvtra.commonservice.common_core.domain.constants.Role;
import org.hvtra.commonservice.common_core.exception.BusinessException;
import org.hvtra.commonservice.common_core.exception.ResourceNotFoundException;
import org.hvtra.commonservice.common_core.utils.SecurityUtils;
import org.hvtra.orderservice.client.CatalogClient;
import org.hvtra.orderservice.client.CustomerClient;
import org.hvtra.orderservice.client.InventoryClient;
import org.hvtra.orderservice.domain.entity.Order;
import org.hvtra.orderservice.domain.entity.Quotation;
import org.hvtra.orderservice.domain.entity.QuotationItem;
import org.hvtra.orderservice.domain.entity.QuotationStatusHistory;
import org.hvtra.orderservice.domain.enums.QuotationStatus;
import org.hvtra.orderservice.dto.request.CreateOrderItemRequest;
import org.hvtra.orderservice.dto.request.CreateOrderRequest;
import org.hvtra.orderservice.dto.request.quotation.QuotationConvertRequest;
import org.hvtra.orderservice.dto.request.quotation.QuotationFinalizeRequest;
import org.hvtra.orderservice.dto.request.quotation.QuotationItemRequest;
import org.hvtra.orderservice.dto.request.quotation.QuotationPriceLineRequest;
import org.hvtra.orderservice.dto.request.quotation.QuotationReasonRequest;
import org.hvtra.orderservice.dto.request.quotation.QuotationUpsertRequest;
import org.hvtra.orderservice.dto.response.CatalogVariantResponse;
import org.hvtra.orderservice.dto.response.CustomerResponse;
import org.hvtra.orderservice.dto.response.OrderResponse;
import org.hvtra.orderservice.dto.response.quotation.QuotationConvertResponse;
import org.hvtra.orderservice.dto.response.quotation.QuotationHistoryResponse;
import org.hvtra.orderservice.dto.response.quotation.QuotationItemResponse;
import org.hvtra.orderservice.dto.response.quotation.QuotationPricingPreviewResponse;
import org.hvtra.orderservice.dto.response.quotation.QuotationResponse;
import org.hvtra.orderservice.dto.response.quotation.QuotationSummaryResponse;
import org.hvtra.orderservice.repository.OrderRepository;
import org.hvtra.orderservice.repository.QuotationRepository;
import org.hvtra.orderservice.repository.QuotationStatusHistoryRepository;
import org.hvtra.orderservice.service.OrderService;
import org.hvtra.orderservice.service.QuotationService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Báo giá của luồng Đặt hàng từ xa.
 * Giá sản phẩm lấy thẳng từ Catalog (đã tính theo Cấu hình giá), giá chốt mặc định bằng giá sản phẩm và chỉ
 * Manager được sửa. Giá vốn chỉ dùng để cảnh báo bán dưới giá vốn, không bao giờ trả ra API.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class QuotationServiceImpl implements QuotationService {

    static final int DEFAULT_DELIVERY_DAYS = 7;
    static final int DEFAULT_VALID_DAYS = 7;
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter CODE_FORMAT = DateTimeFormatter.ofPattern("yyMMddHHmmssSSS");
    private static final DateTimeFormatter DATE_TEXT = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final String ACTIVE = "ACTIVE";
    private static final String ONLINE_ORDER_TYPE = "ONLINE";

    private final QuotationRepository quotationRepository;
    private final QuotationStatusHistoryRepository historyRepository;
    private final CatalogClient catalogClient;
    private final CustomerClient customerClient;
    private final InventoryClient inventoryClient;
    private final OrderService orderService;
    private final OrderRepository orderRepository;

    // ---------------------------------------------------------------- đọc

    @Override
    @Transactional(readOnly = true)
    public Page<QuotationSummaryResponse> search(String keyword, QuotationStatus status, UUID customerId,
                                                 LocalDate fromDate, LocalDate toDate, int page, int size) {
        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100),
                Sort.by(Sort.Direction.DESC, "createdAt"));
        return quotationRepository.findAll(searchSpec(keyword, status, customerId, fromDate, toDate), pageable)
                .map(this::toSummary);
    }

    @Override
    @Transactional(readOnly = true)
    public QuotationResponse getById(UUID id) {
        return toResponse(getExisting(id));
    }

    @Override
    @Transactional(readOnly = true)
    public QuotationResponse getByOrderId(UUID orderId) {
        return toResponse(quotationRepository.findByOrderIdAndIsDeletedFalse(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Đơn hàng này không được tạo từ báo giá")));
    }

    // ---------------------------------------------------------------- nháp

    @Override
    @Transactional
    public QuotationResponse create(QuotationUpsertRequest request) {
        Quotation quotation = new Quotation();
        quotation.setQuotationCode(generateCode());
        quotation.setStatus(QuotationStatus.DRAFT);
        applyHeader(quotation, request);
        applyItems(quotation, request.items());
        Quotation saved = quotationRepository.saveAndFlush(quotation);
        writeHistory(saved, null, QuotationStatus.DRAFT, "Tạo báo giá");
        return toResponse(saved);
    }

    @Override
    @Transactional
    public QuotationResponse update(UUID id, QuotationUpsertRequest request) {
        Quotation quotation = getForUpdate(id);
        requireStatus(quotation, "sửa", QuotationStatus.DRAFT);
        applyHeader(quotation, request);
        applyItems(quotation, request.items());
        return toResponse(quotationRepository.saveAndFlush(quotation));
    }

    private void applyHeader(Quotation quotation, QuotationUpsertRequest request) {
        CustomerResponse customer = loadCustomer(request.customerId());
        quotation.setBranchId(request.branchId());
        quotation.setCustomerId(customer.getId() != null ? customer.getId() : request.customerId());
        quotation.setCustomerNameSnapshot(customer.getFullName());
        quotation.setCustomerPhoneSnapshot(customer.getPhone());
        // Người nhận để trống thì mặc định là chính khách hàng.
        quotation.setRecipientName(firstNonBlank(request.recipientName(), customer.getFullName()));
        quotation.setRecipientPhone(firstNonBlank(request.recipientPhone(), customer.getPhone()));
        if (isBlank(quotation.getRecipientName()) || isBlank(quotation.getRecipientPhone())) {
            throw new BusinessException("QUOTATION_RECIPIENT_REQUIRED", "Vui lòng nhập tên và số điện thoại người nhận");
        }
        quotation.setShippingAddress(request.shippingAddress().trim());
        quotation.setUrgent(request.urgent());
        quotation.setNote(trimToNull(request.note()));
    }

    /**
     * Thay danh sách dòng theo request. Dòng mới lấy giá sản phẩm làm giá chốt; dòng đã có (mở lại sau chốt giá)
     * giữ giá chốt cũ để Manager không phải nhập lại, giá sản phẩm thì luôn cập nhật theo Catalog.
     */
    private void applyItems(Quotation quotation, List<QuotationItemRequest> requests) {
        Set<UUID> seen = new HashSet<>();
        for (QuotationItemRequest line : requests) {
            if (!seen.add(line.productVariantId())) {
                throw new BusinessException("QUOTATION_DUPLICATE_ITEM",
                        "Một sản phẩm chỉ được xuất hiện một lần trong báo giá, vui lòng gộp số lượng");
            }
        }
        Map<UUID, CatalogVariantResponse> variants = loadSellableVariants(new ArrayList<>(seen));
        Map<UUID, BigDecimal> available = loadAvailableQuantities(new ArrayList<>(seen));
        // Sửa tại chỗ dòng cùng sản phẩm thay vì xoá rồi thêm lại: Hibernate chèn trước khi xoá nên
        // thêm lại cùng sản phẩm sẽ vướng khoá duy nhất (quotation_id, product_variant_id).
        quotation.getItems().removeIf(item -> !seen.contains(item.getProductVariantId()));
        Map<UUID, QuotationItem> existing = quotation.getItems().stream()
                .collect(Collectors.toMap(QuotationItem::getProductVariantId, Function.identity(), (a, b) -> a));

        int lineNo = 1;
        for (QuotationItemRequest line : requests) {
            CatalogVariantResponse variant = variants.get(line.productVariantId());
            BigDecimal quantity = scale(line.quantity());
            BigDecimal productPrice = scale(variant.sellingPrice());
            QuotationItem item = existing.get(line.productVariantId());
            boolean isNew = item == null;
            BigDecimal finalPrice = isNew ? productPrice : item.getFinalUnitPrice();
            if (isNew) {
                item = new QuotationItem();
            }

            item.setLineNo(lineNo++);
            item.setProductVariantId(line.productVariantId());
            item.setSkuSnapshot(variant.sku());
            item.setProductNameSnapshot(variant.productName());
            item.setVariantNameSnapshot(variant.variantName());
            item.setQuantity(quantity);
            item.setProductPrice(productPrice);
            item.setFinalUnitPrice(finalPrice);
            item.setLineAmount(scale(finalPrice.multiply(quantity)));
            item.setShortQuantity(shortQuantity(quantity, available.get(line.productVariantId())));
            if (isNew) {
                quotation.addItem(item);
            }
        }
        quotation.getItems().sort(Comparator.comparingInt(QuotationItem::getLineNo));
        recalculateTotal(quotation);
    }

    // ---------------------------------------------------------------- chốt giá (Manager)

    @Override
    @Transactional(readOnly = true)
    public QuotationPricingPreviewResponse previewFinalize(UUID id, QuotationFinalizeRequest request) {
        requireManager("chốt giá báo giá");
        Quotation quotation = getExisting(id);
        requireStatus(quotation, "chốt giá", QuotationStatus.DRAFT);
        Map<UUID, BigDecimal> prices = resolveFinalPrices(quotation, request);
        LocalDate[] dates = resolveDates(quotation, request);

        BigDecimal total = BigDecimal.ZERO;
        List<QuotationPricingPreviewResponse.ChangedLine> changed = new ArrayList<>();
        for (QuotationItem item : quotation.getItems()) {
            BigDecimal finalPrice = prices.get(item.getId());
            total = total.add(scale(finalPrice.multiply(item.getQuantity())));
            if (finalPrice.compareTo(item.getProductPrice()) != 0) {
                changed.add(new QuotationPricingPreviewResponse.ChangedLine(
                        displayName(item), item.getProductPrice(), finalPrice));
            }
        }
        return new QuotationPricingPreviewResponse(scale(total), changed,
                belowCostProducts(quotation, prices), dates[0], dates[1]);
    }

    @Override
    @Transactional
    public QuotationResponse finalizePrice(UUID id, QuotationFinalizeRequest request) {
        requireManager("chốt giá báo giá");
        Quotation quotation = getForUpdate(id);
        requireStatus(quotation, "chốt giá", QuotationStatus.DRAFT);
        // Sản phẩm có thể đã ngừng bán / mất giá kể từ lúc lập nháp.
        loadSellableVariants(quotation.getItems().stream().map(QuotationItem::getProductVariantId).toList());
        Map<UUID, BigDecimal> prices = resolveFinalPrices(quotation, request);
        LocalDate[] dates = resolveDates(quotation, request);

        for (QuotationItem item : quotation.getItems()) {
            BigDecimal finalPrice = prices.get(item.getId());
            item.setFinalUnitPrice(finalPrice);
            item.setLineAmount(scale(finalPrice.multiply(item.getQuantity())));
        }
        recalculateTotal(quotation);
        quotation.setExpectedDeliveryDate(dates[0]);
        quotation.setValidUntil(dates[1]);
        quotation.setPricedBy(currentUserId());
        quotation.setPricedAt(Instant.now());

        List<String> belowCost = belowCostProducts(quotation, prices);
        String reason = "Chốt giá, tổng " + formatMoney(quotation.getTotalAmount())
                + (belowCost.isEmpty() ? "" : ". Đã xác nhận bán dưới giá vốn: " + String.join(", ", belowCost));
        return transition(quotation, QuotationStatus.PRICED, reason);
    }

    /** Giá chốt cuối cùng cho từng dòng: dòng có trong request dùng giá mới, dòng còn lại giữ giá chốt hiện tại. */
    private Map<UUID, BigDecimal> resolveFinalPrices(Quotation quotation, QuotationFinalizeRequest request) {
        Map<UUID, BigDecimal> prices = new HashMap<>();
        quotation.getItems().forEach(item -> prices.put(item.getId(), item.getFinalUnitPrice()));
        if (request == null) {
            return prices;
        }
        for (QuotationPriceLineRequest line : request.itemsOrEmpty()) {
            if (!prices.containsKey(line.itemId())) {
                throw new BusinessException("QUOTATION_ITEM_NOT_FOUND", "Dòng báo giá không thuộc báo giá này");
            }
            prices.put(line.itemId(), scale(line.finalUnitPrice()));
        }
        return prices;
    }

    private LocalDate[] resolveDates(Quotation quotation, QuotationFinalizeRequest request) {
        LocalDate today = today();
        LocalDate delivery = request == null || request.expectedDeliveryDate() == null
                ? suggestDeliveryDate(quotation, today) : request.expectedDeliveryDate();
        LocalDate validUntil = request == null || request.validUntil() == null
                ? today.plusDays(DEFAULT_VALID_DAYS) : request.validUntil();
        if (delivery.isBefore(today)) {
            throw new BusinessException("QUOTATION_INVALID_DELIVERY_DATE", "Ngày giao dự kiến không được ở quá khứ");
        }
        if (validUntil.isBefore(today)) {
            throw new BusinessException("QUOTATION_INVALID_VALID_UNTIL", "Hạn hiệu lực không được ở quá khứ");
        }
        return new LocalDate[]{delivery, validUntil};
    }

    /**
     * Ngày giao gợi ý: hôm nay + 7 ngày; nếu thiếu hàng và Inventory ước tính ngày có hàng muộn hơn thì lùi theo
     * (cộng thêm 1 ngày để đóng gói, giao). Inventory lỗi thì giữ +7 ngày.
     */
    private LocalDate suggestDeliveryDate(Quotation quotation, LocalDate today) {
        LocalDate suggested = today.plusDays(DEFAULT_DELIVERY_DAYS);
        boolean anyShort = quotation.getItems().stream().anyMatch(item -> item.getShortQuantity().signum() > 0);
        if (!anyShort) {
            return suggested;
        }
        try {
            InventoryClient.AvailabilityEstimateResponse estimate = inventoryClient.estimateAvailability(
                    new InventoryClient.AvailabilityEstimateRequest(quotation.getBranchId(), null,
                            quotation.getQuotationCode(),
                            quotation.getItems().stream()
                                    .map(item -> new InventoryClient.AvailabilityEstimateLine(
                                            item.getProductVariantId(), item.getQuantity()))
                                    .toList()));
            if (estimate != null && estimate.estimatedAvailableAt() != null) {
                LocalDate ready = estimate.estimatedAvailableAt().atZone(BUSINESS_ZONE).toLocalDate().plusDays(1);
                return ready.isAfter(suggested) ? ready : suggested;
            }
        } catch (RuntimeException ex) {
            log.warn("Không ước tính được ngày có hàng cho báo giá {}: {}", quotation.getQuotationCode(), ex.getMessage());
        }
        return suggested;
    }

    /** Tên các sản phẩm có giá chốt thấp hơn giá vốn. Không trả số giá vốn; lỗi khi lấy giá vốn thì bỏ qua cảnh báo. */
    private List<String> belowCostProducts(Quotation quotation, Map<UUID, BigDecimal> prices) {
        List<UUID> variantIds = quotation.getItems().stream().map(QuotationItem::getProductVariantId).toList();
        Map<UUID, BigDecimal> costs;
        try {
            costs = catalogClient.findCostPricesByIds(variantIds).stream()
                    .filter(cost -> cost.id() != null && cost.costPrice() != null)
                    .collect(Collectors.toMap(CatalogClient.VariantCostResponse::id,
                            CatalogClient.VariantCostResponse::costPrice, (a, b) -> a));
        } catch (RuntimeException ex) {
            log.warn("Không lấy được giá vốn để kiểm tra báo giá {}: {}", quotation.getQuotationCode(), ex.getMessage());
            return List.of();
        }
        return quotation.getItems().stream()
                .filter(item -> {
                    BigDecimal cost = costs.get(item.getProductVariantId());
                    return cost != null && prices.get(item.getId()).compareTo(cost) < 0;
                })
                .map(this::displayName)
                .toList();
    }

    // ---------------------------------------------------------------- chuyển trạng thái

    @Override
    @Transactional
    public QuotationResponse markSent(UUID id) {
        Quotation quotation = getForUpdate(id);
        requireStatus(quotation, "gửi khách", QuotationStatus.PRICED);
        requireNotPastValidity(quotation);
        quotation.setSentAt(Instant.now());
        return transition(quotation, QuotationStatus.SENT, "Đã gửi báo giá cho khách");
    }

    @Override
    @Transactional
    public QuotationResponse reopen(UUID id, QuotationReasonRequest request) {
        requireManager("mở lại báo giá");
        Quotation quotation = getForUpdate(id);
        requireStatus(quotation, "mở lại", QuotationStatus.PRICED, QuotationStatus.SENT);
        quotation.setPricedBy(null);
        quotation.setPricedAt(null);
        quotation.setSentAt(null);
        return transition(quotation, QuotationStatus.DRAFT, "Mở lại: " + request.reason().trim());
    }

    @Override
    @Transactional
    public QuotationResponse reject(UUID id, QuotationReasonRequest request) {
        Quotation quotation = getForUpdate(id);
        requireStatus(quotation, "ghi nhận khách từ chối", QuotationStatus.SENT);
        quotation.setRejectReason(request.reason().trim());
        return transition(quotation, QuotationStatus.REJECTED, "Khách từ chối: " + request.reason().trim());
    }

    @Override
    @Transactional
    public QuotationResponse cancel(UUID id, QuotationReasonRequest request) {
        Quotation quotation = getForUpdate(id);
        requireStatus(quotation, "huỷ", QuotationStatus.DRAFT, QuotationStatus.PRICED, QuotationStatus.SENT);
        quotation.setCancelReason(request.reason().trim());
        return transition(quotation, QuotationStatus.CANCELLED, "Huỷ báo giá: " + request.reason().trim());
    }

    @Override
    @Transactional
    public QuotationResponse copy(UUID id) {
        Quotation source = getExisting(id);
        if (source.getStatus() != QuotationStatus.REJECTED
                && source.getStatus() != QuotationStatus.EXPIRED
                && source.getStatus() != QuotationStatus.CANCELLED) {
            throw new BusinessException("QUOTATION_COPY_NOT_ALLOWED",
                    "Chỉ sao chép được báo giá đã bị từ chối, hết hạn hoặc đã huỷ");
        }
        QuotationUpsertRequest request = new QuotationUpsertRequest(
                source.getBranchId(),
                source.getCustomerId(),
                source.getRecipientName(),
                source.getRecipientPhone(),
                source.getShippingAddress(),
                source.isUrgent(),
                source.getNote(),
                source.getItems().stream()
                        .map(item -> new QuotationItemRequest(item.getProductVariantId(), item.getQuantity()))
                        .toList()
        );
        // Bản sao là báo giá nháp mới: giá lấy lại theo giá sản phẩm hiện tại, không mang giá chốt cũ.
        Quotation copy = new Quotation();
        copy.setQuotationCode(generateCode());
        copy.setStatus(QuotationStatus.DRAFT);
        applyHeader(copy, request);
        applyItems(copy, request.items());
        Quotation saved = quotationRepository.saveAndFlush(copy);
        writeHistory(saved, null, QuotationStatus.DRAFT, "Sao chép từ báo giá " + source.getQuotationCode());
        return toResponse(saved);
    }

    // ---------------------------------------------------------------- khách đồng ý → tạo đơn

    /**
     * Tạo đơn ONLINE từ báo giá đã gửi, dùng đúng giá chốt, miễn phí giao hàng, cho phép chờ hàng.
     * Chạy trong cùng transaction với việc tạo đơn: tạo đơn lỗi thì báo giá vẫn ở SENT.
     */
    @Override
    @Transactional
    public QuotationConvertResponse convertToOrder(UUID id, QuotationConvertRequest request) {
        Quotation quotation = getForUpdate(id);
        if (quotation.getStatus() == QuotationStatus.CONVERTED) {
            throw new BusinessException("QUOTATION_ALREADY_CONVERTED", "Báo giá này đã được tạo đơn hàng");
        }
        requireStatus(quotation, "tạo đơn", QuotationStatus.SENT);
        requireNotPastValidity(quotation);
        BigDecimal deposit = request == null ? null : request.depositAmount();
        if (deposit != null && deposit.compareTo(BigDecimal.ZERO) > 0
                && deposit.compareTo(quotation.getTotalAmount()) > 0) {
            throw new BusinessException("QUOTATION_INVALID_DEPOSIT", "Tiền cọc không được lớn hơn tổng tiền báo giá");
        }

        CreateOrderRequest orderRequest = new CreateOrderRequest();
        orderRequest.setBranchId(quotation.getBranchId());
        orderRequest.setCustomerId(quotation.getCustomerId());
        orderRequest.setCustomerNameSnapshot(quotation.getCustomerNameSnapshot());
        orderRequest.setCustomerPhoneSnapshot(quotation.getCustomerPhoneSnapshot());
        orderRequest.setCashierId(currentUserId());
        orderRequest.setCashierNameSnapshot(currentUserName());
        orderRequest.setRecipientNameSnapshot(quotation.getRecipientName());
        orderRequest.setRecipientPhoneSnapshot(quotation.getRecipientPhone());
        orderRequest.setShippingAddressSnapshot(quotation.getShippingAddress());
        orderRequest.setOrderType(ONLINE_ORDER_TYPE);
        orderRequest.setShippingFee(BigDecimal.ZERO);
        orderRequest.setAllowBackorder(Boolean.TRUE);
        orderRequest.setDepositAmount(deposit);
        orderRequest.setPaymentMethod(request == null ? null : trimToNull(request.paymentMethod()));
        orderRequest.setPaidAmount(request == null ? null : request.paidAmount());

        List<CreateOrderItemRequest> orderItems = new ArrayList<>();
        List<BigDecimal> agreedPrices = new ArrayList<>();
        for (QuotationItem item : quotation.getItems()) {
            CreateOrderItemRequest orderItem = new CreateOrderItemRequest();
            orderItem.setProductVariantId(item.getProductVariantId());
            orderItem.setQuantity(item.getQuantity());
            orderItems.add(orderItem);
            agreedPrices.add(item.getFinalUnitPrice());
        }
        orderRequest.setItems(orderItems);

        OrderResponse order = orderService.createOrderWithAgreedPrices(orderRequest, agreedPrices);

        quotation.setOrderId(order.getId());
        String reason = "Khách đồng ý, tạo đơn " + order.getOrderCode()
                + ". Giao dự kiến " + formatDate(quotation.getExpectedDeliveryDate())
                + (quotation.isUrgent() ? ", ĐƠN GẤP" : "");
        QuotationResponse response = transition(quotation, QuotationStatus.CONVERTED, reason);
        return new QuotationConvertResponse(response, order);
    }

    // ---------------------------------------------------------------- hết hạn

    @Override
    @Transactional
    public int expireOverdue() {
        List<UUID> ids = quotationRepository.findIdsByStatusAndValidUntilBefore(QuotationStatus.SENT, today());
        int expired = 0;
        for (UUID id : ids) {
            Quotation quotation = quotationRepository.findForUpdate(id).orElse(null);
            if (quotation == null || quotation.getStatus() != QuotationStatus.SENT) {
                continue;
            }
            quotation.setStatus(QuotationStatus.EXPIRED);
            quotationRepository.save(quotation);
            writeHistoryAsSystem(quotation, QuotationStatus.SENT, QuotationStatus.EXPIRED,
                    "Hết hạn hiệu lực ngày " + formatDate(quotation.getValidUntil()));
            expired++;
        }
        return expired;
    }

    // ---------------------------------------------------------------- hỗ trợ

    private QuotationResponse transition(Quotation quotation, QuotationStatus to, String reason) {
        QuotationStatus from = quotation.getStatus();
        quotation.setStatus(to);
        Quotation saved = quotationRepository.saveAndFlush(quotation);
        writeHistory(saved, from, to, reason);
        return toResponse(saved);
    }

    private void requireStatus(Quotation quotation, String action, QuotationStatus... allowed) {
        for (QuotationStatus status : allowed) {
            if (quotation.getStatus() == status) {
                return;
            }
        }
        throw new BusinessException("QUOTATION_INVALID_STATUS",
                "Không thể " + action + " báo giá đang ở trạng thái " + statusLabel(quotation.getStatus()),
                HttpStatus.CONFLICT);
    }

    private void requireNotPastValidity(Quotation quotation) {
        if (quotation.getValidUntil() != null && quotation.getValidUntil().isBefore(today())) {
            throw new BusinessException("QUOTATION_EXPIRED",
                    "Báo giá đã quá hạn hiệu lực (" + formatDate(quotation.getValidUntil())
                            + "). Vui lòng nhờ Manager mở lại để cập nhật hạn",
                    HttpStatus.CONFLICT);
        }
    }

    private void requireManager(String action) {
        if (!SecurityUtils.hasAnyRole(Role.MANAGER, Role.SUPER_ADMIN)) {
            throw new AccessDeniedException("Chỉ Manager được " + action);
        }
    }

    private Quotation getExisting(UUID id) {
        return quotationRepository.findByIdAndIsDeletedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy báo giá"));
    }

    private Quotation getForUpdate(UUID id) {
        return quotationRepository.findForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy báo giá"));
    }

    private CustomerResponse loadCustomer(UUID customerId) {
        CustomerResponse customer;
        try {
            customer = customerClient.getCustomerById(customerId);
        } catch (RuntimeException ex) {
            if (!isRemoteNotFound(ex)) {
                throw new BusinessException("CUSTOMER_SERVICE_UNAVAILABLE",
                        "Không lấy được thông tin khách hàng, vui lòng thử lại", HttpStatus.SERVICE_UNAVAILABLE);
            }
            customer = null;
        }
        if (customer == null || isBlank(customer.getFullName())) {
            throw new BusinessException("QUOTATION_CUSTOMER_NOT_FOUND", "Không tìm thấy khách hàng");
        }
        return customer;
    }

    /** Sản phẩm phải còn bán và có giá; báo lỗi theo tên sản phẩm, không theo mã kỹ thuật. */
    private Map<UUID, CatalogVariantResponse> loadSellableVariants(List<UUID> variantIds) {
        List<CatalogVariantResponse> variants;
        try {
            variants = catalogClient.findVariantsByIds(variantIds);
        } catch (RuntimeException ex) {
            throw new BusinessException("CATALOG_SERVICE_UNAVAILABLE",
                    "Không lấy được giá sản phẩm, vui lòng thử lại", HttpStatus.SERVICE_UNAVAILABLE);
        }
        Map<UUID, CatalogVariantResponse> byId = (variants == null ? List.<CatalogVariantResponse>of() : variants)
                .stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toMap(CatalogVariantResponse::id, Function.identity(), (a, b) -> a));
        for (UUID variantId : variantIds) {
            CatalogVariantResponse variant = byId.get(variantId);
            if (variant == null) {
                throw new BusinessException("QUOTATION_PRODUCT_NOT_FOUND", "Có sản phẩm không còn tồn tại trong danh mục");
            }
            String name = firstNonBlank(variant.variantName(), variant.productName());
            if (!ACTIVE.equalsIgnoreCase(variant.status())
                    || (variant.productStatus() != null && !ACTIVE.equalsIgnoreCase(variant.productStatus()))) {
                throw new BusinessException("QUOTATION_PRODUCT_INACTIVE", "Sản phẩm " + name + " đã ngừng bán");
            }
            if (variant.sellingPrice() == null || variant.sellingPrice().compareTo(BigDecimal.ZERO) <= 0) {
                throw new BusinessException("QUOTATION_PRODUCT_NO_PRICE",
                        "Sản phẩm " + name + " chưa có giá bán, vui lòng cấu hình giá trước");
            }
        }
        return byId;
    }

    /** Tồn khả dụng để cảnh báo thiếu hàng; Inventory lỗi thì không cảnh báo (không chặn lập báo giá). */
    private Map<UUID, BigDecimal> loadAvailableQuantities(List<UUID> variantIds) {
        try {
            return inventoryClient.getStocksByVariantIds(new InventoryClient.StockVariantBatchRequest(variantIds))
                    .stream()
                    .filter(stock -> stock.variantId() != null)
                    .collect(Collectors.toMap(InventoryClient.StockVariantBatchResponse::variantId,
                            stock -> stock.availableQuantity() == null ? BigDecimal.ZERO : stock.availableQuantity(),
                            BigDecimal::add));
        } catch (RuntimeException ex) {
            log.warn("Không lấy được tồn kho khi lập báo giá: {}", ex.getMessage());
            return Map.of();
        }
    }

    private BigDecimal shortQuantity(BigDecimal quantity, BigDecimal available) {
        if (available == null) {
            return BigDecimal.ZERO;
        }
        BigDecimal missing = quantity.subtract(available);
        return missing.signum() > 0 ? scale(missing) : BigDecimal.ZERO;
    }

    private void recalculateTotal(Quotation quotation) {
        quotation.setTotalAmount(scale(quotation.getItems().stream()
                .map(QuotationItem::getLineAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)));
    }

    private void writeHistory(Quotation quotation, QuotationStatus from, QuotationStatus to, String reason) {
        QuotationStatusHistory history = new QuotationStatusHistory();
        history.setQuotation(quotation);
        history.setFromStatus(from);
        history.setToStatus(to);
        history.setReason(truncate(reason, 500));
        history.setChangedBy(currentUserId());
        history.setChangedByName(currentUserName());
        history.setChangedAt(Instant.now());
        historyRepository.save(history);
    }

    private void writeHistoryAsSystem(Quotation quotation, QuotationStatus from, QuotationStatus to, String reason) {
        QuotationStatusHistory history = new QuotationStatusHistory();
        history.setQuotation(quotation);
        history.setFromStatus(from);
        history.setToStatus(to);
        history.setReason(truncate(reason, 500));
        history.setChangedByName("Hệ thống");
        history.setChangedAt(Instant.now());
        historyRepository.save(history);
    }

    private Specification<Quotation> searchSpec(String keyword, QuotationStatus status, UUID customerId,
                                                LocalDate fromDate, LocalDate toDate) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.isFalse(root.get("isDeleted")));
            if (!isBlank(keyword)) {
                // Escape %, _ (ký tự escape là !): người dùng gõ ký tự này thì tìm đúng ký tự đó, không khớp tất cả.
                String like = "%" + escapeLike(keyword.trim().toLowerCase(Locale.ROOT)) + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("quotationCode")), like, '!'),
                        cb.like(cb.lower(root.get("customerNameSnapshot")), like, '!'),
                        cb.like(cb.lower(root.get("customerPhoneSnapshot")), like, '!')
                ));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (customerId != null) {
                predicates.add(cb.equal(root.get("customerId"), customerId));
            }
            if (fromDate != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"),
                        fromDate.atStartOfDay(BUSINESS_ZONE).toInstant()));
            }
            if (toDate != null) {
                predicates.add(cb.lessThan(root.get("createdAt"),
                        toDate.plusDays(1).atStartOfDay(BUSINESS_ZONE).toInstant()));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private QuotationSummaryResponse toSummary(Quotation quotation) {
        return new QuotationSummaryResponse(
                quotation.getId(),
                quotation.getQuotationCode(),
                quotation.getStatus(),
                quotation.getCustomerNameSnapshot(),
                quotation.getCustomerPhoneSnapshot(),
                quotation.isUrgent(),
                quotation.getTotalAmount(),
                quotation.getExpectedDeliveryDate(),
                quotation.getValidUntil(),
                quotation.getOrderId(),
                quotation.getCreatedAt()
        );
    }

    private QuotationResponse toResponse(Quotation quotation) {
        List<QuotationItemResponse> items = quotation.getItems().stream()
                .map(item -> new QuotationItemResponse(
                        item.getId(),
                        item.getLineNo(),
                        item.getProductVariantId(),
                        item.getSkuSnapshot(),
                        item.getProductNameSnapshot(),
                        item.getVariantNameSnapshot(),
                        item.getQuantity(),
                        item.getProductPrice(),
                        item.getFinalUnitPrice(),
                        item.getLineAmount(),
                        item.getShortQuantity(),
                        item.getFinalUnitPrice().compareTo(item.getProductPrice()) != 0
                ))
                .toList();
        List<QuotationHistoryResponse> histories = quotation.getId() == null ? List.of()
                : historyRepository.findByQuotationIdAndIsDeletedFalseOrderByChangedAtAsc(quotation.getId()).stream()
                .map(history -> new QuotationHistoryResponse(
                        history.getFromStatus(),
                        history.getToStatus(),
                        history.getReason(),
                        history.getChangedByName(),
                        history.getChangedAt()
                ))
                .toList();
        return new QuotationResponse(
                quotation.getId(),
                quotation.getQuotationCode(),
                quotation.getStatus(),
                quotation.getBranchId(),
                quotation.getCustomerId(),
                quotation.getCustomerNameSnapshot(),
                quotation.getCustomerPhoneSnapshot(),
                quotation.getRecipientName(),
                quotation.getRecipientPhone(),
                quotation.getShippingAddress(),
                quotation.isUrgent(),
                quotation.getNote(),
                quotation.getTotalAmount(),
                quotation.getExpectedDeliveryDate(),
                quotation.getValidUntil(),
                quotation.getPricedAt(),
                quotation.getSentAt(),
                quotation.getOrderId(),
                quotation.getOrderId() == null ? null : orderRepository.findById(quotation.getOrderId())
                        .map(Order::getOrderCode).orElse(null),
                quotation.getRejectReason(),
                quotation.getCancelReason(),
                quotation.getCreatedAt(),
                items,
                histories
        );
    }

    private String generateCode() {
        String code;
        do {
            code = "BG" + LocalDateTime.now(BUSINESS_ZONE).format(CODE_FORMAT);
        } while (quotationRepository.existsByQuotationCode(code));
        return code;
    }

    private String displayName(QuotationItem item) {
        String product = item.getProductNameSnapshot();
        String variant = item.getVariantNameSnapshot();
        if (isBlank(variant)) {
            return firstNonBlank(product, item.getSkuSnapshot());
        }
        // Tên biến thể thường đã chứa tên sản phẩm ("Trà X 1 Gói"): không ghép lại để khỏi lặp.
        if (isBlank(product) || variant.toLowerCase(Locale.ROOT).startsWith(product.toLowerCase(Locale.ROOT))) {
            return variant;
        }
        return product + " - " + variant;
    }

    private static String statusLabel(QuotationStatus status) {
        return switch (status) {
            case DRAFT -> "Nháp";
            case PRICED -> "Đã chốt giá";
            case SENT -> "Đã gửi khách";
            case CONVERTED -> "Đã tạo đơn";
            case REJECTED -> "Khách từ chối";
            case EXPIRED -> "Hết hạn";
            case CANCELLED -> "Đã huỷ";
        };
    }

    private static LocalDate today() {
        return LocalDate.now(BUSINESS_ZONE);
    }

    /** 12345000.00 → "12.345.000 ₫" (lịch sử báo giá hiển thị nguyên văn cho người dùng). */
    private static String formatMoney(BigDecimal amount) {
        BigDecimal value = amount == null ? BigDecimal.ZERO : amount.setScale(0, RoundingMode.HALF_UP);
        return String.format(Locale.ROOT, "%,d", value.longValueExact()).replace(',', '.') + " ₫";
    }

    /**
     * Lỗi gọi service khác: CommonFeignErrorDecoder ném FeignClientException (không phải FeignException), còn
     * circuit breaker / bulkhead ném lỗi riêng, nên các chỗ gọi bắt RuntimeException và chỉ tách riêng 404.
     */
    private static boolean isRemoteNotFound(RuntimeException ex) {
        return ex instanceof FeignException.NotFound
                || (ex instanceof FeignClientException clientError && clientError.getStatus() == 404);
    }

    private static String escapeLike(String value) {
        // Dùng ! làm ký tự escape: MySQL coi dấu gạch chéo ngược trong chuỗi SQL là escape của chính chuỗi.
        return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    private static String formatDate(LocalDate date) {
        return date == null ? "chưa có" : date.format(DATE_TEXT);
    }

    private static UUID currentUserId() {
        try {
            String id = SecurityUtils.currentUserId();
            return isBlank(id) ? null : UUID.fromString(id);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static String currentUserName() {
        try {
            return SecurityUtils.currentUsername();
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static BigDecimal scale(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String trimToNull(String value) {
        return isBlank(value) ? null : value.trim();
    }

    private static String firstNonBlank(String primary, String fallback) {
        return isBlank(primary) ? trimToNull(fallback) : primary.trim();
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
