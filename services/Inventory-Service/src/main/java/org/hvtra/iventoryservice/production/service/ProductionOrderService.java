package org.hvtra.iventoryservice.production.service;

import org.hvtra.iventoryservice.domain.enums.ProductionOrderStatus;
import org.hvtra.iventoryservice.production.dto.request.CancelProductionOrderRequest;
import org.hvtra.iventoryservice.production.dto.request.CreateProductionOrderRequest;
import org.hvtra.iventoryservice.production.dto.response.ProductionMaterialCheckResponse;
import org.hvtra.iventoryservice.production.dto.response.ProductionOrderResponse;
import org.hvtra.iventoryservice.shared.pagination.PageResponse;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface ProductionOrderService {
    Map<ProductionOrderStatus, Long> getStatusCounts();

    PageResponse<ProductionOrderResponse> findAll(
            ProductionOrderStatus status, UUID productVariantId, String search, Pageable pageable);

    ProductionOrderResponse findById(UUID id);

    ProductionOrderResponse create(CreateProductionOrderRequest request);

    /**
     * Lệnh sản xuất nháp cho đơn chờ hàng khi nguyên liệu chưa đủ: không kiểm tra tồn nguyên liệu lúc tạo,
     * kho duyệt sau khi nhập nguyên liệu về.
     */
    ProductionOrderResponse createDraft(CreateProductionOrderRequest request);
    List<ProductionMaterialCheckResponse> checkOrderMaterials(UUID id);
    List<ProductionMaterialCheckResponse> checkMaterials(CreateProductionOrderRequest request);

    ProductionOrderResponse submit(UUID id);

    /**
     * Khóa (giữ chỗ FEFO) nguyên liệu cho lệnh sản xuất của đơn chờ hàng ngay khi tồn đủ ("mua trước trừ sau
     * phải khóa"). Chỉ áp dụng cho lệnh có sourceOrderId ở DRAFT/PENDING_APPROVAL, không đổi trạng thái lệnh.
     * Idempotent: dòng đã có lô RESERVED được bỏ qua. Tất cả hoặc không: thiếu bất kỳ dòng nào thì không giữ
     * dòng nào và trả về false (không ném lỗi).
     *
     * @return true nếu sau lời gọi mọi dòng nguyên liệu của lệnh đều đang được giữ chỗ.
     */
    boolean reserveMaterialsForSourceOrder(UUID productionOrderId);

    ProductionOrderResponse approve(UUID id);

    ProductionOrderResponse reject(UUID id);

    ProductionOrderResponse cancel(UUID id, CancelProductionOrderRequest request);

    void delete(UUID id);
}
