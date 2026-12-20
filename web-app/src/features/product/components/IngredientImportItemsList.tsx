import { ChevronDown, ChevronUp, Trash2 } from "lucide-react";
import { useEffect, useState } from "react";

import { Button } from "../../../components/ui/Button";
import { NativeSelect, TextInput } from "../../../components/ui/Field";
import { StatusBadge } from "../../../components/ui/StatusBadge";
import type { ImportItemsListProps } from "./ImportBatchPanel";
import { unitApi } from "../services/unit.api";
import type { ImportBatchItem } from "../types/import-batch.types";
import type { Unit } from "../types/product.types";
import { SearchableDropdown } from "../../manufacturing/components/shared/SearchableDropdown";
import { useLookupDropdown } from "../../manufacturing/components/shared/useLookupDropdown";

interface ItemRowProps {
    item: ImportBatchItem;
    editable: boolean;
    expanded: boolean;
    onToggle(): void;
    onSave(payload: Record<string, unknown>): Promise<void>;
    onDelete(): Promise<void>;
    units: Unit[];
}

function ItemRow({ item, editable, expanded, onToggle, onSave, onDelete, units }: ItemRowProps) {
    const [name, setName] = useState(String(item.payload.name ?? ""));
    const [unitId, setUnitId] = useState(item.payload.unitId ? String(item.payload.unitId) : "");
    const [status, setStatus] = useState(String(item.payload.status ?? "ACTIVE"));
    const [purchasePricePerUnit, setPurchasePricePerUnit] = useState(String(item.payload.purchasePricePerUnit ?? ""));
    const [retailPricePerUnit, setRetailPricePerUnit] = useState(String(item.payload.retailPricePerUnit ?? ""));
    const [ingredientType, setIngredientType] = useState(String(item.payload.type ?? 1));
    const isUpdate = item.payload.importMode === "UPDATE";
    const code = item.payload.ingredientCode ? String(item.payload.ingredientCode) : "";
    const [saving, setSaving] = useState(false);

    useEffect(() => {
        setName(String(item.payload.name ?? ""));
        setUnitId(item.payload.unitId ? String(item.payload.unitId) : "");
        setStatus(String(item.payload.status ?? "ACTIVE"));
        setPurchasePricePerUnit(String(item.payload.purchasePricePerUnit ?? ""));
        setRetailPricePerUnit(String(item.payload.retailPricePerUnit ?? ""));
        setIngredientType(String(item.payload.type ?? 1));
    }, [item]);

    const errorByField = new Map(item.validationErrors.map((e) => [e.field, e.message]));
    const isValid = item.validationErrors.length === 0;
    const unitSymbol = units.find((u) => u.id === unitId)?.symbol;
    const baseUnitDropdown = useLookupDropdown(unitApi.lookupBases, {
        enabled: expanded && editable,
        selectedIds: [unitId],
        fetchByIds: unitApi.lookupByIds
    });

    async function handleSave() {
        setSaving(true);
        try {
            await onSave({
                ...item.payload,
                name,
                unitId: unitId || null,
                purchasePricePerUnit: purchasePricePerUnit === "" ? null : Number(purchasePricePerUnit),
                clearPurchasePrice: purchasePricePerUnit === "" && item.payload.purchasePricePerUnit != null,
                retailPricePerUnit: retailPricePerUnit === "" ? null : Number(retailPricePerUnit),
                type: Number(ingredientType),
                status
            });
        } finally {
            setSaving(false);
        }
    }

    return (
        <div className="overflow-hidden rounded-xl border border-pos-border bg-white">
            <button
                className="flex w-full items-center justify-between gap-3 px-4 py-3 text-left hover:bg-neutral-50"
                onClick={onToggle}
                type="button"
            >
                <div className="flex min-w-0 items-center gap-3">
                    {expanded ? <ChevronUp size={16} aria-hidden="true" /> : <ChevronDown size={16} aria-hidden="true" />}
                    <div className="min-w-0">
                        <div className="truncate font-bold text-[#172317]">{name || `Dòng ${item.rowIndex}`}</div>
                        <div className="truncate text-xs text-[#697684]">{unitSymbol ?? "Chưa chọn đơn vị"}</div>
                    </div>
                </div>
                <div className="flex shrink-0 items-center gap-1.5">
                    <StatusBadge tone={isUpdate ? "info" : "neutral"}>{isUpdate ? "Cập nhật" : "Tạo mới"}</StatusBadge>
                    {item.occurrenceCount > 1 ? (
                        <StatusBadge tone="warning">
                            Trùng {item.occurrenceCount} dòng — đã gộp
                        </StatusBadge>
                    ) : null}
                    <StatusBadge tone={isValid ? "success" : "danger"}>
                        {isValid ? "Hợp lệ" : `${item.validationErrors.length} lỗi`}
                    </StatusBadge>
                </div>
            </button>

            {expanded ? (
                <div className="grid gap-3 border-t border-pos-border p-4">
                    {code || errorByField.get("ingredientCode") ? (
                        <div
                            className={`rounded-lg border p-3 text-xs font-bold ${
                                errorByField.get("ingredientCode")
                                    ? "border-red-200 bg-red-50 text-red-600"
                                    : "border-sky-200 bg-sky-50 text-sky-800"
                            }`}
                        >
                            {code ? `Mã nguyên liệu: ${code}` : null}
                            {errorByField.get("ingredientCode") ? <p>{errorByField.get("ingredientCode")}</p> : null}
                        </div>
                    ) : null}
                    {item.occurrenceCount > 1 ? (
                        <div className="rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs font-bold text-amber-700">
                            Dòng này xuất hiện {item.occurrenceCount} lần giống hệt nhau trong file Excel gốc — hệ thống đã tự
                            gộp thành 1 dòng duy nhất.
                        </div>
                    ) : null}

                    <div className="grid grid-cols-1 items-start gap-3 md:grid-cols-2">
                        <div className="grid gap-1.5">
                            <label className="text-xs font-bold text-[#536078]">Tên nguyên liệu *</label>
                            <TextInput
                                disabled={!editable}
                                onChange={(e) => setName(e.target.value)}
                                type="text"
                                value={name}
                            />
                            {errorByField.get("name") ? (
                                <p className="text-xs font-bold text-red-600">{errorByField.get("name")}</p>
                            ) : null}
                        </div>
                        <label className="grid gap-1.5 text-xs font-bold text-[#536078]">
                            Loại nguyên liệu
                            <NativeSelect disabled={!editable} value={ingredientType}
                                onChange={(e) => setIngredientType(e.target.value)}>
                                <option value="1">Nguyên liệu trà</option>
                                <option value="2">Đóng gói</option>
                            </NativeSelect>
                            {errorByField.get("type") && <span className="text-red-600">{errorByField.get("type")}</span>}
                        </label>
                        <div className="grid gap-1.5">
                            <label className="text-xs font-bold text-[#536078]">Đơn vị</label>
                            <SearchableDropdown
                                disabled={!editable}
                                emptyText="Không tìm thấy đơn vị gốc"
                                hasMore={baseUnitDropdown.hasMore}
                                loading={baseUnitDropdown.loading}
                                onChange={(val) => setUnitId(val)}
                                onLoadMore={baseUnitDropdown.onLoadMore}
                                onSearch={baseUnitDropdown.onSearch}
                                options={baseUnitDropdown.options}
                                placeholder="-- Chọn đơn vị --"
                                selectedName={units.find((unit) => String(unit.id) === unitId)?.name}
                                value={unitId}
                            />
                            {errorByField.get("unitId") ? (
                                <p className="text-xs font-bold text-red-600">{errorByField.get("unitId")}</p>
                            ) : null}
                        </div>
                        <div className="grid gap-1.5">
                            <label className="text-xs font-bold text-[#536078]">Trạng thái</label>
                            <NativeSelect
                                disabled={!editable}
                                onChange={(e) => setStatus(e.target.value)}
                                value={status}
                            >
                                {status === "" && <option value="" disabled>Chọn trạng thái</option>}
                                <option value="ACTIVE">Đang hoạt động</option>
                                <option value="INACTIVE">Ngừng hoạt động</option>
                            </NativeSelect>
                        </div>
                        <label className="grid gap-1.5 text-xs font-bold text-[#536078]">
                            Giá nhập / đơn vị (₫)
                            <TextInput disabled={!editable} type="number" min={0} step={1e-06}
                                value={purchasePricePerUnit} onChange={(e) => setPurchasePricePerUnit(e.target.value)} />
                            {errorByField.get("purchasePricePerUnit") && (
                                <span className="text-red-600">{errorByField.get("purchasePricePerUnit")}</span>
                            )}
                        </label>
                        <label className="grid gap-1.5 text-xs font-bold text-[#536078]">
                            Giá bán / đơn vị (₫)
                            <TextInput disabled={!editable} type="number" min={0.01} step={0.01}
                                value={retailPricePerUnit} onChange={(e) => setRetailPricePerUnit(e.target.value)} />
                            {errorByField.get("retailPricePerUnit") && (
                                <span className="text-red-600">{errorByField.get("retailPricePerUnit")}</span>
                            )}
                        </label>
                    </div>

                    {editable ? (
                        <div className="flex items-center justify-between pt-1">
                            <Button onClick={() => void onDelete()} size="sm" variant="dangerOutline">
                                <Trash2 size={14} aria-hidden="true" />
                                Xóa dòng
                            </Button>
                            <Button disabled={saving} onClick={() => void handleSave()} size="sm" variant="primary">
                                {saving ? "Đang lưu..." : "Lưu dòng này"}
                            </Button>
                        </div>
                    ) : null}
                </div>
            ) : null}
        </div>
    );
}

export function IngredientImportItemsList({ items, editable, expandedId, onToggle, onSave, onDelete }: ImportItemsListProps) {
    const [units, setUnits] = useState<Unit[]>([]);

    useEffect(() => {
        unitApi
            .listAll()
            .then((res) => setUnits(res ?? []))
            .catch((err: unknown) => console.error("Lỗi tải đơn vị", err));
    }, []);

    return (
        <>
            {items.map((item) => (
                <ItemRow
                    editable={editable}
                    expanded={expandedId === item.id}
                    item={item}
                    key={item.id}
                    onDelete={() => onDelete(item.id)}
                    onSave={(payload) => onSave(item.id, payload)}
                    onToggle={() => onToggle(item.id)}
                    units={units}
                />
            ))}
        </>
    );
}
