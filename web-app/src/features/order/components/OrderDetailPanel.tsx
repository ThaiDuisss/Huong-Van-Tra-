import { Banknote, PackageCheck, RotateCcw, X } from "lucide-react";
import { useState, type ReactNode } from "react";

import { Button, IconButton } from "../../../components/ui/Button";
import { CollectPaymentDialog } from "./CollectPaymentDialog";
import type {
    CollectOrderPaymentRequest,
    OrderDetailResponse,
    OrderItemResponse,
    OrderSummaryResponse
} from "../types/order.types";
import {
    formatCurrency,
    formatDateTime,
    formatQuantity,
    getCustomerName,
    getHistoryTargetStatus,
    getOrderCode,
    getOrderStatusText,
    getOrderTypeText,
    getPaymentStatusText,
    getStaffName
} from "../utils/order-formatters";
import { OrderStatusBadge } from "./OrderStatusBadge";
import { PaymentStatusBadge } from "./PaymentStatusBadge";
import { QuotationSourceLink } from "../../remote-order/components/QuotationSourceLink";

interface OrderDetailPanelProps {
    order: OrderDetailResponse | null;
    summary?: OrderSummaryResponse | null;
    loading?: boolean;
    error?: string | null;
    onCreateReturn?: (orderId: string) => void;
    /** Có thì hiện nút hoàn tất cho đơn giao hàng đã thanh toán, đã giữ hàng. Lỗi ném ra được hiển thị trong panel. */
    onCompleteDelivery?: (orderId: string) => Promise<void>;
    /** Có thì hiện nút thu tiền cho đơn giao hàng đang chờ thanh toán mà chưa có phiên thanh toán (khách trả sau). */
    onCollectPayment?: (orderId: string, input: CollectOrderPaymentRequest) => Promise<OrderDetailResponse>;
    onClose?: () => void;
}

/**
 * Đơn giao hàng (không phải bán tại quầy) đã thanh toán và đã giữ hàng: chờ giao, chỉ hoàn tất bằng tay.
 * Đơn chờ hàng hoàn tất ở màn Đơn đang đợi hàng nên không vào đây (kho của đơn đó chưa ở RESERVED).
 */
function canCompleteDelivery(order: OrderDetailResponse | null) {
    return Boolean(order)
        && (order?.orderType ?? "").toUpperCase() !== "POS"
        && order?.status === "PAYMENT_CONFIRMED"
        && order?.paymentStatus === "PAID"
        && order?.inventoryProcessingStatus === "RESERVED";
}

/** Đơn giao hàng tạo với "khách trả sau": chờ thanh toán, chưa có phiên chuyển khoản nào đang chờ. */
function canCollectPayment(order: OrderDetailResponse | null) {
    return Boolean(order)
        && (order?.orderType ?? "").toUpperCase() !== "POS"
        && order?.status === "PENDING_PAYMENT"
        && order?.paymentStatus === "WAITING_PAYMENT"
        && !order?.paymentCode;
}

function toItemNumber(value?: number | string | null) {
    if (value === null || value === undefined || value === "") {
        return null;
    }

    const numericValue = typeof value === "number" ? value : Number(value);

    return Number.isFinite(numericValue) ? numericValue : null;
}

function getItemUnitPrice(item: OrderItemResponse) {
    return item.actualUnitPrice ?? item.originalUnitPrice ?? null;
}

function getItemLineTotal(item: OrderItemResponse) {
    if (item.lineTotal !== null && item.lineTotal !== undefined) {
        return item.lineTotal;
    }

    const quantity = toItemNumber(item.quantity);
    const unitPrice = toItemNumber(getItemUnitPrice(item));

    if (quantity === null || unitPrice === null) {
        return null;
    }

    return quantity * unitPrice;
}

function getItemQuantityText(item: OrderItemResponse) {
    return `x${formatQuantity(item.quantity)}`;
}

function hasValue(value?: ReactNode) {
    if (value === null || value === undefined) {
        return false;
    }

    const textValue = String(value).trim();

    return textValue !== "" && textValue !== "--";
}

export function OrderDetailPanel({
    order,
    summary,
    loading = false,
    error,
    onCreateReturn,
    onCompleteDelivery,
    onCollectPayment,
    onClose
}: OrderDetailPanelProps) {
    const displayOrder = order ?? summary;
    const [confirmingComplete, setConfirmingComplete] = useState(false);
    const [completing, setCompleting] = useState(false);
    const [completeError, setCompleteError] = useState("");
    const showComplete = Boolean(onCompleteDelivery) && canCompleteDelivery(order);
    const showCollect = Boolean(onCollectPayment) && canCollectPayment(order);
    const [collecting, setCollecting] = useState(false);

    async function completeDelivery() {
        if (!order?.id || !onCompleteDelivery) return;
        setCompleting(true);
        setCompleteError("");
        try {
            await onCompleteDelivery(order.id);
            setConfirmingComplete(false);
        } catch (error) {
            setCompleteError(error instanceof Error && error.message ? error.message : "Không hoàn tất được đơn hàng.");
        } finally {
            setCompleting(false);
        }
    }
    const customerPhone = displayOrder?.customerPhone;
    const staffName = displayOrder ? getStaffName(displayOrder) : "--";

    return (
        <aside
            className="min-w-0"
            aria-label="Chi tiết đơn hàng"
        >
            <div className="flex flex-wrap items-center justify-between gap-3 border-b border-[#edf0f4] px-4 py-3 sm:px-6 sm:py-4">
                <h2 className="m-0 text-xl font-black text-[#172317]">
                    Chi tiết đơn hàng
                </h2>
                <div className="flex flex-wrap items-center gap-2">
                    {showCollect ? (
                        <Button onClick={() => setCollecting(true)} size="sm" variant="primary">
                            <Banknote size={16} aria-hidden="true" />
                            Thu tiền
                        </Button>
                    ) : null}
                    {showComplete && !confirmingComplete ? (
                        <Button onClick={() => setConfirmingComplete(true)} size="sm" variant="primary">
                            <PackageCheck size={16} aria-hidden="true" />
                            Đã giao, hoàn tất đơn
                        </Button>
                    ) : null}
                    {showComplete && confirmingComplete ? (
                        <>
                            <Button disabled={completing} onClick={() => setConfirmingComplete(false)} size="sm">
                                Không
                            </Button>
                            <Button disabled={completing} onClick={() => void completeDelivery()} size="sm" variant="primary">
                                {completing ? "Đang hoàn tất..." : "Xác nhận đã giao"}
                            </Button>
                        </>
                    ) : null}
                    {displayOrder?.id && onCreateReturn ? (
                        <Button onClick={() => onCreateReturn(displayOrder.id)} size="sm">
                            <RotateCcw size={16} aria-hidden="true" />
                            Tạo phiếu hoàn
                        </Button>
                    ) : null}
                    {onClose ? (
                        <IconButton aria-label="Đóng chi tiết đơn hàng" onClick={onClose}>
                            <X size={18} aria-hidden="true" />
                        </IconButton>
                    ) : null}
                </div>
            </div>

            {showComplete && confirmingComplete ? (
                <p className="mx-7 mt-4 rounded-lg border border-[#e8eef0] bg-[#f6f8fa] px-3 py-2 text-sm font-semibold text-[#536078]">
                    Xác nhận khách đã nhận hàng: đơn chuyển sang Hoàn thành và trừ hẳn hàng đang giữ.
                </p>
            ) : null}

            {collecting && order?.id && onCollectPayment ? (
                <CollectPaymentDialog
                    onClose={() => setCollecting(false)}
                    onConfirm={(input) => onCollectPayment(order.id, input)}
                    order={order}
                />
            ) : null}

            {completeError ? (
                <p className="mx-7 mt-4 rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-sm font-semibold text-red-700" role="alert">
                    {completeError}
                </p>
            ) : null}

            {!displayOrder && !loading && !error ? (
                <PanelMessage
                    title="Chưa chọn đơn hàng"
                    description="Thông tin chi tiết sẽ hiển thị tại đây."
                />
            ) : null}

            {loading ? (
                <PanelMessage
                    title="Đang tải chi tiết"
                    description="Vui lòng chờ trong giây lát."
                />
            ) : null}

            {error ? (
                <PanelMessage title="Không tải được chi tiết" description={error} />
            ) : null}

            {displayOrder && !loading && !error ? (
                <div className="grid grid-cols-1 lg:grid-cols-[minmax(0,2fr)_minmax(0,1fr)]">
                    <section className="col-span-full border-b border-[#edf0f4] px-4 py-3 sm:px-6 sm:py-4">
                        <h3 className="mb-3 mt-0 text-base font-black text-[#172317]">
                            Thông tin đơn
                        </h3>
                        <div className="grid grid-cols-1 gap-x-6 gap-y-2.5 sm:grid-cols-2 lg:grid-cols-3">
                            <InfoRow label="Mã đơn hàng" value={getOrderCode(displayOrder)} />
                            <InfoRow
                                label="Trạng thái đơn"
                                value={
                                    <OrderStatusBadge
                                        status={displayOrder.status}
                                        label={getOrderStatusText(displayOrder)}
                                    />
                                }
                            />
                            <InfoRow
                                label="Khách hàng"
                                value={getCustomerName(displayOrder)}
                            />
                            <InfoRow
                                label="Thanh toán"
                                value={
                                    <PaymentStatusBadge
                                        status={displayOrder.paymentStatus}
                                        label={getPaymentStatusText(displayOrder)}
                                    />
                                }
                            />
                            <InfoRow
                                label="Giá trị"
                                value={formatCurrency(displayOrder.finalAmount)}
                            />
                            <InfoRow
                                label="Ngày đặt"
                                value={formatDateTime(displayOrder.createdAt)}
                            />
                            <InfoRow
                                label="Nghiệp vụ"
                                value={getOrderTypeText(displayOrder)}
                            />
                            <QuotationSourceLink
                                orderId={displayOrder.id}
                                orderType={displayOrder.orderType}
                            />
                            {hasValue(customerPhone) ? (
                                <InfoRow label="SĐT" value={customerPhone} />
                            ) : null}
                            {hasValue(staffName) ? (
                                <InfoRow label="Nhân viên" value={staffName} />
                            ) : null}
                        </div>
                    </section>

                    {hasValue(order?.recipientName) || hasValue(order?.recipientPhone) || hasValue(order?.shippingAddress) ? (
                        <section className="col-span-full border-b border-[#edf0f4] px-4 py-3 sm:px-6 sm:py-4">
                            <h3 className="mb-3 mt-0 text-base font-black text-[#172317]">
                                Giao hàng
                            </h3>
                            <div className="grid grid-cols-1 gap-x-6 gap-y-2.5 sm:grid-cols-2 xl:grid-cols-[1fr_1fr_1.5fr]">
                                <InfoRow label="Người nhận" value={order?.recipientName} />
                                <InfoRow label="SĐT người nhận" value={order?.recipientPhone} />
                                <div className="flex min-w-0 justify-between gap-3 text-sm text-[#172317] sm:col-span-2 xl:col-span-1">
                                    <span className="shrink-0 font-bold text-[#536078]">Địa chỉ giao</span>
                                    <strong className="whitespace-pre-line wrap-anywhere text-right font-black">{order?.shippingAddress || "--"}</strong>
                                </div>
                            </div>
                        </section>
                    ) : null}

                    <section className="min-w-0 border-b border-[#edf0f4] px-4 py-3 sm:px-6 sm:py-4 lg:border-b-0 lg:border-r">
                        <h3 className="mb-3 mt-0 text-base font-black text-[#172317]">
                            Sản phẩm
                        </h3>
                        {order?.items?.length ? (
                            <ul className="m-0 grid gap-3 p-0 xl:grid-cols-2">
                                {order.items.map((item, index) => {
                                    const unitPrice = getItemUnitPrice(item);
                                    const lineTotal = getItemLineTotal(item);
                                    const itemMeta = [
                                        item.skuSnapshot,
                                        item.variantNameSnapshot,
                                        `Đơn giá: ${formatCurrency(unitPrice)}`
                                    ].filter(Boolean);

                                    return (
                                        <li
                                            className="grid list-none grid-cols-[minmax(0,1fr)_auto] gap-4 rounded-lg border border-[#edf0f4] bg-[#f8faf9] px-4 py-3 text-sm text-[#172317]"
                                            key={item.id ?? `${item.productVariantId}-${index}`}
                                        >
                                            <div className="min-w-0">
                                                <div className="wrap-anywhere font-black">
                                                    {item.productNameSnapshot || "--"}
                                                </div>
                                                <div className="mt-1 wrap-anywhere font-bold text-[#536078]">
                                                    {itemMeta.join(" · ")}
                                                </div>
                                                {item.itemType === "CUSTOM_BUNDLE" && item.bundleBoms?.length ? (
                                                    <div className="mt-2 grid gap-1 text-xs text-[#536078]">
                                                        {item.bundleBoms.map((bom, bomIndex) => (
                                                            <div key={bom.id ?? `${bom.bomName}-${bomIndex}`}>
                                                                <strong className="text-[#172317]">{bom.bomName}</strong>
                                                                {bom.components?.map((component, componentIndex) => (
                                                                    <div className="ml-3" key={component.ingredientId ?? `${component.ingredientName}-${componentIndex}`}>
                                                                        • {component.ingredientName}: {formatQuantity(component.quantity)} {component.unit ?? ""}
                                                                    </div>
                                                                ))}
                                                                {bom.note ? <div className="ml-3">Ghi chú: {bom.note}</div> : null}
                                                            </div>
                                                        ))}
                                                    </div>
                                                ) : item.itemType === "CUSTOM_BUNDLE" && item.components?.length ? (
                                                    <div className="mt-2 grid gap-1 text-xs text-[#536078]">
                                                        {item.components.map((component, componentIndex) => (
                                                            <div key={component.ingredientId ?? `${component.ingredientName}-${componentIndex}`}>
                                                                • {component.ingredientName}: {formatQuantity(component.quantity)} {component.unit ?? ""}
                                                            </div>
                                                        ))}
                                                    </div>
                                                ) : null}
                                            </div>
                                            <div className="shrink-0 self-start text-right">
                                                <strong className="block whitespace-nowrap font-black text-[#172317]">
                                                    {formatCurrency(lineTotal)}
                                                </strong>
                                                <span className="mt-1.5 inline-flex rounded-md bg-[#e9f8ed] px-2.5 py-1 text-xs font-black text-[#07883a]">
                                                    SL: {getItemQuantityText(item)}
                                                </span>
                                            </div>
                                        </li>
                                    );
                                })}
                            </ul>
                        ) : (
                            <p className="m-0 text-sm font-bold text-[#536078]">
                                Chưa có dữ liệu sản phẩm
                            </p>
                        )}
                    </section>

                    <section className="px-4 py-3 sm:px-6 sm:py-4">
                        <h3 className="mb-3 mt-0 text-base font-black text-[#172317]">
                            Lịch sử trạng thái
                        </h3>
                        {order?.statusHistories?.length ? (
                            <ol className="m-0 grid gap-4 p-0">
                                {order.statusHistories.map((history, index) => (
                                    <li
                                        className="grid list-none gap-1.5 border-l-2 border-[#07883a] pl-4 text-sm"
                                        key={history.id ?? index}
                                    >
                                        <strong className="text-[#172317]">
                                            {getHistoryTargetStatus(history)}
                                        </strong>
                                        {history.note ? (
                                            <span className="font-bold text-[#536078]">
                                                {history.note}
                                            </span>
                                        ) : null}
                                        <span className="font-bold text-[#7b8796]">
                                            {formatDateTime(history.createdAt)}
                                        </span>
                                    </li>
                                ))}
                            </ol>
                        ) : (
                            <p className="m-0 text-sm font-bold text-[#536078]">
                                Chưa có lịch sử trạng thái
                            </p>
                        )}
                    </section>
                </div>
            ) : null}
        </aside>
    );
}

function InfoRow({
    label,
    value
}: {
    label: string;
    value: ReactNode;
}) {
    return (
        <div className="flex items-center justify-between gap-5 text-sm text-[#172317]">
            <span className="font-bold text-[#536078]">{label}</span>
            <strong className="min-w-0 overflow-hidden text-ellipsis whitespace-nowrap text-right font-black">
                {value || "--"}
            </strong>
        </div>
    );
}

function PanelMessage({
    title,
    description
}: {
    title: string;
    description: string;
}) {
    return (
        <div className="grid gap-2.5 px-7 py-8 text-base">
            <strong className="text-[#172317]">{title}</strong>
            <span className="font-semibold text-[#536078]">{description}</span>
        </div>
    );
}
