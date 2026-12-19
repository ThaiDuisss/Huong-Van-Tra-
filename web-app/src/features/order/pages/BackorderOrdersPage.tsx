import { CalendarClock, PackageCheck, RefreshCw } from "lucide-react";
import { useEffect, useRef, useState } from "react";

import { ListPageHeader } from "../../../components/shared/list/ListPageHeader";
import { Button } from "../../../components/ui/Button";
import { ModalShell } from "../../../components/ui/Overlay";
import { SearchInput } from "../../../components/ui/SearchInput";
import { StatusBadge } from "../../../components/ui/StatusBadge";

import { BankTransferDialog } from "../../sales/components/dialogs/BankTransferDialog";
import type { PaymentStatusValue } from "../../sales/components/dialogs/PaymentStatus";
import { ReceiptDialog } from "../../sales/components/dialogs/ReceiptDialog";
import { formatCurrency, parseCurrencyInput } from "../../sales/services/money";
import type { PosCheckoutPaymentResult } from "../../sales/services/posCheckout.service";
import { posOrderApi } from "../../sales/services/posOrder.api";
import {
    formatAvailabilityDate,
    formatQuantity,
    getScenarioLabel,
    posBackorderApi,
    type BackorderAvailability,
    type BackorderOrderDto
} from "../../sales/services/posBackorder.api";

const PAGE_SIZE = 20;
/** Hỏi lại máy chủ tiền chuyển khoản phần còn lại đã về chưa. */
const TRANSFER_POLL_MS = 5000;

interface RemainderTransfer {
    order: BackorderOrderDto;
    payment: PosCheckoutPaymentResult;
    status: PaymentStatusValue;
    message: string;
}

type AvailabilityState =
    | { status: "checking" }
    | { status: "done"; result: BackorderAvailability }
    | { status: "error"; message: string };

function getErrorMessage(error: unknown, fallback: string) {
    if (
        typeof error === "object" &&
        error !== null &&
        "message" in error &&
        typeof error.message === "string" &&
        error.message
    ) {
        return error.message;
    }

    return fallback;
}

/** Ngày dự kiến đã qua (so theo ngày, không theo giờ) — ước tính cũ, cần "Kiểm tra hàng" lại. */
function isPastDate(value?: string | null) {
    if (!value) {
        return false;
    }
    const date = new Date(value);
    if (Number.isNaN(date.getTime())) {
        return false;
    }
    const today = new Date();
    today.setHours(0, 0, 0, 0);
    return date.getTime() < today.getTime();
}

function getItemName(item:NonNullable<BackorderOrderDto["items"]>[number]) {
    const name = item.productName ?? item.productNameSnapshot ?? item.sku ?? "Mặt hàng";

    return item.variantNameSnapshot ? `${name} (${item.variantNameSnapshot})` : name;
}

function getRemaining(order: BackorderOrderDto) {
    return Math.max(0, Number(order.debtAmount ?? 0));
}

export function BackorderOrdersPage() {
    const [keywordInput, setKeywordInput] = useState("");
    const [keyword, setKeyword] = useState("");
    const [reloadKey, setReloadKey] = useState(0);
    const [orders, setOrders] = useState<BackorderOrderDto[]>([]);
    const [totalElements, setTotalElements] = useState(0);
    const [loading, setLoading] = useState(true);
    const [error, setError] = useState("");
    const [availability, setAvailability] = useState<Record<string, AvailabilityState>>({});
    const [fulfillOrder, setFulfillOrder] = useState<BackorderOrderDto | null>(null);
    const [cashReceived, setCashReceived] = useState(0);
    const [fulfilling, setFulfilling] = useState(false);
    const [fulfillError, setFulfillError] = useState("");
    const [successMessage, setSuccessMessage] = useState("");
    const [receiptOrderId, setReceiptOrderId] = useState<string | null>(null);
    const [transfer, setTransfer] = useState<RemainderTransfer | null>(null);
    const [transferBusy, setTransferBusy] = useState(false);
    const [transferError, setTransferError] = useState("");
    const requestIdRef = useRef(0);

    async function checkOrder(orderId: string) {
        setAvailability((current) => ({ ...current, [orderId]: { status: "checking" } }));

        try {
            const result = await posBackorderApi.checkAvailability(orderId);
            setAvailability((current) => ({
                ...current,
                [orderId]: { status: "done", result }
            }));
        } catch (checkError) {
            setAvailability((current) => ({
                ...current,
                [orderId]: {
                    status: "error",
                    message: getErrorMessage(checkError, "Không kiểm tra được tồn kho.")
                }
            }));
        }
    }

    useEffect(() => {
        const requestId = ++requestIdRef.current;

        posBackorderApi
            .getWaitingOrders({ keyword, page: 0, size: PAGE_SIZE })
            .then(async (page) => {
                if (requestId !== requestIdRef.current) {
                    return;
                }

                setOrders(page.content ?? []);
                setTotalElements(page.totalElements ?? 0);
                setError("");
                setLoading(false);

                // Kiểm tra lần lượt để không dồn nhiều yêu cầu vào kho cùng lúc.
                for (const order of page.content ?? []) {
                    if (requestId !== requestIdRef.current) {
                        return;
                    }

                    await checkOrder(order.id);
                }
            })
            .catch((loadError: unknown) => {
                if (requestId !== requestIdRef.current) {
                    return;
                }

                setOrders([]);
                setTotalElements(0);
                setError(getErrorMessage(loadError, "Không tải được danh sách đơn chờ hàng."));
                setLoading(false);
            });
    }, [keyword, reloadKey]);

    function reload() {
        setLoading(true);
        setAvailability({});
        setReloadKey((current) => current + 1);
    }

    function submitSearch() {
        setLoading(true);
        setAvailability({});
        setKeyword(keywordInput.trim());
        setReloadKey((current) => current + 1);
    }

    function openFulfill(order: BackorderOrderDto) {
        setFulfillOrder(order);
        setCashReceived(getRemaining(order));
        setFulfillError("");
        setSuccessMessage("");
    }

    async function confirmFulfill() {
        if (!fulfillOrder || fulfilling) {
            return;
        }

        const remaining = getRemaining(fulfillOrder);

        if (remaining > 0 && cashReceived < remaining) {
            setFulfillError("Tiền khách đưa chưa đủ phần còn lại.");
            return;
        }

        setFulfilling(true);
        setFulfillError("");

        try {
            const completed = await posBackorderApi.fulfill(
                fulfillOrder.id,
                remaining > 0 ? cashReceived : undefined
            );
            setFulfillOrder(null);
            setSuccessMessage(
                `Đã giao hàng và hoàn tất đơn ${completed.orderCode ?? fulfillOrder.orderCode}.`
            );
            setReceiptOrderId(fulfillOrder.id);
            reload();
        } catch (fulfillFailure) {
            setFulfillError(getErrorMessage(fulfillFailure, "Không giao được hàng. Vui lòng thử lại."));
        } finally {
            setFulfilling(false);
        }
    }

    /** Tạo QR chuyển khoản đúng số còn lại; máy chủ chỉ tạo khi đơn đã đủ hàng để giao. */
    async function startRemainderTransfer() {
        if (!fulfillOrder || fulfilling) {
            return;
        }

        setFulfilling(true);
        setFulfillError("");

        try {
            const payment = await posBackorderApi.requestRemainderTransfer(fulfillOrder.id);
            setTransfer({ order: fulfillOrder, payment, status: "WAITING", message: "" });
            setTransferError("");
            setFulfillOrder(null);
        } catch (transferFailure) {
            setFulfillError(getErrorMessage(transferFailure, "Không tạo được QR chuyển khoản."));
        } finally {
            setFulfilling(false);
        }
    }

    /** Hỏi máy chủ trạng thái thật của đơn: tiền về thì đơn tự trừ kho và hoàn tất. */
    async function refreshTransfer(current: RemainderTransfer) {
        try {
            const order = await posOrderApi.getOrder(current.order.id);

            if (order.status === "COMPLETED") {
                setTransfer({ ...current, status: "RECEIVED", message: "" });
                setSuccessMessage(`Đã nhận chuyển khoản, giao hàng và hoàn tất đơn ${order.orderCode ?? current.order.orderCode}.`);
                setReceiptOrderId(current.order.id);
                window.setTimeout(() => setTransfer(null), 1500);
                reload();
                return;
            }

            if (order.paymentStatus === "PAID") {
                setTransfer({
                    ...current,
                    status: "RECEIVED",
                    message: "Đã thu đủ tiền nhưng chưa giao được (kho vừa thay đổi). Bấm Giao hàng lại cho đơn này."
                });
                reload();
                return;
            }

            if (order.paymentStatus === "NEED_REVIEW") {
                setTransfer({
                    ...current,
                    status: "FAILED",
                    message: "Số tiền chuyển khoản không khớp, cần quản lý kiểm tra."
                });
                return;
            }

            if (order.paymentStatus === "PARTIALLY_PAID") {
                setTransfer({
                    ...current,
                    status: "EXPIRED",
                    message: "QR đã hết hạn hoặc bị huỷ. Đơn vẫn giữ tiền cọc, có thể tạo QR mới hoặc thu tiền mặt."
                });
            }
        } catch (refreshFailure) {
            setTransferError(getErrorMessage(refreshFailure, "Không kiểm tra được trạng thái thanh toán."));
        }
    }

    async function cancelTransfer() {
        if (!transfer || transferBusy) {
            return;
        }

        setTransferBusy(true);

        try {
            await posBackorderApi.cancelRemainderTransfer(transfer.order.id);
            setTransfer(null);
            setTransferError("");
            reload();
        } catch (cancelFailure) {
            setTransferError(getErrorMessage(cancelFailure, "Không huỷ được QR."));
        } finally {
            setTransferBusy(false);
        }
    }

    useEffect(() => {
        if (!transfer || transfer.status !== "WAITING") {
            return undefined;
        }

        const timerId = window.setInterval(() => {
            void refreshTransfer(transfer);
        }, TRANSFER_POLL_MS);

        return () => window.clearInterval(timerId);
        // eslint-disable-next-line react-hooks/exhaustive-deps -- refreshTransfer chỉ đọc state qua tham số
    }, [transfer]);

    const fulfillRemaining = fulfillOrder ? getRemaining(fulfillOrder) : 0;

    return (
        <div className="grid h-full min-h-0 grid-rows-[auto_1fr] gap-4 p-5">
            <ListPageHeader
                actions={
                    <>
                        <form
                            className="flex items-center gap-2"
                            onSubmit={(event) => {
                                event.preventDefault();
                                submitSearch();
                            }}
                        >
                            <SearchInput
                                aria-label="Tìm đơn chờ hàng"
                                className="min-w-64"
                                controlSize="md"
                                onChange={setKeywordInput}
                                placeholder="Mã đơn, tên hoặc SĐT khách"
                                value={keywordInput}
                            />
                            <Button type="submit">
                                Tìm
                            </Button>
                        </form>
                        <Button disabled={loading} onClick={reload}>
                            <RefreshCw aria-hidden="true" size={16} />
                            Tải lại
                        </Button>
                    </>
                }
                description={`Đơn đã thu tiền (đủ hoặc cọc), giao và trừ tồn khi có hàng. Đang chờ: ${totalElements} đơn.`}
                title="Đơn chờ hàng"
            />

            <div className="grid min-h-0 content-start gap-3 overflow-y-auto pb-4">
                {successMessage ? (
                    <p className="rounded-lg border border-hvt-green-200 bg-hvt-green-50 px-3 py-2 text-sm font-semibold text-hvt-green-900">
                        {successMessage}
                    </p>
                ) : null}

                {error ? (
                    <p className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-sm font-semibold text-red-700" role="alert">
                        {error}
                    </p>
                ) : null}

                {loading ? (
                    <p className="rounded-xl bg-white px-4 py-8 text-center text-sm font-semibold text-[#697684]">
                        Đang tải đơn chờ hàng...
                    </p>
                ) : null}

                {!loading && !error && orders.length === 0 ? (
                    <p className="rounded-xl bg-white px-4 py-10 text-center text-sm font-semibold text-[#697684]">
                        Không có đơn nào đang chờ hàng.
                    </p>
                ) : null}

                {!loading
                    ? orders.map((order) => {
                        const state = availability[order.id];
                        const ready = state?.status === "done" && state.result.ready;
                        const remaining = getRemaining(order);
                        const expectedAt =
                            state?.status === "done" && !state.result.ready
                                ? state.result.estimatedAvailableAt ?? order.expectedAvailableAt
                                : order.expectedAvailableAt;
                        const waitingLines =
                            state?.status === "done"
                                ? state.result.lines.filter((line) => line.scenario !== "AVAILABLE")
                                : [];
                        // Mọi thành phẩm đã đủ nhưng chưa sẵn sàng: còn gói trà đóng theo yêu cầu chưa đóng xong.
                        const bundleWaitingMaterial =
                            state?.status === "done" && !ready && state.result.bundlesWaitingMaterial === true;
                        const waitingPacking =
                            state?.status === "done" && !ready && waitingLines.length === 0 && !bundleWaitingMaterial;
                        const expectedOverdue = isPastDate(expectedAt);

                        return (
                            <article
                                className="grid gap-3 rounded-2xl bg-white p-4 shadow-pos-panel"
                                key={order.id}
                            >
                                <div className="flex flex-wrap items-start gap-3">
                                    <div className="mr-auto grid gap-0.5">
                                        <h2 className="text-lg font-black text-[#172317]">{order.orderCode}</h2>
                                        <p className="text-sm font-semibold text-[#697684]">
                                            {order.customerName || "Khách lẻ"}
                                            {order.customerPhone ? ` · ${order.customerPhone}` : ""}
                                            {order.createdAt
                                                ? ` · Đặt ngày ${formatAvailabilityDate(order.createdAt)}`
                                                : ""}
                                        </p>
                                    </div>
                                    {state?.status === "checking" || !state ? (
                                        <StatusBadge shape="tag">Đang kiểm tra hàng...</StatusBadge>
                                    ) : ready ? (
                                        <StatusBadge shape="tag" tone="success">
                                            <span className="inline-flex items-center gap-1 align-middle">
                                                <PackageCheck aria-hidden="true" size={14} />
                                                Đủ hàng, có thể giao
                                            </span>
                                        </StatusBadge>
                                    ) : state.status === "error" ? (
                                        <StatusBadge shape="tag" tone="danger">
                                            {state.message}
                                        </StatusBadge>
                                    ) : (
                                        <StatusBadge shape="tag" tone="warning">
                                            <span className="inline-flex items-center gap-1 align-middle">
                                                <CalendarClock aria-hidden="true" size={14} />
                                                {waitingPacking
                                                    ? "Đủ hàng · chờ kho đóng gói trà theo yêu cầu"
                                                    : bundleWaitingMaterial && waitingLines.length === 0
                                                      ? "Trà đóng theo yêu cầu đang chờ nguyên liệu"
                                                      : !expectedAt
                                                      ? "Chưa đủ hàng · chưa có ngày dự kiến"
                                                      : expectedOverdue
                                                        ? `Chưa đủ hàng · đã quá ngày dự kiến ${formatAvailabilityDate(expectedAt)}`
                                                        : `Chưa đủ hàng · dự kiến ${formatAvailabilityDate(expectedAt)}`}
                                            </span>
                                        </StatusBadge>
                                    )}
                                </div>

                                <ul className="grid gap-1 text-sm font-semibold text-[#536078]">
                                    {(order.items ?? []).map((item) => (
                                        <li className="flex justify-between gap-3" key={item.id}>
                                            <span className="min-w-0 truncate">{getItemName(item)}</span>
                                            <span className="shrink-0 tabular-nums">× {formatQuantity(item.quantity)}</span>
                                        </li>
                                    ))}
                                </ul>

                                {waitingLines.length > 0 ? (
                                    <ul className="grid gap-1 rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs font-semibold text-amber-900">
                                        {waitingLines.map((line) => (
                                            <li key={line.productVariantId}>
                                                {line.itemName ?? "Mặt hàng"}: thiếu {formatQuantity(line.missingQuantity)} ·{" "}
                                                {getScenarioLabel(line.scenario)}
                                                {line.productionOrderCode
                                                    ? ` · Lệnh sản xuất ${line.productionOrderCode}`
                                                    : ""}
                                                {line.estimatedAvailableAt
                                                    ? ` · dự kiến ${formatAvailabilityDate(line.estimatedAvailableAt)}`
                                                    : ""}
                                            </li>
                                        ))}
                                    </ul>
                                ) : null}

                                <div className="flex flex-wrap items-end gap-x-6 gap-y-2 border-t border-[#e8eef0] pt-3">
                                    <dl className="mr-auto flex flex-wrap gap-x-6 gap-y-1 text-sm">
                                        <div>
                                            <dt className="text-xs font-bold text-[#697684]">Tổng tiền</dt>
                                            <dd className="font-black tabular-nums text-[#172317]">
                                                {formatCurrency(Number(order.finalAmount ?? 0))}
                                            </dd>
                                        </div>
                                        <div>
                                            <dt className="text-xs font-bold text-[#697684]">
                                                {remaining > 0 ? "Đã cọc" : "Đã thu"}
                                            </dt>
                                            <dd className="font-black tabular-nums text-[#172317]">
                                                {formatCurrency(Number(order.paidAmount ?? 0))}
                                            </dd>
                                        </div>
                                        <div>
                                            <dt className="text-xs font-bold text-[#697684]">Còn phải thu</dt>
                                            <dd
                                                className={`font-black tabular-nums ${
                                                    remaining > 0 ? "text-red-700" : "text-[#172317]"
                                                }`}
                                            >
                                                {formatCurrency(remaining)}
                                            </dd>
                                        </div>
                                    </dl>
                                    <Button
                                        disabled={state?.status === "checking"}
                                        onClick={() => {
                                            void checkOrder(order.id);
                                        }}
                                    >
                                        Kiểm tra hàng
                                    </Button>
                                    <Button
                                        disabled={!ready}
                                        onClick={() => openFulfill(order)}
                                        variant="primary"
                                    >
                                        Giao hàng
                                    </Button>
                                </div>
                            </article>
                        );
                    })
                    : null}
            </div>

            {fulfillOrder ? (
                <ModalShell
                    className="grid w-full max-w-[460px]"
                    closeOnBackdrop={false}
                    closeOnEscape={!fulfilling}
                    labelledBy="fulfill-backorder-title"
                    onClose={() => setFulfillOrder(null)}
                >
                        <header className="border-b border-[#e8eef0] px-5 py-4">
                            <h2 className="text-xl font-black text-[#172317]" id="fulfill-backorder-title">
                                Giao hàng đơn {fulfillOrder.orderCode}
                            </h2>
                            <p className="text-sm font-semibold text-[#697684]">
                                Hệ thống trừ tồn kho, hoàn tất đơn và in hóa đơn cho khách.
                            </p>
                        </header>

                        <div className="grid gap-3 px-5 py-4">
                            {fulfillRemaining > 0 ? (
                                <>
                                    <p className="text-sm font-semibold text-[#536078]">
                                        Khách đã cọc {formatCurrency(Number(fulfillOrder.paidAmount ?? 0))}. Còn phải thu{" "}
                                        <strong className="text-red-700">{formatCurrency(fulfillRemaining)}</strong>{" "}
                                        bằng tiền mặt, hoặc bấm <strong>Chuyển khoản</strong> để tạo QR đúng số còn lại.
                                    </p>
                                    <label className="grid gap-1 text-xs font-bold text-[#697684]">
                                        Tiền khách đưa
                                        <input
                                            className="h-11 rounded-lg border border-[#dce5e1] px-3 text-right text-lg font-black tabular-nums text-[#172317]"
                                            inputMode="numeric"
                                            onChange={(event) =>
                                                setCashReceived(parseCurrencyInput(event.target.value))
                                            }
                                            value={cashReceived > 0 ? cashReceived.toLocaleString("vi-VN") : ""}
                                        />
                                    </label>
                                    <p className="text-sm font-semibold text-[#536078]">
                                        Tiền thừa trả khách:{" "}
                                        <strong>{formatCurrency(Math.max(0, cashReceived - fulfillRemaining))}</strong>
                                    </p>
                                </>
                            ) : (
                                <p className="text-sm font-semibold text-[#536078]">
                                    Đơn đã thu đủ {formatCurrency(Number(fulfillOrder.finalAmount ?? 0))}. Xác nhận giao hàng cho khách.
                                </p>
                            )}

                            {fulfillError ? (
                                <p className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-sm font-semibold text-red-700" role="alert">
                                    {fulfillError}
                                </p>
                            ) : null}
                        </div>

                        <footer className="flex justify-end gap-3 border-t border-[#e8eef0] px-5 py-4">
                            <Button disabled={fulfilling} onClick={() => setFulfillOrder(null)}>
                                Đóng
                            </Button>
                            {fulfillRemaining > 0 ? (
                                <Button
                                    disabled={fulfilling}
                                    onClick={() => {
                                        void startRemainderTransfer();
                                    }}
                                >
                                    Chuyển khoản
                                </Button>
                            ) : null}
                            <Button
                                disabled={fulfilling || (fulfillRemaining > 0 && cashReceived < fulfillRemaining)}
                                onClick={() => {
                                    void confirmFulfill();
                                }}
                                variant="primary"
                            >
                                {fulfilling ? "Đang xử lý..." : "Xác nhận giao hàng"}
                            </Button>
                        </footer>
                </ModalShell>
            ) : null}

            {transfer ? (
                <BankTransferDialog
                    amount={transfer.payment.amountDue ?? getRemaining(transfer.order)}
                    error={transferError}
                    eventMessage={transfer.message}
                    loading={transferBusy}
                    onCancel={() => {
                        void cancelTransfer();
                    }}
                    onClose={() => {
                        setTransfer(null);
                        reload();
                    }}
                    onRefreshStatus={() => {
                        void refreshTransfer(transfer);
                    }}
                    payment={transfer.payment}
                    referenceCode={transfer.payment.paymentCode ?? transfer.order.orderCode}
                    status={transfer.status}
                />
            ) : null}

            <ReceiptDialog orderId={receiptOrderId} onClose={() => setReceiptOrderId(null)} />
        </div>
    );
}
