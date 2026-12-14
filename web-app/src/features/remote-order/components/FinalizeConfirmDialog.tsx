import { AlertTriangle } from "lucide-react";
import { useState } from "react";

import { Button } from "../../../components/ui/Button";
import { ModalShell } from "../../../components/ui/Overlay";
import { formatCurrency } from "../../sales/services/money";
import { formatDate, getErrorMessage } from "../services/quotation.format";
import type { QuotationPricingPreview } from "../types/quotation.types";

interface FinalizeConfirmDialogProps {
    quotationCode: string;
    preview: QuotationPricingPreview;
    onConfirm: () => Promise<void>;
    onClose: () => void;
}

/** Xác nhận chốt giá: tổng tiền, các dòng đổi giá, cảnh báo dưới giá vốn (chỉ tên sản phẩm). */
export function FinalizeConfirmDialog({ quotationCode, preview, onConfirm, onClose }: FinalizeConfirmDialogProps) {
    const [submitting, setSubmitting] = useState(false);
    const [error, setError] = useState("");

    async function submit() {
        setSubmitting(true);
        setError("");
        try {
            await onConfirm();
        } catch (submitError) {
            setError(getErrorMessage(submitError, "Không chốt được giá. Vui lòng thử lại."));
            setSubmitting(false);
        }
    }

    return (
        <ModalShell
            className="grid w-full max-w-[560px]"
            closeOnBackdrop={false}
            closeOnEscape={!submitting}
            labelledBy="quotation-finalize-title"
            onClose={onClose}
        >
            <header className="border-b border-[#e8eef0] px-5 py-4">
                <h2 className="text-xl font-black text-[#172317]" id="quotation-finalize-title">
                    Chốt giá báo giá {quotationCode}
                </h2>
                <p className="text-sm font-semibold text-[#697684]">
                    Sau khi chốt, nhân viên có thể gửi báo giá cho khách. Muốn sửa lại phải mở lại báo giá.
                </p>
            </header>

            <div className="grid gap-4 px-5 py-4 text-sm">
                <dl className="grid grid-cols-3 gap-3">
                    <div>
                        <dt className="text-xs font-bold text-[#697684]">Tổng tiền</dt>
                        <dd className="text-lg font-black tabular-nums text-[#172317]">
                            {formatCurrency(preview.totalAmount)}
                        </dd>
                    </div>
                    <div>
                        <dt className="text-xs font-bold text-[#697684]">Giao dự kiến</dt>
                        <dd className="font-black text-[#172317]">{formatDate(preview.expectedDeliveryDate)}</dd>
                    </div>
                    <div>
                        <dt className="text-xs font-bold text-[#697684]">Hiệu lực đến</dt>
                        <dd className="font-black text-[#172317]">{formatDate(preview.validUntil)}</dd>
                    </div>
                </dl>

                {preview.changedLines.length > 0 ? (
                    <section className="grid gap-1">
                        <h3 className="text-xs font-bold text-[#697684]">Dòng đã sửa giá</h3>
                        <ul className="grid gap-1 rounded-lg border border-[#e8eef0] px-3 py-2 font-semibold text-[#536078]">
                            {preview.changedLines.map((line) => (
                                <li className="flex justify-between gap-3" key={line.productName}>
                                    <span className="min-w-0 truncate">{line.productName}</span>
                                    <span className="shrink-0 tabular-nums">
                                        {formatCurrency(line.productPrice)} → <strong>{formatCurrency(line.finalUnitPrice)}</strong>
                                    </span>
                                </li>
                            ))}
                        </ul>
                    </section>
                ) : (
                    <p className="font-semibold text-[#536078]">Tất cả dòng giữ nguyên giá sản phẩm.</p>
                )}

                {preview.belowCostProducts.length > 0 ? (
                    <div
                        className="flex gap-2 rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 font-semibold text-amber-900"
                        role="alert"
                    >
                        <AlertTriangle aria-hidden="true" className="mt-0.5 shrink-0" size={16} />
                        <p>
                            Giá chốt thấp hơn giá vốn: {preview.belowCostProducts.join(", ")}. Vẫn có thể chốt nếu đây là
                            quyết định kinh doanh.
                        </p>
                    </div>
                ) : null}

                {error ? (
                    <p className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 font-semibold text-red-700" role="alert">
                        {error}
                    </p>
                ) : null}
            </div>

            <footer className="flex justify-end gap-3 border-t border-[#e8eef0] px-5 py-4">
                <Button disabled={submitting} onClick={onClose}>Quay lại sửa</Button>
                <Button disabled={submitting} onClick={() => void submit()} variant="primary">
                    {submitting ? "Đang chốt..." : "Xác nhận chốt giá"}
                </Button>
            </footer>
        </ModalShell>
    );
}
