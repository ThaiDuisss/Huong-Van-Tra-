import {
    ArrowUpDown,
    FileInput,
    FileOutput,
    Filter,
    Plus
} from "lucide-react";
import { type FormEvent, useState } from "react";

import { ListPageHeader } from "../../../components/shared/list/ListPageHeader";
import { Button } from "../../../components/ui/Button";
import { Field } from "../../../components/ui/Field";
import { ModalShell } from "../../../components/ui/Overlay";
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue
} from "../../../components/ui/select";
import { SearchBox } from "../../manufacturing/components/shared/SearchBox";
import { CUSTOMER_SORT_OPTIONS } from "../constants/customer-list.constants";
import type {
    CustomerSort,
    CustomerStatus,
    CustomerTierCountResponse
} from "../types/customer.types";

type CustomerRecentPurchaseFilter =
    | "all"
    | "today"
    | "7-days"
    | "30-days"
    | "over-30-days"
    | "never";

export type CustomerHeaderFilterState = {
    status: CustomerStatus | "";
    minTotalSpent: string;
    maxTotalSpent: string;
    createdFrom: string;
    createdTo: string;
    recentPurchase: CustomerRecentPurchaseFilter;
};

interface HeaderProps {
    title?: string;
    onCreate: () => void;
    /** Bỏ trống để ẩn nút nhập dữ liệu (màn POS). */
    onImport?: () => void;
}

export function CustomerPageHeader({
    title = "Quản lý khách hàng",
    onCreate,
    onImport
}: HeaderProps) {
    return (
        <ListPageHeader
            actions={
                <>
                    {onImport ? (
                        <>
                            <Button
                                onClick={onImport}
                                title="Nhập danh sách khách hàng từ file Excel"
                            >
                                <FileInput size={17} aria-hidden="true" />
                                Nhập dữ liệu
                            </Button>
                            <Button disabled title="Chưa có API xuất dữ liệu">
                                <FileOutput size={17} aria-hidden="true" />
                                Xuất dữ liệu
                            </Button>
                        </>
                    ) : null}
                    <Button onClick={onCreate} variant="primary">
                        <Plus size={17} aria-hidden="true" />
                        <span className="max-md:hidden">Thêm khách hàng</span>
                        <span className="hidden max-md:inline">Thêm</span>
                    </Button>
                </>
            }
            description="Theo dõi thông tin, hạng thành viên và lịch sử mua gần nhất."
            title={title}
        />
    );
}

const EMPTY_FILTER_DIALOG_STATE: CustomerHeaderFilterState = {
    status: "",
    minTotalSpent: "",
    maxTotalSpent: "",
    createdFrom: "",
    createdTo: "",
    recentPurchase: "all"
};

const CUSTOMER_STATUS_FILTERS: Array<{ value: CustomerStatus; label: string }> = [
    { value: "ACTIVE", label: "Hoạt động" },
    { value: "SUSPENDED", label: "Đã khóa" },
    { value: "INACTIVE", label: "Ngừng giao dịch" }
];

const RECENT_PURCHASE_OPTIONS: Array<{
    value: CustomerRecentPurchaseFilter;
    label: string;
}> = [
    { value: "all", label: "Tất cả" },
    { value: "today", label: "Hôm nay" },
    { value: "7-days", label: "7 ngày gần đây" },
    { value: "30-days", label: "30 ngày gần đây" },
    { value: "over-30-days", label: "Hơn 30 ngày chưa mua" },
    { value: "never", label: "Chưa từng mua" }
];

function CustomerFilterPopover({
    draft,
    onApply,
    onCancel,
    onClear,
    onStatusToggle,
    onUpdate
}: {
    draft: CustomerHeaderFilterState;
    onApply: () => void;
    onCancel: () => void;
    onClear: () => void;
    onStatusToggle: (status: CustomerStatus) => void;
    onUpdate: (updates: Partial<CustomerHeaderFilterState>) => void;
}) {
    return (
        <ModalShell
            className="w-[min(760px,calc(100vw-32px))]"
            closeOnBackdrop={false}
            closeOnEscape={false}
            labelledBy="customer-filter-title"
            onClose={onCancel}
        >
            <>
                <div className="flex min-h-16 items-center justify-between border-b border-[#eef2f0] px-6">
                    <h2
                        className="text-base font-black text-[#172317]"
                        id="customer-filter-title"
                    >
                        Bộ lọc khách hàng
                    </h2>
                    <Button onClick={onClear} size="sm" variant="link">
                        Xóa tất cả
                    </Button>
                </div>

                <div className="grid gap-7 p-6 md:grid-cols-2">
                    <div className="grid gap-5 md:grid-rows-2">
                        <Field className="min-h-[86px] content-start" label="Trạng thái">
                            <div className="flex flex-wrap gap-2.5">
                                {CUSTOMER_STATUS_FILTERS.map((status) => {
                                    const active = draft.status === status.value;
                                    return (
                                        <button
                                            aria-pressed={active}
                                            className={`h-9 rounded-full border px-3.5 text-xs font-bold transition-colors ${
                                                active
                                                    ? "border-[#159734] bg-[#eaf8ee] text-[#116f28]"
                                                    : "border-[#dce5e1] bg-white text-[#536171] hover:border-[#b8cac1]"
                                            }`}
                                            key={status.value}
                                            onClick={() => onStatusToggle(status.value)}
                                            type="button"
                                        >
                                            {status.label}
                                        </button>
                                    );
                                })}
                            </div>
                        </Field>

                        <Field className="min-h-[86px] content-start" label="Tổng chi tiêu">
                            <div className="grid grid-cols-2 gap-3">
                                <FilterInput
                                    inputMode="numeric"
                                    placeholder="Từ"
                                    suffix="VND"
                                    value={draft.minTotalSpent}
                                    onChange={(value) => onUpdate({ minTotalSpent: value })}
                                />
                                <FilterInput
                                    inputMode="numeric"
                                    placeholder="Đến"
                                    suffix="VND"
                                    value={draft.maxTotalSpent}
                                    onChange={(value) => onUpdate({ maxTotalSpent: value })}
                                />
                            </div>
                        </Field>
                    </div>

                    <div className="grid gap-5 md:grid-rows-2">
                        <Field className="min-h-[86px] content-start" label="Lần mua gần nhất">
                            <FilterSelect
                                value={draft.recentPurchase}
                                options={RECENT_PURCHASE_OPTIONS}
                                onChange={(value) =>
                                    onUpdate({
                                        recentPurchase: value as CustomerRecentPurchaseFilter
                                    })
                                }
                            />
                        </Field>

                        <Field className="min-h-[86px] content-start" label="Ngày tạo khách hàng">
                            <div className="grid grid-cols-2 gap-3">
                                <FilterInput
                                    placeholder="Từ ngày"
                                    type="date"
                                    value={draft.createdFrom}
                                    onChange={(value) => onUpdate({ createdFrom: value })}
                                />
                                <FilterInput
                                    placeholder="Đến ngày"
                                    type="date"
                                    value={draft.createdTo}
                                    onChange={(value) => onUpdate({ createdTo: value })}
                                />
                            </div>
                        </Field>
                    </div>
                </div>

                <div className="sticky bottom-0 flex items-center justify-end gap-3 border-t border-[#eef2f0] bg-white px-6 py-4">
                    <Button onClick={onCancel}>Hủy</Button>
                    <Button onClick={onApply} variant="primary">
                        Áp dụng bộ lọc
                    </Button>
                </div>
            </>
        </ModalShell>
    );
}

function FilterInput({
    inputMode,
    onChange,
    placeholder,
    suffix,
    type = "text",
    value
}: {
    inputMode?: "numeric";
    onChange: (value: string) => void;
    placeholder: string;
    suffix?: string;
    type?: "date" | "text";
    value: string;
}) {
    return (
        <span className="flex h-11 min-w-0 items-center gap-2 rounded-lg border border-[#dce5e1] bg-white px-3 text-sm font-semibold text-[#172317] focus-within:border-[#159734]">
            <input
                className="min-w-0 flex-1 bg-transparent outline-none placeholder:text-[#8a96a3]"
                inputMode={inputMode}
                onChange={(event) => onChange(event.currentTarget.value)}
                placeholder={placeholder}
                type={type}
                value={value}
            />
            {suffix && (
                <span className="shrink-0 text-xs font-black text-[#8a96a3]">
                    {suffix}
                </span>
            )}
        </span>
    );
}

function FilterSelect({
    onChange,
    options,
    value
}: {
    onChange: (value: string) => void;
    options: Array<{ value: string; label: string }>;
    value: string;
}) {
    return (
        <Select className="w-full" onValueChange={onChange} value={value}>
            <SelectTrigger className="h-11 w-full rounded-lg px-3 text-[#172317]">
                <SelectValue />
            </SelectTrigger>
            <SelectContent>
                {options.map((option) => (
                    <SelectItem key={option.value} value={option.value}>
                        {option.label}
                    </SelectItem>
                ))}
            </SelectContent>
        </Select>
    );
}

const TIER_CHIPS = [
    { id: null, code: "ALL", name: "Tất cả", colorCode: null, customerCount: 0 }
];

export function CustomerTierChips({
    appliedFilterCount,
    activeTierId,
    counts,
    filters,
    onSortChange,
    onFiltersChange,
    onSearchDraftChange,
    onSubmit,
    onTierChange,
    searchDraft,
    sort
}: {
    appliedFilterCount: number;
    activeTierId: string | null;
    counts: CustomerTierCountResponse[];
    filters: CustomerHeaderFilterState;
    onSortChange: (sort: CustomerSort) => void;
    onFiltersChange: (filters: CustomerHeaderFilterState) => void;
    onSearchDraftChange: (value: string) => void;
    onSubmit: (event: FormEvent<HTMLFormElement>) => void;
    onTierChange: (tierId: string | null) => void;
    searchDraft: string;
    sort: CustomerSort;
}) {
    const [filterOpen, setFilterOpen] = useState(false);
    const [filterDraft, setFilterDraft] =
        useState<CustomerHeaderFilterState>(filters);
    const chips = (counts.length ? counts : TIER_CHIPS).filter(
        (chip) => chip.code !== "UNASSIGNED"
    );

    function updateFilterDraft(updates: Partial<CustomerHeaderFilterState>) {
        setFilterDraft((current) => ({ ...current, ...updates }));
    }

    function toggleStatus(status: CustomerStatus) {
        setFilterDraft((current) => ({
            ...current,
            status: current.status === status ? "" : status
        }));
    }

    function clearFilters() {
        setFilterDraft(EMPTY_FILTER_DIALOG_STATE);
        onFiltersChange(EMPTY_FILTER_DIALOG_STATE);
    }

    function applyFilters() {
        onFiltersChange(filterDraft);
        setFilterOpen(false);
    }

    return (
        <form className="rounded-2xl bg-white p-3 shadow-pos-card" onSubmit={onSubmit}>
            <div className="flex flex-wrap items-center justify-between gap-3">
                <nav
                    aria-label="Lọc theo hạng khách hàng"
                    className="flex min-w-0 flex-1 gap-2 overflow-x-auto"
                >
                    {chips.map((chip) => {
                        const active =
                            chip.code === "ALL"
                                ? !activeTierId
                                : activeTierId === chip.id;
                        return (
                            <button
                                aria-pressed={active}
                                className={`inline-flex h-8 shrink-0 items-center gap-1.5 rounded-full border px-3 text-xs font-extrabold transition-colors ${
                                    active
                                        ? "border-[#159734] bg-[#eaf8ee] text-[#116f28] shadow-[0_1px_2px_rgba(21,151,52,0.08)]"
                                        : "border-[#dce5e1] bg-white text-[#536171] hover:border-[#b8cac1] hover:text-[#172317]"
                                }`}
                                key={`${chip.code}-${chip.id ?? "none"}`}
                                onClick={() => onTierChange(chip.code === "ALL" ? null : chip.id)}
                                type="button"
                            >
                                <span>{chip.name}</span>
                                <span className={active ? "text-[#159734]" : "text-[#8a96a3]"}>
                                    {chip.customerCount.toLocaleString("vi-VN")}
                                </span>
                            </button>
                        );
                    })}
                </nav>
                <div className="flex min-w-0 flex-wrap items-center justify-end gap-2.5">
                    <div className="w-full min-w-[240px] md:w-[320px]">
                        <SearchBox
                            value={searchDraft}
                            placeholder="Tìm tên, SĐT..."
                            onChange={onSearchDraftChange}
                        />
                    </div>
                    <Button
                        aria-expanded={filterOpen}
                        className="relative"
                        size="search"
                        onClick={() => {
                            setFilterDraft(filters);
                            setFilterOpen((open) => !open);
                        }}
                    >
                        <Filter size={17} aria-hidden="true" />
                        Bộ lọc
                        {appliedFilterCount > 0 && (
                            <span className="absolute -right-1.5 -top-1.5 grid min-w-5 place-items-center rounded-full bg-[#159734] px-1.5 text-[10px] font-black leading-5 text-white shadow-sm">
                                {appliedFilterCount}
                            </span>
                        )}
                    </Button>
                    <Select
                        onValueChange={(value) => onSortChange(value as CustomerSort)}
                        value={sort}
                    >
                        <SelectTrigger
                            aria-label="Sắp xếp danh sách khách hàng"
                            className="h-11 min-w-[210px]"
                        >
                            <ArrowUpDown size={17} aria-hidden="true" />
                            <SelectValue />
                        </SelectTrigger>
                        <SelectContent className="w-56">
                            {CUSTOMER_SORT_OPTIONS.map((option) => (
                                <SelectItem key={option.value} value={option.value}>
                                    {option.label}
                                </SelectItem>
                            ))}
                        </SelectContent>
                    </Select>
                </div>
            </div>
            {filterOpen && (
                <CustomerFilterPopover
                    draft={filterDraft}
                    onApply={applyFilters}
                    onCancel={() => setFilterOpen(false)}
                    onClear={clearFilters}
                    onStatusToggle={toggleStatus}
                    onUpdate={updateFilterDraft}
                />
            )}
        </form>
    );
}
