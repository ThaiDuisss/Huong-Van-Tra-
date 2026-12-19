# Báo cáo test – Luồng Đặt hàng từ xa

- **Ngày test:** 18/12/2026, 10:00–10:20
- **Môi trường:** web `localhost:5173`, gateway `localhost:8080`. Các service đang chạy: Discovery, Gateway, Identity, Order, Catalog, Customer, Inventory, Payment.
- **Tài khoản:** nhân viên POS (SALE_STAFF), sau đó Manager (do người dùng đăng nhập).
- **Cách test:** thao tác trên giao diện ở Chrome. Các case nhập sai, phân quyền và tranh chấp được gọi qua `apiClient` của chính ứng dụng, tức là cùng phiên đăng nhập.
- **Kịch bản dùng:** `test-tay-dat-hang-tu-xa.md`

## 1. Kết quả theo kịch bản

| TC | Nội dung | Kết quả | Ghi chú |
|---|---|---|---|
| TC1 | Luồng chuẩn, trả đủ tiền mặt | ⚠ **Đạt phần báo giá, lỗi phần đơn** | Báo giá chạy đúng hết các bước. Đơn ORD20261218101022884 đã thanh toán nhưng **trừ kho thất bại**, đơn kẹt ở "Chờ duyệt" (xem B1) |
| TC2 | Manager sửa giá, dưới giá vốn, chưa thu tiền | ⚠ Đạt có lỗ hổng | Giá chốt, cảnh báo giá vốn, ĐƠN GẤP đúng. Nhưng đơn "Chưa thu tiền" **không có cách nào thu tiền sau** (xem B2) |
| TC3 | Thiếu hàng, đặt cọc, đơn chờ hàng | ✅ Đạt | Hiện "Thiếu 28". Cọc 30% đúng. Đơn vào "Đơn đang đợi hàng", còn phải thu 51.009.000 |
| TC4 | Mở lại → sửa → chốt lại → tạo đơn | ✅ Đạt | Dòng cũ giữ giá chốt, dòng mới lấy giá sản phẩm, ngày tính lại. Chuyển khoản không hiện QR (xem B3) |
| TC5 | Khách từ chối → sao chép | ✅ Đạt | Bản sao lấy lại giá sản phẩm hiện tại, bản gốc giữ trạng thái "Khách từ chối" |
| TC6 | Huỷ, chặn sửa và in theo URL | ⚠ Đạt có lỗ hổng | Huỷ đúng, trang sửa bị chặn, báo giá Nháp bị chặn in. Nhưng **báo giá đã huỷ vẫn in được** như báo giá hợp lệ |
| TC7 | Hết hạn hiệu lực | ◐ Test một phần | Hiệu lực = hôm nay thì gửi được; hiệu lực ở quá khứ bị chặn. **Chưa test** tác vụ tự hết hạn vì không sửa DB dùng chung (xem mục 5) |
| TC8 | Khách không có SĐT | ⏭ Bỏ qua | Cả 134 khách đều có SĐT. Chưa test tạo nhanh khách mới |
| TC9 | Sản phẩm ngừng bán / đổi giá giữa chừng | ⏭ Bỏ qua | Phải sửa danh mục dùng chung. Chỉ test được trường hợp sản phẩm không tồn tại (báo lỗi đúng) |
| TC10 | Bấm trùng, tranh chấp | ✅ Đạt | 2 lệnh tạo đơn cùng lúc chỉ ra 1 đơn, lệnh kia báo "đã được tạo đơn". Tạo đơn và Mở lại cùng lúc: tạo đơn thắng, mở lại nhận 409 |
| TC11 | Danh sách, tìm kiếm | ✅ Đạt | Tìm theo mã, tên (không phân biệt hoa thường), SĐT, trạng thái, khoảng ngày đều đúng. Gõ `%` thì ra tất cả (lỗi nhỏ) |
| TC12 | Phân quyền | ✅ Đạt | Nhân viên gọi chốt giá / xem trước / mở lại đều bị 403. Thao tác sai trạng thái trả 409 với thông báo tiếng Việt rõ ràng |

**Validate khi tạo báo giá qua API (10/10 đạt):** thiếu khách, địa chỉ trống, không có sản phẩm, sản phẩm trùng, số lượng 0.009 hoặc âm, sản phẩm không tồn tại, độ dài vượt giới hạn, giá chốt 0, ngày ở quá khứ, dòng báo giá của báo giá khác, cọc lớn hơn tổng, phương thức "MOMO", tiền khách đưa nhỏ hơn tiền cọc. Khi tạo đơn lỗi, báo giá vẫn ở "Đã gửi khách" và không sinh đơn dở.
**Giá vốn:** không xuất hiện trong bất kỳ response nào; cảnh báo chỉ hiện tên sản phẩm. ✅

## 2. Lỗi tìm thấy

| # | Mức độ | Lỗi | Bằng chứng / cách tái hiện |
|---|---|---|---|
| **B1** | 🔴 Nghiêm trọng (không riêng luồng này) | Đơn đã thanh toán **không trừ kho**, kẹt ở "Chờ duyệt" | ORD20261218101022884 có `inventoryProcessingStatus = FAILED`, lý do: `Invalid HTTP method: PATCH executing PATCH http://catalog-service/internal/catalog/product-variants/…/sellable/decrement`. Tồn SP vẫn 514. Đơn tạo trước đó ORD20261218095611298 cũng bị. Nguyên nhân: `CatalogClient.decrementSellableQuantity` dùng `@PatchMapping`, mà Feign mặc định (HttpURLConnection) không hỗ trợ PATCH. Gọi từ `OrderPaymentEventServiceImpl:617`, là bước hoàn tất đơn đã thanh toán dùng chung, nên **có thể ảnh hưởng cả bán tại quầy**. Hướng sửa: thêm `feign-hc5` hoặc `feign-okhttp`, hoặc đổi endpoint sang POST |
| **B2** | 🔴 Nghiêm trọng (nghiệp vụ) | Đơn tạo với "Chưa thu tiền" **không thu tiền sau được** | ORD20261218101224942 ở "Chờ thanh toán", không có bản ghi thanh toán. Gọi `POST /orders/pos/{id}/checkout` trả `400 ORDER_NOT_DRAFT`. Giao diện Đơn hàng không có nút thu tiền. Đơn bị treo vĩnh viễn |
| **B3** | 🟠 Cao | Chuyển khoản: hộp thoại **không hiện QR / mã chuyển khoản** | Tạo đơn TC4 bằng chuyển khoản: API có trả `paymentCode HVTRA261218101537871` và `amountDue 677.292`, nhưng giao diện chỉ hiện toast "Đã tạo đơn…". Nhân viên không có gì để gửi khách |
| **B4** | 🟠 Cao | Báo giá và đơn **không có chi nhánh, ca, quầy** | Mọi báo giá có `branchId = null` (giao diện không gửi). Đơn sinh ra có `branchId`, `shiftId`, `terminalId` đều null. Tiền mặt 351.876 ở TC1 **không thuộc ca nào**, nên không đối soát được khi chốt ca; báo cáo theo chi nhánh cũng sai |
| **B5** | 🟠 Cao | Báo giá **Đã huỷ** vẫn in ra như báo giá hợp lệ | Mở `/pos/remote-orders/{id}/print` của BG261218100522825 (Đã huỷ): in đủ giá, tổng, không có dấu "ĐÃ HUỶ". Trang in chỉ chặn trạng thái Nháp |
| B6 | 🟡 Trung bình | Chi tiết đơn hàng không hiện **người nhận, SĐT, địa chỉ giao** | Panel "Chi tiết đơn hàng" ở màn Tất cả đơn hàng không có các trường này, dù API có `recipientName` và `shippingAddress` |
| B7 | 🟡 Trung bình | Tiền thừa không được lưu | TC1 khách đưa 400.000 cho đơn 351.876, hộp thoại hiện tiền thừa 48.124, nhưng đơn lưu `changeAmount = 0` |
| B8 | 🟡 Trung bình | Chậm | Xem trước chốt giá mất khoảng 2–4 giây, chốt giá 3–8 giây, tạo đơn 7–30 giây (đơn có cọc khoảng 30 giây) |
| B9 | 🟢 Nhỏ | Lịch sử hiện tên đăng nhập thay vì họ tên | "· pos", "· inventory". Lý do ghi tổng chưa định dạng: "Chốt giá, tổng 351876" |
| B10 | 🟢 Nhỏ | Khách không tồn tại trả mã lỗi `REMOTE_SERVICE_ERROR` (404) thay vì `QUOTATION_CUSTOMER_NOT_FOUND` | Nội dung thông báo vẫn đúng |
| B11 | 🟢 Nhỏ | Tìm kiếm với `%` hoặc `_` khớp tất cả | Không escape ký tự đại diện của LIKE |
| B12 | 🟢 Nhỏ | Hộp thoại tạo đơn: lỗi "Tiền khách đưa chưa đủ." không tự mất sau khi đã sửa số tiền | Lỗi chỉ mất ở lần bấm "Tạo đơn hàng" tiếp theo |
| B13 | 🟢 Nhỏ | Tên sản phẩm bị lặp | "Trà Lá Bụi Đỏ Bạc Hà Cam Hương - Trà Lá Bụi Đỏ Bạc Hà Cam Hương 1 Gói" |
| B14 | 🟢 Nhỏ | Chi tiết đơn gọi API `by-order` 2 lần mỗi lần mở; link "Tạo từ báo giá" hiện chậm | |

## 3. Lỗ hổng nghiệp vụ

### A. Tiền và thanh toán
1. **Không có luồng thu tiền sau** cho đơn "Chưa thu tiền" (B2). Cần quyết định: bỏ lựa chọn "Chưa thu tiền", hoặc làm màn thu tiền cho đơn đang chờ thanh toán (tiền mặt, QR, thu khi giao – COD).
2. **Không có COD (thu tiền khi giao)**, dù đây là cách thanh toán phổ biến nhất của đơn đặt từ xa. Hiện chỉ có tiền mặt tại quầy, chuyển khoản hoặc chưa thu.
3. **Chuyển khoản không có QR để gửi khách** (B3). Đơn chuyển khoản không có hạn chờ (`expiresAt = null`), nên khách không chuyển thì đơn treo mãi.
4. **Tiền mặt thu ngoài ca** (B4), không đối soát được.
5. Đơn đủ hàng thì bắt buộc thu đủ, không được cọc. Với đơn lớn đặt từ xa có thể chưa hợp lý; cần nghiệp vụ xác nhận.

### B. Giá và duyệt giá
6. **Không giới hạn mức giảm giá.** Manager giảm 145.740 → 1.000 (−99%) vẫn chốt được, chỉ có cảnh báo vàng. Không bắt nhập lý do sửa giá, không có cấp duyệt cao hơn khi bán dưới giá vốn.
7. **Giá sản phẩm trên báo giá không cập nhật khi chốt** nếu Catalog đổi giá sau lúc lập nháp. Dòng "giá cũ → giá mới" khi đó so với giá cũ.
8. Mở lại báo giá thì **giữ giá chốt cũ** của dòng cũ. Nếu Catalog đã tăng giá, Manager dễ chốt lại theo giá cũ mà không để ý.
9. Không có giảm giá theo đơn, khuyến mãi hay điểm thành viên trong luồng báo giá; đơn cũng không tích điểm cho khách. Cần xác nhận là cố ý hay thiếu.

### C. Hàng hoá
10. **Không giữ hàng** khi báo giá đã gửi khách. Giá thì khoá nhưng hàng thì không: trong thời gian hiệu lực, quầy có thể bán hết hàng.
11. **Số lượng thiếu chỉ tính lúc lưu nháp**, không tính lại khi chốt hoặc tạo đơn. Nút "Đặt cọc" có thể bị bật hoặc khoá sai, và ngày giao gợi ý dựa trên số liệu cũ.
12. **Cho nhập số lượng lẻ với sản phẩm đóng gói.** "Trà Gừng … 1 Gói" nhận 1,555 và làm tròn thành 1,56 gói. Không kiểm tra đơn vị có cho phép số lẻ không.
13. Ngày có hàng ước tính trả 10:16 cùng ngày cho dòng thiếu 28 gói, có vẻ không thực tế; ngày giao vẫn là hôm nay + 7.

### D. Thông tin giao hàng
14. **Cờ gấp, ngày giao dự kiến, ghi chú không chuyển sang đơn.** Chúng chỉ nằm trong lịch sử báo giá. Bộ phận giao hàng nhìn đơn không biết đơn gấp hay ngày phải giao.
15. **Chi tiết đơn không hiện địa chỉ giao** (B6).
16. Không có phí ship tuỳ chọn (luôn miễn phí) và không chọn đơn vị vận chuyển.

### E. Vòng đời và hiệu lực
17. **Hạn hiệu lực có thể trước ngày giao dự kiến** (đã chốt được với hiệu lực 20/12 và giao 21/12).
18. **Báo giá "Đã chốt giá" quá hạn không tự chuyển Hết hạn.** Chỉ báo giá "Đã gửi khách" bị quét; báo giá chốt rồi nhưng chưa gửi sẽ treo.
19. Sau khi Mở lại, màn hình vẫn hiện ngày giao và hạn hiệu lực cũ dù báo giá đã về Nháp.
20. Huỷ hoặc trả hàng đơn sau khi tạo từ báo giá thì báo giá vẫn "Đã tạo đơn". Không có trạng thái phản ánh việc đơn bị huỷ (theo code, chưa test thực tế).
21. Bản sao không ghi ngược lại trên báo giá gốc ("đã sao chép thành BG…"), nên khó truy vết.

### F. Gửi khách và bằng chứng
22. **"Đã gửi khách" chỉ là đánh dấu.** Hệ thống không gửi qua Zalo, SMS hay email, và không lưu đã gửi qua kênh nào.
23. Không lưu bằng chứng khách đồng ý (người xác nhận, kênh, thời điểm, ảnh tin nhắn).
24. **Ghi chú nội bộ in ra cho khách.** Chỉ có một ô "Ghi chú", nên ghi chú cho nhân viên cũng xuất hiện trên bản in.
25. Bản in không có thông tin cửa hàng như địa chỉ, SĐT, MST, tài khoản ngân hàng, hay chữ ký người lập / người duyệt.

### G. Vận hành
26. **Manager không nhận thông báo** khi có báo giá chờ chốt giá, phải tự vào danh sách và lọc "Nháp". Nhân viên cũng không được báo khi Manager đã chốt.
27. Không có báo cáo tỉ lệ chuyển đổi báo giá → đơn, hay lý do từ chối.
28. Không phân quyền theo chi nhánh: nhân viên xem được báo giá của mọi chi nhánh (vì không có chi nhánh).

## 4. Dữ liệu test đã tạo (tất cả cho khách Hoàng Văn Phong; ghi chú bắt đầu bằng "TEST")

| Báo giá | Trạng thái cuối | Đơn hàng |
|---|---|---|
| BG261218100352746 (TC1) | Đã tạo đơn | ORD20261218101022884 – đã thanh toán tiền mặt, **kẹt Chờ duyệt / trừ kho FAILED** |
| BG261218100504461 (TC2) | Đã tạo đơn | ORD20261218101224942 – Chờ thanh toán, không thu được (B2) |
| BG261218100509310 (TC3) | Đã tạo đơn | ORD20261218101401173 – đơn chờ hàng, đã cọc 21.861.000 |
| BG261218100513806 (TC4) | Đã tạo đơn | ORD20261218101530825 – chuyển khoản, chờ thanh toán |
| BG261218100518311 (TC5) | Khách từ chối | – |
| BG261218101600840 (bản sao TC5) | Nháp | – |
| BG261218100522825 (TC6) | Đã huỷ | – |
| "TEST TC7 hết hạn PRICED" | Đã huỷ | – |
| "TEST TC7 hết hạn SENT" | Nháp | – |
| "TEST TC10 tranh chấp" | Đã tạo đơn | ORD20261218101613785 – chờ thanh toán |
| "TEST TC10 race2" | Đã tạo đơn | ORD20261218101628768 – chờ thanh toán |
| "TEST sửa nháp" | Nháp | – |

Các đơn ở "Chờ thanh toán" và "Chờ duyệt" nên được huỷ hoặc dọn sau khi sửa B1, B2. Đơn chờ hàng ở TC3 đang có một phần giữ hàng.

## 5. Chưa test được – cần làm tay

| Nội dung | Lý do | Cách test |
|---|---|---|
| Tác vụ tự chuyển Hết hạn (TC7 bước 1–5) | Cần sửa `valid_until` trong DB dev dùng chung, và máy không có MySQL client | `UPDATE quotations SET valid_until = CURDATE() - INTERVAL 1 DAY WHERE quotation_code = '…';` rồi chạy Order-Service với `--order.quotation-expiry.delay-ms=60000` |
| Sản phẩm ngừng bán hoặc đổi giá giữa chừng (TC9) | Phải sửa danh mục dùng chung | Theo TC9 trong `test-tay-dat-hang-tu-xa.md` |
| Tạo nhanh khách mới, khách không SĐT (TC8) | Không có dữ liệu, và không muốn tạo khách rác | Thao tác trong ô chọn khách |
| Tiền chuyển khoản về qua SePay, thu phần còn lại của đơn chờ hàng | Cần webhook SePay, Debezium, nhập hàng | Sau khi sửa B1 |
| Giao diện ở màn hình nhỏ hơn 1280px, phím tắt | Ngoài phạm vi lần này | – |

## 6. Đề xuất ưu tiên
1. Sửa **B1** (PATCH qua Feign) trước tiên, vì đang chặn trừ kho của mọi đơn đã thanh toán.
2. Chốt nghiệp vụ thanh toán cho đơn từ xa: **thu tiền sau, COD, hiện QR chuyển khoản** (B2, B3).
3. Gắn **chi nhánh và ca** cho báo giá và đơn (B4).
4. Chuyển **gấp, ngày giao, ghi chú giao hàng** sang đơn, và hiện địa chỉ giao trên chi tiết đơn.
5. Chặn in báo giá đã huỷ / hết hạn / bị từ chối; tách ghi chú nội bộ với ghi chú gửi khách.
6. Thêm giới hạn giảm giá hoặc bắt nhập lý do sửa giá; kiểm tra hạn hiệu lực không sớm hơn ngày giao; cho báo giá "Đã chốt giá" quá hạn tự hết hạn.
