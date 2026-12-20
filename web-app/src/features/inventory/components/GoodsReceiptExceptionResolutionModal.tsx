import { useState } from "react";
import { Button } from "../../../components/ui/Button";
import { NativeSelect, TextArea } from "../../../components/ui/Field";
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogFooter,
    DialogHeader,
    DialogTitle
} from "../../../components/ui/dialog";
import type {
    GoodsReceiptDetail,
    GoodsReceiptLine,
    GoodsReceiptLineResolutionInput,
    ReceiptExcessResolution,
    ReceiptShortageResolution
} from "../types/goods-receipt.types";
import {
    EXCESS_RESOLUTION_LABELS,
    SHORTAGE_RESOLUTION_LABELS,
    DAMAGED_RESOLUTION_LABELS,
    getLineException,
    hasLineException,
    isLineResolved,
    previewPostedQuantity
} from "../utils/goodsReceiptException";
import { formatStockQuantity } from "../utils/inventory-format";
import { Table, TableCell, TableHead, TableHeaderCell, TableRow } from "../../../components/ui/Table";

interface Props {
    receipt: GoodsReceiptDetail;
    loading: boolean;
    onClose: () => void;
    onSubmit: (lines: GoodsReceiptLineResolutionInput[], approvalNote?: string) => Promise<void>;
}

const EXCESS_OPTIONS: ReceiptExcessResolution[] = ["ACCEPT_ALL", "ACCEPT_ORDERED_ONLY"];
const SHORTAGE_OPTIONS: ReceiptShortageResolution[] = ["ACCEPT_PARTIAL_CLOSE", "REJECT_LINE"];

/** Mount mỗi lần mở để lựa chọn luôn bắt đầu trống, quản lý phải chủ động chọn cho từng dòng ngoại lệ. */
export function GoodsReceiptExceptionResolutionModal({ receipt, loading, onClose, onSubmit }: Props) {
    const [resolutions, setResolutions] = useState<Record<string, GoodsReceiptLineResolutionInput>>({});
    const [approvalNote, setApprovalNote] = useState("");
    const [submitted, setSubmitted] = useState(false);

    const exceptionLines = receipt.lines.filter(hasLineException);
    const normalLines = receipt.lines.filter((line) => !hasLineException(line));
    const unresolvedCount = exceptionLines.filter((line) => !isLineResolved(line, resolutions[line.id])).length;

    const totals = receipt.lines.reduce(
        (sum, line) => {
            const resolution = resolutions[line.id];
            const posted = previewPostedQuantity(line, resolution);
            sum.posted += posted;
            sum.returned += line.qc.passedQuantity - posted;
            sum.damaged += line.qc.failedQuantity;
            return sum;
        },
        { damaged: 0, posted: 0, returned: 0 }
    );

    const updateResolution = (lineId: string, patch: Partial<GoodsReceiptLineResolutionInput>) => {
        setResolutions((current) => ({
            ...current,
            [lineId]: { ...current[lineId], lineId, ...patch }
        }));
    };

    const handleSubmit = async () => {
        setSubmitted(true);
        if (unresolvedCount > 0) return;
        await onSubmit(
            exceptionLines.map((line) => ({
                ...resolutions[line.id],
                lineId: line.id,
                note: resolutions[line.id]?.note?.trim() || undefined
            })),
            approvalNote.trim() || undefined
        );
    };

    return (
        <Dialog open onOpenChange={(open) => !open && onClose()}>
            <DialogContent scrollableLayout size="wide" className="w-[calc(100vw-2rem)]! h-[calc(100dvh-2rem)] max-h-[calc(100dvh-2rem)]!">
                <DialogHeader className="shrink-0">
                    <DialogTitle>Giai đoạn 5: Duyệt ngoại lệ & Ghi sổ nhập kho</DialogTitle>
                </DialogHeader>

                <div className="min-h-0 flex-1 overflow-auto overscroll-contain">
                    <DialogDescription className="px-6 pt-4 text-base!">
                        Chọn cách xử lý cho từng dòng ngoại lệ. Hàng không đạt QC luôn được lập biên bản hủy, không nhập kho.
                    </DialogDescription>

                    <Table className="mt-4 min-w-[1240px] table-fixed tabular-nums [&_td]:px-2 [&_td]:wrap-anywhere [&_th]:px-2">
                        <TableHead className="sticky top-0 z-10 shadow-sm">
                            <TableRow>
                                <TableHeaderCell className="w-12 text-center">STT</TableHeaderCell>
                                <TableHeaderCell className="w-[11%] whitespace-normal!">Nguyên liệu</TableHeaderCell>
                                <TableHeaderCell className="w-[6%] text-right whitespace-normal!">SL đặt</TableHeaderCell>
                                <TableHeaderCell className="w-[7%] text-right whitespace-normal!">Thực nhận</TableHeaderCell>
                                <TableHeaderCell className="w-[6%] text-right whitespace-normal!">Đạt QC</TableHeaderCell>
                                <TableHeaderCell className="w-[7%] text-right whitespace-normal!">Không đạt</TableHeaderCell>
                                <TableHeaderCell className="w-[13%]">Tóm tắt</TableHeaderCell>
                                <TableHeaderCell className="w-[23%]">Xử lý</TableHeaderCell>
                                <TableHeaderCell>Ghi chú</TableHeaderCell>
                            </TableRow>
                        </TableHead>
                        <tbody>
                            {exceptionLines.map((line, index) => (
                                <ExceptionLineRow
                                    key={line.id}
                                    rowNumber={index + 1}
                                    line={line}
                                    resolution={resolutions[line.id]}
                                    showError={submitted && !isLineResolved(line, resolutions[line.id])}
                                    onChange={(patch) => updateResolution(line.id, patch)}
                                />
                            ))}
                        </tbody>
                    </Table>

                    <div className="grid gap-3 px-6 py-4">
                        {normalLines.length > 0 ? (
                            <div className="rounded-lg border border-[#e8eef0] bg-[#fbfdfb] p-3">
                                <p className="text-xs font-black text-[#315f3c]">Dòng không có ngoại lệ (nhập kho bình thường)</p>
                                <ul className="mt-2 grid gap-1 text-xs font-semibold text-[#536078]">
                                    {normalLines.map((line) => (
                                        <li key={line.id} className="flex justify-between">
                                            <span>{line.materialName}</span>
                                            <strong className="text-[#159734]">
                                                +{formatStockQuantity(line.qc.passedQuantity)} {line.unit}
                                            </strong>
                                        </li>
                                    ))}
                                </ul>
                            </div>
                        ) : null}
                    </div>

                    <div className="mx-6 mb-3 grid gap-2 rounded-lg border border-[#d8eadc] bg-[#f4faf5] p-3 text-xs font-bold text-[#536078] sm:grid-cols-3">
                        <SummaryItem label="Nhập kho" value={`+${formatStockQuantity(totals.posted)}`} tone="text-[#159734]" />
                        <SummaryItem label="Trả lại NCC" value={formatStockQuantity(totals.returned)} tone="text-cyan-700" />
                        <SummaryItem label="Hủy (không đạt QC)" value={formatStockQuantity(totals.damaged)} tone="text-red-600" />
                    </div>

                    <div className="mx-6 mb-3 grid gap-1">
                        <label className="text-xs font-black text-[#315f3c]" htmlFor="exception-approval-note">
                            Ghi chú duyệt ngoại lệ
                        </label>
                        <TextArea
                            id="exception-approval-note"
                            maxLength={2000}
                            placeholder="Ví dụ: Đã trao đổi với NCC, đồng ý nhận phần thiếu và trả lại phần thừa"
                            rows={2}
                            value={approvalNote}
                            onChange={(e) => setApprovalNote(e.target.value)}
                        />
                    </div>
                </div>

                {submitted && unresolvedCount > 0 ? (
                    <p className="mx-6 my-2 shrink-0 rounded-lg border border-red-200 bg-red-50 p-2.5 text-xs font-bold text-red-700">
                        Còn {unresolvedCount} dòng ngoại lệ chưa chọn cách xử lý.
                    </p>
                ) : null}

                <DialogFooter className="shrink-0 flex-wrap bg-white max-sm:gap-2 max-sm:px-3 max-sm:py-3">
                    <Button disabled={loading} onClick={onClose}>
                        Hủy
                    </Button>
                    <Button disabled={loading} onClick={() => void handleSubmit()} variant="primary">
                        {loading ? "Đang ghi sổ..." : "Duyệt ngoại lệ & Ghi sổ"}
                    </Button>
                </DialogFooter>
            </DialogContent>
        </Dialog>
    );
}

function ExceptionLineRow({
    rowNumber,
    line,
    resolution,
    showError,
    onChange
}: {
    rowNumber: number;
    line: GoodsReceiptLine;
    resolution?: GoodsReceiptLineResolutionInput;
    showError: boolean;
    onChange: (patch: Partial<GoodsReceiptLineResolutionInput>) => void;
}) {
    const { excess, shortage, damaged } = getLineException(line);
    const posted = previewPostedQuantity(line, resolution);
    const returned = line.qc.passedQuantity - posted;

    const summary = excess > 0
        ? `Giao thừa ${formatStockQuantity(excess)} ${line.unit}`
        : shortage > 0
            ? `Giao thiếu ${formatStockQuantity(shortage)} ${line.unit}`
            : `Hàng hỏng ${formatStockQuantity(damaged)} ${line.unit}`;
    const shortageLabels = shortage > 0 ? SHORTAGE_RESOLUTION_LABELS : DAMAGED_RESOLUTION_LABELS;
    const selected = excess > 0 ? resolution?.excessResolution : resolution?.shortageResolution;

    return (
        <TableRow className={showError ? "bg-red-50" : "even:bg-[#fafcfb]"}>
            <TableCell className="text-center text-[#536078]">{rowNumber}</TableCell>
            <TableCell className="font-bold wrap-anywhere">
                {line.materialName}
                <div className="text-xs font-medium text-[#536078]">{line.unit}</div>
            </TableCell>
            <TableCell className="text-right">{formatStockQuantity(line.orderedQuantity ?? 0)}</TableCell>
            <TableCell className="text-right">{formatStockQuantity(line.receivedQuantity)}</TableCell>
            <TableCell className="text-right font-bold text-green-700">{formatStockQuantity(line.qc.passedQuantity)}</TableCell>
            <TableCell className={`text-right ${damaged > 0 ? "font-bold text-red-600" : ""}`}>{formatStockQuantity(damaged)}</TableCell>
            <TableCell className="text-xs font-semibold">
                <p className={showError ? "text-red-700" : "text-amber-800"}>
                    {summary}
                </p>
                {damaged > 0 && (
                    <p className="mt-1 text-red-700">Hủy: {formatStockQuantity(damaged)} {line.unit}</p>
                )}
            </TableCell>
            <TableCell>
                <NativeSelect
                    aria-label={`Xử lý ${line.materialName}: ${summary}`}
                    className="text-base! font-medium!"
                    fullWidth
                    invalid={showError}
                    value={selected ?? ""}
                    onChange={(event) => {
                        const value = event.target.value;
                        if (excess > 0) {
                            onChange({ excessResolution: value as ReceiptExcessResolution });
                        } else {
                            onChange({ shortageResolution: value as ReceiptShortageResolution });
                        }
                    }}
                >
                    <option value="" disabled>Chọn cách xử lý</option>
                    {excess > 0
                        ? EXCESS_OPTIONS.map((value) => <option key={value} value={value}>{EXCESS_RESOLUTION_LABELS[value]}</option>)
                        : SHORTAGE_OPTIONS.map((value) => <option key={value} value={value}>{shortageLabels[value]}</option>)}
                </NativeSelect>
                <div className="mt-1 flex flex-wrap gap-x-3 text-xs font-bold">
                    <span className="text-green-700">Nhập kho: +{formatStockQuantity(posted)} {line.unit}</span>
                    {returned > 0 && (
                        <span className="text-cyan-700">Trả NCC: {formatStockQuantity(returned)} {line.unit}</span>
                    )}
                </div>
            </TableCell>
            <TableCell className="pr-6!">
                <TextArea
                    aria-label={`Ghi chú xử lý ${line.materialName}`}
                    controlSize="sm"
                    fullWidth
                    maxLength={500}
                    placeholder="Lý do xử lý"
                    rows={2}
                    value={resolution?.note ?? ""}
                    onChange={(e) => onChange({ note: e.target.value })}
                />
            </TableCell>
        </TableRow>
    );
}

function SummaryItem({ label, value, tone }: { label: string; value: string; tone: string }) {
    return (
        <div>
            <div>{label}</div>
            <div className={`text-base font-black ${tone}`}>{value}</div>
        </div>
    );
}
