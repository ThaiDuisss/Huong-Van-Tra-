import { Plus, RefreshCw, Zap } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { generatePath, useNavigate } from "react-router-dom";

import { ListPageHeader } from "../../../components/shared/list/ListPageHeader";
import { TablePagination } from "../../../components/shared/list/TablePagination";
import { Button } from "../../../components/ui/Button";
import { NativeSelect, TextInput } from "../../../components/ui/Field";
import { SearchInput } from "../../../components/ui/SearchInput";
import { routePaths } from "../../../routes/path";
import { formatCurrency } from "../../sales/services/money";
import { QuotationStatusBadge } from "../components/QuotationStatusBadge";
import { quotationApi } from "../services/quotation.api";
import { formatDate, getErrorMessage, QUOTATION_STATUS_OPTIONS } from "../services/quotation.format";
import type { QuotationStatus, QuotationSummary } from "../types/quotation.types";

const PAGE_SIZE = 20;

interface Filters {
    keyword: string;
    status: QuotationStatus | "";
    fromDate: string;
    toDate: string;
}

const EMPTY_FILTERS: Filters = { keyword: "", status: "", fromDate: "", toDate: "" };

export function QuotationListPage() {
    const navigate = useNavigate();
    const [draft, setDraft] = useState<Filters>(EMPTY_FILTERS);
    const [filters, setFilters] = useState<Filters>(EMPTY_FILTERS);
    const [page, setPage] = useState(0);
    const [reloadKey, setReloadKey] = useState(0);
    const [rows, setRows] = useState<QuotationSummary[]>([]);
    const [totalElements, setTotalElements] = useState(0);
    const [totalPages, setTotalPages] = useState(0);
    const [loading, setLoading] = useState(true);
    const [error, setError] = useState("");
    const requestIdRef = useRef(0);

    useEffect(() => {
        const requestId = ++requestIdRef.current;
        quotationApi
            .search({ ...filters, page, size: PAGE_SIZE })
            .then((result) => {
                if (requestId !== requestIdRef.current) return;
                setRows(result.content ?? []);
                setTotalElements(result.totalElements ?? 0);
                setTotalPages(result.totalPages ?? 0);
                setError("");
            })
            .catch((loadError: unknown) => {
                if (requestId !== requestIdRef.current) return;
                setRows([]);
                setTotalElements(0);
                setTotalPages(0);
                setError(getErrorMessage(loadError, "Không tải được danh sách báo giá."));
            })
            .finally(() => {
                if (requestId === requestIdRef.current) setLoading(false);
            });
    }, [filters, page, reloadKey]);

    function applyFilters() {
        setLoading(true);
        setPage(0);
        setFilters({ ...draft, keyword: draft.keyword.trim() });
    }

    function reload() {
        setLoading(true);
        setReloadKey((current) => current + 1);
    }

    function openDetail(id: string) {
        navigate(generatePath(routePaths.remoteOrderDetail, { quotationId: id }));
    }

    return (
        <div className="grid h-full min-h-0 grid-rows-[auto_auto_1fr] gap-4 p-5">
            <ListPageHeader
                actions={
                    <>
                        <Button disabled={loading} onClick={reload}>
                            <RefreshCw aria-hidden="true" size={16} />
                            Tải lại
                        </Button>
                        <Button onClick={() => navigate(routePaths.remoteOrderCreate)} variant="primary">
                            <Plus aria-hidden="true" size={16} />
                            Tạo báo giá
                        </Button>
                    </>
                }
                description="Khách đặt hàng qua điện thoại / tin nhắn: lập báo giá, Manager chốt giá, khách đồng ý thì tạo đơn giao hàng."
                title="Đặt hàng từ xa"
            />

            <form
                className="flex flex-wrap items-end gap-2 rounded-2xl bg-white p-3 shadow-pos-panel"
                onSubmit={(event) => {
                    event.preventDefault();
                    applyFilters();
                }}
            >
                <SearchInput
                    aria-label="Tìm báo giá"
                    className="min-w-64 flex-1"
                    controlSize="md"
                    onChange={(keyword) => setDraft((current) => ({ ...current, keyword }))}
                    placeholder="Mã báo giá, tên hoặc SĐT khách"
                    value={draft.keyword}
                />
                <NativeSelect
                    aria-label="Trạng thái"
                    fullWidth={false}
                    onChange={(event) =>
                        setDraft((current) => ({ ...current, status: event.target.value as QuotationStatus | "" }))}
                    value={draft.status}
                >
                    <option value="">Tất cả trạng thái</option>
                    {QUOTATION_STATUS_OPTIONS.map(([value, label]) => (
                        <option key={value} value={value}>{label}</option>
                    ))}
                </NativeSelect>
                <label className="grid gap-1 text-xs font-bold text-[#697684]">
                    Từ ngày
                    <TextInput
                        fullWidth={false}
                        onChange={(event) => setDraft((current) => ({ ...current, fromDate: event.target.value }))}
                        type="date"
                        value={draft.fromDate}
                    />
                </label>
                <label className="grid gap-1 text-xs font-bold text-[#697684]">
                    Đến ngày
                    <TextInput
                        fullWidth={false}
                        onChange={(event) => setDraft((current) => ({ ...current, toDate: event.target.value }))}
                        type="date"
                        value={draft.toDate}
                    />
                </label>
                <Button type="submit" variant="primary">Lọc</Button>
            </form>

            <div className="grid min-h-0 grid-rows-[1fr_auto] overflow-hidden rounded-2xl bg-white shadow-pos-panel">
                <div className="min-h-0 overflow-auto">
                    <table className="w-full min-w-[900px] text-sm">
                        <thead className="sticky top-0 bg-[#f7faf8] text-left text-xs font-bold text-[#697684]">
                            <tr>
                                <th className="px-4 py-3">Mã báo giá</th>
                                <th className="px-4 py-3">Khách hàng</th>
                                <th className="px-4 py-3 text-right">Tổng tiền</th>
                                <th className="px-4 py-3">Giao dự kiến</th>
                                <th className="px-4 py-3">Hiệu lực đến</th>
                                <th className="px-4 py-3">Ngày tạo</th>
                                <th className="px-4 py-3">Trạng thái</th>
                            </tr>
                        </thead>
                        <tbody>
                            {loading ? (
                                <tr>
                                    <td className="px-4 py-8 text-center font-semibold text-[#697684]" colSpan={7}>
                                        Đang tải báo giá...
                                    </td>
                                </tr>
                            ) : error ? (
                                <tr>
                                    <td className="px-4 py-8 text-center font-semibold text-red-700" colSpan={7} role="alert">
                                        {error}
                                    </td>
                                </tr>
                            ) : rows.length === 0 ? (
                                <tr>
                                    <td className="px-4 py-8 text-center font-semibold text-[#697684]" colSpan={7}>
                                        Chưa có báo giá nào.
                                    </td>
                                </tr>
                            ) : (
                                rows.map((row) => (
                                    <tr
                                        className="cursor-pointer border-t border-[#edf0f4] hover:bg-[#f7faf8]"
                                        key={row.id}
                                        onClick={() => openDetail(row.id)}
                                    >
                                        <td className="px-4 py-3">
                                            <button
                                                className="font-black text-[#07883a] hover:underline"
                                                onClick={(event) => {
                                                    event.stopPropagation();
                                                    openDetail(row.id);
                                                }}
                                                type="button"
                                            >
                                                {row.quotationCode}
                                            </button>
                                            {row.urgent ? (
                                                <span className="ml-2 inline-flex items-center gap-0.5 rounded bg-red-50 px-1.5 py-0.5 text-[11px] font-black text-red-700">
                                                    <Zap aria-hidden="true" size={11} />
                                                    Gấp
                                                </span>
                                            ) : null}
                                        </td>
                                        <td className="px-4 py-3">
                                            <p className="font-bold text-[#172317]">{row.customerName}</p>
                                            <p className="text-xs font-semibold text-[#697684]">{row.customerPhone}</p>
                                        </td>
                                        <td className="px-4 py-3 text-right font-black tabular-nums text-[#172317]">
                                            {formatCurrency(Number(row.totalAmount ?? 0))}
                                        </td>
                                        <td className="px-4 py-3 font-semibold">{formatDate(row.expectedDeliveryDate)}</td>
                                        <td className="px-4 py-3 font-semibold">{formatDate(row.validUntil)}</td>
                                        <td className="px-4 py-3 font-semibold">{formatDate(row.createdAt)}</td>
                                        <td className="px-4 py-3"><QuotationStatusBadge status={row.status} /></td>
                                    </tr>
                                ))
                            )}
                        </tbody>
                    </table>
                </div>
                <div className="border-t border-[#edf0f4] px-4 py-2">
                    <TablePagination
                        disabled={loading}
                        itemLabel="báo giá"
                        onPageChange={(next) => {
                            setLoading(true);
                            setPage(next);
                        }}
                        page={page}
                        pageSize={PAGE_SIZE}
                        totalItems={totalElements}
                        totalPages={totalPages}
                    />
                </div>
            </div>
        </div>
    );
}
