import { ChevronDown, ChevronUp, Plus, Trash2 } from "lucide-react";
import { useCallback, useEffect, useMemo, useState } from "react";

import { Button, IconButton } from "../../../components/ui/Button";
import { NativeSelect, TextInput } from "../../../components/ui/Field";
import { StatusBadge } from "../../../components/ui/StatusBadge";
import { Table, TableCell, TableHead, TableHeaderCell, TableRow } from "../../../components/ui/Table";
import { SearchableDropdown } from "../../manufacturing/components/shared/SearchableDropdown";
import type { LookupItem } from "../../manufacturing/components/shared/SearchableDropdown";
import { useLookupDropdown } from "../../manufacturing/components/shared/useLookupDropdown";
import type { ImportItemsListProps } from "./ImportBatchPanel";
import { PriceConfigFields } from "./PriceConfigFields";
import { ingredientApi } from "../services/ingredient.api";
import { productApi } from "../services/product.api";
import { unitApi } from "../services/unit.api";
import type { ImportBatchItem } from "../types/import-batch.types";
import type { Unit, PriceConfigInput, PriceConfigQuote } from "../types/product.types";
import { usePriceConfigQuote } from "../hooks/usePriceConfigQuote";
import { getCompatibleUnits } from "../utils/unitHierarchy";

interface BomLineInput {
    ingredientId: string;
    quantity: number;
    unitId: string;
    wasteRate: number;
}

function toBomLineInputs(value: unknown): BomLineInput[] {
    if (!Array.isArray(value)) return [];
    return value.map((raw) => {
        const line = (raw ?? {}) as Record<string, unknown>;
        return {
            ingredientId: line.ingredientId ? String(line.ingredientId) : "",
            quantity: typeof line.quantity === "number" ? line.quantity : Number(line.quantity ?? 0),
            unitId: line.unitId ? String(line.unitId) : "",
            wasteRate: typeof line.wasteRate === "number" ? line.wasteRate : Number(line.wasteRate ?? 0)
        };
    });
}

function readNumber(value: unknown): number | null {
    return typeof value === "number" ? value : null;
}

function readPricing(payload: Record<string, unknown>): PriceConfigInput {
    const value = payload.pricing as Partial<PriceConfigInput> | undefined;
    return {
        productionCost: readNumber(value?.productionCost),
        profitPercent: readNumber(value?.profitPercent),
        manualSellingPrice: readNumber(value ? value.manualSellingPrice : payload.sellingPrice)
    };
}

function readPricingErrors(payload: Record<string, unknown>): string[] {
    return Array.isArray(payload.invalidPricingFields) ? payload.invalidPricingFields.map(String) : [];
}

interface ItemRowProps {
    item: ImportBatchItem;
    editable: boolean;
    expanded: boolean;
    onToggle(): void;
    onSave(payload: Record<string, unknown>): Promise<void>;
    onDelete(): Promise<void>;
    productOptions: LookupItem[];
    onProductSearch(term: string): void;
    onLoadMoreProducts(): void;
    productHasMore: boolean;
    productLoading: boolean;
    productNameById: Record<string, string>;
    /** Tên đơn vị theo id của các dòng trong batch (lấy 1 lần ở component cha). */
    unitNames: Record<string, string>;
}

function ItemRow({
    item,
    editable,
    expanded,
    onToggle,
    onSave,
    onDelete,
    productOptions,
    onProductSearch,
    onLoadMoreProducts,
    productHasMore,
    productLoading,
    productNameById,
    unitNames
}: ItemRowProps) {
    const [productId, setProductId] = useState(item.payload.productId ? String(item.payload.productId) : "");
    const [quantity, setQuantity] = useState(Number(item.payload.quantity ?? 0));
    const [pricing, setPricing] = useState(() => readPricing(item.payload));
    const [invalidPricingFields, setInvalidPricingFields] = useState(() => readPricingErrors(item.payload));
    const [unitId, setUnitId] = useState(item.payload.unitId ? String(item.payload.unitId) : "");
    const [inventoryPolicy, setInventoryPolicy] = useState(String(item.payload.inventoryPolicy ?? "TRACK_STOCK"));
    const [status, setStatus] = useState(String(item.payload.status ?? "ACTIVE"));
    const [barcode, setBarcode] = useState(item.payload.barcode ? String(item.payload.barcode) : "");
    const [bomItems, setBomItems] = useState<BomLineInput[]>(toBomLineInputs(item.payload.bomItems));
    const [saving, setSaving] = useState(false);
    const [allUnits, setAllUnits] = useState<Unit[]>([]);
    const [ingredientUnitMap, setIngredientUnitMap] = useState<Record<string, string>>({});
    const isUpdate = item.payload.importMode === "UPDATE";
    const pricingPreview = usePriceConfigQuote({
        variantId: isUpdate && item.payload.variantId ? String(item.payload.variantId) : undefined,
        bomItems: isUpdate && bomItems.length === 0 ? null : bomItems,
        pricing
    }, expanded && editable);
    const savedQuote: PriceConfigQuote = {
        sellingPrice: Number(item.payload.sellingPrice ?? 0),
        costPrice: Number(item.payload.costPrice ?? 0),
        productionCost: Number(item.payload.productionCost ?? 0),
        profitPercent: readNumber(item.payload.profitPercent)
    };

    useEffect(() => {
        if (!expanded || !editable) return;
        let active = true;
        unitApi.listAll()
            .then((units) => {
                if (active) setAllUnits(units);
            })
            .catch((err: unknown) => console.error("Lỗi tải đơn vị", err));
        return () => {
            active = false;
        };
    }, [expanded, editable]);

    useEffect(() => {
        if (!expanded) return;
        const missingIds = bomItems
            .map((line) => line.ingredientId)
            .filter((id) => Boolean(id) && !(id in ingredientUnitMap));
        if (missingIds.length === 0) return;
        let active = true;
        ingredientApi.batch(Array.from(new Set(missingIds))).then((details) => {
            if (!active) return;
            const resolved: Record<string, string> = {};
            for (const ing of details) {
                if (ing?.id) {
                    resolved[String(ing.id)] = ing.unitId ? String(ing.unitId) : "";
                }
            }
            setIngredientUnitMap((prev) => ({ ...prev, ...resolved }));
            setBomItems((prev) =>
                prev.map((line) => {
                    if (!line.ingredientId || !(line.ingredientId in resolved)) return line;
                    const baseUnitId = resolved[line.ingredientId];
                    if (!baseUnitId || line.unitId) return line;
                    return { ...line, unitId: baseUnitId };
                })
            );
        }).catch(() => {
            if (active) {
                setIngredientUnitMap((prev) => ({
                    ...prev,
                    ...Object.fromEntries(missingIds.map((id) => [id, ""]))
                }));
            }
        });
        return () => {
            active = false;
        };
    }, [expanded, bomItems, ingredientUnitMap]);

    useEffect(() => {
        setProductId(item.payload.productId ? String(item.payload.productId) : "");
        setQuantity(Number(item.payload.quantity ?? 0));
        setPricing(readPricing(item.payload));
        setInvalidPricingFields(readPricingErrors(item.payload));
        setUnitId(item.payload.unitId ? String(item.payload.unitId) : "");
        setInventoryPolicy(String(item.payload.inventoryPolicy ?? "TRACK_STOCK"));
        setStatus(String(item.payload.status ?? "ACTIVE"));
        setBarcode(item.payload.barcode ? String(item.payload.barcode) : "");
        setBomItems(toBomLineInputs(item.payload.bomItems));
    }, [item]);

    const errorByField = new Map(item.validationErrors.map((e) => [e.field, e.message]));
    const isValid = item.validationErrors.length === 0;
    const productName = productId ? productNameById[productId] : undefined;
    const sku = item.payload.sku ? String(item.payload.sku) : "";
    // Dropdown đơn vị: lookup phân trang dùng chung cho đơn vị bán và các dòng định mức, chỉ tải khi dòng đang mở để sửa
    const unitDropdown = useLookupDropdown(unitApi.lookup, {
        enabled: expanded && editable,
        pinned: [unitId && unitNames[unitId] ? { id: unitId, name: unitNames[unitId] } : null],
        selectedIds: bomItems.map((line) => line.unitId),
        fetchByIds: unitApi.lookupByIds
    });
    const unitLabel = unitDropdown.findOption(unitId)?.name;

    // Dropdown nguyên liệu: lookup phân trang dùng chung cho các dòng định mức, chỉ tải khi dòng đang mở để sửa
    const ingredientDropdown = useLookupDropdown(ingredientApi.lookup, {
        enabled: expanded && editable,
        selectedIds: bomItems.map((line) => line.ingredientId),
        fetchByIds: ingredientApi.lookupByIds
    });

    function updateBomLine(index: number, field: keyof BomLineInput, value: string | number) {
        setBomItems((prev) =>
            prev.map((line, i) => {
                if (i !== index) return line;
                if (field === "ingredientId") {
                    const nextIngredientId = String(value);
                    const baseUnitId = ingredientUnitMap[nextIngredientId];
                    const compatible = getCompatibleUnits(baseUnitId, allUnits);
                    const stillValid = compatible.some((u) => String(u.id) === String(line.unitId));
                    return {
                        ...line,
                        ingredientId: nextIngredientId,
                        unitId: stillValid ? line.unitId : (baseUnitId || "")
                    };
                }
                return { ...line, [field]: value };
            })
        );
    }

    function addBomLine() {
        setBomItems((prev) => [...prev, { ingredientId: "", quantity: 1, unitId: "", wasteRate: 0 }]);
    }

    function removeBomLine(index: number) {
        setBomItems((prev) => prev.filter((_, i) => i !== index));
    }

    function updatePricing(next: PriceConfigInput) {
        const editedFields = Object.keys(next).filter((key) =>
            next[key as keyof PriceConfigInput] !== pricing[key as keyof PriceConfigInput]
        );
        setInvalidPricingFields((fields) => fields.filter((key) =>
            !editedFields.includes(key === "sellingPrice" ? "manualSellingPrice" : key)
        ));
        setPricing(next);
    }

    async function handleSave() {
        if (saving) return;
        setSaving(true);
        try {
            await onSave({
                ...item.payload,
                productId: productId || null,
                quantity,
                pricing,
                invalidPricingFields,
                sellingPrice: pricingPreview.quote?.sellingPrice ?? savedQuote.sellingPrice,
                costPrice: pricingPreview.quote?.costPrice ?? savedQuote.costPrice,
                unitId: unitId || null,
                inventoryPolicy,
                status,
                barcode: barcode.trim() || null,
                bomItems: bomItems.map((line) => ({
                    ingredientId: line.ingredientId || null,
                    quantity: line.quantity,
                    unitId: line.unitId || null,
                    wasteRate: line.wasteRate
                }))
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
                        <div className="truncate font-bold text-[#172317]">
                            {productName ? `${productName} — ${quantity || 0} ${unitLabel ?? ""}`.trim() : `Dòng ${item.rowIndex}`}
                        </div>
                        <div className="truncate text-xs text-[#697684]">
                            {sku ? `SKU ${sku} · ` : ""}
                            {bomItems.length > 0
                                ? isUpdate
                                    ? `${bomItems.length} dòng BOM — thay toàn bộ BOM hiện có`
                                    : `${bomItems.length} dòng BOM`
                                : isUpdate
                                  ? "Giữ nguyên BOM hiện có"
                                  : "Không có BOM"}
                        </div>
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
                    {item.occurrenceCount > 1 ? (
                        <div className="rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs font-bold text-amber-700">
                            Dòng này xuất hiện {item.occurrenceCount} lần giống hệt nhau trong file Excel gốc — hệ thống đã tự
                            gộp thành 1 dòng duy nhất.
                        </div>
                    ) : null}

                    {isUpdate ? (
                        <div className="rounded-lg border border-sky-200 bg-sky-50 p-3 text-xs font-bold text-sky-800">
                            Cập nhật mặt hàng SKU {sku || "(chưa có SKU)"}.{" "}
                            {bomItems.length > 0
                                ? "BOM hiện có sẽ được thay toàn bộ bằng các dòng bên dưới khi duyệt."
                                : "Không có dòng BOM nên BOM hiện có được giữ nguyên."}
                            {errorByField.get("sku") ? (
                                <p className="mt-1 text-red-600">{errorByField.get("sku")}</p>
                            ) : null}
                        </div>
                    ) : errorByField.get("sku") ? (
                        <div className="rounded-lg border border-red-200 bg-red-50 p-3 text-xs font-bold text-red-600">
                            {errorByField.get("sku")}
                        </div>
                    ) : null}

                    <div className="grid grid-cols-1 gap-3 md:grid-cols-2">
                        <div className="grid gap-1.5">
                            <label className="text-xs font-bold text-[#536078]">Sản phẩm *</label>
                            <SearchableDropdown
                                disabled={!editable}
                                hasMore={productHasMore}
                                loading={productLoading}
                                onChange={setProductId}
                                onLoadMore={onLoadMoreProducts}
                                onSearch={onProductSearch}
                                options={productOptions}
                                placeholder="Chọn sản phẩm..."
                                value={productId}
                            />
                            {errorByField.get("productId") ? (
                                <p className="text-xs font-bold text-red-600">{errorByField.get("productId")}</p>
                            ) : null}
                        </div>

                        <div className="grid gap-1.5">
                            <label className="text-xs font-bold text-[#536078]">Định lượng *</label>
                            <TextInput
                                disabled={!editable}
                                onChange={(e) => setQuantity(Number(e.target.value))}
                                step="any"
                                type="number"
                                value={quantity}
                            />
                            {errorByField.get("quantity") ? (
                                <p className="text-xs font-bold text-red-600">{errorByField.get("quantity")}</p>
                            ) : null}
                        </div>

                        <div className="grid gap-1.5">
                            <label className="text-xs font-bold text-[#536078]">Đơn vị *</label>
                            <SearchableDropdown
                                disabled={!editable}
                                emptyText="Không tìm thấy đơn vị"
                                hasMore={unitDropdown.hasMore}
                                loading={unitDropdown.loading}
                                onChange={setUnitId}
                                onLoadMore={unitDropdown.onLoadMore}
                                onSearch={unitDropdown.onSearch}
                                options={unitDropdown.options}
                                placeholder="-- Chọn đơn vị --"
                                value={unitId}
                            />
                            {errorByField.get("unitId") ? (
                                <p className="text-xs font-bold text-red-600">{errorByField.get("unitId")}</p>
                            ) : null}
                        </div>

                        <PriceConfigFields
                            pricing={pricing}
                            quote={editable
                                ? (pricingPreview.quote ?? pricingPreview.previousQuote ?? savedQuote)
                                : savedQuote}
                            loading={pricingPreview.loading}
                            error={pricingPreview.error ?? [
                                "pricing", "pricing.productionCost", "pricing.profitPercent",
                                "pricing.manualSellingPrice", "productionCost", "profitPercent", "sellingPrice"
                            ].map((key) => errorByField.get(key)).filter(Boolean).join(" ")}
                            readOnly={!editable}
                            onChange={updatePricing}
                        />

                        <div className="grid gap-1.5">
                            <label className="text-xs font-bold text-[#536078]">Chính sách tồn kho</label>
                            <NativeSelect
                                disabled={!editable}
                                onChange={(e) => setInventoryPolicy(e.target.value)}
                                value={inventoryPolicy}
                            >
                                <option value="TRACK_STOCK">Theo dõi tồn kho</option>
                                <option value="DO_NOT_TRACK">Không theo dõi</option>
                            </NativeSelect>
                        </div>

                        <div className="grid gap-1.5">
                            <label className="text-xs font-bold text-[#536078]">Trạng thái</label>
                            <NativeSelect
                                disabled={!editable}
                                onChange={(e) => setStatus(e.target.value)}
                                value={status}
                            >
                                <option value="ACTIVE">Đang hoạt động</option>
                                <option value="INACTIVE">Ngừng hoạt động</option>
                            </NativeSelect>
                        </div>

                        <div className="grid gap-1.5">
                            <label className="text-xs font-bold text-[#536078]">Barcode</label>
                            <TextInput
                                disabled={!editable}
                                onChange={(e) => setBarcode(e.target.value)}
                                placeholder={isUpdate ? "Để trống để giữ barcode hiện tại" : "Để trống để hệ thống tự sinh"}
                                value={barcode}
                            />
                            {errorByField.get("barcode") ? (
                                <p className="text-xs font-bold text-red-600">{errorByField.get("barcode")}</p>
                            ) : null}
                        </div>
                    </div>

                    <div className="grid gap-2 border-t border-pos-border pt-3">
                        <div className="flex items-center justify-between">
                            <label className="text-xs font-bold text-[#536078]">Định mức nguyên liệu (BOM)</label>
                            {editable ? (
                                <Button onClick={addBomLine} size="sm">
                                    <Plus size={13} aria-hidden="true" />
                                    Thêm dòng
                                </Button>
                            ) : null}
                        </div>

                        {bomItems.length === 0 ? (
                            <div className="rounded-lg border border-dashed border-pos-border p-3 text-center text-xs font-medium text-gray-400">
                                Chưa có dòng nguyên liệu nào.
                            </div>
                        ) : (
                            <div className="overflow-x-auto rounded-lg border border-pos-border">
                                <Table>
                                    <TableHead>
                                        <TableRow>
                                            <TableHeaderCell className="w-5/12">Nguyên liệu *</TableHeaderCell>
                                            <TableHeaderCell className="w-2/12">Định lượng *</TableHeaderCell>
                                            <TableHeaderCell className="w-2/12">Đơn vị *</TableHeaderCell>
                                            <TableHeaderCell className="w-2/12">Hao hụt (%)</TableHeaderCell>
                                            <TableHeaderCell className="w-1/12 text-center">Xóa</TableHeaderCell>
                                        </TableRow>
                                    </TableHead>
                                    <tbody>
                                        {bomItems.map((line, index) => (
                                            <TableRow key={index}>
                                                <TableCell className="align-top">
                                                    <SearchableDropdown
                                                        disabled={!editable}
                                                        emptyText="Không tìm thấy nguyên liệu"
                                                        hasMore={ingredientDropdown.hasMore}
                                                        loading={ingredientDropdown.loading}
                                                        onChange={(value) => updateBomLine(index, "ingredientId", value)}
                                                        onLoadMore={ingredientDropdown.onLoadMore}
                                                        onSearch={ingredientDropdown.onSearch}
                                                        options={ingredientDropdown.options}
                                                        placeholder="-- Chọn nguyên liệu --"
                                                        value={line.ingredientId}
                                                    />
                                                    {errorByField.get(`bomItems[${index}].ingredientId`) ? (
                                                        <p className="mt-1 text-[11px] font-bold text-red-600">
                                                            {errorByField.get(`bomItems[${index}].ingredientId`)}
                                                        </p>
                                                    ) : null}
                                                </TableCell>
                                                <TableCell className="align-top">
                                                    <TextInput
                                                        disabled={!editable}
                                                        onChange={(e) => updateBomLine(index, "quantity", Number(e.target.value))}
                                                        step="any"
                                                        type="number"
                                                        value={line.quantity}
                                                    />
                                                    {errorByField.get(`bomItems[${index}].quantity`) ? (
                                                        <p className="mt-1 text-[11px] font-bold text-red-600">
                                                            {errorByField.get(`bomItems[${index}].quantity`)}
                                                        </p>
                                                    ) : null}
                                                </TableCell>
                                                <TableCell className="align-top">
                                                    {(() => {
                                                        const hasIngredient = Boolean(line.ingredientId);
                                                        const ingLoaded = hasIngredient && line.ingredientId in ingredientUnitMap;
                                                        const ingUnitId = ingLoaded ? ingredientUnitMap[line.ingredientId] : undefined;
                                                        const compatibleOptions = !hasIngredient || !ingLoaded
                                                            ? []
                                                            : getCompatibleUnits(ingUnitId, allUnits).map((u) => ({
                                                                id: String(u.id),
                                                                name: u.symbol ? `${u.name} (${u.symbol})` : u.name
                                                            }));
                                                        return (
                                                            <SearchableDropdown
                                                                disabled={!editable || !hasIngredient}
                                                                emptyText={!hasIngredient ? "Chọn nguyên liệu trước" : "Không có đơn vị phù hợp"}
                                                                hasMore={false}
                                                                loading={hasIngredient && !ingLoaded}
                                                                onChange={(value) => updateBomLine(index, "unitId", value)}
                                                                options={compatibleOptions}
                                                                placeholder={!hasIngredient ? "-- Chọn NL trước --" : "-- Đơn vị --"}
                                                                value={line.unitId}
                                                            />
                                                        );
                                                    })()}
                                                    {errorByField.get(`bomItems[${index}].unitId`) ? (
                                                        <p className="mt-1 text-[11px] font-bold text-red-600">
                                                            {errorByField.get(`bomItems[${index}].unitId`)}
                                                        </p>
                                                    ) : null}
                                                </TableCell>
                                                <TableCell className="align-top">
                                                    <TextInput
                                                        disabled={!editable}
                                                        min={0}
                                                        max={100}
                                                        onChange={(e) => updateBomLine(index, "wasteRate", Number(e.target.value))}
                                                        step="any"
                                                        type="number"
                                                        value={line.wasteRate}
                                                    />
                                                </TableCell>
                                                <TableCell className="text-center align-top">
                                                    {editable ? (
                                                        <IconButton aria-label="Xóa dòng" onClick={() => removeBomLine(index)} tone="danger">
                                                            <Trash2 size={14} aria-hidden="true" />
                                                        </IconButton>
                                                    ) : null}
                                                </TableCell>
                                            </TableRow>
                                        ))}
                                    </tbody>
                                </Table>
                            </div>
                        )}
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

export function ProductVariantImportItemsList({ items, editable, expandedId, onToggle, onSave, onDelete }: ImportItemsListProps) {
    const [productOptions, setProductOptions] = useState<LookupItem[]>([]);
    const [productPage, setProductPage] = useState(0);
    const [productHasMore, setProductHasMore] = useState(true);
    const [productLoading, setProductLoading] = useState(false);
    const [productNameById, setProductNameById] = useState<Record<string, string>>({});
    const [unitNames, setUnitNames] = useState<Record<string, string>>({});

    const loadProductOptions = useCallback(async (search: string, page: number) => {
        try {
            setProductLoading(true);
            const res = await productApi.lookup(search, page, 20);
            const content = res.content ?? [];
            setProductOptions((prev) => (page === 0 ? content : [...prev, ...content]));
            setProductHasMore(!res.last);
            setProductNameById((prev) => {
                const next = { ...prev };
                content.forEach((c) => {
                    next[c.id] = c.name;
                });
                return next;
            });
        } catch (err) {
            console.error("Lỗi tải danh sách sản phẩm", err);
            setProductHasMore(false);
        } finally {
            setProductLoading(false);
        }
    }, []);

    useEffect(() => {
        void loadProductOptions("", 0);
    }, [loadProductOptions]);

    // Tên đơn vị bán của các dòng — chỉ lấy theo đúng các id có trong batch (1 request)
    const unitIdsKey = useMemo(
        () => [...new Set(items.map((i) => String(i.payload.unitId ?? "")).filter(Boolean))].sort().join(","),
        [items]
    );

    useEffect(() => {
        const ids = unitIdsKey ? unitIdsKey.split(",").filter((id) => !(id in unitNames)) : [];
        if (ids.length === 0) return;
        unitApi
            .lookupByIds(ids)
            .then((res) => setUnitNames((prev) => ({
                ...prev,
                ...Object.fromEntries((res.content ?? []).map((u) => [u.id, u.name]))
            })))
            .catch((err: unknown) => console.error("Lỗi tải tên đơn vị", err));
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [unitIdsKey]);

    const handleProductSearch = useCallback(
        (term: string) => {
            setProductPage(0);
            void loadProductOptions(term, 0);
        },
        [loadProductOptions]
    );

    const handleLoadMoreProducts = useCallback(() => {
        if (!productLoading && productHasMore) {
            const nextPage = productPage + 1;
            setProductPage(nextPage);
            void loadProductOptions("", nextPage);
        }
    }, [productLoading, productHasMore, productPage, loadProductOptions]);

    // Sản phẩm đã chọn của 1 dòng có thể không nằm trong trang lookup mặc định — resolve riêng để
    // hiện đúng tên thay vì rớt về nhãn mặc định của SearchableDropdown.
    useEffect(() => {
        const idsNeeded = Array.from(
            new Set(
                items
                    .map((item) => (item.payload.productId ? String(item.payload.productId) : null))
                    .filter((id): id is string => Boolean(id) && !productNameById[id as string])
            )
        );
        if (idsNeeded.length === 0) return;
        let active = true;
        Promise.all(
            idsNeeded.map((id) =>
                productApi
                    .detail(id)
                    .then((product) => ({ id, name: product.name }))
                    .catch(() => null)
            )
        ).then((resolved) => {
            if (!active) return;
            const valid = resolved.filter((r): r is { id: string; name: string } => r !== null);
            if (valid.length === 0) return;
            setProductNameById((prev) => {
                const next = { ...prev };
                valid.forEach((v) => {
                    next[v.id] = v.name;
                });
                return next;
            });
            setProductOptions((prev) => {
                const existingIds = new Set(prev.map((o) => o.id));
                const additions = valid.filter((v) => !existingIds.has(v.id));
                return additions.length > 0 ? [...prev, ...additions] : prev;
            });
        });
        return () => {
            active = false;
        };
    }, [items, productNameById]);

    return (
        <>
            {items.map((item) => {
                const itemProductId = item.payload.productId ? String(item.payload.productId) : "";
                const itemProductName = itemProductId ? productNameById[itemProductId] : undefined;
                const itemProductOptions =
                    itemProductId && itemProductName && !productOptions.some((o) => o.id === itemProductId)
                        ? [{ id: itemProductId, name: itemProductName }, ...productOptions]
                        : productOptions;

                return (
                    <ItemRow
                        editable={editable}
                        expanded={expandedId === item.id}
                        item={item}
                        key={item.id}
                        onDelete={() => onDelete(item.id)}
                        onLoadMoreProducts={handleLoadMoreProducts}
                        onProductSearch={handleProductSearch}
                        onSave={(payload) => onSave(item.id, payload)}
                        onToggle={() => onToggle(item.id)}
                        productHasMore={productHasMore}
                        productLoading={productLoading}
                        productNameById={productNameById}
                        productOptions={itemProductOptions}
                        unitNames={unitNames}
                    />
                );
            })}
        </>
    );
}
