import { Lightbulb } from "lucide-react";

import { Button } from "../../../components/ui/Button";
import { Table, TableCell, TableHead, TableHeaderCell, TableRow } from "../../../components/ui/Table";
import type {
    ReplenishmentSuggestion,
    ReplenishmentSuggestionType
} from "../types/replenishment-policy.types";
import { formatVietnamNumber } from "../utils/inventory-format";

const COPY: Record<ReplenishmentSuggestionType, { description: string; current: string; incoming?: string }> = {
    SHELF: {
        description: "Mặt hàng trên kệ đang ở mức tối thiểu trở xuống. Số gợi ý bù kệ lên mức tối đa, không vượt số trong kho.",
        current: "Trên kệ"
    },
    PRODUCTION: {
        description:
            "Thành phẩm trong kho (cộng lệnh sản xuất đang mở) ở mức tối thiểu trở xuống. Số gợi ý bù lên mức tối đa.",
        current: "Trong kho",
        incoming: "Đang sản xuất"
    },
    PURCHASE: {
        description:
            "Nguyên liệu dự kiến (tồn + phiếu nhập đang về − phần lệnh sản xuất còn cần) ở mức tối thiểu trở xuống. Số gợi ý bù lên mức tối đa.",
        current: "Trong kho",
        incoming: "Đang về"
    }
};

interface ReplenishmentSuggestionPanelProps {
    type: ReplenishmentSuggestionType;
    suggestions: ReplenishmentSuggestion[];
    loading: boolean;
    error: string;
    /** Mặt hàng tồn kho đã có trong phiếu: nút "Dùng" bị khóa. */
    usedItemIds?: ReadonlySet<string>;
    disabled?: boolean;
    /** Lý do không dùng được gợi ý lúc này (vd. chưa chọn nhà cung cấp). */
    hint?: string;
    useLabel?: string;
    onUse(suggestion: ReplenishmentSuggestion): void;
    onUseAll?(suggestions: ReplenishmentSuggestion[]): void;
}

/** Bảng gợi ý số lượng bổ sung theo ngưỡng tồn (min/max), để điền sẵn vào phiếu đang tạo. */
export function ReplenishmentSuggestionPanel({
    type,
    suggestions,
    loading,
    error,
    usedItemIds,
    disabled = false,
    hint,
    useLabel = "Dùng",
    onUse,
    onUseAll
}: ReplenishmentSuggestionPanelProps) {
    const copy = COPY[type];
    const usable = suggestions.filter(
        (row) => row.suggestedQuantity > 0 && !usedItemIds?.has(row.inventoryItemId)
    );

    return (
        <section className="grid gap-3 rounded-xl border border-amber-200 bg-amber-50/40 p-4">
            <div className="flex flex-wrap items-start justify-between gap-3">
                <div className="flex items-start gap-2">
                    <Lightbulb aria-hidden="true" className="mt-0.5 shrink-0 text-amber-600" size={18} />
                    <div className="grid gap-0.5">
                        <h2 className="text-base font-black text-[#172317]">Gợi ý theo ngưỡng tồn</h2>
                        <p className="text-xs font-semibold text-[#536078]">{copy.description}</p>
                    </div>
                </div>
                {onUseAll && usable.length > 1 ? (
                    <Button disabled={disabled} onClick={() => onUseAll(usable)} size="sm">
                        Thêm tất cả ({usable.length})
                    </Button>
                ) : null}
            </div>

            {hint ? <p className="text-xs font-bold text-amber-800">{hint}</p> : null}

            {loading ? (
                <p className="text-sm font-semibold text-[#697684]">Đang tính gợi ý...</p>
            ) : error ? (
                <p className="text-sm font-semibold text-red-700">Không tải được gợi ý: {error}</p>
            ) : suggestions.length === 0 ? (
                <p className="text-sm font-semibold text-[#697684]">
                    Không có mặt hàng nào chạm mức tối thiểu (hoặc chưa cấu hình ngưỡng tồn).
                </p>
            ) : (
                <div className="overflow-x-auto rounded-lg border border-[#e8eef0] bg-white">
                    <Table className="min-w-[640px]">
                        <TableHead>
                            <TableRow>
                                <TableHeaderCell>Mặt hàng</TableHeaderCell>
                                <TableHeaderCell className="text-right">{copy.current}</TableHeaderCell>
                                {type === "SHELF" ? (
                                    <TableHeaderCell className="text-right">Trong kho</TableHeaderCell>
                                ) : (
                                    <TableHeaderCell className="text-right">{copy.incoming}</TableHeaderCell>
                                )}
                                {type === "PURCHASE" ? (
                                    <TableHeaderCell className="text-right">SX còn cần</TableHeaderCell>
                                ) : null}
                                <TableHeaderCell className="text-right">Tối thiểu / Tối đa</TableHeaderCell>
                                <TableHeaderCell className="text-right">Gợi ý</TableHeaderCell>
                                <TableHeaderCell className="w-24 text-center">Thao tác</TableHeaderCell>
                            </TableRow>
                        </TableHead>
                        <tbody>
                            {suggestions.map((row) => {
                                const used = usedItemIds?.has(row.inventoryItemId) ?? false;
                                return (
                                    <TableRow key={row.inventoryItemId}>
                                        <TableCell>
                                            <div className="grid gap-0.5">
                                                <span className="font-bold text-[#172317]">{row.itemName}</span>
                                                {row.itemCode ? (
                                                    <span className="text-xs font-semibold text-[#697684]">
                                                        {row.itemCode}
                                                    </span>
                                                ) : null}
                                                {row.note ? (
                                                    <span className="text-xs font-semibold text-amber-800">
                                                        {row.note}
                                                    </span>
                                                ) : null}
                                            </div>
                                        </TableCell>
                                        <TableCell className="text-right tabular-nums">
                                            {formatVietnamNumber(row.currentStock)}
                                        </TableCell>
                                        <TableCell className="text-right tabular-nums">
                                            {formatVietnamNumber(
                                                type === "SHELF" ? (row.sourceAvailable ?? 0) : row.incomingQuantity
                                            )}
                                        </TableCell>
                                        {type === "PURCHASE" ? (
                                            <TableCell className="text-right tabular-nums">
                                                {formatVietnamNumber(row.committedQuantity)}
                                            </TableCell>
                                        ) : null}
                                        <TableCell className="text-right tabular-nums">
                                            {formatVietnamNumber(row.minimumStock)} /{" "}
                                            {row.maximumStock === null ? "—" : formatVietnamNumber(row.maximumStock)}
                                        </TableCell>
                                        <TableCell className="text-right text-base font-black tabular-nums text-[#159734]">
                                            {formatVietnamNumber(row.suggestedQuantity)}
                                        </TableCell>
                                        <TableCell className="text-center">
                                            <Button
                                                disabled={disabled || used || row.suggestedQuantity <= 0}
                                                onClick={() => onUse(row)}
                                                size="xs"
                                            >
                                                {used ? "Đã thêm" : useLabel}
                                            </Button>
                                        </TableCell>
                                    </TableRow>
                                );
                            })}
                        </tbody>
                    </Table>
                </div>
            )}
        </section>
    );
}
