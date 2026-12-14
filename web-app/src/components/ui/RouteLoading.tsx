/**
 * Hiển thị trong lúc tải mã của một màn hình (route lazy-load). Giữ khung shell, chỉ thay vùng nội dung.
 */
export function RouteLoading() {
    return (
        <div className="flex h-full min-h-40 items-center justify-center" role="status" aria-live="polite">
            <span
                className="size-6 animate-spin rounded-full border-2 border-gray-200 border-t-[#159734]"
                aria-hidden="true"
            />
            <span className="sr-only">Đang tải màn hình…</span>
        </div>
    );
}
