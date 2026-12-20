import { useNavigate } from "react-router-dom";

import { Button } from "../../../components/ui/Button";
import { routePaths } from "../../../routes/path";
import type { ShelfStockCheck } from "../types/shelfReplenishment.types";

function formatStockCheckQuantity(value: number) {
    return value.toLocaleString("vi-VN", { maximumFractionDigits: 2 });
}

export function ShelfStockShortages({ stockShortages }: { stockShortages: ShelfStockCheck[] }) {
    const navigate = useNavigate();

    function goCreateProductionOrder(check: ShelfStockCheck) {
        const params = new URLSearchParams({
            productVariantId: check.productVariantId,
            suggestedQuantity: String(Math.max(1, Math.ceil(check.shortageQuantity)))
        });
        navigate(`${routePaths.productionOrderCreate}?${params.toString()}`);
    }

    if (stockShortages.length === 0) return null;

    return (
        <div className="grid gap-2 rounded-lg border border-amber-200 bg-amber-50 p-3 text-sm font-semibold text-amber-800">
            <span className="font-black">Kho không đủ hàng để đưa lên kệ</span>
            <ul className="grid gap-2">
                {stockShortages.map((check) => (
                    <li className="flex flex-wrap items-center justify-between gap-2" key={check.productVariantId}>
                        <span>
                            {check.itemName}: cần {formatStockCheckQuantity(check.requestedQuantity)}, kho còn{" "}
                            {formatStockCheckQuantity(check.availableQuantity)}, thiếu{" "}
                            {formatStockCheckQuantity(check.shortageQuantity)}.{" "}
                            {check.pendingProductionQuantity > 0
                                ? `Có các phiếu sản xuất đang chờ ${check.pendingProductionCodes.join(", ")} với ${formatStockCheckQuantity(check.pendingProductionQuantity)} sản phẩm.`
                                : "Chưa có phiếu sản xuất nào đang chờ."}
                        </span>
                        <Button
                            className="shrink-0"
                            onClick={() => goCreateProductionOrder(check)}
                            size="sm"
                            variant="primary"
                        >
                            Tạo phiếu sản xuất
                        </Button>
                    </li>
                ))}
            </ul>
        </div>
    );
}
