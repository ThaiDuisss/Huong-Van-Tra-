import { Pencil, Printer } from "lucide-react";
import { useCallback, useEffect, useState } from "react";
import { Link, Navigate, useParams } from "react-router-dom";

import { useAuthorization } from "../../../auth/role-utils";
import { Button } from "../../../components/ui/Button";
import { buttonClassName } from "../../../components/ui/button-styles";
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogFooter,
    DialogHeader,
    DialogTitle
} from "../../../components/ui/dialog";
import { TextArea } from "../../../components/ui/Field";
import {
    GoodsReceiptAuditTimeline,
    GoodsReceiptInspectionTable,
    GoodsReceiptLifecycleStepper,
    GoodsReceiptLineTable,
    GoodsReceiptStatusBadge,
    QcBadge
} from "../components/GoodsReceiptComponents";
import { GoodsReceiptExceptionResolutionModal } from "../components/GoodsReceiptExceptionResolutionModal";
import { GoodsReceiptInspectionModal } from "../components/GoodsReceiptInspectionModal";
import { goodsReceiptApi } from "../services/goodsReceipt.api";
import type {
    GoodsReceiptDetail,
    GoodsReceiptLineResolutionInput,
    GoodsReceiptQcInput
} from "../types/goods-receipt.types";
import { hasLineException } from "../utils/goodsReceiptException";
import { printExceptionReport } from "../utils/goodsReceiptExceptionReport";
import { formatStockQuantity, formatVietnamDateTime } from "../utils/inventory-format";

type ReceiptTab = "lines" | "inspection" | "cost" | "documents" | "evidence" | "audit";

interface ReceiveDraftLine {
    lineId: string;
    materialName: string;
    unit: string;
    orderedQuantity: number;
    receivedQuantity: number;
    note: string;
}

interface QcDraftLine {
    lineId: string;
    materialName: string;
    unit: string;
    receivedQuantity: number;
    acceptedQuantity: number;
    rejectedQuantity: number;
    supplierLot: string;
    manufactureDate: string;
    expiryDate: string;
    isIngredient: boolean;
    note?: string;
}

/** Ngày hôm nay theo giờ máy người dùng, định dạng yyyy-MM-dd cho input type="date". */
function todayIsoDate() {
    const now = new Date();
    const pad = (value: number) => String(value).padStart(2, "0");
    return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`;
}

export function GoodsReceiptDetailPage() {
    const { receiptId } = useParams();
    const [receipt, setReceipt] = useState<GoodsReceiptDetail | null>(null);
    const [loading, setLoading] = useState(true);
    const [error, setError] = useState("");
    const [tab, setTab] = useState<ReceiptTab>("lines");
    const [toast, setToast] = useState<{ message: string; success: boolean } | null>(null);

    // Dialog state
    const [rejectOpen, setRejectOpen] = useState(false);
    const [rejectionReason, setRejectionReason] = useState("");

    const [inspectionOpen, setInspectionOpen] = useState(false);
    const [inspectionTab, setInspectionTab] = useState<"receive" | "qc">("receive");
    const [receiveDraft, setReceiveDraft] = useState<ReceiveDraftLine[]>([]);
    const [qcDraft, setQcDraft] = useState<QcDraftLine[]>([]);
    const [qcPage, setQcPage] = useState(1);
    const [qcPageSize, setQcPageSize] = useState(3);

    const [postOpen, setPostOpen] = useState(false);
    const [cancelOpen, setCancelOpen] = useState(false);
    const [cancelNote, setCancelNote] = useState("");

    const [mutationLoading, setMutationLoading] = useState(false);

    const loadReceipt = useCallback(() => {
        if (!receiptId) return;

        let active = true;
        queueMicrotask(() => {
            if (active) {
                setLoading(true);
                setError("");
            }
        });

        void goodsReceiptApi
            .getGoodsReceipt(receiptId)
            .then((response) => {
                if (active) setReceipt(response);
            })
            .catch((loadError: unknown) => {
                if (active) {
                    setError(
                        loadError instanceof Error
                            ? loadError.message
                            : "Không thể tải chi tiết phiếu nhập."
                    );
                }
            })
            .finally(() => {
                if (active) setLoading(false);
            });

        return () => {
            active = false;
        };
    }, [receiptId]);

    const { isSuperAdmin, isManager, isInventoryStaff, isQc, keycloakSubject, userId, user } = useAuthorization();

    const creatorId = receipt?.createdBy?.id;
    const currentActorIds = [keycloakSubject, userId, user?.id].filter(Boolean) as string[];
    const isOwner = Boolean(
        creatorId &&
        currentActorIds.some(
            (actorId) => creatorId.toLowerCase() === actorId.toLowerCase()
        )
    );

    const hasQcCompleted = Boolean(
        receipt && (receipt.status === "PENDING_EXCEPTION_APPROVAL" || receipt.status === "POSTED")
    );

    useEffect(() => {
        if (tab === "inspection" && !hasQcCompleted) {
            setTab("lines");
        }
    }, [tab, hasQcCompleted]);

    useEffect(() => loadReceipt(), [loadReceipt]);

    function showToast(message: string, success: boolean) {
        setToast({ message, success });
        window.setTimeout(() => setToast(null), 3000);
    }

    // const canShowCost = hasAnyRole([ROLES.SUPER_ADMIN, ROLES.MANAGER]);

    // 1. Submit for Approval (DRAFT -> PENDING_APPROVAL)
    async function submitReceipt() {
        if (!receipt) return;
        try {
            setMutationLoading(true);
            const updated = await goodsReceiptApi.submitGoodsReceipt({
                receiptId: receipt.id
            });
            setReceipt(updated);
            showToast(
                updated.status === "APPROVED"
                    ? "Phiếu đã được duyệt tự động. Có thể bắt đầu nhận hàng."
                    : "Gửi duyệt phiếu nhập thành công. Chờ Quản lý phê duyệt.",
                true
            );
        } catch (err) {
            showToast(err instanceof Error ? err.message : "Gửi duyệt thất bại.", false);
        } finally {
            setMutationLoading(false);
        }
    }

    // 2. Approve (PENDING_APPROVAL -> APPROVED)
    async function approveReceipt() {
        if (!receipt) return;
        try {
            setMutationLoading(true);
            const updated = await goodsReceiptApi.approveGoodsReceipt({
                note: "Quản lý kho đã duyệt kế hoạch nhập nguyên liệu",
                receiptId: receipt.id
            });
            setReceipt(updated);
            showToast("Đã duyệt phiếu nhập nguyên liệu thành công.", true);
        } catch (err) {
            showToast(err instanceof Error ? err.message : "Duyệt phiếu thất bại.", false);
        } finally {
            setMutationLoading(false);
        }
    }

    // 3. Reject (PENDING_APPROVAL -> REJECTED)
    async function rejectReceipt() {
        if (!receipt) return;
        if (!rejectionReason.trim()) {
            showToast("Vui lòng nhập lý do từ chối.", false);
            return;
        }
        try {
            setMutationLoading(true);
            const updated = await goodsReceiptApi.rejectGoodsReceipt({
                reason: rejectionReason.trim(),
                receiptId: receipt.id
            });
            setReceipt(updated);
            setRejectOpen(false);
            showToast("Đã từ chối duyệt phiếu nhập.", true);
        } catch (err) {
            showToast(err instanceof Error ? err.message : "Từ chối duyệt thất bại.", false);
        } finally {
            setMutationLoading(false);
        }
    }

    // 4. Start Receiving (APPROVED -> RECEIVING)
    async function startReceiving() {
        if (!receipt) return;
        try {
            setMutationLoading(true);
            const updated = await goodsReceiptApi.startReceivingGoodsReceipt({
                receiptId: receipt.id
            });
            setReceipt(updated);
            showToast("Đã chuyển sang trạng thái Tiếp nhận & Kiểm đếm hàng thực tế.", true);
        } catch (err) {
            showToast(err instanceof Error ? err.message : "Thao tác thất bại.", false);
        } finally {
            setMutationLoading(false);
        }
    }

    // 5. Open Receive Modal
    function openInspectionModal() {
        if (!receipt) return;
        setReceiveDraft(
            receipt.lines.map((l) => ({
                lineId: l.id,
                materialName: l.materialName,
                note: l.qc?.inspectionNote ?? "",
                orderedQuantity: l.orderedQuantity ?? 0,
                receivedQuantity: l.receivedQuantity || l.orderedQuantity || 0,
                unit: l.unit
            }))
        );
        setQcDraft(
            receipt.lines.map((l) => {
                const receivedQuantity = l.receivedQuantity || l.orderedQuantity || 0;
                const hasExistingQc = l.qc !== null && l.qc !== undefined;
                return {
                    lineId: l.id,
                    materialName: l.materialName,
                    unit: l.unit,
                    receivedQuantity,
                    acceptedQuantity: hasExistingQc ? (l.qc?.passedQuantity ?? receivedQuantity) : receivedQuantity,
                    rejectedQuantity: hasExistingQc ? (l.qc?.failedQuantity ?? 0) : 0,
                    supplierLot: l.supplierLot ?? "",
                    // Mặc định Ngày sản xuất (MFG) là hôm nay nếu chưa khai báo
                    manufactureDate: l.manufacturedAt ? l.manufacturedAt.split("T")[0] : todayIsoDate(),
                    expiryDate: l.expiryDate ? l.expiryDate.split("T")[0] : "",
                    isIngredient: l.itemType === "INGREDIENT",
                    note: l.qc?.inspectionNote ?? ""
                };
            })
        );
        setQcPage(1);
        setInspectionTab("receive");
        setInspectionOpen(true);
    }

    function syncQcDraftFromReceiveDraft() {
        setQcDraft((cur) =>
            cur.map((qcLine) => {
                const receiveLine = receiveDraft.find((r) => r.lineId === qcLine.lineId);
                if (!receiveLine) return qcLine;
                const nextReceived = receiveLine.receivedQuantity;
                const shouldAutoMapAccepted =
                    qcLine.acceptedQuantity + qcLine.rejectedQuantity !== nextReceived ||
                    qcLine.acceptedQuantity === 0;
                return {
                    ...qcLine,
                    receivedQuantity: nextReceived,
                    acceptedQuantity: shouldAutoMapAccepted ? nextReceived : qcLine.acceptedQuantity,
                    rejectedQuantity: shouldAutoMapAccepted ? 0 : qcLine.rejectedQuantity
                };
            })
        );
    }

    function handleInspectionTabChange(nextTab: "receive" | "qc") {
        if (nextTab === "qc") {
            syncQcDraftFromReceiveDraft();
        }
        setInspectionTab(nextTab);
    }

    // 6. Confirm Receiving - submit tab 1
    async function submitReceive() {
        // Sync receivedQuantity từ receiveDraft sang qcDraft và auto map Số lượng đạt
        syncQcDraftFromReceiveDraft();
        setInspectionTab("qc");
    }

    // 7. Submit QC - gộp receive & QC thành 1 API call
    async function submitQc() {
        if (!receipt) return;

        // Lỗi validate được ném lại cho modal hiển thị ngay trong modal (không đóng modal, không toast)
        for (let i = 0; i < qcDraft.length; i++) {
            const line = qcDraft[i];
            if (line.acceptedQuantity + line.rejectedQuantity !== line.receivedQuantity) {
                setQcPage(Math.floor(i / qcPageSize) + 1);
                throw new Error(`Dòng #${i + 1} (${line.materialName}): Tổng SL Đạt + Lỗi phải bằng Thực nhận (${formatStockQuantity(line.receivedQuantity)}).`);
            }
            if (line.acceptedQuantity > 0 && (!line.manufactureDate || (!line.isIngredient && !line.expiryDate))) {
                setQcPage(Math.floor(i / qcPageSize) + 1);
                const message = line.isIngredient
                    ? "Vui lòng nhập Ngày sản xuất."
                    : "Vui lòng nhập đầy đủ Ngày sản xuất & Hạn sử dụng.";
                throw new Error(`Dòng #${i + 1} (${line.materialName}): ${message}`);
            }
        }

        try {
            setMutationLoading(true);
            const input: GoodsReceiptQcInput = {
                lines: qcDraft.map((l) => ({
                    acceptedQuantity: l.acceptedQuantity,
                    batches: l.acceptedQuantity > 0
                        ? [
                            {
                                expiryDate: l.isIngredient ? undefined : l.expiryDate,
                                manufactureDate: l.manufactureDate,
                                quantity: l.acceptedQuantity,
                                supplierLot: l.supplierLot
                            }
                        ]
                        : [],
                    failedQuantity: l.rejectedQuantity,
                    lineId: l.lineId,
                    passedQuantity: l.acceptedQuantity,
                    quarantinedQuantity: 0,
                    receivedQuantity: l.receivedQuantity
                })),
                receiptId: receipt.id
            };

            const updated = await goodsReceiptApi.completeGoodsReceiptInspection(
                receipt.id,
                receiveDraft.map((l) => ({
                    lineId: l.lineId,
                    note: l.note,
                    receivedQuantity: l.receivedQuantity
                })),
                input
            );
            setReceipt(updated);
            showToast("Kiểm định số lượng & chất lượng thành công.", true);
            setInspectionOpen(false);
        } finally {
            setMutationLoading(false);
        }
    }

    // 9. Post (QC_COMPLETED -> POSTED)
    async function postReceipt(lines: GoodsReceiptLineResolutionInput[], approvalNote?: string) {
        if (!receipt) return;
        try {
            setMutationLoading(true);
            const updated = await goodsReceiptApi.postGoodsReceipt({
                approvalNote,
                lines,
                receiptId: receipt.id
            });
            setReceipt(updated);
            setPostOpen(false);
            showToast("Đã duyệt ngoại lệ & ghi sổ nhập kho thành công.", true);
        } catch (err) {
            showToast(err instanceof Error ? err.message : "Ghi sổ nhập kho thất bại.", false);
        } finally {
            setMutationLoading(false);
        }
    }

    // 10. Cancel (Before POSTED)
    async function cancelReceipt() {
        if (!receipt) return;
        try {
            setMutationLoading(true);
            const updated = await goodsReceiptApi.cancelGoodsReceipt({
                note: cancelNote,
                receiptId: receipt.id
            });
            setReceipt(updated);
            setCancelOpen(false);
            showToast("Đã hủy phiếu nhập kho.", true);
        } catch (err) {
            showToast(err instanceof Error ? err.message : "Hủy phiếu thất bại.", false);
        } finally {
            setMutationLoading(false);
        }
    }

    if (!receiptId) {
        return <Navigate replace to="/management/inventory/receipts" />;
    }

    if (loading) {
        return (
            <section className="grid min-h-[300px] place-items-center rounded-xl bg-white p-8">
                <div className="text-sm font-bold text-[#315f3c]">Đang tải dữ liệu phiếu nhập...</div>
            </section>
        );
    }

    if (error || !receipt) {
        return (
            <section className="grid gap-3 rounded-xl border border-red-200 bg-red-50 p-6 text-sm font-bold text-red-700">
                <div>{error || "Không tìm thấy dữ liệu phiếu nhập."}</div>
                <div>
                    <Button onClick={loadReceipt} variant="danger">
                        Tải lại
                    </Button>
                </div>
            </section>
        );
    }

    return (
        <section className="grid gap-4">
            {toast ? (
                <div
                    className={`fixed right-6 top-6 z-50 rounded-xl px-5 py-3 text-sm font-black text-white shadow-2xl transition-all ${toast.success ? "bg-[#159734]" : "bg-red-600"
                        }`}
                >
                    {toast.message}
                </div>
            ) : null}

            <div className="flex flex-wrap items-center justify-between gap-3">
                <Link className="text-sm font-black text-[#159734] hover:underline" to="/management/inventory/receipts">
                    ← Quay lại danh sách phiếu nhập
                </Link>
            </div>

            {/* HEADER PHIẾU NHẬP */}
            <header className="grid gap-4 rounded-xl border border-[#e8eef0] bg-white p-5 shadow-pos-card">
                <div className="flex flex-col gap-3 xl:flex-row xl:items-start xl:justify-between">
                    <div className="grid gap-2">
                        <div className="flex flex-wrap items-center gap-3">
                            <h1 className="text-2xl font-black text-[#172317] font-mono">{receipt.code}</h1>
                            <GoodsReceiptStatusBadge status={receipt.status} />
                            {receipt.status !== "CANCELLED" ? <QcBadge result={receipt.qcResult} /> : null}
                        </div>
<div className="flex flex-col gap-2 text-sm font-semibold text-[#536078] sm:flex-row sm:items-start sm:justify-between sm:gap-6">
    {/* Cột 1: Nhà cung cấp & Kho nhận */}
    <div className="space-y-1">
        <div>
            <span className="font-bold text-[#172317]">Nhà cung cấp:</span>{" "}
            {receipt.supplier.name}
        </div>

        <div>
            <span className="font-bold text-[#172317]">Kho nhận:</span>{" "}
            {receipt.receivingLocation.name}
        </div>
    </div>

    {/* Cột 2: Ngày dự kiến & Ghi chú */}
    <div className="space-y-1 sm:text-right">
        <div>
            <span className="font-bold text-[#172317]">Ngày dự kiến:</span>{" "}
            {formatVietnamDateTime(receipt.receivedAt)}
        </div>

        {receipt.note ? (
            <p className="text-xs font-semibold italic text-[#697684]">
                Ghi chú: {receipt.note}
            </p>
        ) : null}
    </div>
</div>
                        {receipt.exceptionApprovedAt ? (
                            <div className="rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs font-semibold text-amber-800">
                                <div>
                                    <span className="font-black">Duyệt ngoại lệ:</span>{" "}
                                    {receipt.exceptionApprovedByName || "Không rõ người duyệt"} ·{" "}
                                    {formatVietnamDateTime(receipt.exceptionApprovedAt)}
                                </div>
                                {receipt.exceptionApprovalNote ? (
                                    <div className="italic">Ghi chú: {receipt.exceptionApprovalNote}</div>
                                ) : null}
                            </div>
                        ) : null}
                    </div>

                    {/* VÙNG NÚT HÀNH ĐỘNG THEO TỪNG BƯỚC VÒNG ĐỜI */}
                    <div className="flex flex-wrap items-center gap-2">
                        {receipt.status === "POSTED" && receipt.lines.some(hasLineException) ? (
                            <Button
                                onClick={() => {
                                    try {
                                        printExceptionReport(receipt);
                                    } catch (printError) {
                                        showToast(printError instanceof Error ? printError.message : "Không thể in biên bản.", false);
                                    }
                                }}
                            >
                                <Printer size={15} aria-hidden="true" />
                                In biên bản ngoại lệ
                            </Button>
                        ) : null}
                        {/* Chỉnh sửa: phiếu DRAFT/REJECTED, chỉ ADMIN hoặc người tạo */}
                        {(receipt.status === "DRAFT" || receipt.status === "REJECTED")
                            && (isSuperAdmin() || isOwner) ? (
                            <Link
                                className={buttonClassName({ variant: "secondary" })}
                                state={{ receipt }}
                                to={`/management/inventory/receipts/${receipt.id}/edit`}
                            >
                                <Pencil size={15} aria-hidden="true" />
                                Chỉnh sửa
                            </Link>
                        ) : null}
                        {receipt.status === "DRAFT" ? (
                            <Button disabled={mutationLoading} onClick={submitReceipt} variant="primary">
                                Gửi phê duyệt
                            </Button>
                        ) : null}

                        {receipt.status === "PENDING_APPROVAL" && (isManager() || isSuperAdmin()) ? (
                            <>
                                <Button disabled={mutationLoading} onClick={approveReceipt} variant="primary">
                                    Phê duyệt
                                </Button>
                                <Button disabled={mutationLoading} onClick={() => setRejectOpen(true)} variant="dangerOutline">
                                    Từ chối duyệt
                                </Button>
                            </>
                        ) : null}

                        {receipt.status === "APPROVED" && (isSuperAdmin() || isManager() || isInventoryStaff() || isQc()) ? (
                            <Button disabled={mutationLoading} onClick={startReceiving} variant="primary">
                                Tiếp nhận hàng
                            </Button>
                        ) : null}

                        {receipt.status === "RECEIVING" && isQc() ? (
                            <Button disabled={mutationLoading} onClick={openInspectionModal} variant="primary">
                                Kiểm định số lượng & Chất lượng
                            </Button>
                        ) : null}

                        {receipt.status === "PENDING_EXCEPTION_APPROVAL" && (isManager() || isSuperAdmin()) ? (
                            <Button disabled={mutationLoading} onClick={() => setPostOpen(true)} variant="warning">
                                Duyệt ngoại lệ & Ghi sổ
                            </Button>
                        ) : null}

                        {receipt.status !== "POSTED" &&
                            receipt.status !== "CANCELLED" &&
                            receipt.status !== "REJECTED" &&
                            isOwner ? (
                            <Button disabled={mutationLoading} onClick={() => setCancelOpen(true)} variant="dangerOutline">
                                Hủy phiếu
                            </Button>
                        ) : null}
                    </div>
                </div>

                {/* THANH TIẾN TRÌNH VÒNG ĐỜI STEPPER */}
                <GoodsReceiptLifecycleStepper status={receipt.status} />
            </header>

            {/* THANH TAB NỘI DUNG */}
            <nav className="flex gap-2 overflow-x-auto pb-1">
                {[
                    ["lines", "Dòng hàng"],
                    ...(hasQcCompleted ? [["inspection", "Kiểm định"]] : []),
                    // ["cost", "Giá trị nhập kho"],
                    // ["documents", "Chứng từ liên quan"],
                    // ["evidence", "Ảnh & Biên bản"],
                    ["audit", "Lịch sử xử lý"]
                ].map(([value, label]) => (
                    <button
                        className={`h-10 shrink-0 rounded-lg px-4 text-sm font-black transition-colors ${tab === value
                            ? "bg-[#159734] text-white"
                            : "bg-white text-[#536078] hover:bg-[#f4faf5]"
                            }`}
                        key={value}
                        onClick={() => setTab(value as ReceiptTab)}
                        type="button"
                    >
                        {label}
                    </button>
                ))}
            </nav>

            {/* TAB: DÒNG HÀNG */}
            {tab === "lines" ? (
                <GoodsReceiptLineTable receipt={receipt} />
            ) : null}

            {/* TAB: KIỂM ĐỊNH */}
            {tab === "inspection" && hasQcCompleted ? (
                <GoodsReceiptInspectionTable receipt={receipt} />
            ) : null}

            {/* TAB: LỊCH SỬ XỬ LÝ */}
            {tab === "audit" ? (
                <GoodsReceiptAuditTimeline receipt={receipt} />
            ) : null}

            {/* TAB: GIÁ TRỊ NHẬP KHO */}
            {/* {tab === "cost" ? (
                canShowCost ? (
                    <GoodsReceiptCostTable receipt={receipt} />
                ) : (
                    <div className="rounded-xl border border-[#e8eef0] bg-white p-4 text-sm font-bold text-[#697684]">
                        Tài khoản hiện tại không có quyền xem chi phí giá nhập.
                    </div>
                )
            ) : null} */}

            {/* TAB: CHỨNG TỪ LIÊN QUAN */}
            {/* {tab === "documents" ? (
                <div className="grid gap-3 rounded-xl border border-[#e8eef0] bg-white p-4">
                    <div className="text-sm font-bold text-[#172317]">
                        Mã chứng từ kho: <span className="font-mono text-[#159734]">{receipt.stockDocumentCode || "Chưa ghi sổ"}</span>
                    </div>
                </div>
            ) : null} */}

            {/* INSPECTION MODAL - Kiểm định số lượng & Chất lượng */}
            <GoodsReceiptInspectionModal
                open={inspectionOpen}
                onOpenChange={setInspectionOpen}
                tab={inspectionTab}
                onTabChange={handleInspectionTabChange}
                receiveDraft={receiveDraft}
                onReceiveChange={setReceiveDraft}
                qcDraft={qcDraft}
                onQcChange={setQcDraft}
                qcPage={qcPage}
                onQcPageChange={setQcPage}
                qcPageSize={qcPageSize}
                onQcPageSizeChange={setQcPageSize}
                onReceiveSubmit={submitReceive}
                onQcSubmit={submitQc}
                loading={mutationLoading}
            />

            {/* ============================================================ */}
            {/* 3. MODAL DUYỆT NGOẠI LỆ & GHI SỔ (PENDING_EXCEPTION_APPROVAL) */}
            {/* ============================================================ */}
            {postOpen ? (
                <GoodsReceiptExceptionResolutionModal
                    loading={mutationLoading}
                    onClose={() => setPostOpen(false)}
                    onSubmit={postReceipt}
                    receipt={receipt}
                />
            ) : null}

            {/* ============================================================ */}
            {/* 4. MODAL TỪ CHỐI DUYỆT (REJECT) */}
            {/* ============================================================ */}
            <Dialog open={rejectOpen} onOpenChange={setRejectOpen}>
                <DialogContent className="max-w-[480px]">
                    <DialogHeader>
                        <DialogTitle>Từ chối duyệt phiếu nhập</DialogTitle>
                        <DialogDescription>Nhập lý do từ chối phiếu nhập nguyên liệu này.</DialogDescription>
                    </DialogHeader>
                    <div className="px-6 py-4">
                        <TextArea
                            placeholder="Ví dụ: Sai số lượng đặt, nhà cung cấp chưa xác nhận..."
                            rows={3}
                            value={rejectionReason}
                            onChange={(e) => setRejectionReason(e.target.value)}
                        />
                    </div>
                    <DialogFooter>
                        <Button disabled={mutationLoading} onClick={() => setRejectOpen(false)}>
                            Hủy
                        </Button>
                        <Button disabled={mutationLoading} onClick={() => void rejectReceipt()} variant="danger">
                            {mutationLoading ? "Đang xử lý..." : "Xác nhận từ chối"}
                        </Button>
                    </DialogFooter>
                </DialogContent>
            </Dialog>

            {/* ============================================================ */}
            {/* 5. MODAL HỦY PHIẾU (CANCEL) */}
            {/* ============================================================ */}
            <Dialog open={cancelOpen} onOpenChange={setCancelOpen}>
                <DialogContent className="max-w-[480px]">
                    <DialogHeader>
                        <DialogTitle>Hủy phiếu nhập kho</DialogTitle>
                        <DialogDescription>Bạn có chắc chắn muốn hủy phiếu nhập này không?</DialogDescription>
                    </DialogHeader>
                    <div className="px-6 py-4">
                        <TextArea
                            placeholder="Nhập lý do hủy phiếu (tùy chọn)..."
                            rows={3}
                            value={cancelNote}
                            onChange={(e) => setCancelNote(e.target.value)}
                        />
                    </div>
                    <DialogFooter>
                        <Button disabled={mutationLoading} onClick={() => setCancelOpen(false)}>
                            Quay lại
                        </Button>
                        <Button disabled={mutationLoading} onClick={() => void cancelReceipt()} variant="danger">
                            {mutationLoading ? "Đang xử lý..." : "Xác nhận hủy phiếu"}
                        </Button>
                    </DialogFooter>
                </DialogContent>
            </Dialog>
        </section>
    );
}
