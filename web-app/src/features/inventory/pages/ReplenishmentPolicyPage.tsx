import { StockQuantityInput } from "../components/StockQuantityInput";
import { useNavigate, useSearchParams } from "react-router-dom";
import { routePaths } from "../../../routes/path";
import { Pencil, Save, Upload, X } from "lucide-react";
import { useCallback, useEffect, useMemo, useState } from "react";

import { ListPageHeader } from "../../../components/shared/list/ListPageHeader";
import { TablePagination } from "../../../components/shared/list/TablePagination";
import { Button, IconButton } from "../../../components/ui/Button";
import { ModalShell } from "../../../components/ui/Overlay";
import { SearchInput } from "../../../components/ui/SearchInput";
import { toast } from "../../../components/ui/Toast";
import { replenishmentPolicyApi } from "../services/replenishmentPolicy.api";
import type {
    BulkReplenishmentPolicyItem,
    ReplenishmentPolicyCell,
    ReplenishmentPolicyMatrixRow
} from "../types/replenishment-policy.types";

type PolicyTabType = "PRODUCT_VARIANT" | "INGREDIENT";

interface CellDraft {
    id: string | null;
    minimumStock: string;
    maximumStock: string;
    productionBatchQuantity: string;
    enabled: boolean;
}

interface RowDraft {
    warehouse: CellDraft;
    shelf: CellDraft;
}

function toCellDraft(cell: ReplenishmentPolicyCell | null): CellDraft {
    if (!cell) {
        return {
            id: null,
            minimumStock: "",
            maximumStock: "",
            productionBatchQuantity: "",
            enabled: true
        };
    }
    return {
        id: cell.id,
        minimumStock: String(cell.minimumStock),
        maximumStock:
            cell.maximumStock !== null && cell.maximumStock !== undefined
                ? String(cell.maximumStock)
                : "",
        productionBatchQuantity:
            cell.productionBatchQuantity !== null && cell.productionBatchQuantity !== undefined
                ? String(cell.productionBatchQuantity)
                : "",
        enabled: cell.enabled
    };
}

function toRowDraft(row: ReplenishmentPolicyMatrixRow): RowDraft {
    return {
        warehouse: toCellDraft(row.warehousePolicy),
        shelf: toCellDraft(row.shelfPolicy)
    };
}

function isCellEqual(a: CellDraft, b: CellDraft): boolean {
    return (
        a.minimumStock.trim() === b.minimumStock.trim() &&
        a.maximumStock.trim() === b.maximumStock.trim() &&
        a.productionBatchQuantity.trim() === b.productionBatchQuantity.trim() &&
        a.enabled === b.enabled
    );
}

function getErrorMessage(error: unknown, fallback: string): string {
    if (error && typeof error === "object" && "message" in error) {
        const message = (error as { message?: unknown }).message;
        if (typeof message === "string" && message.trim()) {
            return message;
        }
    }
    return fallback;
}

function validateCell(label: string, cell: CellDraft): string | null {
    const minStr = cell.minimumStock.trim();
    const maxStr = cell.maximumStock.trim();
    const batchStr = cell.productionBatchQuantity.trim();

    if (minStr === "" && maxStr === "" && batchStr === "") {
        return null;
    }
    if (minStr === "") {
        return `${label}: vui lòng nhập Tồn tối thiểu khi đã nhập Tồn tối đa hoặc SL lô sản xuất.`;
    }
    const minVal = Number(minStr);
    if (Number.isNaN(minVal) || minVal < 0) {
        return `${label}: Tồn tối thiểu phải lớn hơn hoặc bằng 0.`;
    }
    if (maxStr !== "") {
        const maxVal = Number(maxStr);
        if (Number.isNaN(maxVal) || maxVal <= minVal) {
            return `${label}: Tồn tối đa phải lớn hơn Tồn tối thiểu.`;
        }
    }
    if (batchStr !== "") {
        const batchVal = Number(batchStr);
        if (Number.isNaN(batchVal) || batchVal <= 0) {
            return `${label}: SL lô sản xuất phải lớn hơn 0.`;
        }
    }
    return null;
}

export function ReplenishmentPolicyPage() {
    const navigate = useNavigate();
    const [params] = useSearchParams();
    const [activeTab, setActiveTab] = useState<PolicyTabType>(
        params.get("type") === "INGREDIENT" ? "INGREDIENT" : "PRODUCT_VARIANT"
    );
    const [rows, setRows] = useState<ReplenishmentPolicyMatrixRow[]>([]);
    const [drafts, setDrafts] = useState<Record<string, RowDraft>>({});
    const [loading, setLoading] = useState(false);
    const [savingAll, setSavingAll] = useState(false);
    const [selectedIds, setSelectedIds] = useState<string[]>([]);
    const [bulkEditOpen, setBulkEditOpen] = useState(false);
    const [bulkApplyWarehouse, setBulkApplyWarehouse] = useState(true);
    const [bulkWarehouseMin, setBulkWarehouseMin] = useState("");
    const [bulkWarehouseMax, setBulkWarehouseMax] = useState("");
    const [bulkWarehouseBatch, setBulkWarehouseBatch] = useState("");
    const [bulkWarehouseEnabled, setBulkWarehouseEnabled] = useState(true);
    const [bulkApplyShelf, setBulkApplyShelf] = useState(false);
    const [bulkShelfMin, setBulkShelfMin] = useState("");
    const [bulkShelfMax, setBulkShelfMax] = useState("");
    const [bulkShelfEnabled, setBulkShelfEnabled] = useState(true);
    const [bulkSubmitting, setBulkSubmitting] = useState(false);

    const [search, setSearch] = useState("");
    const [page, setPage] = useState(1);
    const [pageSize, setPageSize] = useState(20);
    const [totalPages, setTotalPages] = useState(0);
    const [totalElements, setTotalElements] = useState(0);

    const showShelfColumns = activeTab === "PRODUCT_VARIANT";

    const loadMatrix = useCallback(async (signal?: AbortSignal) => {
        setLoading(true);
        try {
            const response = await replenishmentPolicyApi.matrix({
                search: search.trim() || undefined,
                itemType: activeTab,
                page: page - 1,
                size: pageSize
            });
            if (signal?.aborted) return;
            setRows(response.content);
            const nextDrafts: Record<string, RowDraft> = {};
            for (const row of response.content) {
                nextDrafts[row.inventoryItemId] = toRowDraft(row);
            }
            setDrafts(nextDrafts);
            setSelectedIds([]);
            setTotalPages(response.totalPages);
            setTotalElements(response.totalElements);
        } catch (error) {
            if (signal?.aborted) return;
            toast.error(getErrorMessage(error, "Không thể tải bảng ma trận ngưỡng tồn."));
        } finally {
            if (!signal?.aborted) setLoading(false);
        }
    }, [search, activeTab, page, pageSize]);

    useEffect(() => {
        const controller = new AbortController();
        const timer = window.setTimeout(() => void loadMatrix(controller.signal), search ? 200 : 0);
        return () => {
            window.clearTimeout(timer);
            controller.abort();
        };
    }, [loadMatrix, search]);

    const originalsById = useMemo(() => {
        const map: Record<string, RowDraft> = {};
        for (const row of rows) {
            map[row.inventoryItemId] = toRowDraft(row);
        }
        return map;
    }, [rows]);

    const dirtyRowIds = useMemo(() => {
        return rows
            .filter((row) => {
                const draft = drafts[row.inventoryItemId];
                const orig = originalsById[row.inventoryItemId];
                if (!draft || !orig) return false;
                const warehouseChanged = !isCellEqual(draft.warehouse, orig.warehouse);
                const shelfChanged = showShelfColumns && !isCellEqual(draft.shelf, orig.shelf);
                return warehouseChanged || shelfChanged;
            })
            .map((row) => row.inventoryItemId);
    }, [rows, drafts, originalsById, showShelfColumns]);

    const handleTabChange = (nextTab: PolicyTabType) => {
        if (nextTab === activeTab) return;
        setActiveTab(nextTab);
        setSelectedIds([]);
        setPage(1);
    };

    const selectedIdSet = useMemo(() => new Set(selectedIds), [selectedIds]);
    const allPageSelected =
        rows.length > 0 && rows.every((row) => selectedIdSet.has(row.inventoryItemId));

    const toggleSelectAll = () => {
        if (allPageSelected) {
            setSelectedIds([]);
        } else {
            setSelectedIds(rows.map((row) => row.inventoryItemId));
        }
    };

    const toggleSelectRow = (itemId: string) => {
        setSelectedIds((prev) =>
            prev.includes(itemId) ? prev.filter((id) => id !== itemId) : [...prev, itemId]
        );
    };

    const openBulkEditModal = () => {
        setBulkApplyWarehouse(true);
        setBulkWarehouseMin("");
        setBulkWarehouseMax("");
        setBulkWarehouseBatch("");
        setBulkWarehouseEnabled(true);
        setBulkApplyShelf(false);
        setBulkShelfMin("");
        setBulkShelfMax("");
        setBulkShelfEnabled(true);
        setBulkEditOpen(true);
    };

    const handleBulkEditSubmit = async () => {
        if (selectedIds.length === 0) return;
        if (!bulkApplyWarehouse && (!showShelfColumns || !bulkApplyShelf)) {
            toast.error("Vui lòng chọn ít nhất một nhóm cấu hình để áp dụng.");
            return;
        }

        const whDraft: CellDraft = {
            id: null,
            minimumStock: bulkWarehouseMin,
            maximumStock: bulkWarehouseMax,
            productionBatchQuantity: showShelfColumns ? bulkWarehouseBatch : "",
            enabled: bulkWarehouseEnabled
        };
        const shelfDraft: CellDraft = {
            id: null,
            minimumStock: bulkShelfMin,
            maximumStock: bulkShelfMax,
            productionBatchQuantity: "",
            enabled: bulkShelfEnabled
        };

        if (bulkApplyWarehouse) {
            const err = validateCell("Trong Kho (WAREHOUSE)", whDraft);
            if (err) {
                toast.error(err);
                return;
            }
        }
        if (showShelfColumns && bulkApplyShelf) {
            const err = validateCell("Trên Kệ (SHELF)", shelfDraft);
            if (err) {
                toast.error(err);
                return;
            }
        }

        const toBulkItem = (
            itemId: string,
            locationType: "WAREHOUSE" | "SHELF",
            cell: CellDraft
        ): BulkReplenishmentPolicyItem => {
            const minStr = cell.minimumStock.trim();
            const maxStr = cell.maximumStock.trim();
            const batchStr = cell.productionBatchQuantity.trim();
            return {
                inventoryItemId: itemId,
                locationType,
                minimumStock: minStr === "" ? null : Number(minStr),
                maximumStock: maxStr === "" ? null : Number(maxStr),
                productionBatchQuantity:
                    locationType === "WAREHOUSE" && showShelfColumns && batchStr !== ""
                        ? Number(batchStr)
                        : null,
                enabled: cell.enabled
            };
        };

        setBulkSubmitting(true);
        try {
            const items: BulkReplenishmentPolicyItem[] = [];
            for (const itemId of selectedIds) {
                if (bulkApplyWarehouse) {
                    items.push(toBulkItem(itemId, "WAREHOUSE", whDraft));
                }
                if (showShelfColumns && bulkApplyShelf) {
                    items.push(toBulkItem(itemId, "SHELF", shelfDraft));
                }
            }
            await replenishmentPolicyApi.bulkUpsert({ items });
            toast.success(`Đã cập nhật hàng loạt cho ${selectedIds.length} mặt hàng.`);
            setBulkEditOpen(false);
            await loadMatrix();
        } catch (error) {
            toast.error(getErrorMessage(error, "Có lỗi khi chỉnh sửa hàng loạt chính sách."));
        } finally {
            setBulkSubmitting(false);
        }
    };

    const updateCell = (
        itemId: string,
        locationKey: "warehouse" | "shelf",
        patch: Partial<CellDraft>
    ) => {
        setDrafts((prev) => {
            const current = prev[itemId];
            if (!current) return prev;
            return {
                ...prev,
                [itemId]: {
                    ...current,
                    [locationKey]: {
                        ...current[locationKey],
                        ...patch
                    }
                }
            };
        });
    };

    const handleSaveAll = async () => {
        if (dirtyRowIds.length === 0) return;

        const items: BulkReplenishmentPolicyItem[] = [];
        for (const itemId of dirtyRowIds) {
            const row = rows.find((r) => r.inventoryItemId === itemId);
            const draft = drafts[itemId];
            const orig = originalsById[itemId];
            if (!row || !draft || !orig) continue;

            const whErr = validateCell(`${row.itemName} (Trong Kho)`, draft.warehouse);
            if (whErr) {
                toast.error(whErr);
                return;
            }
            if (showShelfColumns) {
                const shelfErr = validateCell(`${row.itemName} (Trên Kệ)`, draft.shelf);
                if (shelfErr) {
                    toast.error(shelfErr);
                    return;
                }
            }

            if (!isCellEqual(draft.warehouse, orig.warehouse)) {
                const minStr = draft.warehouse.minimumStock.trim();
                const maxStr = draft.warehouse.maximumStock.trim();
                const batchStr = draft.warehouse.productionBatchQuantity.trim();
                items.push({
                    inventoryItemId: itemId,
                    locationType: "WAREHOUSE",
                    minimumStock: minStr === "" ? null : Number(minStr),
                    maximumStock: maxStr === "" ? null : Number(maxStr),
                    productionBatchQuantity:
                        showShelfColumns && batchStr !== "" ? Number(batchStr) : null,
                    enabled: draft.warehouse.enabled
                });
            }
            if (showShelfColumns && !isCellEqual(draft.shelf, orig.shelf)) {
                const minStr = draft.shelf.minimumStock.trim();
                const maxStr = draft.shelf.maximumStock.trim();
                items.push({
                    inventoryItemId: itemId,
                    locationType: "SHELF",
                    minimumStock: minStr === "" ? null : Number(minStr),
                    maximumStock: maxStr === "" ? null : Number(maxStr),
                    enabled: draft.shelf.enabled
                });
            }
        }

        if (items.length === 0) return;

        setSavingAll(true);
        try {
            await replenishmentPolicyApi.bulkUpsert({ items });
            toast.success(`Đã lưu ${dirtyRowIds.length} mặt hàng thay đổi.`);
            await loadMatrix();
        } catch (error) {
            toast.error(getErrorMessage(error, "Có lỗi khi lưu hàng loạt chính sách."));
        } finally {
            setSavingAll(false);
        }
    };

    const renderNumberInput = (
        value: string,
        placeholder: string,
        onChange: (next: string) => void,
        disabled: boolean
    ) => (
        <StockQuantityInput
            step="0.01"
            min="0"
            value={value}
            placeholder={placeholder}
            disabled={disabled}
            onValueChange={onChange}
            className="w-full min-w-[76px] rounded border border-stone-200 bg-white px-2 py-1 text-right text-sm text-stone-900 placeholder:text-stone-300 focus:border-emerald-600 focus:outline-none focus:ring-1 focus:ring-emerald-600 disabled:bg-stone-50"
        />
    );

    const totalColumnCount = showShelfColumns ? 10 : 6;

    return (
        <div className="space-y-4">
            <ListPageHeader
                title="Chính sách ngưỡng tồn kho"
                description={
                    showShelfColumns
                        ? "Bảng caro cấu hình ngưỡng tồn tối thiểu / tối đa Trong Kho và Trên Kệ cho Mặt hàng."
                        : "Bảng caro cấu hình ngưỡng tồn tối thiểu / tối đa Trong Kho cho Nguyên liệu."
                }
                actions={
                        <div className="flex flex-wrap items-center gap-2">
                            <Button variant="secondary" disabled={loading || savingAll || bulkSubmitting}
                                onClick={() => {
                                    if (dirtyRowIds.length && !window.confirm("Bỏ thay đổi chưa lưu để nhập Excel?")) return;
                                    navigate(`${routePaths.inventoryReplenishmentPolicies}/import?type=${activeTab}`);
                                }}>
                                <Upload className="h-4 w-4" /> Nhập Excel
                            </Button>
                            {selectedIds.length > 0 && (
                                <Button
                                    variant="secondary"
                                    onClick={openBulkEditModal}
                                    disabled={savingAll || bulkSubmitting}
                                >
                                    <Pencil className="h-4 w-4" />
                                    Chỉnh sửa hàng loạt ({selectedIds.length})
                                </Button>
                            )}
                            {dirtyRowIds.length > 0 && (
                                <Button onClick={handleSaveAll} disabled={savingAll || bulkSubmitting}>
                                    <Save className="h-4 w-4" />
                                    {savingAll
                                        ? "Đang lưu..."
                                        : `Lưu tất cả (${dirtyRowIds.length})`}
                                </Button>
                            )}
                        </div>
                }
            />

            <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-stone-200 bg-white p-3 shadow-sm">
                <div className="inline-flex rounded-lg border border-stone-200 bg-stone-100 p-1">
                    <button
                        type="button"
                        onClick={() => handleTabChange("PRODUCT_VARIANT")}
                        className={`rounded-md px-4 py-1.5 text-sm font-medium transition-colors ${
                            activeTab === "PRODUCT_VARIANT"
                                ? "bg-white text-emerald-800 shadow-sm"
                                : "text-stone-600 hover:text-stone-900"
                        }`}
                    >
                        Mặt hàng (Kho &amp; Kệ)
                    </button>
                    <button
                        type="button"
                        onClick={() => handleTabChange("INGREDIENT")}
                        className={`rounded-md px-4 py-1.5 text-sm font-medium transition-colors ${
                            activeTab === "INGREDIENT"
                                ? "bg-white text-emerald-800 shadow-sm"
                                : "text-stone-600 hover:text-stone-900"
                        }`}
                    >
                        Nguyên liệu (Chỉ Kho)
                    </button>
                </div>

                <div className="w-full sm:w-80">
                    <SearchInput
                        value={search}
                        onChange={(value) => {
                            setSearch(value);
                            setPage(1);
                        }}
                        placeholder={
                            showShelfColumns
                                ? "Tìm theo mã hoặc tên sản phẩm..."
                                : "Tìm theo mã hoặc tên nguyên liệu..."
                        }
                    />
                </div>
            </div>

            <div className="overflow-hidden rounded-xl border border-stone-300 bg-white shadow-sm">
                <div className="overflow-x-auto">
                    <table className="min-w-full border-collapse text-sm">
                        <thead>
                            <tr>
                                <th
                                    rowSpan={2}
                                    className="w-10 border border-stone-300 bg-stone-100 px-2.5 py-2.5 text-center"
                                >
                                    <input
                                        type="checkbox"
                                        aria-label="Chọn tất cả trên trang"
                                        checked={allPageSelected}
                                        onChange={toggleSelectAll}
                                        disabled={loading || rows.length === 0}
                                        className="h-4 w-4 cursor-pointer rounded border-stone-300 text-emerald-600 focus:ring-emerald-500"
                                    />
                                </th>
                                <th
                                    rowSpan={2}
                                    className="border border-stone-300 bg-stone-100 px-3 py-2.5 text-left text-xs font-semibold uppercase tracking-wide text-stone-700"
                                >
                                    {showShelfColumns ? "Mặt hàng" : "Nguyên liệu"}
                                </th>
                                <th
                                    rowSpan={2}
                                    className="border border-stone-300 bg-stone-100 px-3 py-2.5 text-center text-xs font-semibold uppercase tracking-wide text-stone-700"
                                >
                                    Đơn vị
                                </th>
                                <th
                                    colSpan={showShelfColumns ? 4 : 3}
                                    className="border border-stone-300 bg-amber-50 px-3 py-2 text-center text-xs font-bold uppercase tracking-wide text-amber-900"
                                >
                                    Trong Kho (WAREHOUSE)
                                </th>
                                {showShelfColumns && (
                                    <th
                                        colSpan={3}
                                        className="border border-stone-300 bg-sky-50 px-3 py-2 text-center text-xs font-bold uppercase tracking-wide text-sky-900"
                                    >
                                        Trên Kệ (SHELF)
                                    </th>
                                )}
                            </tr>
                            <tr>
                                <th className="border border-stone-300 bg-amber-50/60 px-2.5 py-2 text-right text-xs font-semibold text-amber-900">
                                    Tồn tối thiểu
                                </th>
                                <th className="border border-stone-300 bg-amber-50/60 px-2.5 py-2 text-right text-xs font-semibold text-amber-900">
                                    Tồn tối đa
                                </th>
                                {showShelfColumns && (
                                    <th className="border border-stone-300 bg-amber-50/60 px-2.5 py-2 text-right text-xs font-semibold text-amber-900">
                                        SL lô SX
                                    </th>
                                )}
                                <th className="border border-stone-300 bg-amber-50/60 px-2 py-2 text-center text-xs font-semibold text-amber-900">
                                    Bật
                                </th>
                                {showShelfColumns && (
                                    <>
                                        <th className="border border-stone-300 bg-sky-50/60 px-2.5 py-2 text-right text-xs font-semibold text-sky-900">
                                            Tồn tối thiểu
                                        </th>
                                        <th className="border border-stone-300 bg-sky-50/60 px-2.5 py-2 text-right text-xs font-semibold text-sky-900">
                                            Tồn tối đa
                                        </th>
                                        <th className="border border-stone-300 bg-sky-50/60 px-2 py-2 text-center text-xs font-semibold text-sky-900">
                                            Bật
                                        </th>
                                    </>
                                )}
                            </tr>
                        </thead>
                        <tbody>
                            {loading ? (
                                <tr>
                                    <td
                                        colSpan={totalColumnCount}
                                        className="border border-stone-200 px-4 py-10 text-center text-stone-500"
                                    >
                                        Đang tải bảng ma trận ngưỡng tồn...
                                    </td>
                                </tr>
                            ) : rows.length === 0 ? (
                                <tr>
                                    <td
                                        colSpan={totalColumnCount}
                                        className="border border-stone-200 px-4 py-10 text-center text-stone-500"
                                    >
                                        Không tìm thấy dữ liệu phù hợp.
                                    </td>
                                </tr>
                            ) : (
                                rows.map((row) => {
                                    const itemId = row.inventoryItemId;
                                    const draft = drafts[itemId] ?? toRowDraft(row);
                                    const orig = originalsById[itemId] ?? toRowDraft(row);
                                    const isDirty =
                                        !isCellEqual(draft.warehouse, orig.warehouse) ||
                                        (showShelfColumns && !isCellEqual(draft.shelf, orig.shelf));
                                    const isSaving = savingAll || bulkSubmitting;
                                    const isSelected = selectedIdSet.has(itemId);

                                    return (
                                        <tr
                                            key={itemId}
                                            className={
                                                isDirty
                                                    ? "bg-emerald-50/40"
                                                    : isSelected
                                                      ? "bg-stone-50"
                                                      : "hover:bg-stone-50/70"
                                            }
                                        >
                                            <td className="border border-stone-300 px-2.5 py-2 text-center">
                                                <input
                                                    type="checkbox"
                                                    aria-label={`Chọn ${row.itemName}`}
                                                    checked={isSelected}
                                                    disabled={isSaving}
                                                    onChange={() => toggleSelectRow(itemId)}
                                                    className="h-4 w-4 cursor-pointer rounded border-stone-300 text-emerald-600 focus:ring-emerald-500"
                                                />
                                            </td>
                                            <td className="border border-stone-300 px-3 py-2">
                                                <div className="font-medium text-stone-900">
                                                    {row.itemName}
                                                </div>
                                                <div className="text-xs text-stone-500">
                                                    {row.itemCode}
                                                </div>
                                            </td>

                                            <td className="border border-stone-300 px-3 py-2 text-center text-sm">
                                                {row.unitSymbol || "—"}
                                            </td>

                                            {/* WAREHOUSE */}
                                            <td className="border border-stone-300 bg-amber-50/15 p-1.5">
                                                {renderNumberInput(
                                                    draft.warehouse.minimumStock,
                                                    "—",
                                                    (val) =>
                                                        updateCell(itemId, "warehouse", {
                                                            minimumStock: val
                                                        }),
                                                    isSaving
                                                )}
                                            </td>
                                            <td className="border border-stone-300 bg-amber-50/15 p-1.5">
                                                {renderNumberInput(
                                                    draft.warehouse.maximumStock,
                                                    "—",
                                                    (val) =>
                                                        updateCell(itemId, "warehouse", {
                                                            maximumStock: val
                                                        }),
                                                    isSaving
                                                )}
                                            </td>
                                            {showShelfColumns && (
                                                <td className="border border-stone-300 bg-amber-50/15 p-1.5">
                                                    {renderNumberInput(
                                                        draft.warehouse.productionBatchQuantity,
                                                        "—",
                                                        (val) =>
                                                            updateCell(itemId, "warehouse", {
                                                                productionBatchQuantity: val
                                                            }),
                                                        isSaving
                                                    )}
                                                </td>
                                            )}
                                            <td className="border border-stone-300 bg-amber-50/15 p-1.5 text-center">
                                                <input
                                                    type="checkbox"
                                                    aria-label={`Bật ngưỡng kho cho ${row.itemName}`}
                                                    checked={draft.warehouse.enabled}
                                                    disabled={isSaving}
                                                    onChange={(event) =>
                                                        updateCell(itemId, "warehouse", {
                                                            enabled: event.target.checked
                                                        })
                                                    }
                                                    className="h-4 w-4 cursor-pointer rounded border-stone-300 text-amber-600 focus:ring-amber-500"
                                                />
                                            </td>

                                            {/* SHELF (only for PRODUCT_VARIANT) */}
                                            {showShelfColumns && (
                                                <>
                                                    <td className="border border-stone-300 bg-sky-50/15 p-1.5">
                                                        {renderNumberInput(
                                                            draft.shelf.minimumStock,
                                                            "—",
                                                            (val) =>
                                                                updateCell(itemId, "shelf", {
                                                                    minimumStock: val
                                                                }),
                                                            isSaving
                                                        )}
                                                    </td>
                                                    <td className="border border-stone-300 bg-sky-50/15 p-1.5">
                                                        {renderNumberInput(
                                                            draft.shelf.maximumStock,
                                                            "—",
                                                            (val) =>
                                                                updateCell(itemId, "shelf", {
                                                                    maximumStock: val
                                                                }),
                                                            isSaving
                                                        )}
                                                    </td>
                                                    <td className="border border-stone-300 bg-sky-50/15 p-1.5 text-center">
                                                        <input
                                                            type="checkbox"
                                                            aria-label={`Bật ngưỡng kệ cho ${row.itemName}`}
                                                            checked={draft.shelf.enabled}
                                                            disabled={isSaving}
                                                            onChange={(event) =>
                                                                updateCell(itemId, "shelf", {
                                                                    enabled: event.target.checked
                                                                })
                                                            }
                                                            className="h-4 w-4 cursor-pointer rounded border-stone-300 text-sky-600 focus:ring-sky-500"
                                                        />
                                                    </td>
                                                </>
                                            )}
                                        </tr>
                                    );
                                })
                            )}
                        </tbody>
                    </table>
                </div>

                <TablePagination
                    page={page}
                    totalPages={totalPages}
                    totalItems={totalElements}
                    pageSize={pageSize}
                    itemLabel={showShelfColumns ? "sản phẩm" : "nguyên liệu"}
                    onPageChange={setPage}
                    pageSizeOptions={[10, 20, 30, 50]}
                    onPageSizeChange={(nextSize) => {
                        setPageSize(nextSize);
                        setPage(1);
                    }}
                    disabled={loading}
                />
            </div>

            {bulkEditOpen && (
                <ModalShell
                    ariaLabel="Chỉnh sửa hàng loạt chính sách ngưỡng tồn kho"
                    onClose={() => {
                        if (!bulkSubmitting) setBulkEditOpen(false);
                    }}
                    className="max-w-lg p-6"
                >
                    <div className="flex items-start justify-between gap-3 border-b border-stone-200 pb-4">
                        <div>
                            <h2 className="text-lg font-bold text-stone-900">
                                Chỉnh sửa hàng loạt ({selectedIds.length} mục)
                            </h2>
                            <p className="mt-1 text-xs text-stone-500">
                                Áp dụng ngưỡng tồn kho cho các mặt hàng đã chọn. Để trống cả Tồn tối thiểu và Tồn tối đa để xóa ngưỡng.
                            </p>
                        </div>
                        <IconButton
                            aria-label="Đóng"
                            disabled={bulkSubmitting}
                            onClick={() => setBulkEditOpen(false)}
                        >
                            <X className="h-4 w-4" />
                        </IconButton>
                    </div>

                    <div className="mt-4 space-y-4">
                        <div className="rounded-lg border border-amber-200 bg-amber-50/40 p-3.5 space-y-3">
                            <label className="flex items-center gap-2 text-sm font-semibold text-amber-900 cursor-pointer">
                                <input
                                    type="checkbox"
                                    checked={bulkApplyWarehouse}
                                    onChange={(e) => setBulkApplyWarehouse(e.target.checked)}
                                    disabled={bulkSubmitting}
                                    className="h-4 w-4 rounded border-stone-300 text-amber-600 focus:ring-amber-500"
                                />
                                Áp dụng cho Trong Kho (WAREHOUSE)
                            </label>
                            {bulkApplyWarehouse && (
                                <div className={`grid grid-cols-1 gap-3 ${showShelfColumns ? "sm:grid-cols-4" : "sm:grid-cols-3"}`}>
                                    <div>
                                        <label className="mb-1 block text-xs font-medium text-stone-700">
                                            Tồn tối thiểu
                                        </label>
                                        {renderNumberInput(
                                            bulkWarehouseMin,
                                            "—",
                                            setBulkWarehouseMin,
                                            bulkSubmitting
                                        )}
                                    </div>
                                    <div>
                                        <label className="mb-1 block text-xs font-medium text-stone-700">
                                            Tồn tối đa
                                        </label>
                                        {renderNumberInput(
                                            bulkWarehouseMax,
                                            "—",
                                            setBulkWarehouseMax,
                                            bulkSubmitting
                                        )}
                                    </div>
                                    {showShelfColumns && (
                                        <div>
                                            <label className="mb-1 block text-xs font-medium text-stone-700">
                                                SL lô SX
                                            </label>
                                            {renderNumberInput(
                                                bulkWarehouseBatch,
                                                "—",
                                                setBulkWarehouseBatch,
                                                bulkSubmitting
                                            )}
                                        </div>
                                    )}
                                    <div className="flex items-end pb-1.5">
                                        <label className="flex items-center gap-2 text-xs font-medium text-stone-700 cursor-pointer">
                                            <input
                                                type="checkbox"
                                                checked={bulkWarehouseEnabled}
                                                onChange={(e) => setBulkWarehouseEnabled(e.target.checked)}
                                                disabled={bulkSubmitting}
                                                className="h-4 w-4 rounded border-stone-300 text-amber-600 focus:ring-amber-500"
                                            />
                                            Bật ngưỡng
                                        </label>
                                    </div>
                                </div>
                            )}
                        </div>

                        {showShelfColumns && (
                            <div className="rounded-lg border border-sky-200 bg-sky-50/40 p-3.5 space-y-3">
                                <label className="flex items-center gap-2 text-sm font-semibold text-sky-900 cursor-pointer">
                                    <input
                                        type="checkbox"
                                        checked={bulkApplyShelf}
                                        onChange={(e) => setBulkApplyShelf(e.target.checked)}
                                        disabled={bulkSubmitting}
                                        className="h-4 w-4 rounded border-stone-300 text-sky-600 focus:ring-sky-500"
                                    />
                                    Áp dụng cho Trên Kệ (SHELF)
                                </label>
                                {bulkApplyShelf && (
                                    <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
                                        <div>
                                            <label className="mb-1 block text-xs font-medium text-stone-700">
                                                Tồn tối thiểu
                                            </label>
                                            {renderNumberInput(
                                                bulkShelfMin,
                                                "—",
                                                setBulkShelfMin,
                                                bulkSubmitting
                                            )}
                                        </div>
                                        <div>
                                            <label className="mb-1 block text-xs font-medium text-stone-700">
                                                Tồn tối đa
                                            </label>
                                            {renderNumberInput(
                                                bulkShelfMax,
                                                "—",
                                                setBulkShelfMax,
                                                bulkSubmitting
                                            )}
                                        </div>
                                        <div className="flex items-end pb-1.5">
                                            <label className="flex items-center gap-2 text-xs font-medium text-stone-700 cursor-pointer">
                                                <input
                                                    type="checkbox"
                                                    checked={bulkShelfEnabled}
                                                    onChange={(e) => setBulkShelfEnabled(e.target.checked)}
                                                    disabled={bulkSubmitting}
                                                    className="h-4 w-4 rounded border-stone-300 text-sky-600 focus:ring-sky-500"
                                                />
                                                Bật ngưỡng
                                            </label>
                                        </div>
                                    </div>
                                )}
                            </div>
                        )}
                    </div>

                    <div className="mt-6 flex items-center justify-end gap-2 border-t border-stone-200 pt-4">
                        <Button
                            variant="secondary"
                            disabled={bulkSubmitting}
                            onClick={() => setBulkEditOpen(false)}
                        >
                            Hủy
                        </Button>
                        <Button
                            disabled={bulkSubmitting}
                            onClick={handleBulkEditSubmit}
                        >
                            <Save className="h-4 w-4" />
                            {bulkSubmitting ? "Đang lưu..." : "Áp dụng & Lưu"}
                        </Button>
                    </div>
                </ModalShell>
            )}
        </div>
    );
}
