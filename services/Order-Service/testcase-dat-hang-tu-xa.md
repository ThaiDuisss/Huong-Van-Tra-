# Test case – Luồng Đặt hàng từ xa (Báo giá → Đơn hàng)

Phạm vi: `QuotationController` / `QuotationServiceImpl` (Order-Service), `QuotationExpiryScheduler`, `OrderServiceImpl.createOrderWithAgreedPrices`,
màn hình `web-app/src/features/remote-order/*` và link "Tạo từ báo giá" trên chi tiết đơn hàng.

## 0. Tóm tắt luồng và quy tắc (để đối chiếu khi test)

```
DRAFT ──(Manager chốt giá)──> PRICED ──(Đã gửi khách)──> SENT ──(Khách đồng ý)──> CONVERTED (tạo đơn ONLINE)
  ^                              │                         │──(Khách từ chối)──> REJECTED
  └────(Manager mở lại)──────────┴─────────────────────────┤──(Scheduler, quá hạn)──> EXPIRED
DRAFT / PRICED / SENT ──(Huỷ)──> CANCELLED
REJECTED / EXPIRED / CANCELLED ──(Sao chép)──> báo giá DRAFT mới
```

| Hành động | API | Trạng thái cho phép | Quyền |
|---|---|---|---|
| Tạo nháp | `POST /api/orders/quotations` | – | `order:create` hoặc SALE_STAFF / MANAGER / SUPER_ADMIN |
| Sửa nháp | `PUT /{id}` | DRAFT | như trên |
| Xem trước chốt giá | `POST /{id}/finalize-preview` | DRAFT | **chỉ MANAGER / SUPER_ADMIN** |
| Chốt giá | `POST /{id}/finalize` | DRAFT | **chỉ MANAGER / SUPER_ADMIN** |
| Đã gửi khách | `POST /{id}/send` | PRICED, chưa quá hạn | sales |
| Mở lại | `POST /{id}/reopen` (lý do) | PRICED, SENT | **chỉ MANAGER / SUPER_ADMIN** |
| Khách từ chối | `POST /{id}/reject` (lý do) | SENT | sales |
| Huỷ | `POST /{id}/cancel` (lý do) | DRAFT, PRICED, SENT | sales |
| Sao chép | `POST /{id}/copy` | REJECTED, EXPIRED, CANCELLED | sales |
| Khách đồng ý → tạo đơn | `POST /{id}/convert` | SENT, chưa quá hạn | sales |
| Danh sách / chi tiết / theo đơn | `GET`, `GET /{id}`, `GET /by-order/{orderId}` | – | sales |

Quy tắc chính:
- Giá sản phẩm lấy từ Catalog; giá chốt mặc định = giá sản phẩm; chỉ Manager sửa giá chốt (> 0).
- Ngày giao dự kiến mặc định = hôm nay + 7; nếu có dòng thiếu hàng và Inventory ước tính ngày có hàng muộn hơn thì = ngày có hàng + 1. Hạn hiệu lực mặc định = hôm nay + 7. Không được ở quá khứ.
- "Quá hạn" = `validUntil < hôm nay` (giờ Asia/Ho_Chi_Minh). Ngày `validUntil` vẫn còn hiệu lực.
- Đơn tạo ra: loại ONLINE, phí giao 0, `allowBackorder = true`, giá dòng = giá chốt, `originalUnitPrice` = giá Catalog lúc tạo đơn.
- Cọc chỉ hợp lệ khi đơn thực sự thiếu hàng (Inventory ước tính `backorder = true`); cọc ≥ tổng tiền thì coi như thu đủ.
- Không API nào trả giá vốn; cảnh báo dưới giá vốn chỉ hiện tên sản phẩm.
- Mọi lần đổi trạng thái ghi một dòng lịch sử (người đổi, thời gian, lý do); hết hạn ghi người đổi = "Hệ thống".

## Dữ liệu chuẩn bị

| Mã | Dữ liệu |
|---|---|
| U1 | Tài khoản SALE_STAFF (có `order:create`) |
| U2 | Tài khoản MANAGER |
| U3 | Tài khoản SUPER_ADMIN |
| U4 | Tài khoản không có `order:create` và không thuộc 3 role trên (vd. thủ kho) |
| C1 | Khách có tên + SĐT |
| C2 | Khách có tên, **không có SĐT** |
| C3 | Khách đã bị xoá / id không tồn tại |
| P1 | Sản phẩm ACTIVE, có giá, tồn khả dụng nhiều (vd. 100) |
| P2 | Sản phẩm ACTIVE, có giá, tồn khả dụng ít (vd. 2) |
| P3 | Sản phẩm ACTIVE, có giá, tồn = 0, có kế hoạch nhập/sản xuất (Inventory ước tính được ngày có hàng) |
| P4 | Variant INACTIVE (hoặc product INACTIVE) |
| P5 | Sản phẩm ACTIVE nhưng chưa có giá bán (null / 0) |
| P6 | Sản phẩm có giá vốn > giá bán dự kiến chốt (để test cảnh báo dưới giá vốn) |
| P7 | Sản phẩm bán theo đơn vị lẻ (kg) để test số lượng thập phân |

---

## 1. Phân quyền & điều hướng

| ID | Điều kiện | Bước | Kết quả mong đợi |
|---|---|---|---|
| PQ-01 | Đăng nhập U1 | Mở menu POS | Có mục "Đặt hàng từ xa", vào được `/pos/remote-orders` |
| PQ-02 | U4 | Truy cập trực tiếp `/pos/remote-orders` | Nếu U4 không thuộc POS_WORKSPACE_ROLES: bị chặn bởi ProtectedRoute. Nếu thuộc nhưng thiếu quyền: danh sách báo lỗi 403 "Thiếu quyền order:create", không lộ dữ liệu |
| PQ-03 | U4 | Gọi trực tiếp lần lượt mọi API ở bảng trên | Tất cả 403 |
| PQ-04 | U1, báo giá DRAFT | Mở chi tiết | Không có ô nhập giá chốt, ngày giao, hạn hiệu lực, nút "Chốt giá"; có dòng "Báo giá đang chờ Manager xem và chốt giá" |
| PQ-05 | U1 | Gọi API `finalize-preview` và `finalize` | 403 "Chỉ Manager được chốt giá báo giá"; báo giá vẫn DRAFT |
| PQ-06 | U1, báo giá PRICED/SENT | Xem chi tiết | Không có nút "Mở lại"; gọi API `reopen` → 403 |
| PQ-07 | U2 | Báo giá DRAFT | Thấy ô sửa giá chốt, chốt giá được |
| PQ-08 | U3 | Lặp PQ-07, mở lại | Thực hiện được như Manager |
| PQ-09 | Token hết hạn khi đang ở màn hình | Bấm bất kỳ thao tác | apiClient refresh token hoặc đưa về đăng nhập; không mất trạng thái báo giá |
| PQ-10 | Không đăng nhập | Gọi API qua gateway | 401 |

## 2. Tạo báo giá nháp

### 2.1 Thành công

| ID | Bước | Kết quả mong đợi |
|---|---|---|
| TN-01 | U1 chọn C1, nhập địa chỉ, thêm P1 ×2, lưu | Toast "Đã tạo báo giá BG…", chuyển sang chi tiết; trạng thái Nháp; mã `BG` + `yyMMddHHmmssSSS`; tổng = giá P1 × 2; lịch sử 1 dòng "Tạo báo giá" (from rỗng → Nháp) |
| TN-02 | Để trống Người nhận + SĐT người nhận | Lưu thành công, người nhận = tên C1, SĐT người nhận = SĐT C1 |
| TN-03 | Nhập Người nhận / SĐT khác khách | Lưu đúng giá trị nhập (đã trim khoảng trắng đầu/cuối) |
| TN-04 | Tích "Khách cần giao gấp" | Danh sách và chi tiết hiện cờ gấp |
| TN-05 | Nhiều sản phẩm (P1, P2, P3) | Số dòng (line no) theo thứ tự thêm; tổng đúng |
| TN-06 | Thêm cùng 1 sản phẩm 2 lần qua ô tìm kiếm | Không tạo dòng mới, số lượng +1 |
| TN-07 | Số lượng thập phân với P7 (vd. 1,5 – gõ dấu phẩy) | Chấp nhận, lưu 1.50; thành tiền đúng |
| TN-08 | Số lượng 1.555 | Lưu 1.56 (làm tròn HALF_UP 2 số lẻ); thành tiền theo 1.56 |
| TN-09 | Ghi chú dài 1000 ký tự, địa chỉ 500 ký tự, người nhận 255, SĐT 30 | Lưu được, không cắt |
| TN-10 | Địa chỉ có khoảng trắng đầu/cuối | Lưu đã trim |
| TN-11 | Ghi chú toàn khoảng trắng | Lưu note = null |
| TN-12 | Tạo nhanh khách mới trong CustomerPicker (tên + SĐT) | Khách được tạo ở Customer-Service và tự chọn vào báo giá |
| TN-13 | Tìm khách theo tên / SĐT | Kết quả chỉ hiện tên + SĐT, **không hiện UUID** |
| TN-14 | Ô tìm sản phẩm | Kết quả hiện tên / SKU / giá, không hiện UUID |

### 2.2 Cảnh báo thiếu hàng khi lập nháp

| ID | Bước | Kết quả mong đợi |
|---|---|---|
| TN-20 | P2 (tồn 2) số lượng 5 | Sau khi lưu dòng hiện "Thiếu 3" |
| TN-21 | P2 số lượng 2 (đúng bằng tồn) | Không cảnh báo thiếu |
| TN-22 | P3 (tồn 0) số lượng 4 | "Thiếu 4" |
| TN-23 | Tắt Inventory-Service rồi lưu | Vẫn lưu được (không chặn); không có cảnh báo thiếu (shortQuantity = 0) |
| TN-24 | Sửa số lượng trên form sau khi đã lưu | Nhãn "Thiếu" biến mất cho tới khi lưu lại, lưu lại thì tính lại |
| TN-25 | Có nhiều kho/chi nhánh cùng tồn P2 | Thiếu = SL − **tổng** tồn khả dụng các dòng trả về (kiểm tra có hợp lý với nghiệp vụ chi nhánh không) |

### 2.3 Validate – UI

| ID | Bước | Kết quả mong đợi |
|---|---|---|
| TN-30 | Không chọn khách, lưu | "Vui lòng chọn khách hàng.", không gọi API |
| TN-31 | Địa chỉ trống / toàn khoảng trắng | "Vui lòng nhập địa chỉ giao hàng." |
| TN-32 | Không có sản phẩm | "Báo giá phải có ít nhất một sản phẩm." |
| TN-33 | Số lượng 0, âm, để trống, chữ | "Số lượng mỗi dòng phải lớn hơn 0." |
| TN-34 | Bấm Lưu 2 lần liên tiếp nhanh | Nút bị khoá "Đang lưu…", chỉ tạo 1 báo giá |
| TN-35 | Nhập quá maxLength | Ô không cho gõ thêm |

### 2.4 Validate – API (gọi thẳng, bỏ qua UI)

| ID | Request | Kết quả mong đợi |
|---|---|---|
| TN-40 | `customerId` null | 400 "Vui lòng chọn khách hàng" |
| TN-41 | `shippingAddress` rỗng / khoảng trắng | 400 "Vui lòng nhập địa chỉ giao hàng" |
| TN-42 | `items` rỗng hoặc null | 400 "Báo giá phải có ít nhất một sản phẩm" |
| TN-43 | Có phần tử `null` trong items | 400 |
| TN-44 | `productVariantId` null | 400 "Vui lòng chọn sản phẩm" |
| TN-45 | `quantity` null / 0 / 0.009 / âm | 400 "Số lượng phải lớn hơn 0" (0.01 là nhỏ nhất hợp lệ) |
| TN-46 | Cùng `productVariantId` xuất hiện 2 lần | 400 `QUOTATION_DUPLICATE_ITEM` "…vui lòng gộp số lượng" |
| TN-47 | Độ dài vượt: địa chỉ 501, note 1001, recipientName 256, recipientPhone 31 | 400 với thông báo tối đa tương ứng |
| TN-48 | Khách C3 (không tồn tại) | 400 `QUOTATION_CUSTOMER_NOT_FOUND` "Không tìm thấy khách hàng" |
| TN-49 | Khách C2 (không SĐT), để trống SĐT người nhận | 400 `QUOTATION_RECIPIENT_REQUIRED` "Vui lòng nhập tên và số điện thoại người nhận" |
| TN-50 | Khách C2, có nhập SĐT người nhận | Thành công |
| TN-51 | Variant id không có trong Catalog | 400 `QUOTATION_PRODUCT_NOT_FOUND` |
| TN-52 | P4 (ngừng bán – variant hoặc product INACTIVE) | 400 "Sản phẩm <tên> đã ngừng bán" (hiện tên, không hiện mã) |
| TN-53 | P5 (chưa có giá / giá 0) | 400 "Sản phẩm <tên> chưa có giá bán, vui lòng cấu hình giá trước" |
| TN-54 | Tắt Customer-Service | 503 "Không lấy được thông tin khách hàng, vui lòng thử lại"; không tạo báo giá |
| TN-55 | Tắt Catalog-Service | 503 "Không lấy được giá sản phẩm, vui lòng thử lại"; không tạo báo giá |
| TN-56 | Gửi `branchId` tuỳ ý | Lưu đúng `branchId`. ⚠ UI hiện **không gửi** branchId → kiểm tra báo giá / đơn tạo từ UI có `branch_id = NULL` và hệ quả (lọc đơn theo chi nhánh, giữ hàng, báo cáo) |

## 3. Sửa báo giá nháp

| ID | Điều kiện | Bước | Kết quả mong đợi |
|---|---|---|---|
| SN-01 | DRAFT | Đổi khách, người nhận, địa chỉ, gấp, ghi chú | Lưu đúng; snapshot tên/SĐT khách cập nhật theo khách mới |
| SN-02 | DRAFT | Đổi số lượng 1 dòng | Thành tiền và tổng tính lại; dòng giữ nguyên id |
| SN-03 | DRAFT | Xoá 1 dòng, thêm sản phẩm khác | Dòng bị xoá biến mất, dòng mới giá chốt = giá sản phẩm |
| SN-04 | DRAFT | Xoá 1 dòng rồi thêm lại **chính sản phẩm đó** trong cùng lần lưu | Lưu thành công, không lỗi khoá duy nhất `(quotation_id, product_variant_id)` |
| SN-05 | DRAFT | Đổi thứ tự sản phẩm (xoá rồi thêm) | line_no đánh lại 1..n theo thứ tự request |
| SN-06 | DRAFT | Giá Catalog P1 vừa đổi, lưu lại nháp | Giá sản phẩm cập nhật theo Catalog mới; giá chốt của dòng **đã có** giữ nguyên (nếu trước đó = giá cũ thì giờ khác giá sản phẩm → hiện "đã sửa giá") |
| SN-07 | DRAFT | Xoá hết dòng, lưu | Bị chặn (UI và API) |
| SN-08 | PRICED / SENT / CONVERTED / REJECTED / EXPIRED / CANCELLED | Mở `/pos/remote-orders/{id}/edit` | Màn hình báo "Chỉ sửa được báo giá ở trạng thái Nháp…" + nút Quay lại |
| SN-09 | Các trạng thái ≠ DRAFT | Gọi `PUT /{id}` | 409 `QUOTATION_INVALID_STATUS` "Không thể sửa báo giá đang ở trạng thái <nhãn>" |
| SN-10 | id không tồn tại / sai định dạng UUID | `PUT` | 404 "Không tìm thấy báo giá" / 404 route không khớp |
| SN-11 | DRAFT, sản phẩm trong báo giá vừa ngừng bán | Lưu lại | 400 "…đã ngừng bán" |
| SN-12 | Sửa nháp **không** ghi lịch sử trạng thái | Kiểm tra lịch sử | Không có dòng mới (chỉ có log hành động QUOTATION_UPDATE) |

## 4. Chốt giá (Manager)

### 4.1 Xem trước & chốt

| ID | Bước | Kết quả mong đợi |
|---|---|---|
| CG-01 | U2 mở DRAFT, không sửa gì, bấm "Chốt giá" | Hộp thoại: tổng = tổng nháp; "Tất cả dòng giữ nguyên giá sản phẩm"; ngày giao = hôm nay+7 (nếu không thiếu); hiệu lực = hôm nay+7 |
| CG-02 | Sửa giá chốt 1 dòng (thấp hơn) | Tổng trên màn hình cập nhật ngay; preview liệt kê dòng đã sửa "giá cũ → giá mới" |
| CG-03 | Sửa giá chốt cao hơn giá sản phẩm | Cho phép, hiện trong danh sách đã sửa |
| CG-04 | Bấm "Khôi phục giá sản phẩm" ở 1 dòng / "(tất cả)" | Giá chốt về lại giá sản phẩm |
| CG-05 | Xác nhận chốt | Trạng thái "Đã chốt giá"; priced_by/priced_at có giá trị; tổng = Σ(giá chốt × SL); lịch sử "Nháp → Đã chốt giá" lý do "Chốt giá, tổng …" |
| CG-06 | Giá chốt < giá vốn (P6) | Preview có cảnh báo vàng "Giá chốt thấp hơn giá vốn: <tên SP>" – **không có con số giá vốn**; vẫn chốt được; lịch sử ghi "Đã xác nhận bán dưới giá vốn: <tên>" |
| CG-07 | Giá chốt = đúng giá vốn | Không cảnh báo (chỉ cảnh báo khi nhỏ hơn) |
| CG-08 | Tắt API giá vốn Catalog | Chốt được, không cảnh báo (bỏ qua) |
| CG-09 | Kiểm tra response mọi API báo giá (DevTools) | Không có trường giá vốn |
| CG-10 | Nhập ngày giao + hiệu lực cụ thể | Lưu đúng ngày đã nhập |
| CG-11 | Ngày giao = hôm nay, hiệu lực = hôm nay | Hợp lệ |
| CG-12 | Hiệu lực trước ngày giao dự kiến | Hiện tại hệ thống cho phép – xác nhận với nghiệp vụ có chấp nhận không |
| CG-13 | Báo giá có dòng thiếu hàng (P3), để trống ngày giao, Inventory ước tính có hàng sau 10 ngày | Ngày giao = ngày có hàng + 1 (= hôm nay + 11) |
| CG-14 | Có thiếu hàng nhưng ước tính có hàng sau 3 ngày | Ngày giao vẫn = hôm nay + 7 (lấy ngày muộn hơn) |
| CG-15 | Có thiếu hàng, Inventory lỗi / không trả ước tính | Ngày giao = hôm nay + 7, không báo lỗi |
| CG-16 | Bấm "Quay lại sửa" trong hộp thoại | Đóng hộp thoại, giá đang nhập vẫn giữ, báo giá vẫn DRAFT |

### 4.2 Validate

| ID | Bước | Kết quả mong đợi |
|---|---|---|
| CG-20 | UI: giá chốt để trống / 0 | Ô đỏ, bấm Chốt giá → "Giá chốt mỗi dòng phải lớn hơn 0.", không gọi API |
| CG-21 | API: `finalUnitPrice` 0 / âm / null | 400 "Giá chốt phải lớn hơn 0" / "Vui lòng nhập giá chốt" |
| CG-22 | API: `itemId` của báo giá khác | 400 `QUOTATION_ITEM_NOT_FOUND` |
| CG-23 | API: `itemId` null | 400 "Thiếu dòng báo giá" |
| CG-24 | API: body rỗng / không gửi body | Chốt với giá hiện tại, ngày mặc định |
| CG-25 | API: chỉ gửi giá 1/3 dòng | 2 dòng còn lại giữ giá chốt hiện tại |
| CG-26 | Ngày giao ở quá khứ (gọi API, UI đã chặn bằng `min`) | 400 "Ngày giao dự kiến không được ở quá khứ" |
| CG-27 | Hiệu lực ở quá khứ | 400 "Hạn hiệu lực không được ở quá khứ" |
| CG-28 | Giá có số lẻ (vd. 10000.005) | Làm tròn 2 số lẻ HALF_UP |
| CG-29 | Chốt giá báo giá ≠ DRAFT | 409 "Không thể chốt giá báo giá đang ở trạng thái …" |
| CG-30 | Sản phẩm trong báo giá ngừng bán / mất giá **sau khi lập nháp**, rồi chốt | Preview vẫn hiện được, nhưng **Xác nhận** báo 400 "…đã ngừng bán" / "…chưa có giá bán"; báo giá vẫn DRAFT |
| CG-31 | Giá Catalog đổi sau khi lập nháp, rồi chốt (không sửa nháp) | ⚠ Giá sản phẩm trên báo giá vẫn là giá cũ lúc lập nháp; preview so sánh với giá cũ. Xác nhận nghiệp vụ có chấp nhận không |
| CG-32 | Tồn kho thay đổi sau khi lập nháp | ⚠ "Thiếu" không được tính lại khi chốt (chỉ tính lúc lưu nháp) → ngày giao gợi ý dựa trên số thiếu cũ |

## 5. Gửi khách & in báo giá

| ID | Điều kiện | Bước | Kết quả mong đợi |
|---|---|---|---|
| GK-01 | PRICED | Bấm "Đã gửi khách" | Trạng thái "Đã gửi khách", sent_at có giá trị, lịch sử "Đã chốt giá → Đã gửi khách" |
| GK-02 | PRICED, hiệu lực = hôm nay | Gửi | Thành công |
| GK-03 | PRICED, hiệu lực đã qua (chỉnh DB `valid_until` = hôm qua) | Gửi | 409 `QUOTATION_EXPIRED` "Báo giá đã quá hạn hiệu lực (dd/MM/yyyy). Vui lòng nhờ Manager mở lại để cập nhật hạn" |
| GK-04 | DRAFT / SENT / trạng thái cuối | Gọi `send` | 409 `QUOTATION_INVALID_STATUS` |
| GK-05 | Bấm "Đã gửi khách" 2 lần nhanh | – | Nút khoá khi đang chạy; lần gọi thứ 2 (nếu lọt) trả 409, chỉ 1 dòng lịch sử |
| IN-01 | PRICED / SENT / CONVERTED | Bấm "In báo giá" | Mở tab mới không khung POS; có mã, khách, người nhận, địa chỉ, dòng hàng với **giá chốt**, tổng, ngày giao, hiệu lực; **không** có giá sản phẩm gốc, giá vốn, UUID |
| IN-02 | – | "In / Lưu PDF" | Hộp thoại in của trình duyệt, PDF trình bày gọn |
| IN-03 | DRAFT | Mở thẳng URL `/print` | "Báo giá chưa được chốt giá nên chưa in được." |
| IN-04 | REJECTED / EXPIRED / CANCELLED | Mở thẳng URL `/print` | ⚠ Hiện trang vẫn in được (chỉ chặn DRAFT) – xác nhận có cần chặn / đóng dấu "Đã huỷ / Hết hạn" không |
| IN-05 | Đơn gấp | In | Thể hiện cờ gấp (nếu thiết kế có) |

## 6. Mở lại (Manager)

| ID | Điều kiện | Bước | Kết quả mong đợi |
|---|---|---|---|
| ML-01 | PRICED | U2 "Mở lại", nhập lý do | Về Nháp; priced_by/priced_at/sent_at = null; lịch sử "Đã chốt giá → Nháp" lý do "Mở lại: …" |
| ML-02 | SENT | Mở lại | Về Nháp tương tự |
| ML-03 | Sau mở lại | Xem giá chốt | **Giữ giá chốt cũ** (không reset về giá sản phẩm) |
| ML-04 | Sau mở lại | Nhân viên sửa SL / thêm SP mới, lưu | Dòng cũ giữ giá chốt, dòng mới giá chốt = giá sản phẩm |
| ML-05 | Sau mở lại | Chốt lại với ngày để trống | Ngày giao / hiệu lực tính lại từ hôm nay (không giữ ngày cũ) |
| ML-06 | – | Lý do trống / toàn khoảng trắng | UI "Vui lòng nhập lý do."; API 400 |
| ML-07 | – | Lý do 501 ký tự (API) | 400 "Lý do tối đa 500 ký tự" |
| ML-08 | DRAFT / CONVERTED / REJECTED / EXPIRED / CANCELLED | Gọi `reopen` | 409 |
| ML-09 | SENT đã quá hạn (chưa bị scheduler quét) | Mở lại → chốt lại với hạn mới → gửi → tạo đơn | Thành công toàn bộ |

## 7. Khách từ chối / Huỷ

| ID | Điều kiện | Bước | Kết quả mong đợi |
|---|---|---|---|
| TC-01 | SENT | "Khách từ chối", nhập lý do | "Khách từ chối"; reject_reason lưu; lịch sử "Khách từ chối: …"; nút "Sao chép thành báo giá mới" hiện ra |
| TC-02 | DRAFT / PRICED | Gọi `reject` | 409 (chỉ SENT); UI không hiện nút |
| TC-03 | – | Lý do trống / > 500 | Như ML-06, ML-07 |
| HY-01 | DRAFT | Huỷ (U1) | "Đã huỷ", cancel_reason lưu, lịch sử |
| HY-02 | PRICED | Huỷ | Thành công |
| HY-03 | SENT | Huỷ | Thành công |
| HY-04 | CONVERTED / REJECTED / EXPIRED / CANCELLED | Gọi `cancel` | 409; UI không có nút Huỷ |
| HY-05 | Trạng thái cuối | Xem chi tiết | Không còn nút Sửa / Chốt / Gửi / Đồng ý / Từ chối / Mở lại |
| HY-06 | – | Đóng hộp thoại lý do khi đang gửi | Escape bị vô hiệu khi đang xử lý; click nền không đóng |

## 8. Sao chép

| ID | Điều kiện | Bước | Kết quả mong đợi |
|---|---|---|---|
| SC-01 | REJECTED | "Sao chép thành báo giá mới" | Tạo báo giá Nháp mã mới, mở trang chi tiết bản sao; cùng khách, người nhận, địa chỉ, gấp, ghi chú, sản phẩm, SL; lịch sử "Sao chép từ báo giá BG…" |
| SC-02 | EXPIRED / CANCELLED | Sao chép | Như SC-01 |
| SC-03 | Bản gốc có giá chốt đã sửa | Sao chép | Bản sao giá chốt = **giá sản phẩm hiện tại**, không mang giá chốt cũ; chưa có ngày giao / hiệu lực |
| SC-04 | Bản gốc có sản phẩm nay đã ngừng bán / mất giá | Sao chép | 400 "…đã ngừng bán" / "…chưa có giá bán"; không tạo bản sao |
| SC-05 | Khách bản gốc đã bị xoá | Sao chép | 400 "Không tìm thấy khách hàng" |
| SC-06 | Khách đổi tên / SĐT sau khi lập bản gốc | Sao chép | Snapshot khách lấy theo dữ liệu mới; người nhận giữ như bản gốc |
| SC-07 | DRAFT / PRICED / SENT / CONVERTED | Gọi `copy` | 400 `QUOTATION_COPY_NOT_ALLOWED` |
| SC-08 | – | Bản gốc sau khi sao chép | Không đổi trạng thái |

## 9. Hết hạn tự động (Scheduler)

Mẹo test: đặt `order.quotation-expiry.delay-ms=60000`, `order.quotation-expiry.initial-delay-ms=10000`, hoặc sửa `valid_until` trong DB.

| ID | Điều kiện | Kết quả mong đợi sau khi scheduler chạy |
|---|---|---|
| HH-01 | SENT, `valid_until` = hôm qua | Chuyển "Hết hạn"; lịch sử "Đã gửi khách → Hết hạn", người đổi "Hệ thống", lý do "Hết hạn hiệu lực ngày dd/MM/yyyy" |
| HH-02 | SENT, `valid_until` = hôm nay | Không đổi |
| HH-03 | PRICED, `valid_until` = hôm qua | Không đổi (scheduler chỉ quét SENT). Không gửi được (GK-03) → phải Mở lại hoặc Huỷ |
| HH-04 | DRAFT / trạng thái cuối quá hạn | Không đổi |
| HH-05 | Nhiều báo giá quá hạn | Tất cả được chuyển; log "Đã chuyển N báo giá quá hạn sang Hết hạn" |
| HH-06 | Báo giá bị soft delete (`is_deleted = 1`) | Không xử lý |
| HH-07 | Đổi múi giờ: 23:30 và 00:30 giờ VN | Quá hạn tính theo ngày Asia/Ho_Chi_Minh, không theo UTC |
| HH-08 | SENT đã quá hạn nhưng scheduler chưa chạy (tối đa 1 giờ) | UI vẫn hiện "Đã gửi khách" + nút "Khách đồng ý"; bấm → 409 `QUOTATION_EXPIRED` hiện trong hộp thoại; "Khách từ chối" / "Huỷ" vẫn làm được |
| HH-09 | Scheduler chạy đúng lúc nhân viên đang tạo đơn cùng báo giá | Khoá dòng: chỉ một bên thắng; không có báo giá vừa EXPIRED vừa có order_id |
| HH-10 | DB lỗi khi quét | Log cảnh báo, lần sau chạy tiếp, ứng dụng không chết |

## 10. Khách đồng ý → tạo đơn (Convert)

### 10.1 Hộp thoại (UI)

| ID | Bước | Kết quả mong đợi |
|---|---|---|
| DH-01 | Mở hộp thoại | Tiêu đề có mã báo giá; "tổng …, miễn phí giao hàng"; mặc định "Chưa thu tiền" |
| DH-02 | Chọn Tiền mặt | Hiện "Số tiền thu" (Thu đủ / Đặt cọc), "Tiền khách đưa", "Cần thu", "Tiền thừa" |
| DH-03 | Báo giá không có dòng thiếu | Radio "Đặt cọc" bị khoá, gợi ý "Đơn đủ hàng phải thu đủ tiền" |
| DH-04 | Báo giá có dòng thiếu | "Đặt cọc" bật được |
| DH-05 | Tiền mặt, thu đủ, khách đưa < tổng | "Tiền khách đưa chưa đủ.", không gọi API |
| DH-06 | Tiền mặt, khách đưa > tổng | Tiền thừa hiển thị đúng |
| DH-07 | Đặt cọc 0 hoặc > tổng | "Tiền cọc phải lớn hơn 0 và không vượt tổng tiền." |
| DH-08 | Tiền mặt + cọc, khách đưa < tiền cọc | "Tiền khách đưa chưa đủ." |
| DH-09 | Chuyển khoản | Không có ô tiền khách đưa |
| DH-10 | Bấm "Tạo đơn hàng" 2 lần nhanh | Nút khoá "Đang tạo đơn…", chỉ 1 đơn |
| DH-11 | API lỗi | Hộp thoại giữ nguyên, hiện lỗi; báo giá vẫn "Đã gửi khách" |
| DH-12 | Thành công | Toast "Đã tạo đơn hàng <mã>"; trạng thái "Đã tạo đơn"; hiện "Đơn hàng <mã> đã được tạo…"; lịch sử "Khách đồng ý, tạo đơn <mã>. Giao dự kiến dd/MM/yyyy" (+ ", ĐƠN GẤP" nếu gấp) |

### 10.2 Ma trận thanh toán × tình trạng hàng (kiểm cả đơn hàng sinh ra)

| ID | Tình trạng hàng lúc tạo đơn | Thu tiền | Kết quả mong đợi |
|---|---|---|---|
| DH-20 | Đủ hàng | Chưa thu | Đơn ONLINE, "Chờ thanh toán", paid = 0, nợ = tổng; không gọi Payment |
| DH-21 | Đủ hàng | Tiền mặt thu đủ | Đơn đã thanh toán; trừ kho; paid = tổng; nợ = 0 |
| DH-22 | Đủ hàng | Tiền mặt, đưa thiếu (gọi API) | 400 "Số tiền thanh toán nhỏ hơn thành tiền của đơn hàng"; **không tạo đơn**, báo giá vẫn SENT |
| DH-23 | Đủ hàng | Chuyển khoản thu đủ | Đơn "Chờ thanh toán" + mã thanh toán; khi SePay báo tiền về → đã thanh toán. ⚠ Kiểm tra nhân viên xem QR/mã chuyển khoản ở đâu (hộp thoại không hiện QR) |
| DH-24 | Đủ hàng | Cọc (gọi API, UI đã khoá) | 400 "Chỉ đơn chờ hàng mới được đặt cọc. Đơn này đủ hàng, vui lòng thu đủ tiền"; không tạo đơn |
| DH-25 | Thiếu hàng | Chưa thu | Đơn tạo, "Chờ thanh toán"; kiểm tra có vào danh sách đơn chờ hàng không |
| DH-26 | Thiếu hàng | Tiền mặt thu đủ | Đơn chờ hàng đã thanh toán đủ; expected_available_at có giá trị; giữ hàng theo luồng backorder |
| DH-27 | Thiếu hàng | Tiền mặt cọc 30% | Đơn chờ hàng, deposit = 30%, paid = cọc, còn lại thu khi giao |
| DH-28 | Thiếu hàng | Chuyển khoản cọc | Đơn chờ hàng; cọc chỉ ghi nhận khi SePay báo (PARTIALLY_PAID) |
| DH-29 | Thiếu hàng | Cọc = đúng tổng | Được chấp nhận như **thu đủ** (tiền mặt: khách đưa ≥ tổng) |
| DH-30 | – | Cọc > tổng (API) | 400 `QUOTATION_INVALID_DEPOSIT` "Tiền cọc không được lớn hơn tổng tiền báo giá" |
| DH-31 | – | Cọc âm / khách đưa âm (API) | 400 "Tiền cọc không được âm" / "Tiền khách đưa không được âm" |
| DH-32 | – | `paymentMethod` lạ (vd. "MOMO") | 400 "Phương thức thanh toán không hợp lệ" / "chưa hỗ trợ"; không tạo đơn |
| DH-33 | – | Body rỗng | Như "Chưa thu tiền" |
| DH-34 | Lúc lập nháp thiếu hàng, **đến lúc tạo đơn đã đủ hàng** | Cọc | ⚠ UI cho chọn cọc (dựa trên "Thiếu" cũ) nhưng API trả "Chỉ đơn chờ hàng mới được đặt cọc…" → phải đổi sang thu đủ |
| DH-35 | Lúc lập nháp đủ hàng, **đến lúc tạo đơn bị thiếu** | – | ⚠ UI khoá cọc dù đơn thực tế là chờ hàng; kiểm tra đơn vẫn tạo được với `allowBackorder` và vào danh sách chờ hàng |

### 10.3 Dữ liệu đơn hàng sinh ra

| ID | Kiểm tra | Kết quả mong đợi |
|---|---|---|
| DH-40 | Loại đơn, phí giao | ONLINE, phí giao 0 |
| DH-41 | Giá từng dòng | actualUnitPrice = giá chốt; originalUnitPrice = giá Catalog **tại thời điểm tạo đơn** |
| DH-42 | Tổng đơn | = tổng báo giá (không giảm giá, không phí ship) |
| DH-43 | Khách / người nhận / SĐT / địa chỉ | Đúng snapshot trên báo giá |
| DH-44 | Thu ngân | = người bấm tạo đơn |
| DH-45 | Thứ tự & số lượng dòng | Khớp báo giá (kể cả số lẻ) |
| DH-46 | Cờ gấp | ⚠ Không truyền sang đơn (chỉ có trong lịch sử báo giá) – xác nhận bộ phận giao hàng có cần thấy không |
| DH-47 | Ngày giao dự kiến của báo giá | ⚠ Không truyền sang đơn – kiểm tra yêu cầu |
| DH-48 | Chi tiết đơn ONLINE tạo từ báo giá | Có link "Tạo từ báo giá BG…" → mở đúng báo giá |
| DH-49 | Đơn ONLINE không tạo từ báo giá | Không hiện link, không lỗi (API 404 bị nuốt) |
| DH-50 | Đơn tại quầy (không ONLINE) | Không gọi `by-order` |
| DH-51 | `GET /by-order/{orderId}` với đơn không từ báo giá | 404 "Đơn hàng này không được tạo từ báo giá" |
| DH-52 | Giá Catalog đổi giữa lúc chốt và lúc tạo đơn | Đơn vẫn dùng giá chốt |
| DH-53 | Sản phẩm ngừng bán giữa lúc chốt và lúc tạo đơn | Ghi nhận hành vi thực tế (convert không kiểm tra lại trạng thái bán như lúc chốt) – xác nhận nghiệp vụ |
| DH-54 | Sản phẩm bị xoá hẳn khỏi Catalog trước khi tạo đơn | Lỗi "Không tìm thấy giá bán của sản phẩm…"; không tạo đơn, báo giá vẫn SENT. ⚠ Thông báo có chứa UUID |

### 10.4 Trạng thái & lỗi khi tạo đơn

| ID | Điều kiện | Kết quả mong đợi |
|---|---|---|
| DH-60 | Báo giá đã CONVERTED, gọi lại `convert` | 400 `QUOTATION_ALREADY_CONVERTED` "Báo giá này đã được tạo đơn hàng" |
| DH-61 | DRAFT / PRICED / REJECTED / EXPIRED / CANCELLED | 409 "Không thể tạo đơn báo giá đang ở trạng thái …" |
| DH-62 | SENT quá hạn | 409 `QUOTATION_EXPIRED` |
| DH-63 | Payment-Service tắt, chọn thu tiền | Lỗi; **không có đơn nào được tạo**, không có saga/outbox mồ côi, báo giá vẫn SENT, bấm lại được |
| DH-64 | Catalog tắt | Lỗi, rollback như DH-63 |
| DH-65 | Inventory tắt, chọn cọc | Lỗi rõ ràng hoặc xử lý như đủ hàng (ước tính null) → cọc bị từ chối; không tạo đơn dở dang |
| DH-66 | Payment trả kết quả nhưng lỗi xảy ra sau đó (giả lập) | Kiểm tra payment ở Payment-Service có bị mồ côi không khi Order rollback |
| DH-67 | Chưa thu tiền → sau đó thanh toán đơn ở màn hình đơn hàng | Thanh toán bình thường như đơn ONLINE khác |
| DH-68 | Huỷ đơn hàng sau khi đã tạo từ báo giá | Báo giá vẫn "Đã tạo đơn" (không tự đổi); link 2 chiều vẫn mở được. Xác nhận nghiệp vụ có muốn khác không |

## 11. Đồng thời / tranh chấp

| ID | Kịch bản | Kết quả mong đợi |
|---|---|---|
| DT-01 | 2 nhân viên cùng bấm "Khách đồng ý" trên 2 máy | Đúng 1 đơn; người thứ 2 nhận "Báo giá này đã được tạo đơn hàng" |
| DT-02 | Manager mở lại trong khi nhân viên đang tạo đơn | Chỉ 1 thao tác thành công; nếu mở lại thắng → tạo đơn 409; nếu tạo đơn thắng → mở lại 409 |
| DT-03 | Nhân viên sửa nháp trong lúc Manager đang xem preview, rồi Manager xác nhận | ⚠ Tổng chốt có thể khác preview. Nếu nhân viên đã xoá dòng Manager đang sửa giá → 400 `QUOTATION_ITEM_NOT_FOUND`. Nếu thêm dòng → dòng mới chốt theo giá sản phẩm. Kiểm tra Manager có được báo / phải tải lại |
| DT-04 | 2 tab cùng báo giá: tab A huỷ, tab B (dữ liệu cũ) bấm "Đã gửi khách" | Tab B nhận 409, hiện lỗi; bấm "Tải lại" ra trạng thái đúng |
| DT-05 | 2 Manager cùng chốt giá 1 báo giá | 1 thành công, 1 nhận 409 |
| DT-06 | Tạo rất nhiều báo giá cùng mili-giây | Mã không trùng (vòng lặp kiểm tra tồn tại); nếu 2 request đua nhau qua được kiểm tra → lỗi unique `uk_quotations_code`, cần thử lại |

## 12. Danh sách & tìm kiếm

| ID | Bước | Kết quả mong đợi |
|---|---|---|
| DS-01 | Mở danh sách | Mới nhất trước; 20 dòng/trang; cột mã, trạng thái, khách, SĐT, gấp, tổng, giao dự kiến, hiệu lực |
| DS-02 | Từ khoá = 1 phần mã BG | Ra đúng báo giá |
| DS-03 | Từ khoá = tên khách (hoa/thường lẫn lộn) | Không phân biệt hoa thường |
| DS-04 | Từ khoá = 1 phần SĐT khách | Ra đúng |
| DS-05 | Từ khoá = tên người nhận / địa chỉ | Không tìm theo các trường này (ghi nhận) |
| DS-06 | Từ khoá có dấu tiếng Việt / có `%` `_` | Kết quả hợp lý, không lỗi |
| DS-07 | Lọc từng trạng thái (7 trạng thái) | Chỉ ra đúng trạng thái |
| DS-08 | Từ ngày / Đến ngày | Lọc theo ngày tạo, tính trọn ngày cuối (giờ VN); báo giá tạo 23:59 ngày cuối vẫn có |
| DS-09 | Từ ngày > Đến ngày | Danh sách rỗng, không lỗi |
| DS-10 | Kết hợp nhiều bộ lọc | Giao các điều kiện |
| DS-11 | Đổi bộ lọc rồi bấm Lọc | Về trang 1 |
| DS-12 | Gõ từ khoá nhưng chưa bấm Lọc | Chưa lọc |
| DS-13 | API `size=1000` / `size=0` / `page=-1` | size bị giới hạn 1..100; page âm → 0 |
| DS-14 | API `status=ABC` | 400 |
| DS-15 | API `customerId` | Lọc theo khách |
| DS-16 | Báo giá soft delete | Không xuất hiện, `GET /{id}` → 404 |
| DS-17 | Backend lỗi | Hiện lỗi, bảng rỗng; "Tải lại" gọi lại |
| DS-18 | Đổi trang nhanh liên tục | Bảng hiển thị đúng trang cuối cùng được chọn (bỏ kết quả cũ về muộn) |
| DS-19 | Bấm dòng | Mở chi tiết |

## 13. Chi tiết & lịch sử

| ID | Bước | Kết quả mong đợi |
|---|---|---|
| CT-01 | Báo giá đi hết vòng: tạo → chốt → gửi → mở lại → chốt → gửi → tạo đơn | Lịch sử đủ 7 dòng theo thời gian tăng dần, mỗi dòng đúng from → to, người thực hiện, lý do |
| CT-02 | Dòng có giá chốt ≠ giá sản phẩm | Được đánh dấu "đã sửa giá" |
| CT-03 | Id không tồn tại / UUID sai | "Không tìm thấy báo giá" + nút "Về danh sách", "Thử lại" |
| CT-04 | Nút hiển thị theo trạng thái × vai trò | Đúng bảng: DRAFT (Sửa, Huỷ, [Manager: Chốt giá]); PRICED (In, Đã gửi khách, Huỷ, [Manager: Mở lại]); SENT (In, Khách từ chối, Khách đồng ý, Huỷ, [Manager: Mở lại]); CONVERTED (In); REJECTED/EXPIRED/CANCELLED (Sao chép) |
| CT-05 | Không chỗ nào trên màn hình hiện UUID | Đạt |
| CT-06 | Lý do có ký tự đặc biệt / HTML (`<script>`) | Hiển thị dạng text, không thực thi |
| CT-07 | Log hành động (action log) | Có các action QUOTATION_CREATE / UPDATE / FINALIZE / SEND / REOPEN / REJECT / CANCEL / COPY / CONVERT với đúng id |

## 14. Phi chức năng / hồi quy

| ID | Kiểm tra | Kết quả mong đợi |
|---|---|---|
| NF-01 | Flyway migration `V20261214120000__add_quotations` trên DB sạch và DB đang có dữ liệu | Chạy được; `ddl-auto: validate` không lỗi |
| NF-02 | Màn hình ở 1280px và nhỏ hơn | Bố cục không vỡ, bảng cuộn ngang được |
| NF-03 | Phím tắt POS khi đang gõ trong ô báo giá | Không bị kích hoạt |
| NF-04 | Hồi quy bán tại quầy (POS) và đơn chờ hàng | `createNewOrder` dùng chung không bị ảnh hưởng: đơn tại quầy vẫn lấy giá Catalog, đơn offline vẫn giữ giá đã in |
| NF-05 | Gọi API qua gateway với header nội bộ giả | Bị từ chối (chữ ký HMAC sai) |
| NF-06 | Báo giá 50+ dòng | Lưu / chốt / tạo đơn trong thời gian chấp nhận được |

---

### Các điểm ⚠ nên xác nhận với nghiệp vụ / dev (phát hiện khi đọc code)

1. UI không gửi `branchId` → báo giá và đơn hàng tạo ra có `branch_id = NULL` (TN-56).
2. "Thiếu hàng" chỉ tính lúc lưu nháp, không tính lại khi chốt / tạo đơn → ngày giao gợi ý và việc bật/tắt "Đặt cọc" có thể sai (CG-32, DH-34, DH-35).
3. Giá sản phẩm trên báo giá không cập nhật khi chốt nếu Catalog đổi giá sau lúc lập nháp (CG-31).
4. Báo giá PRICED quá hạn không tự hết hạn (HH-03).
5. Trang in mở được cho báo giá đã huỷ / từ chối / hết hạn (IN-04).
6. Cờ gấp và ngày giao dự kiến không truyền sang đơn hàng (DH-46, DH-47).
7. Hộp thoại tạo đơn không hiện QR / mã chuyển khoản khi chọn Chuyển khoản (DH-23).
8. Manager không được báo nếu nháp bị sửa giữa lúc xem trước và xác nhận chốt giá (DT-03).
