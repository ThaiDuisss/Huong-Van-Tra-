import { Printer } from "lucide-react";
import { useEffect, useState } from "react";
import { useParams } from "react-router-dom";

import { Button } from "../../../components/ui/Button";
import { formatCurrency } from "../../sales/services/money";
import { quotationApi } from "../services/quotation.api";
import { formatDate, formatQuantity, getErrorMessage, itemDisplayName } from "../services/quotation.format";
import type { Quotation } from "../types/quotation.types";

/**
 * Bản in / lưu PDF báo giá gửi khách: chỉ thông tin khách cần (giá chốt, tổng, ngày giao, hạn hiệu lực).
 * Không có giá sản phẩm gốc, không có giá vốn. Lưu PDF bằng "In → Lưu dưới dạng PDF" của trình duyệt.
 */
export function QuotationPrintPage() {
    const { quotationId = "" } = useParams();
    const [quotation, setQuotation] = useState<Quotation | null>(null);
    const [error, setError] = useState("");

    useEffect(() => {
        let cancelled = false;
        quotationApi
            .getById(quotationId)
            .then((result) => {
                if (cancelled) return;
                if (result.status === "DRAFT") {
                    setError("Báo giá chưa được chốt giá nên chưa in được.");
                    return;
                }
                setQuotation(result);
                document.title = `Bao gia ${result.quotationCode}`;
            })
            .catch((loadError: unknown) => {
                if (!cancelled) setError(getErrorMessage(loadError, "Không tải được báo giá."));
            });
        return () => {
            cancelled = true;
        };
    }, [quotationId]);

    if (error) {
        return <p className="p-8 text-center text-sm font-semibold text-red-700" role="alert">{error}</p>;
    }

    if (!quotation) {
        return <p className="p-8 text-center text-sm font-semibold text-[#697684]">Đang tải báo giá...</p>;
    }

    return (
        <div className="min-h-screen bg-neutral-100 py-6 print:bg-white print:py-0">
            <div className="mx-auto mb-4 flex max-w-[794px] justify-end print:hidden">
                <Button onClick={() => window.print()} variant="primary">
                    <Printer aria-hidden="true" size={16} />
                    In / Lưu PDF
                </Button>
            </div>

            <article className="mx-auto grid max-w-[794px] gap-6 bg-white p-10 text-sm text-[#172317] shadow print:max-w-none print:p-0 print:shadow-none">
                <header className="flex items-start justify-between gap-6 border-b-2 border-[#07883a] pb-4">
                    <div>
                        <p className="text-xl font-black text-[#07883a]">Hương Vân Trà</p>
                        <p className="font-semibold text-[#536078]">Trà và quà tặng</p>
                    </div>
                    <div className="text-right">
                        <h1 className="text-2xl font-black uppercase">Báo giá</h1>
                        <p className="font-bold">Số: {quotation.quotationCode}</p>
                        <p className="font-semibold text-[#536078]">Ngày: {formatDate(quotation.pricedAt ?? quotation.createdAt)}</p>
                    </div>
                </header>

                <section className="grid grid-cols-2 gap-6">
                    <div className="grid gap-1">
                        <h2 className="text-xs font-black uppercase text-[#697684]">Khách hàng</h2>
                        <p className="font-bold">{quotation.customerName}</p>
                        {quotation.customerPhone ? <p>{quotation.customerPhone}</p> : null}
                    </div>
                    <div className="grid gap-1">
                        <h2 className="text-xs font-black uppercase text-[#697684]">Giao hàng</h2>
                        <p className="font-bold">{quotation.recipientName} · {quotation.recipientPhone}</p>
                        <p className="whitespace-pre-line">{quotation.shippingAddress}</p>
                    </div>
                </section>

                <table className="w-full border-collapse">
                    <thead>
                        <tr className="border-y border-[#172317] text-left text-xs font-black uppercase">
                            <th className="py-2 pr-2">STT</th>
                            <th className="py-2 pr-2">Sản phẩm</th>
                            <th className="py-2 pr-2 text-right">Số lượng</th>
                            <th className="py-2 pr-2 text-right">Đơn giá</th>
                            <th className="py-2 text-right">Thành tiền</th>
                        </tr>
                    </thead>
                    <tbody>
                        {quotation.items.map((item, index) => (
                            <tr className="border-b border-[#dfe6ee]" key={item.id}>
                                <td className="py-2 pr-2">{index + 1}</td>
                                <td className="py-2 pr-2">
                                    <p className="font-bold">{itemDisplayName(item)}</p>
                                    {item.sku ? <p className="text-xs text-[#697684]">{item.sku}</p> : null}
                                </td>
                                <td className="py-2 pr-2 text-right tabular-nums">{formatQuantity(item.quantity)}</td>
                                <td className="py-2 pr-2 text-right tabular-nums">{formatCurrency(Number(item.finalUnitPrice))}</td>
                                <td className="py-2 text-right font-bold tabular-nums">{formatCurrency(Number(item.lineAmount))}</td>
                            </tr>
                        ))}
                    </tbody>
                    <tfoot>
                        <tr>
                            <td className="py-2 text-right font-semibold" colSpan={4}>Phí giao hàng</td>
                            <td className="py-2 text-right font-bold">Miễn phí</td>
                        </tr>
                        <tr className="border-t border-[#172317]">
                            <td className="py-2 text-right text-base font-black" colSpan={4}>Tổng cộng</td>
                            <td className="py-2 text-right text-base font-black tabular-nums">
                                {formatCurrency(Number(quotation.totalAmount))}
                            </td>
                        </tr>
                    </tfoot>
                </table>

                <section className="grid gap-1">
                    <p><strong>Ngày giao dự kiến:</strong> {formatDate(quotation.expectedDeliveryDate)}</p>
                    <p><strong>Báo giá có hiệu lực đến:</strong> {formatDate(quotation.validUntil)}</p>
                    {quotation.note ? <p className="whitespace-pre-line"><strong>Ghi chú:</strong> {quotation.note}</p> : null}
                    <p className="mt-2 text-xs text-[#536078]">
                        Cửa hàng miễn phí giao hàng cho đơn này. Quý khách vui lòng xác nhận trước ngày hết hiệu lực để cửa hàng chuẩn bị hàng.
                    </p>
                </section>
            </article>
        </div>
    );
}
