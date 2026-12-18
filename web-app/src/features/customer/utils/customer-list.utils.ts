import { CUSTOMER_SORT_OPTIONS } from "../constants/customer-list.constants";
import type {
    CustomerQuery,
    CustomerSort,
    CustomerStatus
} from "../types/customer.types";

export function getCustomerSort(params: URLSearchParams): CustomerSort {
    const sort = params.get("sort");
    return CUSTOMER_SORT_OPTIONS.some((option) => option.value === sort)
        ? (sort as CustomerSort)
        : "lastPurchaseDesc";
}

export function toCustomerQuery(
    params: URLSearchParams,
    page?: number,
    size?: number
): CustomerQuery {
    const query: CustomerQuery = { sort: getCustomerSort(params) };
    const q = params.get("q")?.trim();
    const status = params.get("status") as CustomerStatus | null;
    const tierIds = params.getAll("tierIds");
    const vipTierIds = params.getAll("vipTierIds");
    if (q) query.q = q;
    if (status) query.status = status;
    if (tierIds.length) query.tierIds = tierIds;
    if (vipTierIds.length) query.vipTierIds = vipTierIds;
    copyStringParam(query, params, "createdFrom");
    copyStringParam(query, params, "createdTo");
    copyStringParam(query, params, "lastPurchaseFrom");
    copyStringParam(query, params, "lastPurchaseTo");
    copyNumberParam(query, params, "minTotalSpent");
    copyNumberParam(query, params, "maxTotalSpent");
    if (params.has("includeNeverPurchased")) {
        query.includeNeverPurchased =
            params.get("includeNeverPurchased") === "true";
    }
    if (params.has("hasPurchased")) {
        query.hasPurchased = params.get("hasPurchased") === "true";
    }
    if (params.get("birthMonth")) {
        query.birthMonth = Number(params.get("birthMonth"));
    }
    if (params.get("birthYear")) {
        query.birthYear = Number(params.get("birthYear"));
    }
    if (page !== undefined) query.page = page;
    if (size !== undefined) query.size = size;
    return query;
}

export function formatCustomerRelativeDate(value: string) {
    const today = new Date();
    today.setHours(0, 0, 0, 0);
    // Backend trả LocalDateTime ("yyyy-MM-ddTHH:mm:ss"); chỉ lấy phần ngày để so theo ngày lịch.
    const date = new Date(`${value.slice(0, 10)}T00:00:00`);
    if (Number.isNaN(date.getTime())) return "—";
    const days = Math.round((today.getTime() - date.getTime()) / 86_400_000);
    if (days === 0) return "Hôm nay";
    if (days === 1) return "Hôm qua";
    return `${days} ngày trước`;
}

export function customerTierBadgeStyle(color: string | null) {
    const safeColor = color && /^#[0-9a-f]{6}$/i.test(color) ? color : "#6B7280";
    return { backgroundColor: `${safeColor}18`, color: safeColor };
}

export function nextCustomerStatus(status: CustomerStatus): CustomerStatus {
    return status === "ACTIVE" ? "INACTIVE" : "ACTIVE";
}

export function customerStatusActionLabel(status: CustomerStatus) {
    return status === "ACTIVE" ? "Ngừng hoạt động" : "Kích hoạt lại";
}

export function customerErrorMessage(error: unknown) {
    return error instanceof Error
        ? error.message
        : "Không thể tải dữ liệu khách hàng. Vui lòng thử lại.";
}

function copyStringParam(
    query: CustomerQuery,
    params: URLSearchParams,
    key:
        | "createdFrom"
        | "createdTo"
        | "lastPurchaseFrom"
        | "lastPurchaseTo"
) {
    const value = params.get(key);
    if (value) query[key] = value;
}

function copyNumberParam(
    query: CustomerQuery,
    params: URLSearchParams,
    key: "minTotalSpent" | "maxTotalSpent"
) {
    const raw = params.get(key)?.trim();
    if (!raw) return;
    const value = Number(raw);
    if (Number.isFinite(value) && value >= 0) query[key] = value;
}
