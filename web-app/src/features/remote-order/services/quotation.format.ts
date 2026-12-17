import type { BadgeTone } from "../../../components/ui/StatusBadge";
import type { QuotationItem, QuotationStatus } from "../types/quotation.types";

export const QUOTATION_STATUS_LABEL: Record<QuotationStatus, string> = {
    DRAFT: "Nháp",
    PRICED: "Đã chốt giá",
    SENT: "Đã gửi khách",
    CONVERTED: "Đã tạo đơn",
    REJECTED: "Khách từ chối",
    EXPIRED: "Hết hạn",
    CANCELLED: "Đã huỷ"
};

export const QUOTATION_STATUS_TONE: Record<QuotationStatus, BadgeTone> = {
    DRAFT: "neutral",
    PRICED: "info",
    SENT: "pending",
    CONVERTED: "success",
    REJECTED: "danger",
    EXPIRED: "warning",
    CANCELLED: "neutral"
};

export const QUOTATION_STATUS_OPTIONS = Object.entries(QUOTATION_STATUS_LABEL) as [QuotationStatus, string][];

const dateFormatter = new Intl.DateTimeFormat("vi-VN", {
    day: "2-digit",
    month: "2-digit",
    year: "numeric",
    timeZone: "Asia/Ho_Chi_Minh"
});

const dateTimeFormatter = new Intl.DateTimeFormat("vi-VN", {
    day: "2-digit",
    month: "2-digit",
    year: "numeric",
    hour: "2-digit",
    minute: "2-digit",
    timeZone: "Asia/Ho_Chi_Minh"
});

/** `yyyy-MM-dd` (LocalDate) hoặc ISO instant → dd/MM/yyyy. */
export function formatDate(value?: string | null) {
    if (!value) return "--";
    const date = /^\d{4}-\d{2}-\d{2}$/.test(value) ? new Date(`${value}T00:00:00+07:00`) : new Date(value);
    return Number.isNaN(date.getTime()) ? "--" : dateFormatter.format(date);
}

export function formatDateTime(value?: string | null) {
    if (!value) return "--";
    const date = new Date(value);
    return Number.isNaN(date.getTime()) ? "--" : dateTimeFormatter.format(date);
}

export function formatQuantity(value: number) {
    return new Intl.NumberFormat("vi-VN", { maximumFractionDigits: 2 }).format(Number(value ?? 0));
}

/** Ngày hôm nay theo giờ Việt Nam, dạng `yyyy-MM-dd` cho ô `<input type="date">`. */
export function todayIso() {
    return new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Ho_Chi_Minh" }).format(new Date());
}

export function itemDisplayName(item: Pick<QuotationItem, "productName" | "variantName" | "sku">) {
    const product = item.productName?.trim();
    const variant = item.variantName?.trim();
    if (!variant || variant.toLowerCase() === product?.toLowerCase()) return product || item.sku || "Sản phẩm";
    return product ? `${product} - ${variant}` : variant;
}

export function getErrorMessage(error: unknown, fallback: string) {
    if (typeof error === "object" && error !== null && "message" in error) {
        const message = (error as { message?: unknown }).message;
        if (typeof message === "string" && message.trim()) return message;
    }
    return fallback;
}

export function isNotFound(error: unknown) {
    return typeof error === "object" && error !== null && "status" in error
        && (error as { status?: unknown }).status === 404;
}
