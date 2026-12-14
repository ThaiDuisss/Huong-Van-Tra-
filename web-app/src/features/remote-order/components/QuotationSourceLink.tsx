import { FileText } from "lucide-react";
import { useEffect, useState } from "react";
import { generatePath, Link } from "react-router-dom";

import { routePaths } from "../../../routes/path";
import { quotationApi } from "../services/quotation.api";

/** Trên chi tiết đơn hàng: link về báo giá gốc nếu đơn được tạo từ Đặt hàng từ xa. Chỉ gọi API cho đơn giao hàng. */
export function QuotationSourceLink({ orderId, orderType }: { orderId?: string | null; orderType?: string | null }) {
    const [source, setSource] = useState<{ orderId: string; id: string; code: string } | null>(null);
    const shouldLookup = Boolean(orderId) && (orderType ?? "").toUpperCase() === "ONLINE";

    useEffect(() => {
        if (!shouldLookup || !orderId) return;
        let cancelled = false;
        quotationApi
            .getByOrderId(orderId)
            .then((quotation) => {
                if (!cancelled) setSource({ orderId, id: quotation.id, code: quotation.quotationCode });
            })
            .catch(() => {
                // Đơn không tạo từ báo giá (404) hoặc lỗi mạng: không hiện link.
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
