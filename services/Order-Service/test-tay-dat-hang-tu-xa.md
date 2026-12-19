# Test tay – Luồng Đặt hàng từ xa (bản rút gọn)

12 kịch bản, chạy theo thứ tự, mất khoảng 60–90 phút. Mỗi kịch bản đi trọn một nhánh của luồng. Các lỗi nhập liệu và kiểm tra quyền được lồng vào bước của kịch bản, không tách riêng.

## Chuẩn bị

| Mã | Cần có |
|---|---|
| **NV** | Tài khoản nhân viên bán hàng (SALE_STAFF) |
| **QL** | Tài khoản Manager |
| **K1** | Khách có tên và SĐT |
| **K2** | Khách có tên, **không có SĐT** |
| **SP-A** | Sản phẩm còn bán, có giá, tồn nhiều (≥ 50) |
| **SP-B** | Sản phẩm còn bán, có giá, tồn ít (vd. 2) |
| **SP-C** | Sản phẩm có giá vốn cao (để chốt giá thấp hơn giá vốn) |

Mở 2 trình duyệt (hoặc 1 cửa sổ thường + 1 ẩn danh): một cái đăng nhập **NV**, một cái đăng nhập **QL**.
Ghi lại tồn kho ban đầu của SP-A và SP-B để đối chiếu sau khi tạo đơn.

---

## TC1. Luồng chuẩn: khách đồng ý, trả đủ tiền mặt

| Bước | Ai | Thao tác | Kết quả mong đợi |
|---|---|---|---|
| 1 | NV | Menu **Đặt hàng từ xa** → **Tạo báo giá** | Mở form tạo báo giá |
| 2 | NV | Bấm **Lưu báo giá nháp** khi chưa nhập gì | Báo lỗi đỏ ở 3 chỗ: chưa chọn khách, chưa nhập địa chỉ, chưa có sản phẩm |
| 3 | NV | Chọn K1, nhập địa chỉ, để trống Người nhận và SĐT người nhận | Ô người nhận gợi ý mờ tên và SĐT của K1 |
| 4 | NV | Tìm SP-A, thêm 2 lần | Chỉ có 1 dòng, số lượng = 2 |
| 5 | NV | Sửa số lượng thành 0, bấm Lưu | Báo "Số lượng mỗi dòng phải lớn hơn 0." |
| 6 | NV | Sửa số lượng thành 3, bấm Lưu | Toast "Đã tạo báo giá BG…", sang trang chi tiết. Trạng thái **Nháp**. Người nhận = tên và SĐT K1. Tổng = giá SP-A × 3. Lịch sử có 1 dòng "Tạo báo giá" |
| 7 | NV | Xem các nút | Có Sửa, Huỷ. **Không** có ô giá chốt, không có nút Chốt giá, không có nút In. Có dòng "Báo giá đang chờ Manager…" |
| 8 | QL | Mở báo giá đó (tìm theo mã ở danh sách) | Thấy ô Giá chốt, Ngày giao, Hiệu lực đến, nút **Chốt giá** |
| 9 | QL | Không sửa gì, bấm **Chốt giá** | Hộp thoại: "Tất cả dòng giữ nguyên giá sản phẩm". Giao dự kiến = hôm nay + 7. Hiệu lực đến = hôm nay + 7 |
| 10 | QL | **Xác nhận chốt giá** | Trạng thái **Đã chốt giá**. Lịch sử thêm dòng "Nháp → Đã chốt giá" |
| 11 | NV | Tải lại trang chi tiết | Còn nút In, Đã gửi khách, Huỷ. **Không** có nút Mở lại |
| 12 | NV | **In báo giá** | Tab mới hiện bản in: có giá chốt, tổng, ngày giao, hiệu lực. **Không** có cột giá sản phẩm gốc, không có mã kỹ thuật dạng UUID |
| 13 | NV | **Đã gửi khách** | Trạng thái **Đã gửi khách**. Hiện nút Khách từ chối, Khách đồng ý tạo đơn |
| 14 | NV | **Khách đồng ý, tạo đơn** → Tiền mặt | Ô "Đặt cọc" bị khoá, kèm gợi ý "Đơn đủ hàng phải thu đủ tiền" |
| 15 | NV | Nhập tiền khách đưa nhỏ hơn tổng, bấm **Tạo đơn hàng** | Báo "Tiền khách đưa chưa đủ.", chưa tạo đơn |
| 16 | NV | Nhập tiền khách đưa lớn hơn tổng | Tiền thừa hiện đúng |
| 17 | NV | **Tạo đơn hàng** | Toast "Đã tạo đơn hàng …". Trạng thái **Đã tạo đơn**. Chỉ còn nút In. Lịch sử có dòng "Khách đồng ý, tạo đơn <mã>. Giao dự kiến …" |
| 18 | NV | Vào màn **Đơn hàng**, mở đơn vừa tạo | Đơn giao hàng (ONLINE), phí giao 0, đã thanh toán, giá từng dòng = giá chốt, người nhận và địa chỉ đúng. Có link **"Tạo từ báo giá BG…"**, bấm vào thì về đúng báo giá |
| 19 | – | Kiểm tra tồn SP-A | Giảm 3 |

## TC2. Manager sửa giá, giá dưới giá vốn, khách để chưa thu tiền

| Bước | Ai | Thao tác | Kết quả mong đợi |
|---|---|---|---|
| 1 | NV | Tạo báo giá: K1, SP-A × 2, SP-C × 1, tích **Khách cần giao gấp**, nhập Người nhận và SĐT khác K1 | Lưu được. Người nhận lưu đúng giá trị vừa nhập. Danh sách hiện biểu tượng ⚡ |
| 2 | QL | Giá chốt SP-A: giảm 10%. Giá chốt SP-C: thấp hơn giá vốn | Tổng trên màn hình đổi ngay. Dòng đã sửa có link "Khôi phục giá sản phẩm" |
| 3 | QL | Xoá trắng giá 1 dòng, bấm Chốt giá | Báo "Giá chốt mỗi dòng phải lớn hơn 0." |
| 4 | QL | Nhập lại giá. Chọn Ngày giao = hôm nay + 3, Hiệu lực = hôm nay + 2. Bấm **Chốt giá** | Hộp thoại: liệt kê 2 dòng "giá cũ → giá mới". Có cảnh báo vàng "Giá chốt thấp hơn giá vốn: <tên SP-C>" (không hiện số giá vốn). Ngày giao và hiệu lực đúng như đã nhập |
| 5 | QL | **Quay lại sửa** | Hộp thoại đóng, giá vừa nhập vẫn còn |
| 6 | QL | Chốt giá lại → **Xác nhận** | Đã chốt giá. Giá chốt và tổng đúng. Lịch sử có "Đã xác nhận bán dưới giá vốn: …" |
| 7 | NV | Đã gửi khách → Khách đồng ý → để **Chưa thu tiền** → Tạo đơn | Đã tạo đơn. Lịch sử có chữ "ĐƠN GẤP" |
| 8 | NV | Mở đơn ở màn Đơn hàng | Trạng thái **chờ thanh toán**, đã trả 0, nợ = tổng. Giá dòng = giá chốt đã giảm |
| 9 | NV | Thanh toán đơn đó ở màn Đơn hàng | Thanh toán bình thường |

## TC3. Thiếu hàng: đặt cọc, đơn chờ hàng

| Bước | Ai | Thao tác | Kết quả mong đợi |
|---|---|---|---|
| 1 | NV | Tạo báo giá: K1, SP-B × 5 (tồn 2) | Sau khi lưu, dòng SP-B hiện **"Thiếu 3"** |
| 2 | QL | Chốt giá, để trống ngày giao | Ngày giao dự kiến ≥ hôm nay + 7 (muộn hơn nếu kho ước tính ngày có hàng xa hơn) |
| 3 | NV | Gửi khách → Khách đồng ý → Tiền mặt | Ô **Đặt cọc** bật được, gợi ý "…được thu cọc trước" |
| 4 | NV | Chọn Đặt cọc, nhập cọc lớn hơn tổng | Báo "Tiền cọc phải lớn hơn 0 và không vượt tổng tiền." |
| 5 | NV | Nhập cọc = 30% tổng, tiền khách đưa nhỏ hơn tiền cọc | Báo "Tiền khách đưa chưa đủ." |
| 6 | NV | Tiền khách đưa = tiền cọc → **Tạo đơn hàng** | Đã tạo đơn |
| 7 | NV | Mở màn **Đơn chờ hàng** | Đơn có mặt. Đã cọc = 30%, còn lại = 70%, có ngày dự kiến có hàng |
| 8 | NV | (tuỳ chọn) Nhập hàng SP-B cho đủ, rồi thu phần còn lại | Đơn đi tiếp theo luồng chờ hàng có sẵn |

> Nếu có thời gian: lặp TC3 nhưng chọn **Chuyển khoản + Đặt cọc**. Kiểm tra tiền cọc chỉ được ghi nhận sau khi SePay báo tiền về, và xem nhân viên lấy QR hoặc mã chuyển khoản ở đâu.

## TC4. Mở lại báo giá để sửa

| Bước | Ai | Thao tác | Kết quả mong đợi |
|---|---|---|---|
| 1 | NV + QL | Tạo báo giá SP-A × 2, QL chốt giá SP-A thấp hơn giá sản phẩm, NV bấm Đã gửi khách | Đã gửi khách |
| 2 | QL | **Mở lại**, để trống lý do, xác nhận | Báo "Vui lòng nhập lý do." |
| 3 | QL | Nhập lý do "Khách muốn thêm hàng" → Mở lại | Trạng thái **Nháp**. Lịch sử "Đã gửi khách → Nháp, Mở lại: Khách muốn thêm hàng". Ngày gửi và ngày chốt bị xoá |
| 4 | NV | **Sửa sản phẩm / giao hàng**: đổi SP-A thành × 4, thêm SP-B × 1, lưu | SP-A **giữ giá chốt cũ** (vẫn thấp hơn giá sản phẩm). SP-B giá chốt = giá sản phẩm |
| 5 | QL | Chốt lại, để trống ngày | Ngày giao và hiệu lực tính lại từ hôm nay |
| 6 | NV | Gửi khách → Khách đồng ý → Tiền mặt thu đủ → Tạo đơn | Thành công. Lịch sử đủ các bước theo đúng thứ tự thời gian |

## TC5. Khách từ chối → Sao chép

| Bước | Ai | Thao tác | Kết quả mong đợi |
|---|---|---|---|
| 1 | NV + QL | Tạo báo giá, QL chốt giá có sửa giá 1 dòng, NV bấm Đã gửi khách | Đã gửi khách |
| 2 | NV | **Khách từ chối**, lý do "Giá cao" | Trạng thái **Khách từ chối**. Lý do hiện trên chi tiết. Chỉ còn nút **Sao chép thành báo giá mới** |
| 3 | NV | **Sao chép** | Sang báo giá mới, mã khác, trạng thái **Nháp**. Cùng khách, người nhận, địa chỉ, cờ gấp, sản phẩm, số lượng. **Giá chốt = giá sản phẩm hiện tại** (không mang giá đã sửa). Lịch sử "Sao chép từ báo giá BG…" |
| 4 | NV | Quay lại báo giá cũ | Vẫn là Khách từ chối |

## TC6. Huỷ ở các trạng thái

| Bước | Ai | Thao tác | Kết quả mong đợi |
|---|---|---|---|
| 1 | NV | Tạo báo giá → **Huỷ** với lý do | Trạng thái **Đã huỷ**, hiện lý do. Chỉ còn nút Sao chép |
| 2 | NV + QL | Tạo báo giá → QL chốt giá → NV **Huỷ** | Đã huỷ |
| 3 | NV | Báo giá ở bước 2: tự sửa URL thành `/pos/remote-orders/<id>/edit` | Báo "Chỉ sửa được báo giá ở trạng thái Nháp…" |
| 4 | NV | Tự sửa URL thành `/pos/remote-orders/<id>/print` | ⚠ Ghi nhận: báo giá đã huỷ vẫn in được (chưa chặn) |
| 5 | NV | Báo giá Nháp bất kỳ: tự sửa URL thành `/print` | Báo "Báo giá chưa được chốt giá nên chưa in được." |

## TC7. Hết hạn hiệu lực

Cách làm nhanh: chốt giá như bình thường, sau đó sửa DB `UPDATE quotations SET valid_until = CURDATE() - INTERVAL 1 DAY WHERE quotation_code = 'BG…';`

| Bước | Ai | Thao tác | Kết quả mong đợi |
|---|---|---|---|
| 1 | – | Báo giá **Đã chốt giá**, sửa hạn hiệu lực về hôm qua | – |
| 2 | NV | Bấm **Đã gửi khách** | Báo "Báo giá đã quá hạn hiệu lực (…). Vui lòng nhờ Manager mở lại…". Vẫn là Đã chốt giá |
| 3 | – | Báo giá **Đã gửi khách**, sửa hạn hiệu lực về hôm qua | – |
| 4 | NV | **Khách đồng ý** → Tạo đơn | Báo lỗi quá hạn trong hộp thoại, không tạo đơn |
| 5 | – | Chờ tác vụ tự động quét (mỗi giờ; hoặc đặt `order.quotation-expiry.delay-ms=60000` rồi khởi động lại Order-Service) | Báo giá ở bước 3 chuyển **Hết hạn**, lịch sử ghi người đổi là "Hệ thống". Báo giá ở bước 1 (Đã chốt giá) **không** tự chuyển |
| 6 | QL | Mở lại báo giá ở bước 1 → chốt lại → NV gửi khách | Gửi được |
| 7 | – | Đặt hạn hiệu lực = **hôm nay** cho một báo giá Đã gửi khách, rồi tạo đơn | Vẫn tạo đơn được (hạn còn hiệu lực đến hết hôm nay) |

## TC8. Khách không có SĐT

| Bước | Ai | Thao tác | Kết quả mong đợi |
|---|---|---|---|
| 1 | NV | Tạo báo giá cho K2, để trống SĐT người nhận, lưu | Báo "Vui lòng nhập tên và số điện thoại người nhận" |
| 2 | NV | Nhập SĐT người nhận, lưu | Lưu được |
| 3 | NV | Trong ô chọn khách, bấm **tạo nhanh khách mới** (tên + SĐT) | Khách mới được chọn ngay vào báo giá. Không chỗ nào hiện mã kỹ thuật |

## TC9. Sản phẩm thay đổi giữa chừng

| Bước | Ai | Thao tác | Kết quả mong đợi |
|---|---|---|---|
| 1 | NV | Tạo báo giá SP-A × 1 (Nháp) | – |
| 2 | Admin | Đổi **ngừng bán** SP-A trong danh mục | – |
| 3 | QL | Chốt giá → Xác nhận | Báo "Sản phẩm <tên> đã ngừng bán". Báo giá vẫn Nháp |
| 4 | Admin | Bật bán lại SP-A, **đổi giá bán** | – |
| 5 | QL | Chốt giá | ⚠ Ghi nhận: cột giá sản phẩm vẫn là giá cũ lúc lập nháp. NV bấm Sửa → Lưu lại thì giá mới cập nhật |
| 6 | QL+NV | Chốt → gửi khách. Admin đổi giá lần nữa. NV tạo đơn | Đơn vẫn theo **giá chốt** (giá mới không ảnh hưởng) |

## TC10. Bấm trùng và hai người cùng thao tác

| Bước | Ai | Thao tác | Kết quả mong đợi |
|---|---|---|---|
| 1 | NV | Báo giá Đã gửi khách: mở **2 tab**, tab nào cũng mở hộp thoại Khách đồng ý | – |
| 2 | NV | Bấm Tạo đơn ở tab 1, rồi bấm ở tab 2 | Tab 1 thành công. Tab 2 báo "Báo giá này đã được tạo đơn hàng". Chỉ có **1 đơn** ở màn Đơn hàng |
| 3 | NV + QL | Báo giá Đã gửi khách: NV mở hộp thoại tạo đơn. Trong lúc đó QL **Mở lại**. Sau đó NV bấm Tạo đơn | NV nhận lỗi "Không thể tạo đơn báo giá đang ở trạng thái Nháp", không có đơn nào được tạo |
| 4 | NV | Bấm liên tiếp thật nhanh 2 lần nút Lưu hoặc Tạo đơn | Nút bị khoá sau lần bấm đầu, chỉ tạo 1 bản ghi |

## TC11. Danh sách và tìm kiếm

| Bước | Thao tác | Kết quả mong đợi |
|---|---|---|
| 1 | Mở danh sách | Báo giá mới nhất ở trên. Các báo giá tạo ở TC1–TC10 hiện với nhãn trạng thái đúng |
| 2 | Gõ 1 phần mã BG → Lọc | Ra đúng báo giá |
| 3 | Gõ tên khách viết thường, rồi gõ 4 số cuối SĐT | Ra báo giá của khách đó |
| 4 | Lọc lần lượt "Khách từ chối", "Đã huỷ", "Hết hạn" | Chỉ ra báo giá đúng trạng thái |
| 5 | Từ ngày = Đến ngày = hôm nay | Ra các báo giá tạo hôm nay |
| 6 | Gõ từ khoá nhưng **chưa** bấm Lọc | Danh sách chưa thay đổi |

## TC12. Phân quyền (gọi API thẳng, dùng Swagger hoặc Postman với token NV)

| Bước | Thao tác | Kết quả mong đợi |
|---|---|---|
| 1 | NV gọi `POST /api/orders/quotations/{id}/finalize` với báo giá Nháp | 403 "Chỉ Manager được chốt giá báo giá" |
| 2 | NV gọi `POST /api/orders/quotations/{id}/reopen` với báo giá Đã gửi khách | 403 |
| 3 | Tài khoản không phải bán hàng (vd. thủ kho) mở menu hoặc URL `/pos/remote-orders` | Không vào được, hoặc màn hình báo lỗi thiếu quyền |
| 4 | Gọi `POST .../{id}/send` với báo giá đang Nháp | 409 "Không thể gửi khách báo giá đang ở trạng thái Nháp" |

---

## Ghi chép kết quả

| TC | Đạt / Lỗi | Ghi chú (mã báo giá, mã đơn, ảnh chụp) |
|---|---|---|
| TC1 | | |
| TC2 | | |
| TC3 | | |
| TC4 | | |
| TC5 | | |
| TC6 | | |
| TC7 | | |
| TC8 | | |
| TC9 | | |
| TC10 | | |
| TC11 | | |
| TC12 | | |

Các dòng ⚠ là chỗ code hiện chưa xử lý, cần ghi nhận khi test. Bản đầy đủ khoảng 200 case nằm trong `testcase-dat-hang-tu-xa.md`.
