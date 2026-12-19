package org.hvtra.customer.constant;

public final class Message {
    public static final String CUSTOMER_NOT_FOUND = "Không tìm thấy khách hàng";
    public static final String CUSTOMER_TIER_NOT_FOUND = "Không tìm thấy hạng khách hàng";

    public static final String CUSTOMER_CODE_EXISTS = "Mã khách hàng đã tồn tại";
    public static final String CUSTOMER_TIER_CODE_EXISTS = "Mã hạng khách hàng đã tồn tại";
    public static final String CUSTOMER_PHONE_EXISTS = "Số điện thoại đã tồn tại";
    public static final String CUSTOMER_EMAIL_EXISTS = "Email đã tồn tại";
    public static final String LOYALTY_POINTS_REQUIRED = "Số điểm điều chỉnh phải khác 0";
    public static final String LOYALTY_POINTS_INSUFFICIENT = "Khách chỉ còn %d điểm, không đủ để trừ";


    public static final String CUSTOMER_IMPORT_EMPTY = "Danh sách khách hàng cần nhập đang trống";
    public static final String CUSTOMER_IMPORT_TOO_MANY_ROWS = "Mỗi lần chỉ được nhập tối đa %d khách hàng";
    public static final String CUSTOMER_IMPORT_EMPTY_ROW = "Dòng không có dữ liệu";
    public static final String CUSTOMER_PHONE_INVALID = "Số điện thoại không hợp lệ";
    public static final String CUSTOMER_IMPORT_PHONE_INVALID = "Số điện thoại không đúng định dạng (số Việt Nam bắt đầu bằng 0, 84 hoặc +84)";
    public static final String CUSTOMER_IMPORT_EMAIL_INVALID = "Email không đúng định dạng";
    public static final String CUSTOMER_IMPORT_DOB_INVALID = "Ngày sinh không đúng định dạng (yyyy-MM-dd hoặc dd/MM/yyyy)";
    public static final String CUSTOMER_IMPORT_DOB_FUTURE = "Ngày sinh không được lớn hơn ngày hiện tại";
    public static final String CUSTOMER_IMPORT_DUPLICATE_IN_FILE = "%s trùng với dòng %d trong file";
    public static final String CUSTOMER_IMPORT_ROW_VALID = "Hợp lệ";
    public static final String CUSTOMER_IMPORT_ROW_IMPORTED = "Đã nhập";
    public static final String CUSTOMER_IMPORT_ROW_FAILED = "Không thể tạo khách hàng, vui lòng thử lại";

    private Message() {
    }
}
