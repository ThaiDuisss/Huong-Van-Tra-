import { createApiClient } from "@/lib/api-client";

import { networkMonitor } from "../app/network/network-status";
import { toast } from "../components/ui/Toast";
import {
    sessionTokenProvider as tokenProvider,
    XSRF_COOKIE_NAME,
    XSRF_HEADER_NAME
} from "../auth/session-auth";

export const apiClient = createApiClient({
    /*
     * Cùng origin với web (nginx prod / Vite proxy dev) để cookie phiên SID được gửi kèm.
     */
    baseUrl:
        import.meta.env.VITE_API_BASE_URL ??
        "/api",

    credentials: "include",
    csrf: {
        cookieName: XSRF_COOKIE_NAME,
        headerName: XSRF_HEADER_NAME
    },

    /*
     * 30 giây cho request thường: đủ cho tìm sản phẩm, thêm giỏ, thanh toán.
     * Để lâu hơn thì khi mất mạng thu ngân phải đứng chờ rất lâu mới biết.
     * Upload/download (xuất Excel, nhập file) dùng longTimeoutMs riêng.
     */
    timeoutMs: 30_000,
    longTimeoutMs: 300_000,

    /*
     * Tự thử lại GET khi mất mạng (mặc định 2 lần, backoff 300ms → 600ms).
     * Request ghi dữ liệu không thử lại để tránh tạo đơn trùng.
     */
    retry: true,

    tokenProvider,

    defaultHeaders: {
        "X-Client-Type": "POS_WEB"
    },

    onRequestError(error) {
        /*
         * Chỉ lỗi không có phản hồi HTTP mới báo mất mạng. Timeout của một
         * request chậm không tính, tránh banner đỏ nháy khi mạng vẫn bình thường.
         */
        if (error.code === "NETWORK_ERROR") {
            networkMonitor.reportNetworkError();
        }

        /*
         * Bị gateway giới hạn tần suất (NFR-P12): báo một lần cho cả app, key cố định
         * để nhiều request cùng bị chặn không bật hàng loạt toast.
         */
        if (error.status === 429) {
            toast.show({ key: "rate-limit", title: "Quá nhiều thao tác", message: error.message }, "warning", 6000);
        }
    },

    onRequestSuccess() {
        networkMonitor.reportSuccess();
    },

    onUnauthorized() {
        console.warn("Phiên đăng nhập đã hết hạn hoặc bị từ chối");

        /*
         * Đang mất mạng thì không chuyển hướng sang Keycloak: trang đăng nhập
         * cũng không tải được và thu ngân mất luôn màn POS. Giữ nguyên, khi
         * mạng về request kế tiếp sẽ refresh token hoặc đăng nhập lại.
         */
        if (!networkMonitor.getSnapshot().online) {
            return undefined;
        }

        return tokenProvider.login?.();
    }
});
