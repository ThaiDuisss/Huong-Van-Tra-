import { useState } from "react";
import { useNavigate } from "react-router-dom";

import { Button } from "../../../components/ui/Button";
import { routePaths } from "../../../routes/path";
import { supplierApi } from "../services/supplier.api";
import type { ProductionMaterialCheck } from "../types/production-order.types";

function formatMaterialQuantity(value: number) {
    return value.toLocaleString("vi-VN", { maximumFractionDigits: 4 });
}

export function ProductionMaterialShortages({ materialShortages }: { materialShortages: ProductionMaterialCheck[] }) {
    const navigate = useNavigate();
    const [creatingReceipt, setCreatingReceipt] = useState(false);

    async function handleCreateGoodsReceipt() {
        if (materialShortages.length === 0) return;
        setCreatingReceipt(true);
        try {
            const ingredientIds = Array.from(new Set(materialShortages.map((check) => check.ingredientId)));
            const commonSuppliers = await supplierApi.findCommonForIngredients(ingredientIds).catch(() => []);
            navigate(routePaths.goodsReceiptCreate, {
                state: {
                    ...(commonSuppliers.length > 0 ? { prefillSupplier: commonSuppliers[0] } : {}),
                    prefillItems: materialShortages.map((check) => ({
                        inventoryItemId: check.inventoryItemId,
                        quantity: Math.ceil(check.shortageQuantity * 10000) / 10000
                    }))
                }
            });
        } finally {
            setCreatingReceipt(false);
        }
    }

    if (materialShortages.length === 0) return null;

    return (
        <div className="grid gap-2 rounded-lg border border-amber-200 bg-amber-50 p-3 text-sm font-semibold text-amber-800">
            <span className="font-black">Không đủ nguyên liệu để sản xuất</span>
            <ul className="grid gap-1">
                {materialShortages.map((check) => {
                    const unit = check.unitSymbol ?? "";
                    return (
                        <li key={check.inventoryItemId}>
                            {check.ingredientName}: cần {formatMaterialQuantity(check.requiredQuantity)} {unit}, còn{" "}
                            {formatMaterialQuantity(check.availableQuantity)} {unit}, thiếu{" "}
                            {formatMaterialQuantity(check.shortageQuantity)} {unit}.{" "}
                            {check.pendingReceiptQuantity > 0
                                ? `Đang có phiếu nhập nguyên liệu ${check.pendingReceiptCodes.join(", ")} chờ nhập ${formatMaterialQuantity(check.pendingReceiptQuantity)} ${unit} nguyên liệu này.`
                                : "Chưa có phiếu nhập nguyên liệu nào đang chờ."}
                        </li>
                    );
                })}
            </ul>
            <Button
                className="w-fit"
                disabled={creatingReceipt}
                onClick={() => void handleCreateGoodsReceipt()}
                size="sm"
                variant="primary"
            >
                {creatingReceipt ? "Đang mở..." : "Tạo phiếu nhập nguyên liệu"}
            </Button>
        </div>
    );
}
