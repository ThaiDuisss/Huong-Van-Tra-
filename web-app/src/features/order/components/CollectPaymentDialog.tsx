import { useState } from "react";

import { Button } from "../../../components/ui/Button";
import { Field, NativeSelect, TextInput } from "../../../components/ui/Field";
import { ModalShell } from "../../../components/ui/Overlay";
import { formatCurrency, parseCurrencyInput } from "../../sales/services/money";
import type {
    CollectOrderPaymentRequest,
    OrderDetailResponse,
    OrderPaymentSessionResponse
} from "../types/order.types";
import { getOrderCode } from "../utils/order-formatters";

type PaymentChoice = CollectOrderPaymentRequest["paymentMethod"];
type CollectMode = "FULL" | "DEPOSIT";

interface CollectPaymentDialogProps {
    order: OrderDetailResponse;
    /** Trả về đơn sau khi thu; lỗi ném ra được hiển thị trong hộp thoại. */
    onConfirm: (input: CollectOrderPaymentRequest) => Promise<OrderDetailResponse>;
    onClose: () => void;
}

function money(value: number) {
    return value > 0 ? value.toLocaleString("vi-VN") : "";
}

function errorText(error: unknown) {
    if (error instanceof Error && error.message) return error.message;
    return "Không thu được tiền. Đơn vẫn giữ nguyên, vui lòng thử lại.";
}

/** Thu tiền sau cho đơn giao hàng tạo ở trạng thái chờ thanh toán (vd. khách đồng ý báo giá nhưng trả sau). */
export function CollectPaymentDialog({ order, onConfirm, onClose }: CollectPaymentDialogProps) {
    const total = Number(order.finalAmount ?? 0);
    const [paymentMethod, setPaymentMethod] = useState<PaymentChoice>("CASH");
    const [mode, setMode] = useState<CollectMode>("FULL");
    const [deposit, setDeposit] = useState(0);
    const [cashReceived, setCashReceived] = useState(0);
    const [submitting, setSubmitting] = useState(false);
    const [error, setError] = useState("");
    const [transfer, setTransfer] = useState<OrderPaymentSessionResponse | null>(null);

    const amountToCollect = mode === "DEPOSIT" ? deposit : total;

    function validate() {
        if (mode === "DEPOSIT" && (deposit <= 0 || deposit >= total)) {
            return "Tiền cọc phải lớn hơn 0 và nhỏ hơn tổng tiền.";
        }
        if (paymentMethod === "CASH" && cashReceived < amountToCollect) {
            return "Tiền khách đưa chưa đủ.";
        }
        return "";
    }

    async function submit() {
        const validationError = validate();
        setError(validationError);
        if (validationError) return;
        setSubmitting(true);
        try {
            const updated = await onConfirm({
                paymentMethod,
                depositAmount: mode === "DEPOSIT" ? deposit : undefined,
                paidAmount: paymentMethod === "CASH" ? cashReceived : undefined
            });
            if (paymentMethod === "BANK_TRANSFER" && updated.payment) {
                // Chuyển khoản: giữ hộp thoại để đưa thông tin chuyển khoản cho khách.
                setTransfer(updated.payment);
            } else {
                onClose();
            }
        } catch (submitError) {
            setError(errorText(submitError));
        } finally {
            setSubmitting(false);
        }
    }

    return (
        <ModalShell
            className="grid w-full max-w-[520px]"
            closeOnBackdrop={false}
            closeOnEscape={!submitting}
            labelledBy="order-collect-payment-title"
            onClose={onClose}
        >
            <header className="border-b border-[#e8eef0] px-5 py-4">
                <h2 className="text-xl font-black text-[#172317]" id="order-collect-payment-title">
                    Thu tiền đơn {getOrderCode(order)}
                </h2>
                <p className="text-sm font-semibold text-[#697684]">Tổng tiền đơn {formatCurrency(total)}.</p>
            </header>

            {transfer ? (
                <div className="grid gap-2 px-5 py-4 text-sm font-semibold text-[#3d4b5c]">
                    <p>Gửi thông tin này cho khách. Đơn tự chuyển sang đã thanh toán khi tiền về.</p>
                    {transfer.qrUrl ? (
                        <img alt="Mã QR chuyển khoản" className="mx-auto h-56 w-56" src={transfer.qrUrl} />
                    ) : null}
                    <p>Số tiền: <strong>{formatCurrency(Number(transfer.amountRequired ?? amountToCollect))}</strong></p>
                    {transfer.bankAccountNumber ? (
                        <p>Tài khoản: <strong>{transfer.bankAccountNumber}</strong> {transfer.bankCode ?? ""} {transfer.bankAccountName ?? ""}</p>
                    ) : null}
                    <p>Nội dung chuyển khoản: <strong>{transfer.transferContent ?? transfer.paymentCode ?? "-"}</strong></p>
                </div>
            ) : (
                <div className="grid gap-3 px-5 py-4">
                    <Field label="Thu tiền">
                        <NativeSelect
                            onChange={(event) => { setPaymentMethod(event.target.value as PaymentChoice); setError(""); }}
                            value={paymentMethod}
                        >
                            <option value="CASH">Tiền mặt</option>
                            <option value="BANK_TRANSFER">Chuyển khoản</option>
                        </NativeSelect>
                    </Field>

                    <Field as="div" hint="Chỉ đơn có sản phẩm thiếu hàng (đơn chờ hàng) mới được đặt cọc." label="Số tiền thu">
                        <div className="flex gap-4 text-sm font-semibold text-[#3d4b5c]">
                            <label className="flex items-center gap-2">
                                <input checked={mode === "FULL"} onChange={() => { setMode("FULL"); setError(""); }} type="radio" />
                                Thu đủ
                            </label>
                            <label className="flex items-center gap-2">
                                <input checked={mode === "DEPOSIT"} onChange={() => { setMode("DEPOSIT"); setError(""); }} type="radio" />
                                Đặt cọc
                            </label>
                        </div>
                    </Field>

                    {mode === "DEPOSIT" ? (
                        <Field label="Tiền cọc" required>
                            <TextInput
                                className="text-right tabular-nums"
                                inputMode="numeric"
                                onChange={(event) => { setDeposit(parseCurrencyInput(event.target.value)); setError(""); }}
                                value={money(deposit)}
                            />
                        </Field>
                    ) : null}

                    {paymentMethod === "CASH" ? (
                        <>
                            <Field label="Tiền khách đưa" required>
                                <TextInput
                                    className="text-right tabular-nums"
                                    inputMode="numeric"
                                    onChange={(event) => { setCashReceived(parseCurrencyInput(event.target.value)); setError(""); }}
                                    value={money(cashReceived)}
                                />
                            </Field>
                            <p className="text-sm font-semibold text-[#536078]">
                                Cần thu <strong>{formatCurrency(amountToCollect)}</strong>
                            </p>
                        </>
                    ) : null}

                    {error ? (
                        <p className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-sm font-semibold text-red-700" role="alert">
                            {error}
                        </p>
                    ) : null}
                </div>
            )}

            <footer className="flex justify-end gap-3 border-t border-[#e8eef0] px-5 py-4">
                <Button disabled={submitting} onClick={onClose}>Đóng</Button>
                {transfer ? null : (
                    <Button disabled={submitting} onClick={() => void submit()} variant="primary">
                        {submitting ? "Đang thu tiền..." : "Thu tiền"}
                    </Button>
                )}
            </footer>
        </ModalShell>
    );
}
