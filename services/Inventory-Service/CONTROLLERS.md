# Inventory-Service · Thư mục và API

**26 controller · 173 cặp phương thức và đường dẫn HTTP.** [Xem Catalog-Service](../Catalog-Service/CONTROLLERS.md)

## Tra nhanh theo nghiệp vụ

| Cần tìm | Bắt đầu ở đâu |
|---|---|
| Nhập nguyên liệu | [Phiếu nhập](#goodsreceipt-controller) cung cấp mẫu Excel và quản lý nhận hàng, QC. [Nhập Excel](#importing-controller) quản lý các đợt nhập. |
| Gợi ý đặt hàng | `GET /api/inventory/goods-receipts/pending-materials` tính nhu cầu chưa đáp ứng theo kho. `GET /api/inventory/replenishment-suggestions` gợi ý theo chính sách ngưỡng tồn. |
| Kiểm tra số lượng | [Số dư](#stock-controller) cho biết hiện còn bao nhiêu. [Giao dịch](#transaction-controller) giải thích biến động. [Giữ hàng](#reservation-controller) quản lý phần đã dành cho đơn. |
| Đơn chờ sản xuất | [Khả năng đáp ứng](#availability-controller) chuẩn bị đơn chờ hàng. [Sản xuất](#production-controller) quản lý LSX và kiểm tra nguyên liệu. |
| Châm kệ và cảnh báo | [Châm kệ](#replenishment-controller) quản lý phiếu. [Cảnh báo](#replenishmentalert-controller) quản lý ngưỡng, đề xuất và trạng thái cảnh báo. |

<a id="index"></a>

## Danh sách thư mục có controller

Đường dẫn thư mục tính từ [`src/main/java/org/hvtra/iventoryservice`](src/main/java/org/hvtra/iventoryservice). Bấm tên thư mục để xem các API. Bấm tên controller hoặc hàm để mở mã nguồn.

| Thư mục | Controller | Mục đích |
|---|---|---|
| [`availability/controller`](#availability-controller) | [AvailabilityController](src/main/java/org/hvtra/iventoryservice/availability/controller/AvailabilityController.java) | Ước tính khả năng đáp ứng đơn hàng từ hàng có sẵn và nguyên liệu. Chuẩn bị đơn chờ hàng, tìm hoặc tạo lệnh sản xuất khi cần. |
| [`bundle/controller`](#bundle-controller) | [CustomBundleController](src/main/java/org/hvtra/iventoryservice/bundle/controller/CustomBundleController.java) | Kiểm tra nguyên liệu để đóng trà theo yêu cầu, xem phiếu đóng gói, kiểm tra lại và xác nhận đóng gói. |
| [`bundle/controller`](#bundle-controller) | [InternalCustomBundleController](src/main/java/org/hvtra/iventoryservice/bundle/controller/InternalCustomBundleController.java) | Cho phép service khác tạo, tìm hoặc hủy phiếu đóng gói theo đơn và xử lý đóng gói tại quầy. |
| [`counting/controller`](#counting-controller) | [InventoryAdjustmentController](src/main/java/org/hvtra/iventoryservice/counting/controller/InventoryAdjustmentController.java) | Tra cứu phiếu điều chỉnh để đối chiếu số lượng chênh lệch sau kiểm kê. |
| [`counting/controller`](#counting-controller) | [InventoryTakeController](src/main/java/org/hvtra/iventoryservice/counting/controller/InventoryTakeController.java) | Lập phiếu kiểm kê, bắt đầu đếm, ghi kết quả, kết thúc và duyệt hoặc yêu cầu kiểm đếm lại. |
| [`customerreturn/controller`](#customerreturn-controller) | [CustomerReturnInspectionController](src/main/java/org/hvtra/iventoryservice/customerreturn/controller/CustomerReturnInspectionController.java) | Ghi nhận và ghi sổ kết quả kiểm tra chất lượng (QC) hàng khách trả. Tổng hợp kết quả và tra cứu trạng thái xử lý tồn. |
| [`dashboard/controller`](#dashboard-controller) | [InventoryDashboardController](src/main/java/org/hvtra/iventoryservice/dashboard/controller/InventoryDashboardController.java) | Tổng hợp số liệu kho theo vị trí, mã hàng, chất lượng và hạn sử dụng cho bảng điều khiển. |
| [`disposal/controller`](#disposal-controller) | [DisposalRequestController](src/main/java/org/hvtra/iventoryservice/disposal/controller/DisposalRequestController.java) | Tra cứu yêu cầu tiêu hủy, lập yêu cầu từ hàng trả bị hỏng và duyệt tiêu hủy. |
| [`goodsreceipt/controller`](#goodsreceipt-controller) | [GoodsReceiptController](src/main/java/org/hvtra/iventoryservice/goodsreceipt/controller/GoodsReceiptController.java) | Quản lý phiếu nhập từ nhà cung cấp, từ lập phiếu đến duyệt, nhận hàng, QC và ghi sổ. Tải mẫu Excel, tính gợi ý nhập nguyên liệu còn thiếu và xuất danh sách phiếu. |
| [`importing/controller`](#importing-controller) | [ImportBatchController](src/main/java/org/hvtra/iventoryservice/importing/controller/ImportBatchController.java) | Xem trước file nhập vào kho, lưu nháp, chỉnh từng dòng, gửi duyệt và xử lý cả đợt nhập. |
| [`item/controller`](#item-controller) | [InternalInventoryItemController](src/main/java/org/hvtra/iventoryservice/item/controller/InternalInventoryItemController.java) | Tạo mặt hàng kho hoặc cập nhật theo loại và ID đối tượng tham chiếu từ Catalog. |
| [`item/controller`](#item-controller) | [InventoryItemController](src/main/java/org/hvtra/iventoryservice/item/controller/InventoryItemController.java) | Quản lý mặt hàng kho, tra cứu nguyên liệu theo nhà cung cấp, xem số dư từng mặt hàng và cập nhật trạng thái. Đối chiếu và đồng bộ mặt hàng với Catalog theo từng mục hoặc hàng loạt. |
| [`location/controller`](#location-controller) | [InventoryLocationController](src/main/java/org/hvtra/iventoryservice/location/controller/InventoryLocationController.java) | Quản lý vị trí lưu trữ, tra cứu kho mặc định và cập nhật trạng thái vị trí. |
| [`location/controller`](#location-controller) | [StoreShelfController](src/main/java/org/hvtra/iventoryservice/location/controller/StoreShelfController.java) | Tra cứu, tạo, sửa, bật tắt và xóa kệ tại cửa hàng. |
| [`transaction/controller`](#transaction-controller) | [InventoryTransactionController](src/main/java/org/hvtra/iventoryservice/transaction/controller/InventoryTransactionController.java) | Tra cứu lịch sử biến động tồn, ghi nhận nhập kho và điều chỉnh. Tại cửa hàng còn hỗ trợ xuất và chuyển hàng. |
| [`production/controller`](#production-controller) | [ProductionOrderController](src/main/java/org/hvtra/iventoryservice/production/controller/ProductionOrderController.java) | Tạo và tra cứu lệnh sản xuất (LSX), kiểm tra nguyên liệu trước hoặc sau khi lưu, gửi duyệt, duyệt, từ chối hoặc hủy lệnh. |
| [`replenishment/controller`](#replenishment-controller) | [ShelfReplenishmentController](src/main/java/org/hvtra/iventoryservice/replenishment/controller/ShelfReplenishmentController.java) | Quản lý phiếu châm hàng từ kho lên kệ, kiểm tra tồn, gửi duyệt, xem xét lại và hủy phiếu. |
| [`replenishmentAlert/controller`](#replenishmentalert-controller) | [InternalReplenishmentAlertController](src/main/java/org/hvtra/iventoryservice/replenishmentAlert/controller/InternalReplenishmentAlertController.java) | Tiếp nhận yêu cầu nội bộ để tạo cảnh báo cần sản xuất nếu chưa có cảnh báo tương ứng. |
| [`replenishmentAlert/controller`](#replenishmentalert-controller) | [ReplenishmentAlertController](src/main/java/org/hvtra/iventoryservice/replenishmentAlert/controller/ReplenishmentAlertController.java) | Liệt kê, tổng hợp và cập nhật trạng thái từng cảnh báo tồn kho. Tính lượng đề xuất nhập kho, châm kệ hoặc sản xuất theo ngưỡng tồn. |
| [`replenishmentAlert/controller`](#replenishmentalert-controller) | [ReplenishmentPolicyController](src/main/java/org/hvtra/iventoryservice/replenishmentAlert/controller/ReplenishmentPolicyController.java) | Quản lý ngưỡng tồn kho và kệ theo mặt hàng, xem bảng cấu hình và giám sát, lưu hàng loạt và bật tắt chính sách. |
| [`report/controller`](#report-controller) | [InventoryReportController](src/main/java/org/hvtra/iventoryservice/report/controller/InventoryReportController.java) | Báo cáo giá trị và vòng quay tồn kho, hao hụt sản xuất, tiêu hủy, hàng đang chuyển, tuổi tồn và lô sắp hết hạn. |
| [`reservation/controller`](#reservation-controller) | [InventoryReservationController](src/main/java/org/hvtra/iventoryservice/reservation/controller/InventoryReservationController.java) | Giữ hàng cho đơn nháp hoặc đơn bán, giải phóng và xác nhận phần đã giữ. Hỗ trợ giữ, sử dụng, gia hạn và giải phóng nguyên liệu theo đơn. |
| [`sale/controller`](#sale-controller) | [InternalSaleFulfillmentController](src/main/java/org/hvtra/iventoryservice/sale/controller/InternalSaleFulfillmentController.java) | Tiếp nhận yêu cầu thực hiện đơn bán, xử lý xuất hàng và giữ nguyên liệu phục vụ sản xuất bù. |
| [`stock/controller`](#stock-controller) | [InternalInventoryBalanceController](src/main/java/org/hvtra/iventoryservice/stock/controller/InternalInventoryBalanceController.java) | Trả tồn kho theo danh sách sản phẩm hoặc biến thể và kiểm tra còn tồn dương hay không. |
| [`stock/controller`](#stock-controller) | [InventoryBalanceController](src/main/java/org/hvtra/iventoryservice/stock/controller/InventoryBalanceController.java) | Tra cứu số dư, xem từng bản ghi, lọc tồn tại cửa hàng và tìm hàng trong kho cho màn hình bán hàng (POS). |
| [`warehouse/controller`](#warehouse-controller) | [WarehouseInventoryController](src/main/java/org/hvtra/iventoryservice/warehouse/controller/WarehouseInventoryController.java) | Xem tồn kho tổng theo mặt hàng, số lượng tại từng vị trí và danh sách lô theo mặt hàng tại vị trí đã chọn. |

## Các thư mục hỗ trợ

| Thư mục | Trách nhiệm |
|---|---|
| [`batch`](src/main/java/org/hvtra/iventoryservice/batch) | Tra cứu lô theo mặt hàng và vị trí cho màn Tồn kho tổng. |
| [`config`](src/main/java/org/hvtra/iventoryservice/config) | Cấu hình Spring và các thành phần hạ tầng. |
| [`document`](src/main/java/org/hvtra/iventoryservice/document) | Truy vấn chứng từ, dòng chứng từ và phân bổ theo lô. |
| [`domain`](src/main/java/org/hvtra/iventoryservice/domain) | Thực thể, trạng thái và quy tắc dữ liệu kho. |
| [`integration`](src/main/java/org/hvtra/iventoryservice/integration) | Kết nối service khác và tiếp nhận sự kiện bên ngoài. |
| [`outbox`](src/main/java/org/hvtra/iventoryservice/outbox) | Ghi và chuyển sự kiện nghiệp vụ sang Kafka. |
| [`shared`](src/main/java/org/hvtra/iventoryservice/shared) | Xử lý lỗi, phân trang, bảo mật, tác vụ bất đồng bộ và định dạng số lượng. |

## Chi tiết API theo thư mục

Các đường dẫn lấy từ annotation Spring, chưa thêm địa chỉ máy chủ hoặc tiền tố của gateway. Thay `{id}` và các biến trong ngoặc nhọn bằng giá trị thực. Các đường dẫn chứa `/internal/` phục vụ tích hợp nội bộ. Danh sách không mô tả quyền truy cập hay toàn bộ tham số đầu vào.

<a id="availability-controller"></a>

### `availability/controller`

#### AvailabilityController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| POST | `/api/inventory/availability/estimate` | [`estimate`](src/main/java/org/hvtra/iventoryservice/availability/controller/AvailabilityController.java#L25) |
| POST | `/internal/inventory/availability/estimate` | [`estimate`](src/main/java/org/hvtra/iventoryservice/availability/controller/AvailabilityController.java#L25) |
| POST | `/internal/inventory/availability/backorders/prepare` | [`prepare`](src/main/java/org/hvtra/iventoryservice/availability/controller/AvailabilityController.java#L31) |

[Về danh sách thư mục](#index)

<a id="bundle-controller"></a>

### `bundle/controller`

#### CustomBundleController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| POST | `/api/inventory/custom-bundles/availability` | [`availability`](src/main/java/org/hvtra/iventoryservice/bundle/controller/CustomBundleController.java#L42) |
| GET | `/api/inventory/custom-bundles/packings` | [`findAll`](src/main/java/org/hvtra/iventoryservice/bundle/controller/CustomBundleController.java#L47) |
| GET | `/api/inventory/custom-bundles/packings/{id}` | [`findById`](src/main/java/org/hvtra/iventoryservice/bundle/controller/CustomBundleController.java#L57) |
| POST | `/api/inventory/custom-bundles/packings/{id}/recheck` | [`recheck`](src/main/java/org/hvtra/iventoryservice/bundle/controller/CustomBundleController.java#L63) |
| POST | `/api/inventory/custom-bundles/packings/{id}/confirm` | [`confirm`](src/main/java/org/hvtra/iventoryservice/bundle/controller/CustomBundleController.java#L69) |

#### InternalCustomBundleController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| POST | `/internal/inventory/custom-bundles/availability` | [`availability`](src/main/java/org/hvtra/iventoryservice/bundle/controller/InternalCustomBundleController.java#L37) |
| POST | `/internal/inventory/custom-bundles/packings` | [`create`](src/main/java/org/hvtra/iventoryservice/bundle/controller/InternalCustomBundleController.java#L42) |
| GET | `/internal/inventory/custom-bundles/packings/by-order/{orderId}` | [`findByOrder`](src/main/java/org/hvtra/iventoryservice/bundle/controller/InternalCustomBundleController.java#L47) |
| POST | `/internal/inventory/custom-bundles/packings/cancel-by-order` | [`cancelByOrder`](src/main/java/org/hvtra/iventoryservice/bundle/controller/InternalCustomBundleController.java#L52) |
| POST | `/internal/inventory/custom-bundles/packings/pack-at-counter` | [`packAtCounter`](src/main/java/org/hvtra/iventoryservice/bundle/controller/InternalCustomBundleController.java#L57) |

[Về danh sách thư mục](#index)

<a id="counting-controller"></a>

### `counting/controller`

#### InventoryAdjustmentController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/inventory/adjustments` | [`findAll`](src/main/java/org/hvtra/iventoryservice/counting/controller/InventoryAdjustmentController.java#L24) |
| GET | `/api/inventory/adjustments/{id}` | [`findById`](src/main/java/org/hvtra/iventoryservice/counting/controller/InventoryAdjustmentController.java#L33) |

#### InventoryTakeController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/inventory/inventorytakes` | [`findAll`](src/main/java/org/hvtra/iventoryservice/counting/controller/InventoryTakeController.java#L33) |
| GET | `/api/inventory/inventorytakes/{id}` | [`findById`](src/main/java/org/hvtra/iventoryservice/counting/controller/InventoryTakeController.java#L44) |
| POST | `/api/inventory/inventorytakes` | [`create`](src/main/java/org/hvtra/iventoryservice/counting/controller/InventoryTakeController.java#L50) |
| POST | `/api/inventory/inventorytakes/{id}/start` | [`start`](src/main/java/org/hvtra/iventoryservice/counting/controller/InventoryTakeController.java#L57) |
| PUT | `/api/inventory/inventorytakes/{id}/counts` | [`updateCounts`](src/main/java/org/hvtra/iventoryservice/counting/controller/InventoryTakeController.java#L63) |
| POST | `/api/inventory/inventorytakes/{id}/finish` | [`finish`](src/main/java/org/hvtra/iventoryservice/counting/controller/InventoryTakeController.java#L71) |
| POST | `/api/inventory/inventorytakes/{id}/approve` | [`approve`](src/main/java/org/hvtra/iventoryservice/counting/controller/InventoryTakeController.java#L77) |
| POST | `/api/inventory/inventorytakes/{id}/return` | [`returnForRecount`](src/main/java/org/hvtra/iventoryservice/counting/controller/InventoryTakeController.java#L85) |
| POST | `/api/inventory/inventorytakes/{id}/cancel` | [`cancel`](src/main/java/org/hvtra/iventoryservice/counting/controller/InventoryTakeController.java#L93) |

[Về danh sách thư mục](#index)

<a id="customerreturn-controller"></a>

### `customerreturn/controller`

#### CustomerReturnInspectionController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| POST | `/api/inventory/customer-returns/{returnId}/inspections` | [`createInspection`](src/main/java/org/hvtra/iventoryservice/customerreturn/controller/CustomerReturnInspectionController.java#L49) |
| POST | `/api/inventory/customer-return-inspections/{inspectionId}/post` | [`postInspection`](src/main/java/org/hvtra/iventoryservice/customerreturn/controller/CustomerReturnInspectionController.java#L58) |
| GET | `/api/inventory/customer-return-inspections/{inspectionId}` | [`getInspection`](src/main/java/org/hvtra/iventoryservice/customerreturn/controller/CustomerReturnInspectionController.java#L67) |
| GET | `/api/inventory/customer-return-inspections` | [`listInspections`](src/main/java/org/hvtra/iventoryservice/customerreturn/controller/CustomerReturnInspectionController.java#L73) |
| GET | `/api/inventory/customer-returns/{returnId}/qc-summary` | [`getQcSummary`](src/main/java/org/hvtra/iventoryservice/customerreturn/controller/CustomerReturnInspectionController.java#L87) |
| POST | `/api/inventory/customer-returns/qc-summaries` | [`getQcSummaries`](src/main/java/org/hvtra/iventoryservice/customerreturn/controller/CustomerReturnInspectionController.java#L93) |
| POST | `/api/inventory/customer-returns/qc-disposition-report` | [`getQcDispositionReport`](src/main/java/org/hvtra/iventoryservice/customerreturn/controller/CustomerReturnInspectionController.java#L101) |
| GET | `/api/inventory/internal/return-dispositions/{commandId}/status` | [`getDispositionStatus`](src/main/java/org/hvtra/iventoryservice/customerreturn/controller/CustomerReturnInspectionController.java#L109) |

[Về danh sách thư mục](#index)

<a id="dashboard-controller"></a>

### `dashboard/controller`

#### InventoryDashboardController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/inventory/dashboards/overview` | [`getOverviewSummary`](src/main/java/org/hvtra/iventoryservice/dashboard/controller/InventoryDashboardController.java#L34) |
| GET | `/api/inventory/dashboards/location-breakdown` | [`getLocationBreakdown`](src/main/java/org/hvtra/iventoryservice/dashboard/controller/InventoryDashboardController.java#L44) |
| GET | `/api/inventory/dashboards/top-skus` | [`getTopSkus`](src/main/java/org/hvtra/iventoryservice/dashboard/controller/InventoryDashboardController.java#L52) |
| GET | `/api/inventory/dashboards/expiry-quality` | [`getExpiryQualitySummary`](src/main/java/org/hvtra/iventoryservice/dashboard/controller/InventoryDashboardController.java#L62) |
| GET | `/api/inventory/dashboards/expiring-batches` | [`getExpiringBatches`](src/main/java/org/hvtra/iventoryservice/dashboard/controller/InventoryDashboardController.java#L71) |

[Về danh sách thư mục](#index)

<a id="disposal-controller"></a>

### `disposal/controller`

#### DisposalRequestController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/inventory/disposal-requests` | [`listRequests`](src/main/java/org/hvtra/iventoryservice/disposal/controller/DisposalRequestController.java#L33) |
| GET | `/api/inventory/disposal-requests/status-counts` | [`getStatusCounts`](src/main/java/org/hvtra/iventoryservice/disposal/controller/DisposalRequestController.java#L47) |
| GET | `/api/inventory/disposal-requests/{requestId}` | [`getRequest`](src/main/java/org/hvtra/iventoryservice/disposal/controller/DisposalRequestController.java#L58) |
| POST | `/api/inventory/disposal-requests/customer-return-damaged` | [`createDamagedReturnRequest`](src/main/java/org/hvtra/iventoryservice/disposal/controller/DisposalRequestController.java#L63) |
| POST | `/api/inventory/disposal-requests/{requestId}/approve` | [`approveRequest`](src/main/java/org/hvtra/iventoryservice/disposal/controller/DisposalRequestController.java#L70) |

[Về danh sách thư mục](#index)

<a id="goodsreceipt-controller"></a>

### `goodsreceipt/controller`

#### GoodsReceiptController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/inventory/goods-receipts` | [`findAll`](src/main/java/org/hvtra/iventoryservice/goodsreceipt/controller/GoodsReceiptController.java#L43) |
| GET | `/api/inventory/goods-receipts/export` | [`export`](src/main/java/org/hvtra/iventoryservice/goodsreceipt/controller/GoodsReceiptController.java#L57) |
| GET | `/api/inventory/goods-receipts/import/template` | [`downloadTemplate`](src/main/java/org/hvtra/iventoryservice/goodsreceipt/controller/GoodsReceiptController.java#L69) |
| GET | `/api/inventory/goods-receipts/summary-counts` | [`getSummaryCounts`](src/main/java/org/hvtra/iventoryservice/goodsreceipt/controller/GoodsReceiptController.java#L79) |
| GET | `/api/inventory/goods-receipts/pending-materials` | [`findPendingMaterials`](src/main/java/org/hvtra/iventoryservice/goodsreceipt/controller/GoodsReceiptController.java#L84) |
| GET | `/api/inventory/goods-receipts/{id}` | [`findById`](src/main/java/org/hvtra/iventoryservice/goodsreceipt/controller/GoodsReceiptController.java#L92) |
| POST | `/api/inventory/goods-receipts` | [`create`](src/main/java/org/hvtra/iventoryservice/goodsreceipt/controller/GoodsReceiptController.java#L98) |
| PUT | `/api/inventory/goods-receipts/{id}` | [`update`](src/main/java/org/hvtra/iventoryservice/goodsreceipt/controller/GoodsReceiptController.java#L106) |
| POST | `/api/inventory/goods-receipts/{id}/submit` | [`submit`](src/main/java/org/hvtra/iventoryservice/goodsreceipt/controller/GoodsReceiptController.java#L115) |
| POST | `/api/inventory/goods-receipts/{id}/approve` | [`approve`](src/main/java/org/hvtra/iventoryservice/goodsreceipt/controller/GoodsReceiptController.java#L121) |
| POST | `/api/inventory/goods-receipts/{id}/reject` | [`reject`](src/main/java/org/hvtra/iventoryservice/goodsreceipt/controller/GoodsReceiptController.java#L130) |
| POST | `/api/inventory/goods-receipts/{id}/start-receiving` | [`startReceiving`](src/main/java/org/hvtra/iventoryservice/goodsreceipt/controller/GoodsReceiptController.java#L139) |
| POST | `/api/inventory/goods-receipts/{id}/qc` | [`completeInspection`](src/main/java/org/hvtra/iventoryservice/goodsreceipt/controller/GoodsReceiptController.java#L145) |
| POST | `/api/inventory/goods-receipts/{id}/post` | [`post`](src/main/java/org/hvtra/iventoryservice/goodsreceipt/controller/GoodsReceiptController.java#L154) |
| POST | `/api/inventory/goods-receipts/{id}/cancel` | [`cancel`](src/main/java/org/hvtra/iventoryservice/goodsreceipt/controller/GoodsReceiptController.java#L163) |
| DELETE | `/api/inventory/goods-receipts/{id}` | [`delete`](src/main/java/org/hvtra/iventoryservice/goodsreceipt/controller/GoodsReceiptController.java#L172) |

[Về danh sách thư mục](#index)

<a id="importing-controller"></a>

### `importing/controller`

#### ImportBatchController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| POST | `/api/inventory/import-batches/preview` | [`preview`](src/main/java/org/hvtra/iventoryservice/importing/controller/ImportBatchController.java#L34) |
| POST | `/api/inventory/import-batches/draft` | [`saveDraft`](src/main/java/org/hvtra/iventoryservice/importing/controller/ImportBatchController.java#L41) |
| POST | `/api/inventory/import-batches` | [`create`](src/main/java/org/hvtra/iventoryservice/importing/controller/ImportBatchController.java#L47) |
| GET | `/api/inventory/import-batches` | [`findAll`](src/main/java/org/hvtra/iventoryservice/importing/controller/ImportBatchController.java#L55) |
| GET | `/api/inventory/import-batches/{id}` | [`findById`](src/main/java/org/hvtra/iventoryservice/importing/controller/ImportBatchController.java#L63) |
| DELETE | `/api/inventory/import-batches/{id}` | [`deleteBatch`](src/main/java/org/hvtra/iventoryservice/importing/controller/ImportBatchController.java#L68) |
| PUT | `/api/inventory/import-batches/{id}/items/{itemId}` | [`updateItem`](src/main/java/org/hvtra/iventoryservice/importing/controller/ImportBatchController.java#L74) |
| DELETE | `/api/inventory/import-batches/{id}/items/{itemId}` | [`deleteItem`](src/main/java/org/hvtra/iventoryservice/importing/controller/ImportBatchController.java#L82) |
| POST | `/api/inventory/import-batches/{id}/submit` | [`submit`](src/main/java/org/hvtra/iventoryservice/importing/controller/ImportBatchController.java#L87) |
| POST | `/api/inventory/import-batches/{id}/approve` | [`approve`](src/main/java/org/hvtra/iventoryservice/importing/controller/ImportBatchController.java#L95) |
| POST | `/api/inventory/import-batches/{id}/reject` | [`reject`](src/main/java/org/hvtra/iventoryservice/importing/controller/ImportBatchController.java#L104) |

[Về danh sách thư mục](#index)

<a id="item-controller"></a>

### `item/controller`

#### InternalInventoryItemController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| POST | `/internal/inventory/inventory-items` | [`create`](src/main/java/org/hvtra/iventoryservice/item/controller/InternalInventoryItemController.java#L28) |
| PUT | `/internal/inventory/inventory-items/by-reference/{itemType}/{referenceId}` | [`updateByReference`](src/main/java/org/hvtra/iventoryservice/item/controller/InternalInventoryItemController.java#L34) |

#### InventoryItemController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/inventory/inventory-items` | [`findAll`](src/main/java/org/hvtra/iventoryservice/item/controller/InventoryItemController.java#L45) |
| GET | `/api/inventory/inventory-items/lookup` | [`lookupIngredientsBySupplier`](src/main/java/org/hvtra/iventoryservice/item/controller/InventoryItemController.java#L56) |
| GET | `/api/inventory/inventory-items/search-lookup` | [`searchLookup`](src/main/java/org/hvtra/iventoryservice/item/controller/InventoryItemController.java#L63) |
| GET | `/api/inventory/inventory-items/{id}` | [`findById`](src/main/java/org/hvtra/iventoryservice/item/controller/InventoryItemController.java#L71) |
| GET | `/api/inventory/inventory-items/{id}/balances` | [`findBalances`](src/main/java/org/hvtra/iventoryservice/item/controller/InventoryItemController.java#L76) |
| POST | `/api/inventory/inventory-items` | [`create`](src/main/java/org/hvtra/iventoryservice/item/controller/InventoryItemController.java#L84) |
| PUT | `/api/inventory/inventory-items/{id}` | [`update`](src/main/java/org/hvtra/iventoryservice/item/controller/InventoryItemController.java#L91) |
| PUT | `/api/inventory/inventory-items/by-reference/{itemType}/{referenceId}` | [`updateByReference`](src/main/java/org/hvtra/iventoryservice/item/controller/InventoryItemController.java#L98) |
| PATCH | `/api/inventory/inventory-items/{id}/status` | [`updateStatus`](src/main/java/org/hvtra/iventoryservice/item/controller/InventoryItemController.java#L107) |
| GET | `/api/inventory/inventory-items/sync` | [`previewSync`](src/main/java/org/hvtra/iventoryservice/item/controller/InventoryItemController.java#L113) |
| POST | `/api/inventory/inventory-items/sync` | [`sync`](src/main/java/org/hvtra/iventoryservice/item/controller/InventoryItemController.java#L119) |
| POST | `/api/inventory/inventory-items/sync/bulk` | [`syncBulk`](src/main/java/org/hvtra/iventoryservice/item/controller/InventoryItemController.java#L125) |

[Về danh sách thư mục](#index)

<a id="location-controller"></a>

### `location/controller`

#### InventoryLocationController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/inventory/inventory-locations` | [`findAll`](src/main/java/org/hvtra/iventoryservice/location/controller/InventoryLocationController.java#L32) |
| GET | `/api/inventory/inventory-locations/lookup` | [`lookup`](src/main/java/org/hvtra/iventoryservice/location/controller/InventoryLocationController.java#L43) |
| GET | `/api/inventory/inventory-locations/all` | [`getAll`](src/main/java/org/hvtra/iventoryservice/location/controller/InventoryLocationController.java#L53) |
| GET | `/api/inventory/inventory-locations/{id}` | [`findById`](src/main/java/org/hvtra/iventoryservice/location/controller/InventoryLocationController.java#L62) |
| GET | `/api/inventory/inventory-locations/default-warehouse` | [`findDefaultWarehouse`](src/main/java/org/hvtra/iventoryservice/location/controller/InventoryLocationController.java#L67) |
| POST | `/api/inventory/inventory-locations` | [`create`](src/main/java/org/hvtra/iventoryservice/location/controller/InventoryLocationController.java#L74) |
| PUT | `/api/inventory/inventory-locations/{id}` | [`update`](src/main/java/org/hvtra/iventoryservice/location/controller/InventoryLocationController.java#L82) |
| PATCH | `/api/inventory/inventory-locations/{id}/status` | [`updateStatus`](src/main/java/org/hvtra/iventoryservice/location/controller/InventoryLocationController.java#L89) |

#### StoreShelfController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/inventory/inventory-locations/store/lookup` | [`lookup`](src/main/java/org/hvtra/iventoryservice/location/controller/StoreShelfController.java#L30) |
| GET | `/api/inventory/inventory-locations/store` | [`findAll`](src/main/java/org/hvtra/iventoryservice/location/controller/StoreShelfController.java#L37) |
| GET | `/api/inventory/inventory-locations/store/{id}` | [`findById`](src/main/java/org/hvtra/iventoryservice/location/controller/StoreShelfController.java#L45) |
| POST | `/api/inventory/inventory-locations/store` | [`create`](src/main/java/org/hvtra/iventoryservice/location/controller/StoreShelfController.java#L51) |
| PUT | `/api/inventory/inventory-locations/store/{id}` | [`update`](src/main/java/org/hvtra/iventoryservice/location/controller/StoreShelfController.java#L59) |
| PATCH | `/api/inventory/inventory-locations/store/{id}/status` | [`updateStatus`](src/main/java/org/hvtra/iventoryservice/location/controller/StoreShelfController.java#L67) |
| DELETE | `/api/inventory/inventory-locations/store/{id}` | [`delete`](src/main/java/org/hvtra/iventoryservice/location/controller/StoreShelfController.java#L75) |

[Về danh sách thư mục](#index)

<a id="transaction-controller"></a>

### `transaction/controller`

#### InventoryTransactionController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/inventory/inventory-transactions` | [`findAll`](src/main/java/org/hvtra/iventoryservice/transaction/controller/InventoryTransactionController.java#L36) |
| GET | `/api/inventory/inventory-transactions/store` | [`findAllForStore`](src/main/java/org/hvtra/iventoryservice/transaction/controller/InventoryTransactionController.java#L67) |
| GET | `/api/inventory/inventory-transactions/{id}` | [`findById`](src/main/java/org/hvtra/iventoryservice/transaction/controller/InventoryTransactionController.java#L92) |
| POST | `/api/inventory/inventory-transactions/stock-in` | [`stockIn`](src/main/java/org/hvtra/iventoryservice/transaction/controller/InventoryTransactionController.java#L98) |
| POST | `/api/inventory/inventory-transactions/adjustment` | [`adjust`](src/main/java/org/hvtra/iventoryservice/transaction/controller/InventoryTransactionController.java#L105) |
| POST | `/api/inventory/inventory-transactions/store/stock-in` | [`storeStockIn`](src/main/java/org/hvtra/iventoryservice/transaction/controller/InventoryTransactionController.java#L113) |
| POST | `/api/inventory/inventory-transactions/store/adjustment` | [`storeAdjust`](src/main/java/org/hvtra/iventoryservice/transaction/controller/InventoryTransactionController.java#L121) |
| POST | `/api/inventory/inventory-transactions/store/stock-out` | [`storeStockOut`](src/main/java/org/hvtra/iventoryservice/transaction/controller/InventoryTransactionController.java#L133) |
| POST | `/api/inventory/inventory-transactions/store/transfer` | [`storeTransfer`](src/main/java/org/hvtra/iventoryservice/transaction/controller/InventoryTransactionController.java#L141) |

[Về danh sách thư mục](#index)

<a id="production-controller"></a>

### `production/controller`

#### ProductionOrderController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/inventory/production-orders/statuses` | [`getAvailableStatuses`](src/main/java/org/hvtra/iventoryservice/production/controller/ProductionOrderController.java#L33) |
| GET | `/api/inventory/production-orders/status-counts` | [`getStatusCounts`](src/main/java/org/hvtra/iventoryservice/production/controller/ProductionOrderController.java#L40) |
| GET | `/api/inventory/production-orders` | [`findAll`](src/main/java/org/hvtra/iventoryservice/production/controller/ProductionOrderController.java#L45) |
| GET | `/api/inventory/production-orders/{id}` | [`findById`](src/main/java/org/hvtra/iventoryservice/production/controller/ProductionOrderController.java#L55) |
| POST | `/api/inventory/production-orders` | [`create`](src/main/java/org/hvtra/iventoryservice/production/controller/ProductionOrderController.java#L60) |
| POST | `/api/inventory/production-orders/material-check` | [`checkMaterials`](src/main/java/org/hvtra/iventoryservice/production/controller/ProductionOrderController.java#L65) |
| GET | `/api/inventory/production-orders/{id}/material-check` | [`checkOrderMaterials`](src/main/java/org/hvtra/iventoryservice/production/controller/ProductionOrderController.java#L71) |
| POST | `/api/inventory/production-orders/{id}/submit` | [`submit`](src/main/java/org/hvtra/iventoryservice/production/controller/ProductionOrderController.java#L76) |
| POST | `/api/inventory/production-orders/{id}/approve` | [`approve`](src/main/java/org/hvtra/iventoryservice/production/controller/ProductionOrderController.java#L81) |
| POST | `/api/inventory/production-orders/{id}/reject` | [`reject`](src/main/java/org/hvtra/iventoryservice/production/controller/ProductionOrderController.java#L86) |
| POST | `/api/inventory/production-orders/{id}/cancel` | [`cancel`](src/main/java/org/hvtra/iventoryservice/production/controller/ProductionOrderController.java#L91) |
| DELETE | `/api/inventory/production-orders/{id}` | [`delete`](src/main/java/org/hvtra/iventoryservice/production/controller/ProductionOrderController.java#L97) |

[Về danh sách thư mục](#index)

<a id="replenishment-controller"></a>

### `replenishment/controller`

#### ShelfReplenishmentController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/inventory/shelf-replenishments` | [`findAll`](src/main/java/org/hvtra/iventoryservice/replenishment/controller/ShelfReplenishmentController.java#L43) |
| GET | `/api/inventory/shelf-replenishments/summary` | [`getSummaryCounts`](src/main/java/org/hvtra/iventoryservice/replenishment/controller/ShelfReplenishmentController.java#L53) |
| GET | `/api/inventory/shelf-replenishments/{id}` | [`findById`](src/main/java/org/hvtra/iventoryservice/replenishment/controller/ShelfReplenishmentController.java#L58) |
| POST | `/api/inventory/shelf-replenishments` | [`create`](src/main/java/org/hvtra/iventoryservice/replenishment/controller/ShelfReplenishmentController.java#L64) |
| POST | `/api/inventory/shelf-replenishments/stock-check` | [`checkStock`](src/main/java/org/hvtra/iventoryservice/replenishment/controller/ShelfReplenishmentController.java#L70) |
| PUT | `/api/inventory/shelf-replenishments/{id}` | [`update`](src/main/java/org/hvtra/iventoryservice/replenishment/controller/ShelfReplenishmentController.java#L76) |
| POST | `/api/inventory/shelf-replenishments/{id}/submit` | [`submit`](src/main/java/org/hvtra/iventoryservice/replenishment/controller/ShelfReplenishmentController.java#L83) |
| POST | `/api/inventory/shelf-replenishments/{id}/approve` | [`approve`](src/main/java/org/hvtra/iventoryservice/replenishment/controller/ShelfReplenishmentController.java#L90) |
| POST | `/api/inventory/shelf-replenishments/{id}/reject` | [`reject`](src/main/java/org/hvtra/iventoryservice/replenishment/controller/ShelfReplenishmentController.java#L97) |
| POST | `/api/inventory/shelf-replenishments/{id}/review` | [`review`](src/main/java/org/hvtra/iventoryservice/replenishment/controller/ShelfReplenishmentController.java#L105) |
| POST | `/api/inventory/shelf-replenishments/{id}/cancel` | [`cancel`](src/main/java/org/hvtra/iventoryservice/replenishment/controller/ShelfReplenishmentController.java#L111) |
| DELETE | `/api/inventory/shelf-replenishments/{id}` | [`delete`](src/main/java/org/hvtra/iventoryservice/replenishment/controller/ShelfReplenishmentController.java#L118) |

[Về danh sách thư mục](#index)

<a id="replenishmentalert-controller"></a>

### `replenishmentAlert/controller`

#### InternalReplenishmentAlertController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| POST | `/internal/inventory/production-alerts` | [`createIfAbsent`](src/main/java/org/hvtra/iventoryservice/replenishmentAlert/controller/InternalReplenishmentAlertController.java#L19) |

#### ReplenishmentAlertController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/inventory/replenishment-alerts` | [`findAll`](src/main/java/org/hvtra/iventoryservice/replenishmentAlert/controller/ReplenishmentAlertController.java#L36) |
| GET | `/api/inventory/replenishment-alerts/summary` | [`getSummary`](src/main/java/org/hvtra/iventoryservice/replenishmentAlert/controller/ReplenishmentAlertController.java#L48) |
| PATCH | `/api/inventory/replenishment-alerts/{id}/status` | [`updateStatus`](src/main/java/org/hvtra/iventoryservice/replenishmentAlert/controller/ReplenishmentAlertController.java#L53) |
| GET | `/api/inventory/replenishment-suggestions` | [`suggest`](src/main/java/org/hvtra/iventoryservice/replenishmentAlert/controller/ReplenishmentAlertController.java#L62) |

#### ReplenishmentPolicyController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/inventory/replenishment-policies` | [`findAll`](src/main/java/org/hvtra/iventoryservice/replenishmentAlert/controller/ReplenishmentPolicyController.java#L41) |
| GET | `/api/inventory/replenishment-policies/matrix` | [`findMatrix`](src/main/java/org/hvtra/iventoryservice/replenishmentAlert/controller/ReplenishmentPolicyController.java#L53) |
| GET | `/api/inventory/replenishment-policies/monitoring` | [`getMonitoring`](src/main/java/org/hvtra/iventoryservice/replenishmentAlert/controller/ReplenishmentPolicyController.java#L62) |
| GET | `/api/inventory/replenishment-policies/{id}` | [`findById`](src/main/java/org/hvtra/iventoryservice/replenishmentAlert/controller/ReplenishmentPolicyController.java#L73) |
| POST | `/api/inventory/replenishment-policies` | [`create`](src/main/java/org/hvtra/iventoryservice/replenishmentAlert/controller/ReplenishmentPolicyController.java#L78) |
| PUT | `/api/inventory/replenishment-policies/{id}` | [`update`](src/main/java/org/hvtra/iventoryservice/replenishmentAlert/controller/ReplenishmentPolicyController.java#L85) |
| PUT | `/api/inventory/replenishment-policies/bulk` | [`bulkUpsert`](src/main/java/org/hvtra/iventoryservice/replenishmentAlert/controller/ReplenishmentPolicyController.java#L94) |
| PATCH | `/api/inventory/replenishment-policies/{id}/enabled` | [`toggleEnabled`](src/main/java/org/hvtra/iventoryservice/replenishmentAlert/controller/ReplenishmentPolicyController.java#L102) |
| DELETE | `/api/inventory/replenishment-policies/{id}` | [`delete`](src/main/java/org/hvtra/iventoryservice/replenishmentAlert/controller/ReplenishmentPolicyController.java#L111) |

[Về danh sách thư mục](#index)

<a id="report-controller"></a>

### `report/controller`

#### InventoryReportController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/inventory/reports/inventory-value` | [`getInventoryValueReport`](src/main/java/org/hvtra/iventoryservice/report/controller/InventoryReportController.java#L26) |
| GET | `/api/inventory/reports/turnover` | [`getInventoryTurnoverReport`](src/main/java/org/hvtra/iventoryservice/report/controller/InventoryReportController.java#L37) |
| GET | `/api/inventory/reports/production-wastage` | [`getProductionWastageReport`](src/main/java/org/hvtra/iventoryservice/report/controller/InventoryReportController.java#L48) |
| GET | `/api/inventory/reports/disposal-summary` | [`getDisposalSummaryReport`](src/main/java/org/hvtra/iventoryservice/report/controller/InventoryReportController.java#L57) |
| GET | `/api/inventory/reports/in-transit-summary` | [`getInTransitSummary`](src/main/java/org/hvtra/iventoryservice/report/controller/InventoryReportController.java#L67) |
| GET | `/api/inventory/reports/aged-inventory` | [`getAgedInventoryReport`](src/main/java/org/hvtra/iventoryservice/report/controller/InventoryReportController.java#L73) |
| GET | `/api/inventory/reports/expiring-batches` | [`getExpiringBatchesReport`](src/main/java/org/hvtra/iventoryservice/report/controller/InventoryReportController.java#L83) |

[Về danh sách thư mục](#index)

<a id="reservation-controller"></a>

### `reservation/controller`

#### InventoryReservationController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| POST | `/api/inventory/reservations/draft-hold` | [`holdDraftStock`](src/main/java/org/hvtra/iventoryservice/reservation/controller/InventoryReservationController.java#L35) |
| POST | `/api/inventory/reservations/apply` | [`apply`](src/main/java/org/hvtra/iventoryservice/reservation/controller/InventoryReservationController.java#L40) |
| POST | `/api/inventory/reservations/release-item` | [`releaseItem`](src/main/java/org/hvtra/iventoryservice/reservation/controller/InventoryReservationController.java#L45) |
| POST | `/api/inventory/reservations/release-order` | [`releaseOrder`](src/main/java/org/hvtra/iventoryservice/reservation/controller/InventoryReservationController.java#L50) |
| POST | `/api/inventory/reservations/confirm-order` | [`confirmOrder`](src/main/java/org/hvtra/iventoryservice/reservation/controller/InventoryReservationController.java#L55) |
| POST | `/api/inventory/reservations/materials/reserve-order` | [`reserveMaterials`](src/main/java/org/hvtra/iventoryservice/reservation/controller/InventoryReservationController.java#L60) |
| POST | `/api/inventory/reservations/materials/consume-order` | [`consumeMaterials`](src/main/java/org/hvtra/iventoryservice/reservation/controller/InventoryReservationController.java#L65) |
| POST | `/api/inventory/reservations/materials/release-order` | [`releaseMaterials`](src/main/java/org/hvtra/iventoryservice/reservation/controller/InventoryReservationController.java#L71) |
| POST | `/api/inventory/reservations/materials/extend` | [`extendMaterials`](src/main/java/org/hvtra/iventoryservice/reservation/controller/InventoryReservationController.java#L77) |
| POST | `/api/inventory/reservations/expire` | [`expire`](src/main/java/org/hvtra/iventoryservice/reservation/controller/InventoryReservationController.java#L82) |

[Về danh sách thư mục](#index)

<a id="sale-controller"></a>

### `sale/controller`

#### InternalSaleFulfillmentController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| POST | `/internal/inventory/sales/fulfill` | [`fulfill`](src/main/java/org/hvtra/iventoryservice/sale/controller/InternalSaleFulfillmentController.java#L21) |

[Về danh sách thư mục](#index)

<a id="stock-controller"></a>

### `stock/controller`

#### InternalInventoryBalanceController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| POST | `/internal/inventory/stocks/batch` | [`getStocksByProductIds`](src/main/java/org/hvtra/iventoryservice/stock/controller/InternalInventoryBalanceController.java#L33) |
| POST | `/internal/inventory/stocks/variants/batch` | [`getStocksByVariantIds`](src/main/java/org/hvtra/iventoryservice/stock/controller/InternalInventoryBalanceController.java#L38) |
| GET | `/internal/inventory/stocks/has-stock` | [`hasPositiveStock`](src/main/java/org/hvtra/iventoryservice/stock/controller/InternalInventoryBalanceController.java#L44) |

#### InventoryBalanceController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/inventory/inventory-balances` | [`findAll`](src/main/java/org/hvtra/iventoryservice/stock/controller/InventoryBalanceController.java#L27) |
| GET | `/api/inventory/inventory-balances/{id}` | [`findById`](src/main/java/org/hvtra/iventoryservice/stock/controller/InventoryBalanceController.java#L36) |
| GET | `/api/inventory/inventory-balances/store` | [`findAllView`](src/main/java/org/hvtra/iventoryservice/stock/controller/InventoryBalanceController.java#L41) |
| GET | `/api/inventory/inventory-balances/search-view-pos` | [`findWarehouseBalances`](src/main/java/org/hvtra/iventoryservice/stock/controller/InventoryBalanceController.java#L66) |

[Về danh sách thư mục](#index)

<a id="warehouse-controller"></a>

### `warehouse/controller`

#### WarehouseInventoryController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/inventory/warehouse/products` | [`getProductInventorySummary`](src/main/java/org/hvtra/iventoryservice/warehouse/controller/WarehouseInventoryController.java#L30) |
| GET | `/api/inventory/warehouse/products/{itemId}/locations` | [`getProductLocationInventory`](src/main/java/org/hvtra/iventoryservice/warehouse/controller/WarehouseInventoryController.java#L47) |
| GET | `/api/inventory/batches` | [`getBatches`](src/main/java/org/hvtra/iventoryservice/warehouse/controller/WarehouseInventoryController.java#L59) |

[Về danh sách thư mục](#index)
