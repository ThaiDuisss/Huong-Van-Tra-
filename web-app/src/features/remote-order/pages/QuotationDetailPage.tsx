import { ArrowLeft, Copy, Pencil, Printer, RotateCcw, Send, Zap } from "lucide-react";
import { useEffect, useState } from "react";
import { generatePath, useNavigate, useParams } from "react-router-dom";

import { ListPageHeader } from "../../../components/shared/list/ListPageHeader";
import { Button } from "../../../components/ui/Button";
import { Field, TextInput } from "../../../components/ui/Field";
import { toast } from "../../../components/ui/Toast";
import { useAuthorization } from "../../../auth/role-utils";
import { routePaths } from "../../../routes/path";
import { formatCurrency, parseCurrencyInput } from "../../sales/services/money";
import { ConvertDialog } from "../components/ConvertDialog";
import { FinalizeConfirmDialog } from "../components/FinalizeConfirmDialog";
import { QuotationStatusBadge } from "../components/QuotationStatusBadge";
import { ReasonDialog } from "../components/ReasonDialog";
import { quotationApi } from "../services/quotation.api";
import {
    formatDate,
    formatDateTime,
    formatQuantity,
    getErrorMessage,
    getPrintBlockReason,
    itemDisplayName,
    QUOTATION_STATUS_LABEL,
    todayIso
} from "../services/quotation.format";
import type {
    Quotation,
    QuotationConvertInput,
    QuotationFinalizeInput,
    QuotationPricingPreview
} from "../types/quotation.types";

type ReasonAction = "reopen" | "reject" | "cancel";

const REASON_DIALOG: Record<ReasonAction, { title: string; description: string; confirm: string; danger: boolean }> = {
    reopen: {
        title: "Mở lại báo giá",
        description: "Báo giá về trạng thái Nháp để sửa sản phẩm / giá, sau đó chốt giá lại.",
        confirm: "Mở lại",
        danger: false
    },
    reject: {
        title: "Khách từ chối báo giá",
        description: "Ghi nhận lý do khách không đồng ý. Có thể sao chép báo giá để lập lại sau.",
        confirm: "Ghi nhận từ chối",
        danger: true
    },
    cancel: {
        title: "Huỷ báo giá",
        description: "Báo giá bị huỷ không dùng được nữa.",
        confirm: "Huỷ báo giá",
        danger: true
    }
};

function initialPrices(quotation: Quotation) {
    return Object.fromEntries(quotation.items.map((item) => [item.id, Number(item.finalUnitPrice)]));
}

export function QuotationDetailPage() {
    const { quotationId = "" } = useParams();
    const navigate = useNavigate();
    const { hasAnyRole } = useAuthorization();
    const isManager = hasAnyRole(["MANAGER", "SUPER_ADMIN"]);

    const [quotation, setQuotation] = useState<Quotation | null>(null);
    const [loading, setLoading] = useState(true);
    const [loadError, setLoadError] = useState("");
    const [reloadKey, setReloadKey] = useState(0);
    const [prices, setPrices] = useState<Record<string, number>>({});
    const [deliveryDate, setDeliveryDate] = useState("");
    const [validUntil, setValidUntil] = useState("");
    const [preview, setPreview] = useState<QuotationPricingPreview | null>(null);
    const [previewing, setPreviewing] = useState(false);
    const [actionError, setActionError] = useState("");
    const [busy, setBusy] = useState(false);
    const [reasonAction, setReasonAction] = useState<ReasonAction | null>(null);
    const [converting, setConverting] = useState(false);

    useEffect(() => {
        let cancelled = false;
        quotationApi
            .getById(quotationId)
            .then((result) => {
                if (cancelled) return;
                setQuotation(result);
                setPrices(initialPrices(result));
                setDeliveryDate("");
                setValidUntil("");
                setLoadError("");
            })
            .catch((error: unknown) => {
                if (!cancelled) setLoadError(getErrorMessage(error, "Không tải được báo giá."));
            })
            .finally(() => {
                if (!cancelled) setLoading(false);
            });
        return () => {
            cancelled = true;
        };
    }, [quotationId, reloadKey]);

    function applyResult(result: Quotation) {
        setQuotation(result);
        setPrices(initialPrices(result));
        setDeliveryDate("");
        setValidUntil("");
        setActionError("");
    }

    function reload() {
        setLoading(true);
        setReloadKey((current) => current + 1);
    }

    function finalizeInput(): QuotationFinalizeInput {
        return {
            items: Object.entries(prices).map(([itemId, finalUnitPrice]) => ({ itemId, finalUnitPrice })),
            expectedDeliveryDate: deliveryDate || undefined,
            validUntil: validUntil || undefined
        };
    }

    async function openFinalize() {
        if (!quotation) return;
        if (Object.values(prices).some((price) => !(price > 0))) {
            setActionError("Giá chốt mỗi dòng phải lớn hơn 0.");
            return;
        }
        setPreviewing(true);
        setActionError("");
        try {
            setPreview(await quotationApi.previewFinalize(quotation.id, finalizeInput()));
        } catch (error) {
            setActionError(getErrorMessage(error, "Không kiểm tra được giá chốt."));
        } finally {
            setPreviewing(false);
        }
    }

    async function confirmFinalize() {
        if (!quotation) return;
        const result = await quotationApi.finalize(quotation.id, finalizeInput());
        setPreview(null);
        applyResult(result);
        toast.success(`Đã chốt giá báo giá ${result.quotationCode}.`);
    }

    async function runAction(action: () => Promise<Quotation>, success: string) {
        setBusy(true);
        setActionError("");
        try {
            const result = await action();
            applyResult(result);
            toast.success(success);
            return result;
        } catch (error) {
            setActionError(getErrorMessage(error, "Không thực hiện được. Vui lòng thử lại."));
            return null;
        } finally {
            setBusy(false);
        }
    }

    async function confirmReason(reason: string) {
        if (!quotation || !reasonAction) return;
        const id = quotation.id;
        const result = reasonAction === "reopen"
            ? await quotationApi.reopen(id, reason)
            : reasonAction === "reject"
                ? await quotationApi.reject(id, reason)
                : await quotationApi.cancel(id, reason);
        setReasonAction(null);
        applyResult(result);
        toast.success(`Báo giá chuyển sang ${QUOTATION_STATUS_LABEL[result.status]}.`);
    }

    async function confirmConvert(input: QuotationConvertInput) {
        if (!quotation) return;
        const result = await quotationApi.convert(quotation.id, input);
        setConverting(false);
        applyResult(result.quotation);
        toast.success(`Đã tạo đơn hàng ${result.order.orderCode}.`);
    }

    async function copyQuotation() {
        if (!quotation) return;
        setBusy(true);
        setActionError("");
        try {
            const copy = await quotationApi.copy(quotation.id);
            toast.success(`Đã tạo báo giá nháp ${copy.quotationCode}.`);
            setLoading(true);
            navigate(generatePath(routePaths.remoteOrderDetail, { quotationId: copy.id }));
        } catch (error) {
            setActionError(getErrorMessage(error, "Không sao chép được báo giá."));
        } finally {
            setBusy(false);
        }
    }

    if (loading) {
        return <p className="p-8 text-center text-sm font-semibold text-[#697684]">Đang tải báo giá...</p>;
    }

    if (loadError || !quotation) {
        return (
            <div className="grid gap-3 p-8">
                <p className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-sm font-semibold text-red-700" role="alert">
                    {loadError || "Không tìm thấy báo giá."}
                </p>
                <div className="flex gap-2">
                    <Button onClick={() => navigate(routePaths.remoteOrders)}>Về danh sách</Button>
                    <Button onClick={reload}>Thử lại</Button>
                </div>
            </div>
        );
    }

    const status = quotation.status;
    const pricingEditable = status === "DRAFT" && isManager;
    const draftTotal = quotation.items.reduce(
        (sum, item) => sum + (prices[item.id] ?? Number(item.finalUnitPrice)) * Number(item.quantity), 0);
    const total = pricingEditable ? draftTotal : Number(quotation.totalAmount);
    const printPath = generatePath(routePaths.remoteOrderPrint, { quotationId: quotation.id });

    return (
        <div className="grid h-full min-h-0 grid-rows-[auto_1fr] gap-4 p-5">
            <ListPageHeader
                actions={
                    <div className="flex flex-wrap gap-2">
                        <Button onClick={() => navigate(routePaths.remoteOrders)}>
                            <ArrowLeft aria-hidden="true" size={16} />
                            Danh sách
                        </Button>
                        {status === "DRAFT" ? (
                            <Button
                                disabled={busy}
                                onClick={() => navigate(generatePath(routePaths.remoteOrderEdit, { quotationId: quotation.id }))}
                            >
                                <Pencil aria-hidden="true" size={16} />
                                Sửa sản phẩm / giao hàng
                            </Button>
                        ) : null}
                        {(status === "PRICED" || status === "SENT" || status === "CONVERTED") && !getPrintBlockReason(quotation) ? (
                            <Button onClick={() => window.open(printPath, "_blank", "noopener")}>
                                <Printer aria-hidden="true" size={16} />
                                In báo giá
                            </Button>
                        ) : null}
                        {status === "PRICED" ? (
                            <Button
                                disabled={busy}
                                onClick={() => void runAction(() => quotationApi.markSent(quotation.id), "Đã đánh dấu gửi khách.")}
                                variant="primary"
                            >
                                <Send aria-hidden="true" size={16} />
                                Đã gửi khách
                            </Button>
                        ) : null}
                        {status === "SENT" ? (
                            <>
                                <Button disabled={busy} onClick={() => setReasonAction("reject")} variant="dangerOutline">
                                    Khách từ chối
                                </Button>
                                <Button disabled={busy} onClick={() => setConverting(true)} variant="primary">
                                    Khách đồng ý, tạo đơn
                                </Button>
                            </>
                        ) : null}
                        {(status === "PRICED" || status === "SENT") && isManager ? (
                            <Button disabled={busy} onClick={() => setReasonAction("reopen")}>
                                <RotateCcw aria-hidden="true" size={16} />
                                Mở lại
                            </Button>
                        ) : null}
                        {status === "DRAFT" || status === "PRICED" || status === "SENT" ? (
                            <Button disabled={busy} onClick={() => setReasonAction("cancel")} variant="dangerOutline">
                                Huỷ
                            </Button>
                        ) : null}
                        {status === "REJECTED" || status === "EXPIRED" || status === "CANCELLED" ? (
                            <Button disabled={busy} onClick={() => void copyQuotation()} variant="primary">
                                <Copy aria-hidden="true" size={16} />
                                Sao chép thành báo giá mới
                            </Button>
                        ) : null}
                    </div>
                }
                description={`Tạo lúc ${formatDateTime(quotation.createdAt)}`}
                title={`Báo giá ${quotation.quotationCode}`}
            />

            <div className="grid min-h-0 content-start gap-4 overflow-y-auto pb-4 xl:grid-cols-[1fr_360px]">
                <div className="grid content-start gap-4">
                    {actionError ? (
                        <p className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-sm font-semibold text-red-700" role="alert">
                            {actionError}
                        </p>
                    ) : null}

                    {status === "DRAFT" && !isManager ? (
                        <p className="rounded-lg border border-sky-200 bg-sky-50 px-3 py-2 text-sm font-semibold text-sky-900">
                            Báo giá đang chờ Manager xem và chốt giá.
                        </p>
                    ) : null}

                    {status === "CONVERTED" ? (
                        <p className="rounded-lg border border-hvt-green-200 bg-hvt-green-50 px-3 py-2 text-sm font-semibold text-hvt-green-900">
                            Khách đã đồng ý. Đơn hàng {quotation.orderCode ?? ""} đã được tạo và theo dõi ở màn hình đơn hàng / đơn chờ hàng.
                        </p>
                    ) : null}

                    <section className="grid gap-3 rounded-2xl bg-white p-4 shadow-pos-panel">
                        <div className="flex items-center justify-between gap-3">
                            <h2 className="text-base font-black text-[#172317]">Sản phẩm</h2>
                            {pricingEditable ? (
                                <Button
                                    onClick={() => setPrices(Object.fromEntries(
                                        quotation.items.map((item) => [item.id, Number(item.productPrice)])))}
                                    size="sm"
                                    variant="ghost"
                                >
                                    <RotateCcw aria-hidden="true" size={14} />
                                    Khôi phục giá sản phẩm (tất cả)
                                </Button>
                            ) : null}
                        </div>
                        <div className="overflow-x-auto">
                            <table className="w-full min-w-[720px] text-sm">
                                <thead className="text-left text-xs font-bold text-[#697684]">
                                    <tr className="border-b border-[#edf0f4]">
                                        <th className="py-2 pr-3">Sản phẩm</th>
                                        <th className="py-2 pr-3 text-right">Số lượng</th>
                                        <th className="py-2 pr-3 text-right">Giá sản phẩm</th>
                                        <th className="w-44 py-2 pr-3 text-right">Giá chốt</th>
                                        <th className="py-2 text-right">Thành tiền</th>
                                    </tr>
                                </thead>
                                <tbody>
                                    {quotation.items.map((item) => {
                                        const finalPrice = prices[item.id] ?? Number(item.finalUnitPrice);
                                        const changed = finalPrice !== Number(item.productPrice);
                                        return (
                                            <tr className="border-b border-[#edf0f4] align-top" key={item.id}>
                                                <td className="py-2 pr-3">
                                                    <p className="font-bold text-[#172317]">{itemDisplayName(item)}</p>
                                                    <p className="text-xs font-semibold text-[#697684]">
                                                        {item.sku}
                                                        {Number(item.shortQuantity) > 0 ? (
                                                            <span className="ml-2 font-black text-amber-700">
                                                                Thiếu {formatQuantity(item.shortQuantity)}
                                                            </span>
                                                        ) : null}
                                                    </p>
                                                </td>
                                                <td className="py-2 pr-3 text-right tabular-nums">{formatQuantity(item.quantity)}</td>
                                                <td className="py-2 pr-3 text-right tabular-nums">{formatCurrency(Number(item.productPrice))}</td>
                                                <td className="py-2 pr-3 text-right">
                                                    {pricingEditable ? (
                                                        <div className="grid justify-items-end gap-1">
                                                            <TextInput
                                                                aria-label={`Giá chốt ${itemDisplayName(item)}`}
                                                                className={`text-right tabular-nums ${changed ? "font-black text-blue-700" : ""}`}
                                                                controlSize="sm"
                                                                inputMode="numeric"
                                                                invalid={!(finalPrice > 0)}
                                                                onChange={(event) => setPrices((current) => ({
                                                                    ...current,
                                                                    [item.id]: parseCurrencyInput(event.target.value)
                                                                }))}
                                                                value={finalPrice > 0 ? finalPrice.toLocaleString("vi-VN") : ""}
                                                            />
                                                            {changed ? (
                                                                <button
                                                                    className="text-xs font-bold text-[#07883a] hover:underline"
                                                                    onClick={() => setPrices((current) => ({
                                                                        ...current,
                                                                        [item.id]: Number(item.productPrice)
                                                                    }))}
                                                                    type="button"
                                                                >
                                                                    Khôi phục giá sản phẩm
                                                                </button>
                                                            ) : null}
                                                        </div>
                                                    ) : (
                                                        <span className={`tabular-nums ${item.priceChanged ? "font-black text-blue-700" : ""}`}>
                                                            {formatCurrency(Number(item.finalUnitPrice))}
                                                        </span>
                                                    )}
                                                </td>
                                                <td className="py-2 text-right font-black tabular-nums">
                                                    {formatCurrency(finalPrice * Number(item.quantity))}
                                                </td>
                                            </tr>
                                        );
                                    })}
                                </tbody>
                            </table>
                        </div>
                        <div className="flex items-center justify-between border-t border-[#edf0f4] pt-3">
                            <p className="text-sm font-semibold text-[#697684]">Miễn phí giao hàng</p>
                            <p className="text-lg font-black tabular-nums text-[#172317]">Tổng {formatCurrency(total)}</p>
                        </div>

                        {pricingEditable ? (
                            <div className="grid gap-3 rounded-xl border border-[#dfe6ee] p-3 sm:grid-cols-[1fr_1fr_auto] sm:items-end">
                                <Field hint="Để trống: hôm nay + 7 ngày, lùi theo ngày có hàng nếu thiếu." label="Ngày giao dự kiến">
                                    <TextInput
                                        min={todayIso()}
                                        onChange={(event) => setDeliveryDate(event.target.value)}
                                        type="date"
                                        value={deliveryDate}
                                    />
                                </Field>
                                <Field hint="Để trống: hôm nay + 7 ngày." label="Hiệu lực đến">
                                    <TextInput
                                        min={todayIso()}
                                        onChange={(event) => setValidUntil(event.target.value)}
                                        type="date"
                                        value={validUntil}
                                    />
                                </Field>
                                <Button disabled={previewing} onClick={() => void openFinalize()} variant="primary">
                                    {previewing ? "Đang kiểm tra..." : "Chốt giá"}
                                </Button>
                            </div>
                        ) : null}
                    </section>

                    <section className="grid gap-2 rounded-2xl bg-white p-4 shadow-pos-panel">
                        <h2 className="text-base font-black text-[#172317]">Lịch sử</h2>
                        <ol className="grid gap-2">
                            {quotation.histories.map((history, index) => (
                                <li className="grid gap-0.5 border-l-2 border-[#dfe6ee] pl-3 text-sm" key={`${history.changedAt}-${index}`}>
                                    <p className="font-bold text-[#172317]">
                                        {history.fromStatus ? `${QUOTATION_STATUS_LABEL[history.fromStatus]} → ` : ""}
                                        {QUOTATION_STATUS_LABEL[history.toStatus]}
                                    </p>
                                    {history.reason ? <p className="font-semibold text-[#536078]">{history.reason}</p> : null}
                                    <p className="text-xs font-semibold text-[#697684]">
                                        {formatDateTime(history.changedAt)}
                                        {history.changedByName ? ` · ${history.changedByName}` : ""}
                                    </p>
                                </li>
                            ))}
                        </ol>
                    </section>
                </div>

                <aside className="grid content-start gap-3 rounded-2xl bg-white p-4 shadow-pos-panel">
                    <div className="flex items-center justify-between gap-2">
                        <QuotationStatusBadge status={status} />
                        {quotation.urgent ? (
                            <span className="inline-flex items-center gap-1 rounded bg-red-50 px-2 py-0.5 text-xs font-black text-red-700">
                                <Zap aria-hidden="true" size={12} />
                                Giao gấp
                            </span>
                        ) : null}
                    </div>
                    <dl className="grid gap-3 text-sm">
                        <InfoItem label="Khách hàng" value={`${quotation.customerName}${quotation.customerPhone ? ` · ${quotation.customerPhone}` : ""}`} />
                        <InfoItem label="Người nhận" value={`${quotation.recipientName} · ${quotation.recipientPhone}`} />
                        <InfoItem label="Địa chỉ giao" value={quotation.shippingAddress} />
                        <InfoItem label="Giao dự kiến" value={formatDate(quotation.expectedDeliveryDate)} />
                        <InfoItem label="Hiệu lực đến" value={formatDate(quotation.validUntil)} />
                        {quotation.orderCode ? <InfoItem label="Đơn hàng" value={quotation.orderCode} /> : null}
                        {quotation.note ? <InfoItem label="Ghi chú nội bộ" value={quotation.note} /> : null}
                        {quotation.rejectReason ? <InfoItem label="Lý do từ chối" value={quotation.rejectReason} /> : null}
                        {quotation.cancelReason ? <InfoItem label="Lý do huỷ" value={quotation.cancelReason} /> : null}
                    </dl>
                </aside>
            </div>

            {preview ? (
                <FinalizeConfirmDialog
                    onClose={() => setPreview(null)}
                    onConfirm={confirmFinalize}
                    preview={preview}
                    quotationCode={quotation.quotationCode}
                />
            ) : null}

            {reasonAction ? (
                <ReasonDialog
                    confirmLabel={REASON_DIALOG[reasonAction].confirm}
                    danger={REASON_DIALOG[reasonAction].danger}
                    description={REASON_DIALOG[reasonAction].description}
                    onClose={() => setReasonAction(null)}
                    onConfirm={confirmReason}
                    title={REASON_DIALOG[reasonAction].title}
                />
            ) : null}

            {converting ? (
                <ConvertDialog
                    onClose={() => setConverting(false)}
                    onConfirm={confirmConvert}
                    quotation={quotation}
                />
            ) : null}
        </div>
    );
}

function InfoItem({ label, value }: { label: string; value: string }) {
    return (
        <div>
            <dt className="text-xs font-bold text-[#697684]">{label}</dt>
            <dd className="whitespace-pre-line font-semibold text-[#172317]">{value}</dd>
        </div>
    );
}
