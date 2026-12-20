package org.hvtra.iventoryservice.reservation.service;

import java.time.Instant;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.production.ProductionOrder;
import org.hvtra.iventoryservice.reservation.dto.request.ApplyInventoryReservationRequest;
import org.hvtra.iventoryservice.reservation.dto.request.ConfirmInventoryReservationOrderRequest;
import org.hvtra.iventoryservice.reservation.dto.request.ExtendMaterialReservationRequest;
import org.hvtra.iventoryservice.reservation.dto.request.ReleaseInventoryReservationItemRequest;
import org.hvtra.iventoryservice.reservation.dto.request.ReleaseInventoryReservationOrderRequest;
import org.hvtra.iventoryservice.reservation.dto.request.ReserveMaterialOrderRequest;
import org.hvtra.iventoryservice.reservation.dto.response.InventoryReservationResponse;
import org.hvtra.iventoryservice.domain.enums.InventoryReferenceType;
import org.hvtra.iventoryservice.domain.enums.InventoryTransactionType;
import org.hvtra.iventoryservice.domain.entity.InventoryBalance;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public interface InventoryReservationService {
    InventoryReservationResponse apply(ApplyInventoryReservationRequest request);
    InventoryReservationResponse releaseItem(ReleaseInventoryReservationItemRequest request);
    List<InventoryReservationResponse> releaseOrder(ReleaseInventoryReservationOrderRequest request);
    List<InventoryReservationResponse> confirmOrder(ConfirmInventoryReservationOrderRequest request);
    List<InventoryReservationResponse> reserveMaterials(ReserveMaterialOrderRequest request);

    List<InventoryReservationResponse> reserveCustomBundleMaterials(ReserveMaterialOrderRequest request);
    List<InventoryReservationResponse> consumeMaterials(ReleaseInventoryReservationOrderRequest request);

    /**
     * Trừ nguyên liệu đã giữ chỗ theo khóa {@code reservationKey} và ghi giao dịch theo loại/chứng từ do nơi gọi
     * chỉ định (vd đóng trà theo yêu cầu: CUSTOM_BUNDLE_ISSUE) thay vì SALE_OUT theo đơn.
     */
    List<InventoryReservationResponse> consumeMaterials(UUID reservationKey, InventoryTransactionType type,
            InventoryReferenceType referenceType, String referenceId, String transactionCode);
    List<InventoryReservationResponse> releaseMaterials(ReleaseInventoryReservationOrderRequest request);

    /** Called once per newly posted RESTOCK line under the product and inspection locks. */
    void releaseRestockedMaterials(UUID orderId, UUID variantId, BigDecimal previouslyRestocked, BigDecimal quantity);

    /**
     * Trả lại nguyên liệu đã giữ chỗ khi bán (để sản xuất bù) cho lệnh sản xuất dùng: giải phóng các giữ chỗ
     * cũ nhất của mặt hàng cho tới khi đủ {@code quantity}. Trả về tổng số lượng đã giải phóng.
     */
    java.math.BigDecimal releasePlannedMaterials(java.util.UUID productVariantId, java.util.UUID inventoryItemId,
            java.math.BigDecimal quantity);
    /**
     * Giữ thành phẩm vừa sản xuất cho đơn chờ hàng ngay trên lô/vị trí vừa nhập, để khách khác không mua mất.
     * Gọi lại cho cùng đơn và lô thì bỏ qua. Phần giữ được nhả khi giao hàng (SaleFulfillmentServiceImpl).
     */
    void reserveBackorderOutput(UUID orderId, UUID productVariantId, InventoryBalance balance, BigDecimal quantity);

    /** Move reserved batch allocations away from a batch before a stock decrease. */
    BigDecimal relocateReservedFromBatch(UUID batchId, UUID locationId, BigDecimal quantity);

    /**
     * Giữ thành phẩm cho hóa đơn nháp POS tại một vị trí, tối đa {@code targetQuantity} nhưng không vượt
     * phần còn khả dụng ở vị trí đó (giữ được bao nhiêu thì giữ). Giảm mục tiêu thì nhả bớt.
     */
    InventoryReservationResponse holdUpTo(UUID orderId, UUID productVariantId, InventoryLocation location,
                                          BigDecimal targetQuantity, Instant expiresAt);

    /**
     * Khóa hàng cho đơn chờ hàng (mua trước, giao sau): giữ không thời hạn phần thành phẩm đang khả dụng
     * (onHand − reserved − blocked) ở mọi vị trí bán được của chi nhánh (kho và các kệ trực thuộc), theo FEFO,
     * tới đủ {@code targetQuantity}. Phần đơn đã giữ trước đó (giữ của hóa đơn nháp, thành phẩm sản xuất cho
     * đơn) được tính vào và chuyển thành không thời hạn. Gọi lại chỉ bù cho đủ, không bao giờ giữ vượt mục tiêu
     * và không nhả phần đã giữ.
     *
     * @return tổng số lượng đang giữ cho đơn của mặt hàng này sau khi gọi
     */
    BigDecimal holdForBackorder(UUID orderId, UUID productVariantId, UUID branchId, BigDecimal targetQuantity);

    /**
     * Gia hạn giữ chỗ nguyên liệu RESERVED của các khóa giữ chỗ tới {@code expiresAt}. Chỉ kéo dài, không rút
     * ngắn hạn đang có.
     *
     * @return số dòng giữ chỗ đã gia hạn
     */
    int extendMaterials(ExtendMaterialReservationRequest request);

    int expireReservations();
    List<InventoryReservationResponse> getExpiringReservations(int withinMinutes);

    void syncProductionMaterialPending(ProductionOrder order);

    void releaseProductionMaterialPending(ProductionOrder order);

    void reservePendingSaleMaterial(UUID locationId, UUID inventoryItemId);
}
