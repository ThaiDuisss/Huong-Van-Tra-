# Catalog-Service · Thư mục và API

**20 controller · 137 cặp phương thức và đường dẫn HTTP.** [Xem Inventory-Service](../Inventory-Service/CONTROLLERS.md)

## Tra nhanh theo nghiệp vụ

| Cần tìm | Bắt đầu ở đâu |
|---|---|
| Sản phẩm và SKU | `ProductController` quản lý sản phẩm gốc và tạo biến thể. `ProductVariantController` cập nhật từng biến thể và tìm theo mã vạch. |
| Công thức | `ProductVariantController` trả định mức một biến thể. `InternalBomRecipeController` trả nhiều công thức cùng thông tin nguyên liệu và đơn vị. |
| Nhập dữ liệu | [Đợt nhập danh mục](#importing-controller) dành cho quy trình duyệt từng đợt. [Nhập dữ liệu thương mại](#importing-commercial) có bước chạy thử và đối soát riêng. |
| Khẩu vị | [Thư mục taste](#taste) chứa cả API biên tập, phê duyệt và API nội bộ lấy bản chụp. |

<a id="index"></a>

## Danh sách thư mục có controller

Đường dẫn thư mục tính từ [`src/main/java/org/hvtra/catalog`](src/main/java/org/hvtra/catalog). Bấm tên thư mục để xem các API. Bấm tên controller hoặc hàm để mở mã nguồn.

| Thư mục | Controller | Mục đích |
|---|---|---|
| [`controller`](#controller) | [CategoryController](src/main/java/org/hvtra/catalog/controller/CategoryController.java) | Quản lý danh mục phân loại sản phẩm, tra cứu nhanh, lấy nhiều danh mục và cập nhật trạng thái. |
| [`controller`](#controller) | [IngredientController](src/main/java/org/hvtra/catalog/controller/IngredientController.java) | Quản lý nguyên liệu, tìm nguyên liệu để đóng trà theo yêu cầu, xuất dữ liệu và tải mẫu Excel tạo mới hoặc cập nhật. |
| [`controller`](#controller) | [InternalBomItemController](src/main/java/org/hvtra/catalog/controller/InternalBomItemController.java) | Cung cấp các dòng BOM cho một hoặc nhiều biến thể để service khác tính nhu cầu nguyên liệu. |
| [`controller`](#controller) | [InternalBomRecipeController](src/main/java/org/hvtra/catalog/controller/InternalBomRecipeController.java) | Trả công thức theo danh sách biến thể kèm thông tin nguyên liệu và đơn vị trong cùng phản hồi. |
| [`controller`](#controller) | [InternalCategoryController](src/main/java/org/hvtra/catalog/controller/InternalCategoryController.java) | Trả thông tin nhiều danh mục theo danh sách ID cho service khác. |
| [`controller`](#controller) | [InternalIngredientController](src/main/java/org/hvtra/catalog/controller/InternalIngredientController.java) | Tạo nguyên liệu, lấy thông tin hàng loạt và tìm ID nguyên liệu cho các luồng nội bộ. |
| [`controller`](#controller) | [InternalInventoryItemsController](src/main/java/org/hvtra/catalog/controller/InternalInventoryItemsController.java) | Liệt kê hoặc tạo dữ liệu danh mục phục vụ đồng bộ mặt hàng với Inventory. |
| [`controller`](#controller) | [InternalProductController](src/main/java/org/hvtra/catalog/controller/InternalProductController.java) | Trả thông tin nhiều sản phẩm theo danh sách ID cho service khác. |
| [`controller`](#controller) | [InternalProductVariantController](src/main/java/org/hvtra/catalog/controller/InternalProductVariantController.java) | Tra cứu biến thể, giá vốn và thông tin phục vụ tồn kho. Giảm hoặc hoàn số lượng được phép bán của biến thể. |
| [`controller`](#controller) | [InternalSupplierController](src/main/java/org/hvtra/catalog/controller/InternalSupplierController.java) | Tạo và tra cứu nhà cung cấp, tìm các nguyên liệu họ cung ứng và gắn thêm nguyên liệu. |
| [`controller`](#controller) | [InternalUnitController](src/main/java/org/hvtra/catalog/controller/InternalUnitController.java) | Cung cấp danh sách đơn vị hoặc thông tin nhiều đơn vị theo ID cho các service cần quy đổi. |
| [`controller`](#controller) | [PriceConfigController](src/main/java/org/hvtra/catalog/controller/PriceConfigController.java) | Tính thử giá cho biến thể, xem và chỉnh cấu hình giá, tải mẫu Excel, kiểm tra trước khi nhập và áp dụng cấu hình. |
| [`controller`](#controller) | [ProductController](src/main/java/org/hvtra/catalog/controller/ProductController.java) | Quản lý sản phẩm gốc, tạo biến thể thuộc sản phẩm, cập nhật trạng thái, xuất dữ liệu và tải mẫu nhập. |
| [`controller`](#controller) | [ProductVariantController](src/main/java/org/hvtra/catalog/controller/ProductVariantController.java) | Quản lý từng biến thể bán hàng, tìm theo mã vạch, chỉnh cấu hình số lượng được phép bán, xuất dữ liệu và tải mẫu nhập. Tra cứu định mức nguyên liệu (BOM) của từng biến thể. |
| [`controller`](#controller) | [SupplierController](src/main/java/org/hvtra/catalog/controller/SupplierController.java) | Quản lý nhà cung cấp và tìm nhà cung cấp có thể cung ứng đồng thời các nguyên liệu đã chọn. |
| [`controller`](#controller) | [UnitController](src/main/java/org/hvtra/catalog/controller/UnitController.java) | Quản lý đơn vị đo và đơn vị gốc, kiểm tra ảnh hưởng đến dữ liệu khẩu vị và nhập xuất Excel. |
| [`importing/commercial`](#importing-commercial) | [CommercialImportRunnerController](src/main/java/org/hvtra/catalog/importing/commercial/CommercialImportRunnerController.java) | Kiểm tra người gọi và kế hoạch nhập dữ liệu thương mại, chạy thử, ghi nhận phê duyệt, thực thi và đối soát. |
| [`importing/controller`](#importing-controller) | [ImportBatchController](src/main/java/org/hvtra/catalog/importing/controller/ImportBatchController.java) | Xem trước và quản lý đợt nhập dữ liệu danh mục. Sửa từng dòng, lưu nháp, gửi duyệt, phê duyệt hoặc từ chối. |
| [`taste`](#taste) | [TasteCatalogController](src/main/java/org/hvtra/catalog/taste/TasteCatalogController.java) | Quản lý phiên bản bộ phân loại khẩu vị và hồ sơ khẩu vị của biến thể. Hỗ trợ nhập nháp, rà soát, phê duyệt, phát hành và ngừng sử dụng. |
| [`taste`](#taste) | [TasteSnapshotController](src/main/java/org/hvtra/catalog/taste/TasteSnapshotController.java) | Cung cấp bản chụp dữ liệu khẩu vị qua API nội bộ để bên gọi đọc dữ liệu đồng nhất. |

## Các thư mục hỗ trợ

| Thư mục | Trách nhiệm |
|---|---|
| [`client`](src/main/java/org/hvtra/catalog/client) | Gọi Inventory và xử lý lỗi kết nối. |
| [`config`](src/main/java/org/hvtra/catalog/config) | Cấu hình Spring và các thành phần hạ tầng. |
| [`dto`](src/main/java/org/hvtra/catalog/dto) | Định nghĩa dữ liệu yêu cầu và phản hồi. |
| [`entity`](src/main/java/org/hvtra/catalog/entity) | Ánh xạ thực thể nghiệp vụ vào cơ sở dữ liệu. |
| [`enums`](src/main/java/org/hvtra/catalog/enums) | Khai báo các loại và trạng thái nghiệp vụ. |
| [`exception`](src/main/java/org/hvtra/catalog/exception) | Khai báo và xử lý ngoại lệ. |
| [`integration`](src/main/java/org/hvtra/catalog/integration) | Kết nối service khác và tiếp nhận sự kiện bên ngoài. |
| [`mapper`](src/main/java/org/hvtra/catalog/mapper) | Chuyển đổi giữa thực thể và dữ liệu trả về. |
| [`outbox`](src/main/java/org/hvtra/catalog/outbox) | Ghi và chuyển sự kiện nghiệp vụ sang Kafka. |
| [`repository`](src/main/java/org/hvtra/catalog/repository) | Truy vấn và ghi dữ liệu danh mục. |
| [`service`](src/main/java/org/hvtra/catalog/service) | Thực hiện nghiệp vụ và điều phối giao dịch. |
| [`util`](src/main/java/org/hvtra/catalog/util) | Hỗ trợ xuất dữ liệu Excel. |

## Chi tiết API theo thư mục

Các đường dẫn lấy từ annotation Spring, chưa thêm địa chỉ máy chủ hoặc tiền tố của gateway. Thay `{id}` và các biến trong ngoặc nhọn bằng giá trị thực. Các đường dẫn chứa `/internal/` phục vụ tích hợp nội bộ. Danh sách không mô tả quyền truy cập hay toàn bộ tham số đầu vào.

<a id="controller"></a>

### `controller`

#### CategoryController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/catalog/categories` | [`findAll`](src/main/java/org/hvtra/catalog/controller/CategoryController.java#L30) |
| GET | `/api/catalog/categories/lookup` | [`lookup`](src/main/java/org/hvtra/catalog/controller/CategoryController.java#L38) |
| GET | `/api/catalog/categories/{id}` | [`findById`](src/main/java/org/hvtra/catalog/controller/CategoryController.java#L47) |
| POST | `/api/catalog/categories/batch` | [`findByIds`](src/main/java/org/hvtra/catalog/controller/CategoryController.java#L52) |
| POST | `/api/catalog/categories` | [`create`](src/main/java/org/hvtra/catalog/controller/CategoryController.java#L58) |
| PUT | `/api/catalog/categories/{id}` | [`update`](src/main/java/org/hvtra/catalog/controller/CategoryController.java#L65) |
| PATCH | `/api/catalog/categories/{id}/status` | [`updateStatus`](src/main/java/org/hvtra/catalog/controller/CategoryController.java#L72) |
| DELETE | `/api/catalog/categories/{id}` | [`delete`](src/main/java/org/hvtra/catalog/controller/CategoryController.java#L79) |

#### IngredientController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/catalog/ingredients` | [`findAll`](src/main/java/org/hvtra/catalog/controller/IngredientController.java#L40) |
| GET | `/api/catalog/ingredients/lookup` | [`lookup`](src/main/java/org/hvtra/catalog/controller/IngredientController.java#L50) |
| GET | `/api/catalog/ingredients/bundle-lookup` | [`bundleLookup`](src/main/java/org/hvtra/catalog/controller/IngredientController.java#L60) |
| GET | `/api/catalog/ingredients/{id}` | [`findById`](src/main/java/org/hvtra/catalog/controller/IngredientController.java#L67) |
| POST | `/api/catalog/ingredients/batch` | [`getIngredientsBatch`](src/main/java/org/hvtra/catalog/controller/IngredientController.java#L72) |
| GET | `/api/catalog/ingredients/search-ids` | [`searchIngredientIds`](src/main/java/org/hvtra/catalog/controller/IngredientController.java#L77) |
| POST | `/api/catalog/ingredients` | [`create`](src/main/java/org/hvtra/catalog/controller/IngredientController.java#L88) |
| PUT | `/api/catalog/ingredients/{id}` | [`update`](src/main/java/org/hvtra/catalog/controller/IngredientController.java#L95) |
| PATCH | `/api/catalog/ingredients/{id}/status` | [`updateStatus`](src/main/java/org/hvtra/catalog/controller/IngredientController.java#L102) |
| DELETE | `/api/catalog/ingredients/{id}` | [`delete`](src/main/java/org/hvtra/catalog/controller/IngredientController.java#L109) |
| GET | `/api/catalog/ingredients/export` | [`exportIngredients`](src/main/java/org/hvtra/catalog/controller/IngredientController.java#L115) |
| GET | `/api/catalog/ingredients/import/template` | [`downloadTemplate`](src/main/java/org/hvtra/catalog/controller/IngredientController.java#L137) |
| GET | `/api/catalog/ingredients/import/update-template` | [`downloadUpdateTemplate`](src/main/java/org/hvtra/catalog/controller/IngredientController.java#L147) |

#### InternalBomItemController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/internal/catalog/product-variants/{variantId}/bom-items` | [`findByVariant`](src/main/java/org/hvtra/catalog/controller/InternalBomItemController.java#L25) |
| POST | `/internal/catalog/bom-items/batch` | [`findByVariantIds`](src/main/java/org/hvtra/catalog/controller/InternalBomItemController.java#L30) |

#### InternalBomRecipeController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/internal/catalog/bom-recipes` | [`read`](src/main/java/org/hvtra/catalog/controller/InternalBomRecipeController.java#L46) |

#### InternalCategoryController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| POST | `/internal/catalog/categories/batch` | [`findByIds`](src/main/java/org/hvtra/catalog/controller/InternalCategoryController.java#L22) |

#### InternalIngredientController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| POST | `/internal/catalog/ingredients` | [`create`](src/main/java/org/hvtra/catalog/controller/InternalIngredientController.java#L31) |
| POST | `/internal/catalog/ingredients/batch` | [`getIngredientsBatch`](src/main/java/org/hvtra/catalog/controller/InternalIngredientController.java#L39) |
| GET | `/internal/catalog/ingredients/search-ids` | [`searchIngredientIds`](src/main/java/org/hvtra/catalog/controller/InternalIngredientController.java#L44) |

#### InternalInventoryItemsController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/internal/catalog/inventory-items` | [`list`](src/main/java/org/hvtra/catalog/controller/InternalInventoryItemsController.java#L34) |
| POST | `/internal/catalog/inventory-items` | [`create`](src/main/java/org/hvtra/catalog/controller/InternalInventoryItemsController.java#L58) |

#### InternalProductController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| POST | `/internal/catalog/products/batch` | [`findByIds`](src/main/java/org/hvtra/catalog/controller/InternalProductController.java#L22) |

#### InternalProductVariantController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| POST | `/internal/catalog/product-variants/by-products` | [`findRefsByProductIds`](src/main/java/org/hvtra/catalog/controller/InternalProductVariantController.java#L32) |
| GET | `/internal/catalog/product-variants/custom-bundle` | [`findCustomBundleVariant`](src/main/java/org/hvtra/catalog/controller/InternalProductVariantController.java#L38) |
| POST | `/internal/catalog/product-variants/batch` | [`findByIds`](src/main/java/org/hvtra/catalog/controller/InternalProductVariantController.java#L43) |
| POST | `/internal/catalog/product-variants/costs-batch` | [`findCostPricesByIds`](src/main/java/org/hvtra/catalog/controller/InternalProductVariantController.java#L48) |
| POST | `/internal/catalog/product-variants/inventory-summary-batch` | [`findInventorySummariesByIds`](src/main/java/org/hvtra/catalog/controller/InternalProductVariantController.java#L53) |
| PATCH | `/internal/catalog/product-variants/{id}/sellable/decrement` | [`decrementSellableQuantity`](src/main/java/org/hvtra/catalog/controller/InternalProductVariantController.java#L59) |
| POST | `/internal/catalog/product-variants/{id}/sellable/decrement` | [`decrementSellableQuantity`](src/main/java/org/hvtra/catalog/controller/InternalProductVariantController.java#L59) |
| PATCH | `/internal/catalog/product-variants/{id}/sellable/restore` | [`restoreSellableQuantity`](src/main/java/org/hvtra/catalog/controller/InternalProductVariantController.java#L67) |
| POST | `/internal/catalog/product-variants/{id}/sellable/restore` | [`restoreSellableQuantity`](src/main/java/org/hvtra/catalog/controller/InternalProductVariantController.java#L67) |
| GET | `/internal/catalog/product-variants/search-ids` | [`searchIds`](src/main/java/org/hvtra/catalog/controller/InternalProductVariantController.java#L74) |

#### InternalSupplierController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| POST | `/internal/catalog/suppliers` | [`create`](src/main/java/org/hvtra/catalog/controller/InternalSupplierController.java#L33) |
| POST | `/internal/catalog/suppliers/batch` | [`getSuppliersBatch`](src/main/java/org/hvtra/catalog/controller/InternalSupplierController.java#L41) |
| GET | `/internal/catalog/suppliers` | [`getAllSuppliers`](src/main/java/org/hvtra/catalog/controller/InternalSupplierController.java#L47) |
| GET | `/internal/catalog/suppliers/{supplierId}/ingredient-ids` | [`getIngredientIds`](src/main/java/org/hvtra/catalog/controller/InternalSupplierController.java#L53) |
| POST | `/internal/catalog/suppliers/{supplierId}/ingredients` | [`addIngredientsToSupplier`](src/main/java/org/hvtra/catalog/controller/InternalSupplierController.java#L59) |

#### InternalUnitController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/internal/catalog/units` | [`getAllUnits`](src/main/java/org/hvtra/catalog/controller/InternalUnitController.java#L24) |
| POST | `/internal/catalog/units/batch` | [`findByIds`](src/main/java/org/hvtra/catalog/controller/InternalUnitController.java#L29) |

#### PriceConfigController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| POST | `/api/catalog/product-variants/pricing-quote` | [`quote`](src/main/java/org/hvtra/catalog/controller/PriceConfigController.java#L46) |
| GET | `/api/catalog/price-config` | [`list`](src/main/java/org/hvtra/catalog/controller/PriceConfigController.java#L51) |
| PUT | `/api/catalog/price-config` | [`update`](src/main/java/org/hvtra/catalog/controller/PriceConfigController.java#L58) |
| GET | `/api/catalog/price-config/template` | [`template`](src/main/java/org/hvtra/catalog/controller/PriceConfigController.java#L63) |
| POST | `/api/catalog/price-config/import/preview` | [`previewWorkbook`](src/main/java/org/hvtra/catalog/controller/PriceConfigController.java#L71) |
| POST | `/api/catalog/price-config/import` | [`importWorkbook`](src/main/java/org/hvtra/catalog/controller/PriceConfigController.java#L90) |

#### ProductController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/catalog/products` | [`findAll`](src/main/java/org/hvtra/catalog/controller/ProductController.java#L42) |
| GET | `/api/catalog/products/lookup` | [`lookup`](src/main/java/org/hvtra/catalog/controller/ProductController.java#L51) |
| GET | `/api/catalog/products/{id}` | [`findById`](src/main/java/org/hvtra/catalog/controller/ProductController.java#L59) |
| POST | `/api/catalog/products/batch` | [`findByIds`](src/main/java/org/hvtra/catalog/controller/ProductController.java#L64) |
| POST | `/api/catalog/products` | [`create`](src/main/java/org/hvtra/catalog/controller/ProductController.java#L70) |
| PUT | `/api/catalog/products/{id}` | [`update`](src/main/java/org/hvtra/catalog/controller/ProductController.java#L77) |
| PATCH | `/api/catalog/products/{id}/status` | [`updateStatus`](src/main/java/org/hvtra/catalog/controller/ProductController.java#L84) |
| POST | `/api/catalog/products/{productId}/variants` | [`createVariant`](src/main/java/org/hvtra/catalog/controller/ProductController.java#L91) |
| GET | `/api/catalog/products/export` | [`exportProducts`](src/main/java/org/hvtra/catalog/controller/ProductController.java#L99) |
| GET | `/api/catalog/products/import/template` | [`downloadTemplate`](src/main/java/org/hvtra/catalog/controller/ProductController.java#L121) |
| GET | `/api/catalog/products/import/update-template` | [`downloadUpdateTemplate`](src/main/java/org/hvtra/catalog/controller/ProductController.java#L131) |
| DELETE | `/api/catalog/products/{id}` | [`delete`](src/main/java/org/hvtra/catalog/controller/ProductController.java#L142) |

#### ProductVariantController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/catalog/product-variants` | [`findAll`](src/main/java/org/hvtra/catalog/controller/ProductVariantController.java#L51) |
| GET | `/api/catalog/product-variants/{id}` | [`findById`](src/main/java/org/hvtra/catalog/controller/ProductVariantController.java#L67) |
| GET | `/api/catalog/product-variants/by-barcode/{barcode}` | [`findByBarcode`](src/main/java/org/hvtra/catalog/controller/ProductVariantController.java#L72) |
| POST | `/api/catalog/product-variants/batch` | [`findByIds`](src/main/java/org/hvtra/catalog/controller/ProductVariantController.java#L77) |
| GET | `/api/catalog/product-variants/search-ids` | [`searchIds`](src/main/java/org/hvtra/catalog/controller/ProductVariantController.java#L82) |
| PUT | `/api/catalog/product-variants/{id}` | [`update`](src/main/java/org/hvtra/catalog/controller/ProductVariantController.java#L95) |
| PATCH | `/api/catalog/product-variants/{id}/status` | [`updateStatus`](src/main/java/org/hvtra/catalog/controller/ProductVariantController.java#L102) |
| PATCH | `/api/catalog/product-variants/{id}/sellable-config` | [`updateSellableConfig`](src/main/java/org/hvtra/catalog/controller/ProductVariantController.java#L110) |
| GET | `/api/catalog/product-variants/export` | [`exportVariants`](src/main/java/org/hvtra/catalog/controller/ProductVariantController.java#L118) |
| GET | `/api/catalog/product-variants/import/template` | [`downloadTemplate`](src/main/java/org/hvtra/catalog/controller/ProductVariantController.java#L140) |
| GET | `/api/catalog/product-variants/import/update-template` | [`downloadUpdateTemplate`](src/main/java/org/hvtra/catalog/controller/ProductVariantController.java#L150) |
| GET | `/api/catalog/product-variants/lookup` | [`lookup`](src/main/java/org/hvtra/catalog/controller/ProductVariantController.java#L161) |
| DELETE | `/api/catalog/product-variants/{id}` | [`delete`](src/main/java/org/hvtra/catalog/controller/ProductVariantController.java#L170) |
| GET | `/api/catalog/product-variants/{variantId}/bom-items` | [`findBomItemsByVariant`](src/main/java/org/hvtra/catalog/controller/ProductVariantController.java#L176) |

#### SupplierController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/catalog/suppliers` | [`findAll`](src/main/java/org/hvtra/catalog/controller/SupplierController.java#L31) |
| GET | `/api/catalog/suppliers/lookup` | [`lookup`](src/main/java/org/hvtra/catalog/controller/SupplierController.java#L40) |
| GET | `/api/catalog/suppliers/{id}` | [`findById`](src/main/java/org/hvtra/catalog/controller/SupplierController.java#L48) |
| POST | `/api/catalog/suppliers/batch` | [`getSuppliersBatch`](src/main/java/org/hvtra/catalog/controller/SupplierController.java#L53) |
| POST | `/api/catalog/suppliers/common-for-ingredients` | [`findCommonForIngredients`](src/main/java/org/hvtra/catalog/controller/SupplierController.java#L58) |
| POST | `/api/catalog/suppliers` | [`create`](src/main/java/org/hvtra/catalog/controller/SupplierController.java#L64) |
| PUT | `/api/catalog/suppliers/{id}` | [`update`](src/main/java/org/hvtra/catalog/controller/SupplierController.java#L71) |
| PATCH | `/api/catalog/suppliers/{id}/status` | [`updateStatus`](src/main/java/org/hvtra/catalog/controller/SupplierController.java#L79) |
| DELETE | `/api/catalog/suppliers/{id}` | [`delete`](src/main/java/org/hvtra/catalog/controller/SupplierController.java#L87) |

#### UnitController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/catalog/units/{id}/taste-impact` | [`tasteImpact`](src/main/java/org/hvtra/catalog/controller/UnitController.java#L44) |
| GET | `/api/catalog/units` | [`findAll`](src/main/java/org/hvtra/catalog/controller/UnitController.java#L49) |
| GET | `/api/catalog/units/bases` | [`findBases`](src/main/java/org/hvtra/catalog/controller/UnitController.java#L58) |
| GET | `/api/catalog/units/lookup` | [`lookup`](src/main/java/org/hvtra/catalog/controller/UnitController.java#L63) |
| POST | `/api/catalog/units/batch` | [`findByIds`](src/main/java/org/hvtra/catalog/controller/UnitController.java#L72) |
| POST | `/api/catalog/units` | [`create`](src/main/java/org/hvtra/catalog/controller/UnitController.java#L78) |
| PUT | `/api/catalog/units/{id}` | [`update`](src/main/java/org/hvtra/catalog/controller/UnitController.java#L85) |
| PATCH | `/api/catalog/units/{id}/status` | [`updateStatus`](src/main/java/org/hvtra/catalog/controller/UnitController.java#L92) |
| DELETE | `/api/catalog/units/{id}` | [`delete`](src/main/java/org/hvtra/catalog/controller/UnitController.java#L99) |
| GET | `/api/catalog/units/export` | [`exportUnits`](src/main/java/org/hvtra/catalog/controller/UnitController.java#L105) |
| POST | `/api/catalog/units/import` | [`importUnits`](src/main/java/org/hvtra/catalog/controller/UnitController.java#L128) |
| GET | `/api/catalog/units/import/template` | [`downloadTemplate`](src/main/java/org/hvtra/catalog/controller/UnitController.java#L134) |

[Về danh sách thư mục](#index)

<a id="importing-commercial"></a>

### `importing/commercial`

#### CommercialImportRunnerController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/catalog/internal/commercial-import/caller` | [`caller`](src/main/java/org/hvtra/catalog/importing/commercial/CommercialImportRunnerController.java#L39) |
| POST | `/api/catalog/internal/commercial-import/validate` | [`validate`](src/main/java/org/hvtra/catalog/importing/commercial/CommercialImportRunnerController.java#L44) |
| POST | `/api/catalog/internal/commercial-import/dry-run` | [`dryRun`](src/main/java/org/hvtra/catalog/importing/commercial/CommercialImportRunnerController.java#L49) |
| POST | `/api/catalog/internal/commercial-import/approvals` | [`approve`](src/main/java/org/hvtra/catalog/importing/commercial/CommercialImportRunnerController.java#L54) |
| POST | `/api/catalog/internal/commercial-import/execute` | [`execute`](src/main/java/org/hvtra/catalog/importing/commercial/CommercialImportRunnerController.java#L60) |
| POST | `/api/catalog/internal/commercial-import/reconcile` | [`reconcile`](src/main/java/org/hvtra/catalog/importing/commercial/CommercialImportRunnerController.java#L65) |

[Về danh sách thư mục](#index)

<a id="importing-controller"></a>

### `importing/controller`

#### ImportBatchController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| POST | `/api/catalog/import-batches/preview` | [`preview`](src/main/java/org/hvtra/catalog/importing/controller/ImportBatchController.java#L35) |
| POST | `/api/catalog/import-batches/draft` | [`saveDraft`](src/main/java/org/hvtra/catalog/importing/controller/ImportBatchController.java#L43) |
| POST | `/api/catalog/import-batches` | [`create`](src/main/java/org/hvtra/catalog/importing/controller/ImportBatchController.java#L49) |
| GET | `/api/catalog/import-batches` | [`findAll`](src/main/java/org/hvtra/catalog/importing/controller/ImportBatchController.java#L58) |
| GET | `/api/catalog/import-batches/{id}` | [`findById`](src/main/java/org/hvtra/catalog/importing/controller/ImportBatchController.java#L66) |
| DELETE | `/api/catalog/import-batches/{id}` | [`deleteBatch`](src/main/java/org/hvtra/catalog/importing/controller/ImportBatchController.java#L71) |
| PUT | `/api/catalog/import-batches/{id}/items/{itemId}` | [`updateItem`](src/main/java/org/hvtra/catalog/importing/controller/ImportBatchController.java#L77) |
| DELETE | `/api/catalog/import-batches/{id}/items/{itemId}` | [`deleteItem`](src/main/java/org/hvtra/catalog/importing/controller/ImportBatchController.java#L85) |
| POST | `/api/catalog/import-batches/{id}/submit` | [`submit`](src/main/java/org/hvtra/catalog/importing/controller/ImportBatchController.java#L90) |
| POST | `/api/catalog/import-batches/{id}/approve` | [`approve`](src/main/java/org/hvtra/catalog/importing/controller/ImportBatchController.java#L98) |
| POST | `/api/catalog/import-batches/{id}/reject` | [`reject`](src/main/java/org/hvtra/catalog/importing/controller/ImportBatchController.java#L107) |

[Về danh sách thư mục](#index)

<a id="taste"></a>

### `taste`

#### TasteCatalogController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/api/catalog/taste-taxonomies/current` | [`currentTaxonomy`](src/main/java/org/hvtra/catalog/taste/TasteCatalogController.java#L41) |
| GET | `/api/catalog/taste-taxonomies/{versionCode}` | [`taxonomy`](src/main/java/org/hvtra/catalog/taste/TasteCatalogController.java#L47) |
| POST | `/api/catalog/taste-taxonomies` | [`createTaxonomy`](src/main/java/org/hvtra/catalog/taste/TasteCatalogController.java#L53) |
| PUT | `/api/catalog/taste-taxonomies/{versionCode}` | [`updateTaxonomy`](src/main/java/org/hvtra/catalog/taste/TasteCatalogController.java#L60) |
| POST | `/api/catalog/taste-taxonomies/{versionCode}/publish` | [`publish`](src/main/java/org/hvtra/catalog/taste/TasteCatalogController.java#L68) |
| POST | `/api/catalog/taste-taxonomies/{versionCode}/retire` | [`retireTaxonomy`](src/main/java/org/hvtra/catalog/taste/TasteCatalogController.java#L75) |
| POST | `/api/catalog/taste-taxonomies/{versionCode}/activate` | [`activateTaxonomy`](src/main/java/org/hvtra/catalog/taste/TasteCatalogController.java#L82) |
| POST | `/api/catalog/product-variants/{variantId}/taste-profiles` | [`createProfile`](src/main/java/org/hvtra/catalog/taste/TasteCatalogController.java#L90) |
| POST | `/api/catalog/product-variants/{variantId}/taste-profiles/import-draft` | [`importDraft`](src/main/java/org/hvtra/catalog/taste/TasteCatalogController.java#L96) |
| POST | `/api/catalog/taste-profiles/bulk-draft` | [`bulkDraft`](src/main/java/org/hvtra/catalog/taste/TasteCatalogController.java#L103) |
| GET | `/api/catalog/product-variants/{variantId}/taste-profiles` | [`history`](src/main/java/org/hvtra/catalog/taste/TasteCatalogController.java#L109) |
| GET | `/api/catalog/taste-profiles` | [`listVariantProfiles`](src/main/java/org/hvtra/catalog/taste/TasteCatalogController.java#L116) |
| GET | `/api/catalog/taste-profiles/{profileId}` | [`profile`](src/main/java/org/hvtra/catalog/taste/TasteCatalogController.java#L127) |
| GET | `/api/catalog/taste-profiles/{profileId}/review` | [`review`](src/main/java/org/hvtra/catalog/taste/TasteCatalogController.java#L133) |
| PATCH | `/api/catalog/taste-profiles/{profileId}` | [`updateProfile`](src/main/java/org/hvtra/catalog/taste/TasteCatalogController.java#L138) |
| POST | `/api/catalog/taste-profiles/{profileId}/approve` | [`approve`](src/main/java/org/hvtra/catalog/taste/TasteCatalogController.java#L146) |
| POST | `/api/catalog/taste-profiles/{profileId}/revisions` | [`revise`](src/main/java/org/hvtra/catalog/taste/TasteCatalogController.java#L153) |
| POST | `/api/catalog/taste-profiles/{profileId}/retire` | [`retireProfile`](src/main/java/org/hvtra/catalog/taste/TasteCatalogController.java#L160) |

#### TasteSnapshotController

| HTTP | Đường dẫn | Hàm xử lý |
|---|---|---|
| GET | `/internal/taste-catalog/snapshot` | [`snapshot`](src/main/java/org/hvtra/catalog/taste/TasteSnapshotController.java#L18) |

[Về danh sách thư mục](#index)
