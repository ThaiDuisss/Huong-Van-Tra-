-- Bỏ tính năng Bảng giá: giá bán nằm trực tiếp trên Mặt hàng (product_variants),
-- không còn entity, service hay màn hình nào đọc/ghi ba bảng dưới đây.
-- price_change_histories cố ý không có khóa ngoại; price_list_items trỏ tới price_lists
-- nên xóa bảng con trước.
DROP TABLE IF EXISTS price_change_histories;
DROP TABLE IF EXISTS price_list_items;
DROP TABLE IF EXISTS price_lists;
