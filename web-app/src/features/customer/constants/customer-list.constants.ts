import type { BadgeTone } from "../../../components/ui/StatusBadge";
import type { CustomerSort, CustomerStatus } from "../types/customer.types";

export const CUSTOMER_SORT_OPTIONS: Array<{
    value: CustomerSort;
    label: string;
}> = [
    { value: "lastPurchaseDesc", label: "Lần mua gần nhất" },
    { value: "lastPurchaseAsc", label: "Lần mua lâu nhất" },
    { value: "createdDesc", label: "Khách hàng mới nhất" },
    { value: "createdAsc", label: "Khách hàng cũ nhất" },
    { value: "nameAsc", label: "Tên A - Z" },
    { value: "nameDesc", label: "Tên Z - A" }
];

export const CUSTOMER_STATUS_LABELS: Record<CustomerStatus, string> = {
    ACTIVE: "Hoạt động",
    INACTIVE: "Không hoạt động",
    SUSPENDED: "Tạm khóa"
};

export const CUSTOMER_STATUS_TONES: Record<CustomerStatus, BadgeTone> = {
    ACTIVE: "success",
    INACTIVE: "neutral",
    SUSPENDED: "danger"
};
