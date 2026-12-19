# Các màn hình – Luồng Đặt hàng từ xa

Menu POS: **Đặt hàng từ xa** (`/pos/remote-orders`). Tất cả màn hình dành cho nhóm vai trò POS. Gọi API cần quyền `order:create` hoặc vai trò SALE_STAFF, MANAGER, SUPER_ADMIN.
Code giao diện nằm trong `web-app/src/features/remote-order/`.

## Tổng quan

| # | Màn hình / hộp thoại | Đường dẫn | Loại | Ai dùng | File |
|---|---|---|---|---|---|
| 1 | Danh sách báo giá | `/pos/remote-orders` | Trang | Nhân viên, Manager | `pages/QuotationListPage.tsx` |
| 2 | Tạo báo giá | `/pos/remote-orders/new` | Trang | Nhân viên, Manager | `pages/QuotationFormPage.tsx` |
| 3 | Sửa báo giá (chỉ khi ở trạng thái Nháp) | `/pos/remote-orders/:id/edit` | Trang | Nhân viên, Manager | `pages/QuotationFormPage.tsx` |
| 4 | Chi tiết báo giá | `/pos/remote-orders/:id` | Trang | Nhân viên, Manager | `pages/QuotationDetailPage.tsx` |
| 4a | Xác nhận chốt giá | (mở từ màn 4) | Hộp thoại | **Chỉ Manager** | `components/FinalizeConfirmDialog.tsx` |
| 4b | Nhập lý do: Mở lại / Khách từ chối / Huỷ | (mở từ màn 4) | Hộp thoại | Mở lại: chỉ Manager; Từ chối và Huỷ: nhân viên | `components/ReasonDialog.tsx` |
| 4c | Khách đồng ý, tạo đơn | (mở từ màn 4) | Hộp thoại | Nhân viên, Manager | `components/ConvertDialog.tsx` |
| 5 | In / Lưu PDF báo giá | `/pos/remote-orders/:id/print` (mở tab mới, không có khung POS) | Trang | Nhân viên, Manager | `pages/QuotationPrintPage.tsx` |
| 6 | Link "Tạo từ báo giá BG…" trên chi tiết đơn hàng | Màn hình Đơn hàng | Thành phần nhúng vào trang khác | Nhân viên, Manager | `components/QuotationSourceLink.tsx` (dùng trong `features/order/components/OrderDetailPanel.tsx`) |

Thành phần dùng chung trong các màn trên:
- **Chọn khách** (`components/CustomerPicker.tsx`): tìm khách theo tên hoặc SĐT, có nút tạo nhanh khách mới (tên + SĐT).
- **Tìm sản phẩm** (`components/ProductSearch.tsx`): chỉ hiện sản phẩm đã có giá bán.
- **Nhãn trạng thái** (`components/QuotationStatusBadge.tsx`): Nháp, Đã chốt giá, Đã gửi khách, Đã tạo đơn, Khách từ chối, Hết hạn, Đã huỷ.

## Đi giữa các màn

```
[1] Danh sách ──"Tạo báo giá"──> [2] Tạo ──Lưu──> [4] Chi tiết
[1] Danh sách ──bấm 1 dòng────> [4] Chi tiết
[4] Chi tiết (Nháp) ──"Sửa sản phẩm / giao hàng"──> [3] Sửa ──Lưu──> [4]
[4] Chi tiết (Nháp, Manager) ──"Chốt giá"──> [4a] ──Xác nhận──> [4] (Đã chốt giá)
[4] Chi tiết (Đã chốt giá) ──"Đã gửi khách"──> [4] (Đã gửi khách)
[4] Chi tiết (Đã gửi khách) ──"Khách đồng ý, tạo đơn"──> [4c] ──> [4] (Đã tạo đơn)
[4] Chi tiết ──"Mở lại" / "Khách từ chối" / "Huỷ"──> [4b] ──> [4]
[4] Chi tiết (Từ chối / Hết hạn / Đã huỷ) ──"Sao chép thành báo giá mới"──> [4] của báo giá Nháp mới
[4] Chi tiết (Đã chốt giá / Đã gửi khách / Đã tạo đơn) ──"In báo giá"──> [5] (tab mới)
Chi tiết đơn hàng (đơn ONLINE) ──[6] link──> [4] báo giá gốc
```

---

## 1. Danh sách báo giá

- **Tiêu đề:** "Đặt hàng từ xa". Mô tả: khách đặt qua điện thoại hoặc tin nhắn → lập báo giá → Manager chốt giá → khách đồng ý thì tạo đơn giao hàng.
- **Nút:** Tải lại, Tạo báo giá.
- **Bộ lọc** (bấm "Lọc" mới áp dụng, và quay về trang 1):
  - Ô tìm theo mã báo giá, tên khách hoặc SĐT khách
  - Trạng thái (tất cả hoặc 1 trong 7)
  - Từ ngày / Đến ngày, tính theo ngày tạo
- **Bảng:** Mã báo giá (kèm biểu tượng ⚡ nếu đơn gấp), Khách hàng, Trạng thái, Tổng tiền, Giao dự kiến, Hiệu lực đến, Ngày tạo. Báo giá mới nhất ở trên, mỗi trang 20 dòng.
- **Bấm 1 dòng** → mở Chi tiết.

## 2. Tạo báo giá / 3. Sửa báo giá

Hai đường dẫn dùng chung 1 trang. Nếu mở trang sửa cho báo giá không ở trạng thái Nháp, trang báo "Chỉ sửa được báo giá ở trạng thái Nháp…" và có nút Quay lại.

- **Cột trái – Khách hàng và giao hàng:**
  - Khách hàng (bắt buộc): chọn khách hoặc tạo nhanh khách mới
  - Người nhận: để trống thì lấy tên khách
  - SĐT người nhận: để trống thì lấy SĐT khách
  - Địa chỉ giao hàng (bắt buộc, tối đa 500 ký tự)
  - Ô tích "Khách cần giao gấp"
  - Ghi chú (tối đa 1000 ký tự)
- **Cột phải – Sản phẩm:**
  - Ô tìm sản phẩm. Thêm lại sản phẩm đã có thì cộng thêm 1 vào số lượng.
  - Bảng gồm: Sản phẩm (tên, SKU, nhãn "Thiếu x" nếu không đủ tồn), Số lượng (cho nhập số thập phân), Giá sản phẩm, Thành tiền, nút xoá dòng.
  - Chân bảng: "Miễn phí giao hàng" và "Tạm tính".
- **Nút:** Quay lại, Lưu báo giá nháp. Lưu xong chuyển sang Chi tiết.
- Giá lấy theo giá sản phẩm hiện tại, nhân viên không sửa được giá ở màn này.

## 4. Chi tiết báo giá

- **Đầu trang:** "Báo giá BG…", thời điểm tạo, nhãn trạng thái.
- **Thông tin:** khách hàng, người nhận, địa chỉ, cờ gấp, ghi chú, tổng tiền, ngày giao dự kiến, hiệu lực đến, mã đơn hàng (khi đã tạo đơn), lý do từ chối hoặc huỷ.
- **Bảng sản phẩm:** Sản phẩm (SKU, nhãn "Thiếu x"), Số lượng, Giá sản phẩm, Giá chốt, Thành tiền, Miễn phí giao hàng.
  - **Chỉ Manager, khi báo giá đang Nháp:** sửa được giá chốt từng dòng, có nút "Khôi phục giá sản phẩm" cho từng dòng và cho tất cả.
  - Thêm ô Ngày giao dự kiến (để trống = hôm nay + 7 ngày, hoặc lùi theo ngày có hàng nếu thiếu), ô Hiệu lực đến (để trống = hôm nay + 7 ngày), và nút **Chốt giá** (mở hộp thoại 4a).
- **Thông báo theo tình huống:**
  - Nhân viên xem báo giá Nháp: "Báo giá đang chờ Manager xem và chốt giá."
  - Báo giá Đã tạo đơn: "Khách đã đồng ý. Đơn hàng … đã được tạo…"
- **Lịch sử:** mỗi lần đổi trạng thái ghi một dòng: trạng thái cũ → mới, lý do, thời gian, người thực hiện (hết hạn tự động thì ghi "Hệ thống").
- **Nút hiện theo trạng thái:**

| Trạng thái | Nút (★ = chỉ Manager thấy) |
|---|---|
| Nháp | Danh sách · Sửa sản phẩm / giao hàng · Huỷ · ★ Chốt giá (trong phần bảng giá) |
| Đã chốt giá | Danh sách · In báo giá · Đã gửi khách · ★ Mở lại · Huỷ |
| Đã gửi khách | Danh sách · In báo giá · Khách từ chối · Khách đồng ý, tạo đơn · ★ Mở lại · Huỷ |
| Đã tạo đơn | Danh sách · In báo giá |
| Khách từ chối / Hết hạn / Đã huỷ | Danh sách · Sao chép thành báo giá mới |

### 4a. Hộp thoại Xác nhận chốt giá (Manager)
- Hiện: Tổng tiền, Giao dự kiến, Hiệu lực đến.
- Danh sách "Dòng đã sửa giá" dạng giá sản phẩm → giá chốt. Nếu không sửa dòng nào thì hiện "Tất cả dòng giữ nguyên giá sản phẩm".
- Cảnh báo vàng "Giá chốt thấp hơn giá vốn: <tên SP>". Chỉ hiện tên sản phẩm, không hiện con số giá vốn, và vẫn chốt được.
- Nút: Quay lại sửa, Xác nhận chốt giá.

### 4b. Hộp thoại nhập lý do (bắt buộc nhập, tối đa 500 ký tự)
| Thao tác | Tiêu đề | Nút xác nhận |
|---|---|---|
| Mở lại (Manager; Đã chốt giá hoặc Đã gửi khách → Nháp) | Mở lại báo giá | Mở lại |
| Khách từ chối (Đã gửi khách → Khách từ chối) | Khách từ chối báo giá | Ghi nhận từ chối |
| Huỷ (Nháp, Đã chốt giá hoặc Đã gửi khách → Đã huỷ) | Huỷ báo giá | Huỷ báo giá |

### 4c. Hộp thoại Khách đồng ý, tạo đơn
- Tiêu đề "Khách đồng ý báo giá BG…", kèm tổng tiền và dòng "miễn phí giao hàng".
- **Thu tiền:** Chưa thu tiền (đơn tạo ra ở trạng thái chờ thanh toán) / Tiền mặt / Chuyển khoản.
- **Số tiền thu:** Thu đủ / Đặt cọc. Chỉ được chọn Đặt cọc khi báo giá có dòng thiếu hàng.
- **Tiền cọc:** hiện khi chọn Đặt cọc.
- **Tiền khách đưa:** hiện khi chọn Tiền mặt, kèm số "Cần thu" và "Tiền thừa".
- **Nút:** Đóng, Tạo đơn hàng. Kết quả: tạo đơn ONLINE theo giá chốt, phí giao 0, cho phép chờ hàng.

## 5. In / Lưu PDF báo giá

Bản gửi cho khách, mở ở tab mới. Báo giá đang Nháp thì báo "Báo giá chưa được chốt giá nên chưa in được."
- **Đầu trang:** Hương Vân Trà – Trà và quà tặng, chữ "Báo giá", mã báo giá, ngày.
- **Khách hàng:** tên, SĐT. **Giao hàng:** người nhận, SĐT, địa chỉ.
- **Bảng:** STT, Sản phẩm, Số lượng, Đơn giá (là giá chốt), Thành tiền. Không có giá sản phẩm gốc và giá vốn.
- **Cuối trang:** Phí giao hàng "Miễn phí", Tổng cộng, Ngày giao dự kiến, "Báo giá có hiệu lực đến", Ghi chú.
- **Nút:** In / Lưu PDF (dùng hộp thoại in của trình duyệt, nút này không xuất hiện trên bản in).

## 6. Link trên chi tiết đơn hàng

Ở màn hình Đơn hàng, nếu đơn là đơn giao hàng (ONLINE) và được tạo từ báo giá, chi tiết đơn có thêm link **"Tạo từ báo giá BG…"** dẫn về Chi tiết báo giá. Đơn không tạo từ báo giá thì không có link này.

---

## Sau khi tạo đơn (dùng màn hình có sẵn, không thuộc luồng này)
- **Đơn hàng:** xem và thanh toán tiếp đơn ONLINE vừa tạo (ví dụ đơn đang chờ thanh toán).
- **Đơn chờ hàng:** đơn bị thiếu hàng, theo dõi đến khi có hàng, thu nốt phần còn lại sau tiền cọc.
