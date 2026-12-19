import { FileText } from "lucide-react";
import { useEffect, useState } from "react";
import { generatePath, Link } from "react-router-dom";

import { routePaths } from "../../../routes/path";
import { quotationApi } from "../services/quotation.api";
import { isNotFound } from "../services/quotation.format";

type QuotationSource = { id: string; code: string } | null;

/**
 * Báo giá gốc theo mã đơn, dùng chung giữa các lần mở chi tiết (và hai lần chạy effect của StrictMode khi dev).
 * Đơn không tạo từ báo giá (404) được nhớ là null; lỗi mạng thì bỏ khỏi bộ nhớ để lần sau hỏi lại.
 */
const sourceByOrderId = new Map<string, Promise<QuotationSource>>();

function loadQuotationSource(orderId: string) {
    let pending = sourceByOrderId.get(orderId);
    if (!pending) {
        pending = quotationApi
            .getByOrderId(orderId)
            .then((quotation): QuotationSource => ({ id: quotation.id, code: quotation.quotationCode }))
            .catch((error: unknown) => {
                if (!isNotFound(error)) sourceByOrderId.delete(orderId);
                return null;
            });
        sourceByOrderId.set(orderId, pending);
    }
    return pending;
}

/** Trên chi tiết đơn hàng: link về báo giá gốc nếu đơn được tạo từ Đặt hàng từ xa. Chỉ gọi API cho đơn giao hàng. */
export function QuotationSourceLink({ orderId, orderType }: { orderId?: string | null; orderType?: string | null }) {
    const [source, setSource] = useState<{ orderId: string; id: string; code: string } | null>(null);
    const shouldLookup = Boolean(orderId) && (orderType ?? "").toUpperCase() === "ONLINE";

    useEffect(() => {
        if (!shouldLookup || !orderId) return;
        let cancelled = false;
        void loadQuotationSource(orderId).then((found) => {
            // Đơn không tạo từ báo giá hoặc lỗi mạng: không hiện link.
            if (!cancelled && found) setSource({ orderId, ...found });
        });
        return () => {
            cancelled = true;
        };
    }, [orderId, shouldLookup]);

    if (!shouldLookup || !source || source.orderId !== orderId) return null;

    return (
        <Link
            className="inline-flex items-center gap-1 text-sm font-bold text-[#07883a] hover:underline"
            to={generatePath(routePaths.remoteOrderDetail, { quotationId: source.id })}
        >
            <FileText aria-hidden="true" size={14} />
            Tạo từ báo giá {source.code}
        </Link>
    );
}
