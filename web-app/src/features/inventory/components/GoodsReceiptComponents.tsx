import {
    CheckCircle2,
    Clock3,
    Eye,
    FileText,
    Lock,
    PackageCheck,
    XCircle
} from "lucide-react";
import { useState, type ReactNode } from "react";
import { Link, useNavigate } from "react-router-dom";

import { Button } from "../../../components/ui/Button";
import { buttonClassName } from "../../../components/ui/button-styles";
import { Field, NativeSelect, TextInput } from "../../../components/ui/Field";
import { type BadgeTone, StatusBadge } from "../../../components/ui/StatusBadge";
import { Table, TableCell, TableHead, TableHeaderCell, TableRow } from "../../../components/ui/Table";
import { Pagination } from "../../manufacturing/components/shared/Pagination";
import { SearchableDropdown } from "../../manufacturing/components/shared/SearchableDropdown";
import { useLookupDropdown } from "../../manufacturing/components/shared/useLookupDropdown";
import { supplierApi } from "../../manufacturing/services/supplier.api";
import { inventoryLocationApi } from "../services/inventoryLocation.api";
import {
    DAMAGED_RESOLUTION_LABELS,
    EXCESS_RESOLUTION_LABELS,
    SHORTAGE_RESOLUTION_LABELS,
    hasLineException
} from "../utils/goodsReceiptException";
import { LineExceptionBadges } from "./GoodsReceiptExceptionBadges";

import {
    costStatusLabels,
    costStatusOptions,
    goodsReceiptRoleLabels,
    goodsReceiptStatusLabels,
    goodsReceiptStatusOptions,
    qcResultLabels,
    qcResultOptions
} from "../constants/goods-receipt.constants";
import type {
    CostStatus,
    GoodsReceiptDetail,
    GoodsReceiptListQuery,
    AppRole,
    GoodsReceiptStatus,
    GoodsReceiptSummary,
    QcResult
} from "../types/goods-receipt.types";
import {
    formatVietnamDateTime,
    formatStockQuantity,
    formatVietnamNumber,
    formatVnd
} from "../utils/inventory-format";

const statusTone: Record<GoodsReceiptStatus, BadgeTone> = {
    DRAFT: "neutral",
    PENDING_APPROVAL: "warning",
    APPROVED: "info",
    REJECTED: "danger",
    RECEIVING: "cyan",
    PENDING_EXCEPTION_APPROVAL: "pending",
    POSTED: "success",
    CANCELLED: "neutral"
};

function statusIcon(status: GoodsReceiptStatus) {
    if (status === "POSTED") {
        return <CheckCircle2 size={14} aria-hidden="true" />;
    }

    if (status === "REJECTED" || status === "CANCELLED") {
        return <XCircle size={14} aria-hidden="true" />;
    }

    return <Clock3 size={14} aria-hidden="true" />;
}

export function GoodsReceiptStatusBadge({
    status
}: {
    status: GoodsReceiptStatus;
}) {
    return (
        <StatusBadge tone={statusTone[status]}>
            <span className="inline-flex items-center gap-1.5">
                {statusIcon(status)}
                {goodsReceiptStatusLabels[status]}
            </span>
        </StatusBadge>
    );
}

export function QcBadge({ result }: { result: QcResult }) {
    return (
        <StatusBadge>{qcResultLabels[result]}</StatusBadge>
    );
}

export function CostBadge({ status }: { status: CostStatus }) {
    return (
        <StatusBadge tone="success">{costStatusLabels[status]}</StatusBadge>
    );
}

export function GoodsReceiptSummaryCard({
    active = false,
    icon,
    label,
    onClick,
    value
}: {
    active?: boolean;
    icon: ReactNode;
    label: string;
    onClick?: () => void;
    value: number;
}) {
    return (
        <article
            className={`grid min-h-[90px] gap-2 rounded-xl border p-4 shadow-pos-card transition-all ${active
                ? "border-[#159734] bg-[#f4faf5] ring-2 ring-[#159734]/20"
                : "border-[#e8eef0] bg-white hover:border-[#159734]/40"
                } ${onClick ? "cursor-pointer" : ""}`}
            onClick={onClick}
        >
            <div className="flex items-center gap-2 text-sm font-black text-[#315f3c]">
                <span className="grid size-8 place-items-center rounded-lg bg-[#edf8ef] text-[#159734]">
                    {icon}
                </span>
                {label}
            </div>
            <strong className="text-2xl font-black text-[#172317]">
                {formatVietnamNumber(value)}
            </strong>
        </article>
    );
}

/**
 * Thanh tiến trình vòng đời (Lifecycle Stepper) trực quan
 */
export function GoodsReceiptLifecycleStepper({
    status
}: {
    status: GoodsReceiptStatus;
}) {
    const steps: Array<{ key: GoodsReceiptStatus; label: string; sub: string }> = [
        { key: "DRAFT", label: "1. Bản nháp", sub: "Lập danh sách đặt" },
        { key: "PENDING_APPROVAL", label: "2. Chờ duyệt", sub: "Quản lý xem xét" },
        { key: "APPROVED", label: "3. Đã duyệt", sub: "Chờ NCC giao" },
        { key: "RECEIVING", label: "4. Tiếp nhận", sub: "Kiểm đếm & chất lượng" },
        { key: "PENDING_EXCEPTION_APPROVAL", label: "5. Chờ duyệt ngoại lệ", sub: "Quản lý xem xét ngoại lệ" },
        { key: "POSTED", label: "6. Đã nhập kho", sub: "Tồn kho đã tăng" }
    ];

    const orderMap: Record<string, number> = {
        DRAFT: 0,
        PENDING_APPROVAL: 1,
        APPROVED: 2,
        RECEIVING: 3,
        PENDING_EXCEPTION_APPROVAL: 4,
        POSTED: 5
    };

    const isRejected = status === "REJECTED";
    const isCancelled = status === "CANCELLED";
    const currentStepIndex = orderMap[status] ?? 0;

    if (isRejected || isCancelled) {
        return (
            <div className={`rounded-xl border p-4 ${isRejected ? "border-red-200 bg-red-50 text-red-800" : "border-slate-200 bg-slate-50 text-slate-700"}`}>
                <div className="flex items-center gap-2 font-black text-base">
                    <XCircle size={18} />
                    Phiếu nhập ở trạng thái: {goodsReceiptStatusLabels[status]}
                </div>
                <p className="mt-1 text-sm font-semibold">
                    {isRejected
                        ? "Phiếu nhập đã bị từ chối phê duyệt và không thể tiếp tục quy trình nhập kho."
                        : "Phiếu nhập đã bị hủy trước khi hoàn tất ghi sổ."}
                </p>
            </div>
        );
    }

    return (
        <div className="rounded-xl border border-[#e8eef0] bg-white p-4 shadow-pos-card">
            <div className="mb-3 text-xs font-black uppercase tracking-wider text-[#697684]">
                Tiến trình vòng đời phiếu nhập
            </div>
            <div className="grid grid-cols-2 gap-2 sm:grid-cols-4 lg:grid-cols-7">
                {steps.map((step, idx) => {
                    const isPassed = idx < currentStepIndex;
                    const isCurrent = idx === currentStepIndex;

                    return (
                        <div
                            key={step.key}
                            className={`flex flex-col justify-between rounded-lg border p-2.5 transition-all ${isCurrent
                                ? "border-[#159734] bg-[#f4faf5] text-[#159734] ring-2 ring-[#159734]/20"
                                : isPassed
                                    ? "border-[#d8eadc] bg-[#fafdfa] text-[#315f3c]"
                                    : "border-[#eef2f0] bg-slate-50 text-[#8c9ba5]"
                                }`}
                        >
                            <div className="flex items-center justify-between">
                                <span className={`text-xs font-black ${isCurrent ? "text-[#159734]" : isPassed ? "text-[#315f3c]" : "text-[#697684]"}`}>
                                    {step.label}
                                </span>
                                {isPassed ? (
                                    <CheckCircle2 size={14} className="text-[#159734]" />
                                ) : isCurrent ? (
                                    <span className="size-2 rounded-full bg-[#159734] animate-pulse" />
                                ) : null}
                            </div>
                            <span className="mt-1 text-[11px] font-semibold text-[#697684] line-clamp-1">
                                {step.sub}
                            </span>
                        </div>
                    );
                })}
            </div>
        </div>
    );
}

export function GoodsReceiptFilterBar({
    onChange,
    onReset,
    query
}: {
    onChange: (patch: Partial<GoodsReceiptListQuery>) => void;
    onReset: () => void;
    query: GoodsReceiptListQuery;
}) {
    // Dropdown NCC & kho dùng lookup phân trang (chỉ id + name)
    const supplierDropdown = useLookupDropdown(supplierApi.lookup, {
        selectedIds: [query.supplierId],
        fetchByIds: supplierApi.lookupByIds
    });
    const locationDropdown = useLookupDropdown(inventoryLocationApi.lookupLocations, {
        selectedIds: [query.receivingLocationId],
        fetchByIds: inventoryLocationApi.lookupLocationsByIds
    });

    return (
        <section className="grid gap-3 rounded-xl border border-[#e8eef0] bg-white p-4 shadow-pos-card">
            <div className="grid gap-3 md:grid-cols-2 xl:grid-cols-4">
                <TextFilter
                    label="Mã phiếu nhập"
                    onChange={(receiptCode) =>
                        onChange({ page: 0, receiptCode })
                    }
                    value={query.receiptCode}
                />
                <LookupFilter
                    label="Nhà cung cấp"
                    dropdown={supplierDropdown}
                    onChange={(supplierId) =>
                        onChange({ page: 0, supplierId })
                    }
                    placeholder="Tìm nhà cung cấp..."
                    value={query.supplierId}
                />
                <TextFilter
                    label="Purchase Order"
                    onChange={(purchaseOrderCode) =>
                        onChange({ page: 0, purchaseOrderCode })
                    }
                    value={query.purchaseOrderCode}
                />
                <SelectFilter
                    label="Trạng thái receipt"
                    onChange={(status) =>
                        onChange({
                            page: 0,
                            status: status as GoodsReceiptListQuery["status"]
                        })
                    }
                    options={[
                        { label: "Tất cả", value: "ALL" },
                        ...goodsReceiptStatusOptions.map((status) => ({
                            label: goodsReceiptStatusLabels[status],
                            value: status
                        }))
                    ]}
                    value={query.status}
                />
                <SelectFilter
                    label="Kết quả QC"
                    onChange={(qcResult) =>
                        onChange({
                            page: 0,
                            qcResult:
                                qcResult as GoodsReceiptListQuery["qcResult"]
                        })
                    }
                    options={[
                        { label: "Tất cả", value: "ALL" },
                        ...qcResultOptions.map((result) => ({
                            label: qcResultLabels[result],
                            value: result
                        }))
                    ]}
                    value={query.qcResult}
                />
                <SelectFilter
                    label="Trạng thái giá"
                    onChange={(costStatus) =>
                        onChange({
                            costStatus:
                                costStatus as GoodsReceiptListQuery["costStatus"],
                            page: 0
                        })
                    }
                    options={[
                        { label: "Tất cả", value: "ALL" },
                        ...costStatusOptions.map((status) => ({
                            label: costStatusLabels[status],
                            value: status
                        }))
                    ]}
                    value={query.costStatus}
                />
                <LookupFilter
                    label="Kho nhận"
                    dropdown={locationDropdown}
                    onChange={(receivingLocationId) =>
                        onChange({ page: 0, receivingLocationId })
                    }
                    placeholder="Tìm kho nhận..."
                    value={query.receivingLocationId}
                />
                <SelectFilter
                    label="Có chênh lệch"
                    onChange={(hasVariance) =>
                        onChange({
                            hasVariance:
                                hasVariance as GoodsReceiptListQuery["hasVariance"],
                            page: 0
                        })
                    }
                    options={[
                        { label: "Tất cả", value: "ALL" },
                        { label: "Có", value: "YES" },
                        { label: "Không", value: "NO" }
                    ]}
                    value={query.hasVariance}
                />
                <TextFilter
                    label="Ngày nhận từ"
                    onChange={(receivedFrom) =>
                        onChange({ page: 0, receivedFrom })
                    }
                    type="date"
                    value={query.receivedFrom}
                />
                <TextFilter
                    label="Ngày nhận đến"
                    onChange={(receivedTo) =>
                        onChange({ page: 0, receivedTo })
                    }
                    type="date"
                    value={query.receivedTo}
                />
                <div className="flex items-end">
                    <Button onClick={onReset}>Xóa bộ lọc</Button>
                </div>
            </div>
        </section>
    );
}

export function GoodsReceiptTable({
    receipts
}: {
    receipts: GoodsReceiptSummary[];
}) {
    const navigate = useNavigate();

    return (
        <div className="overflow-x-auto rounded-xl border border-[#e8eef0] bg-white shadow-pos-card">
            <Table className="min-w-[1180px]">
                <TableHead>
                    <TableRow>
                        <Th>Mã phiếu</Th>
                        <Th>Nhà cung cấp</Th>
                        <Th>PO</Th>
                        <Th>Kho nhận</Th>
                        <Th align="right">Số dòng</Th>
                        <Th align="right">Tổng nhận</Th>
                        <Th>QC</Th>
                        <Th>Giá</Th>
                        <Th>Trạng thái</Th>
                        <Th>Ngày nhận</Th>
                        <Th>Người tạo</Th>
                        <Th align="right">Thao tác</Th>
                    </TableRow>
                </TableHead>
                <tbody>
                    {receipts.map((receipt) => (
                        <TableRow
                            className="cursor-pointer bg-white hover:bg-[#f8fbf8]"
                            key={receipt.id}
                            onClick={() =>
                                navigate(
                                    `/management/inventory/receipts/${receipt.id}`
                                )
                            }
                        >
                            <Td strong>
                                <Link
                                    className="text-[#159734] hover:underline"
                                    onClick={(event) => event.stopPropagation()}
                                    to={`/management/inventory/receipts/${receipt.id}`}
                                >
                                    {receipt.code}
                                </Link>
                            </Td>
                            <Td>{receipt.supplier.name}</Td>
                            <Td>{receipt.purchaseOrderCode ?? "Ngoài PO"}</Td>
                            <Td>{receipt.receivingLocation.name}</Td>
                            <Td align="right">
                                {formatVietnamNumber(receipt.totalLines)}
                            </Td>
                            <Td align="right">
                                {formatStockQuantity(
                                    receipt.totalReceivedQuantity
                                )}
                            </Td>
                            <Td>
                                <QcBadge result={receipt.qcResult} />
                            </Td>
                            <Td>
                                <CostBadge status={receipt.costStatus} />
                            </Td>
                            <Td>
                                <GoodsReceiptStatusBadge
                                    status={receipt.status}
                                />
                            </Td>
                            <Td>
                                {formatVietnamDateTime(receipt.receivedAt)}
                            </Td>
                            <Td>{receipt.createdBy.name}</Td>
                            <Td align="right">
                                <Link
                                    className={buttonClassName({ size: "sm" })}
                                    onClick={(event) => event.stopPropagation()}
                                    to={`/management/inventory/receipts/${receipt.id}`}
                                >
                                    <Eye size={15} aria-hidden="true" />
                                    Xem
                                </Link>
                            </Td>
                        </TableRow>
                    ))}
                </tbody>
            </Table>
        </div>
    );
}

export function RoleUnavailable({
    currentRole
}: {
    currentRole: AppRole;
}) {
    return (
        <span className="inline-flex h-10 items-center gap-2 rounded-lg border border-[#e8eef0] bg-[#f7f8fb] px-3 text-xs font-black text-[#697684]">
            <Lock size={14} aria-hidden="true" />
            Không khả dụng với {goodsReceiptRoleLabels[currentRole]}
        </span>
    );
}

/**
 * Bảng dòng hàng đặt và nhận thực tế (Tab Dòng hàng)
 */
export function GoodsReceiptLineTable({
    receipt
}: {
    receipt: GoodsReceiptDetail;
}) {
    const [page, setPage] = useState(1);
    const [pageSize, setPageSize] = useState(10);

    const totalLines = receipt.lines.length;
    const totalPages = Math.max(1, Math.ceil(totalLines / pageSize));
    const pagedLines = receipt.lines.slice(
        (page - 1) * pageSize,
        page * pageSize
    );

    return (
        <div className="grid gap-3">
            <div className="overflow-x-auto rounded-xl border border-[#e8eef0] bg-white shadow-pos-card">
                <Table className="min-w-[850px]">
                    <TableHead>
                        <TableRow>
                            <Th align="center">#</Th>
                            <Th>Tên nguyên liệu</Th>
                            <Th>Đơn vị</Th>
                            <Th align="right">Số lượng đặt</Th>
                            <Th align="right">Số thực nhận</Th>
                            <Th align="right">Thiếu</Th>
                            <Th align="right">Thừa</Th>
                        </TableRow>
                    </TableHead>
                    <tbody>
                        {pagedLines.map((line, idx) => {
                            const lineNo = (page - 1) * pageSize + idx + 1;
                            const isShort = line.shortageQuantity > 0;
                            const isSurplus = line.surplusQuantity > 0;
                            return (
                                <TableRow key={line.id} className={isShort || isSurplus ? "bg-amber-50/20" : undefined}>
                                    <Td align="center">
                                        <span className="tabular-nums text-[#697684]">{lineNo}</span>
                                    </Td>
                                    <Td strong>
                                        <div className="grid">
                                            <span>{line.materialName}</span>
                                            {line.skuCode ? (
                                                <span className="font-mono text-[11px] text-[#8793a1]">
                                                    {line.skuCode}
                                                </span>
                                            ) : null}
                                        </div>
                                    </Td>
                                    <Td>{line.unit || "—"}</Td>
                                    <Td align="right">
                                        {line.orderedQuantity != null ? formatStockQuantity(line.orderedQuantity) : "—"}
                                    </Td>
                                    <Td align="right" strong>
                                        {formatStockQuantity(line.receivedQuantity)}
                                    </Td>
                                    <Td align="right" className={isShort ? "font-bold text-red-600" : undefined}>
                                        {formatStockQuantity(isShort ? line.shortageQuantity : 0)}
                                    </Td>
                                    <Td align="right" className={isSurplus ? "font-bold text-amber-600" : undefined}>
                                        {formatStockQuantity(isSurplus ? line.surplusQuantity : 0)}
                                    </Td>
                                </TableRow>
                            );
                        })}
                    </tbody>
                </Table>
            </div>
            {totalLines > pageSize ? (
                <Pagination
                    onPageChange={(p: number) => setPage(p)}
                    onPageSizeChange={(s: number) => {
                        setPageSize(s);
                        setPage(1);
                    }}
                    page={page}
                    pageCount={totalPages}
                    pageSize={pageSize}
                    totalItems={totalLines}
                    totalItemsLabel="Tổng số mặt hàng"
                />
            ) : null}
        </div>
    );
}

/**
 * Bảng kết quả kiểm định chất lượng & xử lý ngoại lệ (Tab Kiểm định)
 */
export function GoodsReceiptInspectionTable({
    receipt
}: {
    receipt: GoodsReceiptDetail;
}) {
    const [page, setPage] = useState(1);
    const [pageSize, setPageSize] = useState(10);

    const totalLines = receipt.lines.length;
    const totalPages = Math.max(1, Math.ceil(totalLines / pageSize));
    const pagedLines = receipt.lines.slice(
        (page - 1) * pageSize,
        page * pageSize
    );
    const isPosted = receipt.status === "POSTED";

    return (
        <div className="grid gap-3">
            <div className="overflow-x-auto rounded-xl border border-[#e8eef0] bg-white shadow-pos-card">
                <Table className="min-w-[950px]">
                    <TableHead>
                        <TableRow>
                            <Th align="center">#</Th>
                            <Th>Tên nguyên liệu</Th>
                            <Th>Ngoại lệ</Th>
                            <Th align="right">Số nhận</Th>
                            <Th align="right">Đạt QC</Th>
                            <Th align="right">Không đạt</Th>
                            {isPosted ? (
                                <>
                                    <Th align="right">Nhập kho</Th>
                                    <Th align="right">Trả NCC</Th>
                                    <Th>Cách xử lý</Th>
                                </>
                            ) : null}
                            <Th>Lô NCC</Th>
                            <Th>Ngày sản xuất</Th>
                            <Th>Ghi chú QC</Th>
                        </TableRow>
                    </TableHead>
                    <tbody>
                        {pagedLines.map((line, idx) => {
                            const lineNo = (page - 1) * pageSize + idx + 1;
                            const hasException = hasLineException(line);
                            const hasFailed = line.qc.failedQuantity > 0;
                            return (
                                <TableRow key={line.id} className={hasException ? "bg-amber-50/40" : undefined}>
                                    <Td align="center">
                                        <span className="tabular-nums text-[#697684]">{lineNo}</span>
                                    </Td>
                                    <Td strong>
                                        <div className="grid">
                                            <span>{line.materialName}</span>
                                            {line.skuCode ? (
                                                <span className="font-mono text-[11px] text-[#8793a1]">
                                                    {line.skuCode}
                                                </span>
                                            ) : null}
                                        </div>
                                    </Td>
                                    <Td>
                                        <LineExceptionBadges line={line} />
                                    </Td>
                                    <Td align="right">
                                        {formatStockQuantity(line.receivedQuantity)}
                                    </Td>
                                    <Td align="right" strong className="text-[#159734]">
                                        {formatStockQuantity(line.qc.passedQuantity)}
                                    </Td>
                                    <Td align="right" className={hasFailed ? "font-bold text-red-600" : undefined}>
                                        {formatStockQuantity(line.qc.failedQuantity)}
                                    </Td>
                                    {isPosted ? (
                                        <>
                                            <Td align="right" strong>
                                                {formatStockQuantity(line.postedQuantity ?? line.qc.passedQuantity)}
                                            </Td>
                                            <Td align="right">
                                                {formatStockQuantity(line.returnedQuantity)}
                                            </Td>
                                            <Td>
                                                <LineResolutionText line={line} />
                                            </Td>
                                        </>
                                    ) : null}
                                    <Td>
                                        <span className="font-mono text-xs">{line.supplierLot || "—"}</span>
                                    </Td>
                                    <Td>
                                        {line.manufacturedAt ? formatVietnamDateTime(line.manufacturedAt) : "—"}
                                    </Td>
                                    <Td>
                                        <span className="text-xs italic text-[#697684]">
                                            {line.qc.inspectionNote || "—"}
                                        </span>
                                    </Td>
                                </TableRow>
                            );
                        })}
                    </tbody>
                </Table>
            </div>
            {totalLines > pageSize ? (
                <Pagination
                    onPageChange={(p: number) => setPage(p)}
                    onPageSizeChange={(s: number) => {
                        setPageSize(s);
                        setPage(1);
                    }}
                    page={page}
                    pageCount={totalPages}
                    pageSize={pageSize}
                    totalItems={totalLines}
                    totalItemsLabel="Tổng số mặt hàng"
                />
            ) : null}
        </div>
    );
}

function LineResolutionText({ line }: { line: GoodsReceiptDetail["lines"][number] }) {
    const parts = [
        line.excessResolution ? EXCESS_RESOLUTION_LABELS[line.excessResolution] : null,
        line.shortageResolution
            ? (line.shortageQuantity > 0 ? SHORTAGE_RESOLUTION_LABELS : DAMAGED_RESOLUTION_LABELS)[line.shortageResolution]
            : null,
        line.qc.failedQuantity > 0 ? "Hủy hàng không đạt QC" : null
    ].filter(Boolean);

    if (parts.length === 0) {
        return <span className="text-[#697684]">-</span>;
    }
    return (
        <div className="grid gap-0.5 text-xs font-semibold text-[#536078]">
            {parts.map((part) => (
                <span key={part}>{part}</span>
            ))}
            {line.resolutionNote ? <span className="italic text-[#697684]">“{line.resolutionNote}”</span> : null}
        </div>
    );
}

export function GoodsReceiptCostTable({
    receipt
}: {
    receipt: GoodsReceiptDetail;
}) {
    return (
        <div className="overflow-x-auto rounded-xl border border-[#e8eef0] bg-white">
            <Table className="min-w-[1080px]">
                <TableHead>
                    <TableRow>
                        <Th>Tên nguyên liệu</Th>
                        <Th align="right">Đơn giá nhập</Th>
                        <Th align="right">Accepted</Th>
                        <Th align="right">Discount</Th>
                        <Th align="right">Tax</Th>
                        <Th align="right">Shipping</Th>
                        <Th align="right">Other</Th>
                        <Th align="right">Net amount</Th>
                        <Th align="right">Final unit cost</Th>
                        <Th>Trạng thái</Th>
                    </TableRow>
                </TableHead>
                <tbody>
                    {receipt.lines.map((line) => (
                        <TableRow key={line.id}>
                            <Td strong>{line.materialName}</Td>
                            <Td align="right">
                                {formatVnd(line.cost.purchaseUnitPrice)}
                            </Td>
                            <Td align="right">
                                {formatStockQuantity(
                                    line.cost.acceptedQuantity
                                )}
                            </Td>
                            <Td align="right">
                                {formatVnd(line.cost.discount)}
                            </Td>
                            <Td align="right">
                                {formatVnd(line.cost.tax)}
                            </Td>
                            <Td align="right">
                                {formatVnd(line.cost.allocatedShippingCost)}
                            </Td>
                            <Td align="right">
                                {formatVnd(line.cost.otherCost)}
                            </Td>
                            <Td align="right">
                                {formatVnd(line.cost.lineNetAmount)}
                            </Td>
                            <Td align="right">
                                {formatVnd(line.cost.finalUnitCost)}
                            </Td>
                            <Td>
                                <CostBadge status={line.cost.status} />
                            </Td>
                        </TableRow>
                    ))}
                </tbody>
            </Table>
        </div>
    );
}

export function GoodsReceiptAuditTimeline({
    receipt
}: {
    receipt: GoodsReceiptDetail;
}) {
    return (
        <ol className="grid gap-3 rounded-xl border border-[#e8eef0] bg-white p-4">
            {receipt.auditEvents.map((event) => (
                <li className="grid grid-cols-[18px_1fr] gap-3" key={event.id}>
                    <span className="mt-1 size-2.5 rounded-full bg-[#159734]" />
                    <div className="grid gap-1">
                        <div className="flex flex-wrap items-center gap-2">
                            <strong className="text-sm font-black text-[#172317]">
                                {inventoryAuditLabels[event.type as keyof typeof inventoryAuditLabels] ?? event.type}
                            </strong>
                            <span className="text-xs font-bold text-[#697684]">
                                {formatVietnamDateTime(event.happenedAt)}
                            </span>
                        </div>
                        <p className="text-sm font-semibold text-[#536078]">
                            {event.actor.name} - {event.roleSnapshot}
                        </p>
                        {event.reason ? (
                            <p className="text-sm font-bold text-red-700">
                                Lý do: {event.reason}
                            </p>
                        ) : event.note ? (
                            <p className="text-sm font-semibold text-[#697684]">
                                Ghi chú: {event.note}
                            </p>
                        ) : null}
                    </div>
                </li>
            ))}
        </ol>
    );
}

export function GoodsReceiptEvidenceList({
    receipt
}: {
    receipt: GoodsReceiptDetail;
}) {
    return (
        <div className="grid gap-3 rounded-xl border border-[#e8eef0] bg-white p-4">
            {receipt.evidence.length === 0 ? (
                <p className="text-sm font-semibold text-[#697684]">
                    Chưa có tài liệu đính kèm.
                </p>
            ) : (
                receipt.evidence.map((item) => (
                    <div
                        className="flex items-center justify-between gap-3 rounded-lg bg-[#f7f8fb] px-3 py-2"
                        key={item.id}
                    >
                        <span className="inline-flex items-center gap-2 text-sm font-black text-[#172317]">
                            <FileText size={15} aria-hidden="true" />
                            {item.fileName}
                        </span>
                        <span className="text-xs font-bold text-[#697684]">
                            {item.type}
                        </span>
                    </div>
                ))
            )}
        </div>
    );
}

export function GoodsReceiptMovementPanel({
    receipt
}: {
    receipt: GoodsReceiptDetail;
}) {
    if (!receipt.movementSummary) {
        return (
            <div className="rounded-xl border border-amber-200 bg-amber-50 px-4 py-3 text-sm font-bold text-amber-800">
                Hàng đã nhận vật lý tại AWAITING_QC. Available chưa tăng cho
                đến khi QC và post hoàn tất.
            </div>
        );
    }

    return (
        <div className="grid gap-3 rounded-xl border border-[#d8eadc] bg-[#f4faf5] p-4 md:grid-cols-4">
            <MovementItem
                label="Tồn khả dụng"
                value={receipt.movementSummary.availableQuantity}
            />
            <MovementItem
                label="Tồn cách ly"
                value={receipt.movementSummary.quarantineQuantity}
            />
            <MovementItem
                label="Trả nhà cung cấp"
                value={receipt.movementSummary.returnToSupplierQuantity}
            />
            <MovementItem
                label="Tổng giá trị"
                value={formatVnd(receipt.movementSummary.totalInventoryValue)}
            />
        </div>
    );
}

function MovementItem({ label, value }: { label: string; value: number | string }) {
    return (
        <div className="grid gap-1">
            <span className="text-xs font-black text-[#536078]">{label}</span>
            <strong className="text-lg font-black text-[#172317]">
                {typeof value === "number" ? formatStockQuantity(value) : value}
            </strong>
        </div>
    );
}

function TextFilter({
    label,
    onChange,
    type = "text",
    value
}: {
    label: string;
    onChange: (value: string) => void;
    type?: string;
    value: string;
}) {
    return (
        <Field label={label}>
            <TextInput
                aria-label={label}
                onChange={(event) => onChange(event.currentTarget.value)}
                type={type}
                value={value}
            />
        </Field>
    );
}

function LookupFilter({
    dropdown,
    label,
    onChange,
    placeholder,
    value
}: {
    dropdown: ReturnType<typeof useLookupDropdown>;
    label: string;
    onChange: (value: string) => void;
    placeholder: string;
    value: string;
}) {
    return (
        <div className="grid gap-1.5 text-xs font-black text-[#536078]">
            {label}
            <SearchableDropdown
                allOptionText="Tất cả"
                emptyText="Không có dữ liệu"
                hasMore={dropdown.hasMore}
                loading={dropdown.loading}
                onChange={onChange}
                onLoadMore={dropdown.onLoadMore}
                onSearch={dropdown.onSearch}
                options={dropdown.options}
                placeholder={placeholder}
                value={value}
            />
        </div>
    );
}

function SelectFilter({
    label,
    onChange,
    options,
    value
}: {
    label: string;
    onChange: (value: string) => void;
    options: Array<{ label: string; value: string }>;
    value: string;
}) {
    return (
        <Field label={label}>
            <NativeSelect
                aria-label={label}
                onChange={(event) => onChange(event.currentTarget.value)}
                value={value}
            >
                {options.map((option) => (
                    <option key={option.value} value={option.value}>
                        {option.label}
                    </option>
                ))}
            </NativeSelect>
        </Field>
    );
}

function Th({
    align = "left",
    children
}: {
    align?: "left" | "right" | "center";
    children: ReactNode;
}) {
    return (
        <TableHeaderCell className={align === "right" ? "text-right" : align === "center" ? "text-center" : undefined}>
            {children}
        </TableHeaderCell>
    );
}

function Td({
    align = "left",
    children,
    className = "",
    strong = false
}: {
    align?: "left" | "right" | "center";
    children: ReactNode;
    className?: string;
    strong?: boolean;
}) {
    return (
        <TableCell
            className={`${align === "right" ? "text-right" : align === "center" ? "text-center" : ""} ${strong ? "font-black text-[#172317]" : "font-semibold text-[#536078]"} ${className}`}
        >
            {children}
        </TableCell>
    );
}

export function GoodsReceiptPostPreview({
    receipt
}: {
    receipt: GoodsReceiptDetail;
}) {
    const available = receipt.lines.reduce(
        (sum, line) => sum + line.qc.passedQuantity,
        0
    );
    const quarantine = receipt.lines.reduce(
        (sum, line) => sum + line.qc.quarantinedQuantity,
        0
    );
    const totalValue = receipt.lines.reduce(
        (sum, line) => sum + line.cost.lineNetAmount,
        0
    );

    return (
        <div className="grid gap-2 rounded-lg border border-amber-200 bg-amber-50 p-3 text-sm font-bold text-amber-800">
            <span className="inline-flex items-center gap-2">
                <PackageCheck size={16} aria-hidden="true" />
                Lô đưa vào tồn khả dụng: {formatStockQuantity(available)}
            </span>
            <span>Lô đưa vào khu cách ly: {formatStockQuantity(quarantine)}</span>
            <span>Tổng giá trị nhập: {formatVnd(totalValue)}</span>
            <span>Chứng từ PNK sẽ được tạo sau khi xác nhận post.</span>
        </div>
    );
}
import { inventoryAuditLabels } from "../types/stock-document.types";
