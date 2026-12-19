# Quy tắc nghiệp vụ về trạng thái Catalog

## BR-01. Sửa thông tin và giữ liên kết cũ

Bản ghi ngừng hoạt động vẫn được xem và sửa. Khi lưu trên form hoặc cập nhật từ Excel, cho phép giữ liên kết cũ theo ID. Ví dụ, có thể sửa giá mặt hàng đang dùng Gram đã ngừng hoạt động. Không được gán Gram cho mặt hàng khác. Không đổi trạng thái dây chuyền và không xóa liên kết trên chứng từ cũ.

## BR-02. Nhà cung cấp và giao dịch mới

Cho phép chỉnh sửa danh sách nguyên liệu của nhà cung cấp ngừng hoạt động qua `addIngredients()`. Đây là thao tác quản lý thông tin nhà cung cấp, chưa tạo phiếu nhập. QA ghi nhận thao tác thành công là đúng thiết kế. Nguyên liệu được thêm mới phải còn hoạt động.

Không được chọn nhà cung cấp ngừng hoạt động cho phiếu nhập mới, kể cả nhập Excel. Khi tạo sản phẩm, mặt hàng hoặc định mức mới, từng đối tượng được gán trực tiếp phải còn hoạt động.

## BR-03. Đơn vị gốc và định mức

Khi chuyển đơn vị gốc từ ACTIVE sang INACTIVE bằng nút đổi trạng thái hoặc form sửa, chặn nếu có nguyên liệu ACTIVE đang dùng làm đơn vị mặc định và không có đơn vị con trực tiếp ACTIVE. Bỏ qua bản ghi đã xóa. Lỗi phải nêu tên đơn vị, số nguyên liệu và một tên ví dụ.

Nếu Gram có Kilogram đang hoạt động, cho tắt Gram. Định mức cũ vẫn giữ Gram. Khi thêm nguyên liệu vào định mức mới trên form hoặc màn hình nhập Excel, để trống đơn vị nếu Gram đã tắt và chỉ cho chọn đơn vị quy đổi đang hoạt động cùng gốc. Người dùng xác nhận đơn vị và số lượng để tránh đổi sai tỷ lệ.

## BR-04. Tra cứu và bán hàng

Bộ lọc quản trị gọi `/api/catalog/categories/lookup` và `/api/catalog/products/lookup` với `includeInactive=true`. Mặc định danh sách lựa chọn chỉ trả về bản ghi đang hoạt động. Tra cứu tên theo ID phục vụ hiển thị liên kết đã lưu.

POS và gợi ý bán hàng dùng `/api/catalog/product-variants?sellableOnly=true`. Mặt hàng ACTIVE vẫn bán được khi sản phẩm cha, danh mục hoặc đơn vị ngừng hoạt động. Loại mặt hàng INACTIVE, bản ghi đã xóa và gói tùy chỉnh khỏi danh sách bán thông thường. Các điều kiện tồn kho và giá vẫn áp dụng. Danh sách quản trị và đồng bộ dữ liệu có thể đọc cả mặt hàng INACTIVE.
