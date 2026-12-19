# Note lỗi – Đặt hàng từ xa (test 18/12/2026)

## Lỗi
- [x] **B1 🔴** (đã sửa trong code, chưa commit; cần khởi động lại Catalog rồi Order) Đơn đã thanh toán không trừ kho, kẹt "Chờ duyệt". Lỗi: `Invalid HTTP method: PATCH` khi Order gọi `CatalogClient.decrementSellableQuantity`; Feign mặc định không hỗ trợ PATCH. Ảnh hưởng mọi đơn đã thanh toán (`OrderPaymentEventServiceImpl:617`), có thể cả bán tại quầy. Sửa: thêm `feign-hc5` hoặc `feign-okhttp`, hoặc đổi endpoint sang POST.
- [x] **B2 🔴** (đã sửa, chưa commit: nút "Thu tiền" ở chi tiết đơn, `POST /orders/{id}/collect-payment`; lựa chọn đổi tên "Khách trả sau") Đơn tạo với "Chưa thu tiền" không thu tiền sau được. API thanh toán trả `ORDER_NOT_DRAFT`, giao diện không có nút thu tiền → đơn treo.
- [ ] **B3 🟠** (tạm bỏ qua) Chuyển khoản: hộp thoại tạo đơn không hiện QR hay mã thanh toán (API có trả `paymentCode`).
- [ ] **B4 🟠** (tạm bỏ qua) Báo giá và đơn không có chi nhánh, ca, quầy. Tiền mặt thu ngoài ca nên không đối soát được.
- [x] **B5 🟠** (đã sửa, chưa commit) Báo giá đã huỷ / từ chối / hết hạn vẫn in được như báo giá hợp lệ; ghi chú nội bộ in ra cho khách.
- [x] **B6 🟡** (đã sửa, chưa commit) Chi tiết đơn không hiện người nhận, SĐT, địa chỉ giao.
- [ ] **B7 🟡** (bỏ, không sửa: không động vào Payment-Service) Tiền thừa không được lưu (`changeAmount = 0`).
- [ ] **B8 🟡** Chậm: chốt giá 3–8 giây, tạo đơn 7–30 giây.
- [~] B9 🟢 (đã định dạng số tiền; tên người thao tác chưa sửa: gateway chỉ chuyển tên đăng nhập, lỗi chung cả hệ thống) Lịch sử hiện tên đăng nhập (pos, inventory) thay vì họ tên; số tổng tiền chưa định dạng.
- [x] B10 🟢 (đã sửa: bắt đúng FeignClientException ở mọi chỗ gọi service khác trong báo giá) Khách không tồn tại trả mã lỗi `REMOTE_SERVICE_ERROR` thay vì `QUOTATION_CUSTOMER_NOT_FOUND`.
- [x] B11 🟢 (đã sửa) Tìm kiếm với `%` hoặc `_` khớp tất cả.
- [x] B12 🟢 (đã sửa, cả hộp thoại Thu tiền) Lỗi "Tiền khách đưa chưa đủ" không tự mất sau khi sửa số tiền.
- [x] B13 🟢 (đã sửa) Tên sản phẩm bị lặp ("X - X 1 Gói").
- [x] B14 🟢 (do StrictMode khi dev; đã thêm bộ nhớ đệm theo đơn) Chi tiết đơn gọi API `by-order` 2 lần.
- [x] **B16 🔴** Đơn giao hàng đủ hàng đã thanh toán kẹt mãi ở PAYMENT_CONFIRMED vì không có nút hoàn tất → (đã thêm nút "Đã giao, hoàn tất đơn" ở chi tiết đơn, chưa commit)
- [x] B15 🟢 (đổi nhãn thành "Chờ xử lý") Đơn đã thanh toán hiện nhãn "Chờ duyệt", dễ hiểu nhầm (không có ai duyệt).

## Lỗ hổng nghiệp vụ cần chốt
- Không có COD và không có luồng thu tiền sau; đơn chuyển khoản không có hạn chờ thanh toán.
- Không giới hạn mức giảm giá, không bắt nhập lý do sửa giá (giảm 99% vẫn chốt được).
- Không giữ hàng khi báo giá đã gửi; số lượng thiếu không tính lại khi chốt giá hoặc tạo đơn.
- Sản phẩm đóng gói vẫn nhận số lượng lẻ (1,56 gói).
- Cờ gấp, ngày giao, ghi chú không chuyển sang đơn.
- Hạn hiệu lực được phép sớm hơn ngày giao. Báo giá "Đã chốt giá" quá hạn không tự hết hạn.
- Giá sản phẩm trên báo giá không cập nhật khi chốt; mở lại thì giữ giá chốt cũ.
- "Đã gửi khách" chỉ là đánh dấu; không lưu bằng chứng khách đồng ý.
- Manager không nhận thông báo khi có báo giá chờ chốt.
- Huỷ đơn thì báo giá vẫn ở "Đã tạo đơn".

## Chưa test
- Hết hạn tự động (cần sửa DB), sản phẩm ngừng bán / đổi giá giữa chừng, tạo nhanh khách, SePay webhook.

Chi tiết: `bao-cao-test-dat-hang-tu-xa.md`

## Test lại 18/12/2026 (sau khi sửa)
- Đạt: B1 (2 đơn kẹt đã sang RESERVED), B2 (thu tiền mặt đơn ORD20261218101224942 → đã thanh toán, thành đơn chờ hàng), B5, B6, B9 (số tiền), B10, B11, B12, B13, B14, B15, B16 (hoàn tất ORD20261218101022884).
- **B8 – nguyên nhân chính là môi trường**: DB và Redis của Order/Payment/Inventory/Catalog/Customer ở 100.99.2.30, ping ~140 ms/lượt. Mọi API tới service ~1,1–1,3 s (kể cả API nhẹ); tạo báo giá 4,5 s, chốt giá 3,1 s, thu tiền > 30 s. Cần đo lại với DB local trước khi kết luận code chậm.
- [ ] **B17 🟠** Thu tiền mất > 30 s nên giao diện báo "Yêu cầu quá thời gian xử lý" dù backend đã thu xong (đơn ORD20261218101224942). Bấm lại thì bị chặn (đơn không còn chờ thanh toán) nên không thu trùng, nhưng người dùng tưởng lỗi.
- Dữ liệu test mới: báo giá BG261218113558071 (đã huỷ).

## Kiểm tra số lượng kho (18/12/2026)
- [x] **B18 🔴** (đã sửa, chưa commit; test thật 18/12 đạt: ORD...120940220 thu tiền giữ 2 gói ở kho tổng, hoàn tất trừ 2 gói ở Kệ D2, sellable và nguyên liệu không đổi; đơn cũ ORD...095611298 hoàn tất trừ 3 gói, sellable được cộng lại 44→47. thanh toán → giữ thành phẩm qua backorders/prepare; hoàn tất → fulfillSale trừ thành phẩm; huỷ → nhả phần giữ; đơn mô hình cũ được trả nguyên liệu + sellable trước) Đơn giao hàng đủ hàng giữ và trừ **nguyên liệu theo BOM** (kho tổng), không giữ/trừ **gói thành phẩm**. Bán tại quầy và giao đơn chờ hàng thì trừ gói thành phẩm trên kệ. Hệ quả: thành phẩm không giảm khi bán giao hàng (bán trùng được), nguyên liệu bị trừ thêm lần nữa dù đã trừ lúc sản xuất. Bằng chứng: ORD20261218101022884 (3 gói) → SALE_OUT vỏ cam −6, bạc hà −42, lá bụi đỏ −252 (đúng BOM × 3); tồn gói "Trà Lá Bụi Đỏ Bạc Hà Cam Hương 1 Gói" không đổi từ 15/12, giữ chỗ = 0 dù ORD20261218095611298 đang "đã giữ hàng".
- Đơn giao hàng trừ `sellable_quantity` của Catalog (−3/đơn), hoàn tất không cộng lại; bán tại quầy không đụng con số này.
- Nhỏ: nhiều sản phẩm chung một nguyên liệu thì dòng giữ chỗ gộp ghi theo sản phẩm cuối cùng.
