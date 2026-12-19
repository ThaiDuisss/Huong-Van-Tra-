import { useState } from "react";

import { Button } from "../../../components/ui/Button";
import { Field, NativeSelect, TextInput } from "../../../components/ui/Field";
import { ModalShell } from "../../../components/ui/Overlay";
import { formatCurrency, parseCurrencyInput } from "../../sales/services/money";
import { getErrorMessage } from "../services/quotation.format";
import type { Quotation, QuotationConvertInput, QuotationPaymentMethod } from "../types/quotation.types";

type PaymentChoice = "" | QuotationPaymentMethod;
type CollectMode = "FULL" | "DEPOSIT";

interface ConvertDialogProps {
    quotation: Quotation;
    onConfirm: (input: QuotationConvertInput) => Promise<void>;
    onClose: () => void;
}

function money(value: number) {
    return value > 0 ? value.toLocaleString("vi-VN") : "";
}

/** Khách đồng ý báo giá: chọn cách thu tiền rồi tạo đơn hàng theo giá chốt, miễn phí giao hàng. */
export function ConvertDialog({ quotation, onConfirm, onClose }: ConvertDialogProps) {
    const total = Number(quotation.totalAmount ?? 0);
    const hasShortage = quotation.items.some((item) => Number(item.shortQuantity) > 0);
    const [paymentMethod, setPaymentMethod] = useState<PaymentChoice>("");
    const [mode, setMode] = useState<CollectMode>("FULL");
    const [deposit, setDeposit] = useState(0);
    const [cashReceived, setCashReceived] = useState(0);
    const [submitting, setSubmitting] = useState(false);
    const [error, setError] = useState("");

    const amountToCollect = paymentMethod ? (mode === "DEPOSIT" ? deposit : total) : 0;

    function validate() {
        if (!paymentMethod) return "";
        if (mode === "DEPOSIT" && (deposit <= 0 || deposit > total)) {
            return "Tiền cọc phải lớn hơn 0 và không vượt tổng tiền.";
        }
        if (paymentMethod === "CASH" && cashReceived < amountToCollect) {
            return "Tiền khách đưa chưa đủ.";
        }
        return "";
    }

    async function submit() {
        const validationError = validate();
        if (validationError) {
            setError(validationError);
            return;
        }
        setSubmitting(true);
        setError("");
        try {
            await onConfirm({
                paymentMethod: paymentMethod || undefined,
                depositAmount: paymentMethod && mode === "DEPOSIT" ? deposit : undefined,
                paidAmount: paymentMethod === "CASH" ? cashReceived : undefined
            });
        } catch (submitError) {
            setError(getErrorMessage(submitError, "Không tạo được đơn hàng. Báo giá vẫn giữ nguyên, vui lòng thử lại."));
            setSubmitting(false);
        }
    }

    return (
        <ModalShell
            className="grid w-full max-w-[520px]"
            closeOnBackdrop={false}
            closeOnEscape={!submitting}
            labelledBy="quotation-convert-title"
            onClose={onClose}
        >
            <header className="border-b border-[#e8eef0] px-5 py-4">
                <h2 className="text-xl font-black text-[#172317]" id="quotation-convert-title">
                    Khách đồng ý báo giá {quotation.quotationCode}
                </h2>
                <p className="text-sm font-semibold text-[#697684]">
                    Tạo đơn giao hàng theo giá chốt, tổng {formatCurrency(total)}, miễn phí giao hàng.
                </p>
            </header>

            <div className="grid gap-3 px-5 py-4">
                <Field hint="Khách trả sau: đơn ở trạng thái chờ thanh toán, thu tiền sau bằng nút Thu tiền trong chi tiết đơn (Đơn hàng)." label="Thu tiền">
                    <NativeSelect
                        onChange={(event) => { setPaymentMethod(event.target.value as PaymentChoice); setError(""); }}
                        value={paymentMethod}
                    >
                        <option value="">Khách trả sau</option>
                        <option value="CASH">Tiền mặt</option>
                        <option value="BANK_TRANSFER">Chuyển khoản</option>
                    </NativeSelect>
                </Field>

                {paymentMethod ? (
                    <Field
                        as="div"
                        hint={hasShortage
                            ? "Báo giá có sản phẩm thiếu hàng nên được thu cọc trước."
                            : "Đơn đủ hàng phải thu đủ tiền (chỉ đơn chờ hàng mới được cọc)."}
                        label="Số tiền thu"
                    >
                        <div className="flex gap-4 text-sm font-semibold text-[#3d4b5c]">
                            <label className="flex items-center gap-2">
                                <input checked={mode === "FULL"} onChange={() => { setMode("FULL"); setError(""); }} type="radio" />
                                Thu đủ
                            </label>
                            <label className="flex items-center gap-2">
                                <input
                                    checked={mode === "DEPOSIT"}
                                    disabled={!hasShortage}
                                    onChange={() => { setMode("DEPOSIT"); setError(""); }}
                                    type="radio"
                                />
                                Đặt cọc
                            </label>
                        </div>
                    </Field>
                ) : null}

                {paymentMethod && mode === "DEPOSIT" ? (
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
                            Cần thu {formatCurrency(amountToCollect)} · Tiền thừa{" "}
                            <strong>{formatCurrency(Math.max(0, cashReceived - amountToCollect))}</strong>
                        </p>
                    </>
                ) : null}

                {error ? (
                    <p className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-sm font-semibold text-red-700" role="alert">
                        {error}
                    </p>
                ) : null}
            </div>

            <footer className="flex justify-end gap-3 border-t border-[#e8eef0] px-5 py-4">
                <Button disabled={submitting} onClick={onClose}>Đóng</Button>
                <Button disabled={submitting} onClick={() => void submit()} variant="primary">
                    {submitting ? "Đang tạo đơn..." : "Tạo đơn hàng"}
                </Button>
            </footer>
        </ModalShell>
    );
}
