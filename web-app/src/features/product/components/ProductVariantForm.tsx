import { Plus, Trash2 } from "lucide-react";
import { useEffect, useState, type FormEvent } from "react";
import { Button, IconButton } from "../../../components/ui/Button";
import { NativeSelect, TextInput } from "../../../components/ui/Field";
import { Table, TableCell as UiTableCell, TableHead, TableHeaderCell, TableRow } from "../../../components/ui/Table";
import { SearchableDropdown } from "../../manufacturing/components/shared/SearchableDropdown";
import { useLookupDropdown } from "../../manufacturing/components/shared/useLookupDropdown";
import { bomApi } from "../../manufacturing/services/bom.api";
import type { BomItemInput } from "../../manufacturing/types/bom.types";
import { usePriceConfigQuote } from "../hooks/usePriceConfigQuote";
import { ingredientApi } from "../services/ingredient.api";
import { productApi } from "../services/product.api";
import { unitApi } from "../services/unit.api";
import type { CatalogStatus, InventoryPolicy, PriceConfigInput, ProductVariant, ProductVariantInput, Unit } from "../types/product.types";
import { defaultBomUnit, getCompatibleUnits } from "../utils/unitHierarchy";
import { LocalSearchableDropdown } from "./LocalSearchableDropdown";
import { PriceConfigFields } from "./PriceConfigFields";

interface ProductVariantFormProps {
    editingItem: ProductVariant | null;
    onClose(): void;
    onSave(input: ProductVariantInput): Promise<void>;
}

export function ProductVariantForm({
    editingItem,
    onClose,
    onSave
}: ProductVariantFormProps) {
    const isEditMode = Boolean(editingItem?.id);

    const [formProductId, setFormProductId] = useState(
        editingItem?.productId ? String(editingItem.productId) : ""
    );
    const [formQuantity, setFormQuantity] = useState(editingItem?.quantity ?? 0);
    const [pricing, setPricing] = useState<PriceConfigInput>({
        productionCost: null,
        profitPercent: null,
        manualSellingPrice: editingItem?.sellingPrice ?? null
    });
    const [formUnitId, setFormUnitId] = useState(editingItem?.unitId ? String(editingItem.unitId) : "");
    const [formBarcode, setFormBarcode] = useState(editingItem?.barcode || "");
    const [formInventoryPolicy, setFormInventoryPolicy] = useState<InventoryPolicy>(
        editingItem?.inventoryPolicy || "TRACK_STOCK"
    );
    const [formStatus, setFormStatus] = useState<CatalogStatus>(editingItem?.status || "ACTIVE");

    const [formItems, setFormItems] = useState<BomItemInput[]>([]);
    const [itemsLoading, setItemsLoading] = useState(isEditMode);
    const [bomLoadFailed, setBomLoadFailed] = useState(false);
    const pricingPreview = usePriceConfigQuote({
        variantId: editingItem?.id ? String(editingItem.id) : undefined,
        bomItems: formItems,
        pricing
    }, !itemsLoading && !bomLoadFailed);
    const [allUnits, setAllUnits] = useState<Unit[]>([]);
    const [ingredientUnitMap, setIngredientUnitMap] = useState<Record<string, string>>({});

    const [formError, setFormError] = useState("");
    const [formSubmitting, setFormSubmitting] = useState(false);

    const products = useLookupDropdown(productApi.lookup, { enabled: !isEditMode, lazy: true });
    const selectedProductName = editingItem?.productName ?? products.findOption(formProductId)?.name ?? "";
    // Dropdown đơn vị: lookup phân trang dùng chung cho đơn vị bán và các dòng định mức
    const unitDropdown = useLookupDropdown(unitApi.lookup, {
        selectedIds: [formUnitId, ...formItems.map((item) => item.unitId)],
        fetchByIds: unitApi.lookupByIds
    });
    const selectedUnit = unitDropdown.findOption(formUnitId);
    const savedUnitName = formUnitId === String(editingItem?.unitId) ? editingItem?.unitName ?? undefined : undefined;
    const previewVariantName = [
        selectedProductName,
        formQuantity > 0 ? String(formQuantity) : "",
        selectedUnit?.name ?? savedUnitName ?? ""
    ]
        .filter(Boolean)
        .join(" ");

    useEffect(() => {
        let active = true;
        unitApi.listAll()
            .then((units) => {
                if (active) setAllUnits(units);
            })
            .catch((err) => console.error("Error loading units", err));
        return () => {
            active = false;
        };
    }, []);

    useEffect(() => {
        if (!allUnits.length) return;
        const missingIds = formItems
            .map((item) => item.ingredientId)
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
            setFormItems((prev) =>
                prev.map((line) => {
                    if (!line.ingredientId || !(line.ingredientId in resolved)) return line;
                    const baseUnitId = resolved[line.ingredientId];
                    if (!baseUnitId || line.unitId) return line;
                    return { ...line, unitId: defaultBomUnit(baseUnitId, allUnits) };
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
    }, [formItems, ingredientUnitMap, allUnits]);

    useEffect(() => {
        if (!editingItem?.id) return;
        let active = true;
        bomApi
            .listByVariant(String(editingItem.id))
            .then((items) => {
                if (!active) return;
                setFormItems(
                    items.map((item) => ({
                        ingredientId: item.ingredient.id,
                        quantity: item.quantity,
                        unitId: item.unit.id,
                        wasteRate: item.wasteRate
                    }))
                );
            })
            .catch(() => {
                if (active) {
                    setBomLoadFailed(true);
                    setFormError("Không thể tải định mức nguyên liệu của mặt hàng.");
                }
            })
            .finally(() => {
                if (active) setItemsLoading(false);
            });
        return () => {
            active = false;
        };
    }, [editingItem?.id]);

    // Dropdown nguyên liệu: lookup phân trang dùng chung cho các dòng định mức
    const ingredientDropdown = useLookupDropdown(ingredientApi.lookup, {
        selectedIds: formItems.map((item) => item.ingredientId),
        fetchByIds: ingredientApi.lookupByIds
    });

    function addIngredientRow() {
        setFormItems((prev) => [...prev, { ingredientId: "", quantity: 1, unitId: "", wasteRate: 0 }]);
    }

    function removeIngredientRow(index: number) {
        setFormItems((prev) => prev.filter((_, i) => i !== index));
    }

    function updateRowItem(index: number, field: keyof BomItemInput, value: string | number) {
        setFormItems((prev) =>
            prev.map((item, i) => {
                if (i !== index) return item;
                if (field === "ingredientId") {
                    const nextIngredientId = String(value);
                    const baseUnitId = ingredientUnitMap[nextIngredientId];
                    const compatible = getCompatibleUnits(baseUnitId, allUnits);
                    const stillValid = compatible.some((u) => String(u.id) === String(item.unitId));
                    return {
                        ...item,
                        ingredientId: nextIngredientId,
                        unitId: stillValid ? item.unitId : defaultBomUnit(baseUnitId, allUnits)
                    };
                }
                return { ...item, [field]: value };
            })
        );
    }

    function validateForm(): boolean {
        if (!formProductId) {
            setFormError("Vui lòng chọn Sản phẩm.");
            return false;
        }
        if (!formQuantity || formQuantity <= 0) {
            setFormError("Vui lòng nhập Định lượng lớn hơn 0.");
            return false;
        }
        if (!formUnitId) {
            setFormError("Vui lòng chọn Đơn vị bán.");
            return false;
        }
        const ingredientIds = new Set<string>();
        for (let i = 0; i < formItems.length; i++) {
            const item = formItems[i];
            if (!item.ingredientId) {
                setFormError(`Nguyên liệu dòng ${i + 1}: vui lòng chọn nguyên liệu.`);
                return false;
            }
            if (!item.unitId) {
                setFormError(`Nguyên liệu dòng ${i + 1}: vui lòng chọn đơn vị.`);
                return false;
            }
            if (item.quantity <= 0) {
                setFormError(`Nguyên liệu dòng ${i + 1}: định lượng phải lớn hơn 0.`);
                return false;
            }
            if (item.wasteRate < 0 || item.wasteRate > 100) {
                setFormError(`Nguyên liệu dòng ${i + 1}: tỷ lệ hao hụt phải từ 0% đến 100%.`);
                return false;
            }
            if (ingredientIds.has(item.ingredientId)) {
                setFormError("Không được chọn trùng nguyên liệu trong danh sách.");
                return false;
            }
            ingredientIds.add(item.ingredientId);
        }

        setFormError("");
        return true;
    }

    async function handleSubmit(event: FormEvent) {
        event.preventDefault();
        const quote = pricingPreview.quote;
        if (!quote || formSubmitting || !validateForm()) return;

        setFormSubmitting(true);
        try {
            const input: ProductVariantInput = {
                productId: formProductId,
                quantity: Number(formQuantity),
                sellingPrice: quote.sellingPrice,
                costPrice: quote.costPrice,
                pricing,
                bomItems: formItems,
                unitId: formUnitId,
                inventoryPolicy: formInventoryPolicy,
                status: formStatus,
                barcode: formBarcode.trim() ? formBarcode.trim() : null
            };
            await onSave(input);
            onClose();
        } catch (err) {
            setFormError(err instanceof Error ? err.message : "Có lỗi xảy ra khi lưu Mặt hàng.");
        } finally {
            setFormSubmitting(false);
        }
    }

    return (
        <form onSubmit={handleSubmit}>
            {formError && (
                <div className="mb-4 rounded-xl bg-red-50 p-4 text-sm font-semibold text-red-600 border border-red-200">
                    {formError}
                </div>
            )}

            <div className="grid gap-5">
                <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                    <div className="grid gap-1.5 text-sm font-bold text-gray-500">
                        <span>Sản phẩm *</span>
                        {editingItem ? (
                            <TextInput readOnly value={editingItem.productName} aria-label="Sản phẩm" />
                        ) : (
                            <SearchableDropdown {...products}
                                value={formProductId}
                                onChange={setFormProductId}
                                placeholder="Chọn sản phẩm..."
                            />
                        )}
                    </div>

                    <label className="grid gap-1.5 text-sm font-bold text-gray-500">
                        Định lượng *
                        <TextInput
                            type="number"
                            min={0}
                            step="any"
                            className="font-medium"
                            placeholder="Ví dụ: 100, 250, 500"
                            value={formQuantity}
                            onChange={(e) => setFormQuantity(Number(e.target.value))}
                        />
                    </label>

                    <PriceConfigFields
                        pricing={pricing}
                        quote={pricingPreview.quote ?? pricingPreview.previousQuote}
                        loading={pricingPreview.loading}
                        error={pricingPreview.error}
                        onChange={setPricing}
                        onRecalculate={pricingPreview.refresh}
                    />

                    <div className="grid gap-1.5 text-sm font-bold text-gray-500">
                        <span>Đơn vị bán thương mại *</span>
                        <SearchableDropdown
                            emptyText="Không tìm thấy đơn vị"
                            hasMore={unitDropdown.hasMore}
                            loading={unitDropdown.loading}
                            onChange={setFormUnitId}
                            onLoadMore={unitDropdown.onLoadMore}
                            onSearch={unitDropdown.onSearch}
                            options={unitDropdown.options}
                            placeholder="-- Chọn đơn vị --"
                            selectedName={savedUnitName}
                            value={formUnitId}
                        />
                    </div>

                    <label className="grid gap-1.5 text-sm font-bold text-gray-500">
                        Mã vạch (Barcode)
                        <TextInput
                            type="text"
                            placeholder="Nhập mã vạch hoặc để trống"
                            className="font-mono font-medium"
                            value={formBarcode}
                            onChange={(e) => setFormBarcode(e.target.value)}
                        />
                    </label>

                    <label className="grid gap-1.5 text-sm font-bold text-gray-500">
                        Chính sách tồn kho *
                        <NativeSelect
                            className="font-medium"
                            value={formInventoryPolicy}
                            onChange={(e) => setFormInventoryPolicy(e.target.value as InventoryPolicy)}
                        >
                            <option value="TRACK_STOCK">Theo dõi tồn kho</option>
                            <option value="DO_NOT_TRACK">Không theo dõi</option>
                        </NativeSelect>
                    </label>

                    <label className="grid gap-1.5 text-sm font-bold text-gray-500">
                        Trạng thái *
                        <NativeSelect
                            className="font-medium"
                            value={formStatus}
                            onChange={(e) => setFormStatus(e.target.value as CatalogStatus)}
                        >
                            <option value="ACTIVE">Đang hoạt động</option>
                            <option value="INACTIVE">Ngừng hoạt động</option>
                        </NativeSelect>
                    </label>
                </div>

                <div className="rounded-xl border border-pos-border bg-neutral-50 px-4 py-3 text-sm">
                    <span className="font-bold text-gray-500">Tên Mặt hàng (tự sinh): </span>
                    <span className="font-black text-gray-800">
                        {previewVariantName || "Chọn sản phẩm, định lượng và đơn vị để xem tên hiển thị"}
                    </span>
                </div>

                <div className="grid gap-3 border-t border-pos-border pt-4">
                    <div className="flex items-center justify-between">
                        <div>
                            <h3 className="font-bold text-gray-700 text-base">Định mức nguyên liệu (BOM)</h3>
                            <p className="text-xs font-medium text-gray-400">
                                Không bắt buộc — chỉ khai báo nếu Mặt hàng này cần sản xuất từ nguyên liệu.
                            </p>
                        </div>
                        <Button disabled={itemsLoading || bomLoadFailed} onClick={addIngredientRow} size="sm">
                            <Plus size={14} />
                            Thêm dòng
                        </Button>
                    </div>

                    {itemsLoading ? (
                        <div className="text-sm font-semibold text-gray-400">Đang tải định mức nguyên liệu...</div>
                    ) : formItems.length === 0 ? (
                        <div className="rounded-xl border border-dashed border-pos-border p-4 text-center text-sm font-medium text-gray-400">
                            Chưa có dòng nguyên liệu nào.
                        </div>
                    ) : (
                        <div className="overflow-auto rounded-xl border border-pos-border">
                            <Table>
                                <TableHead className="sticky top-0 z-10">
                                    <TableRow>
                                        <TableHeaderCell className="w-5/12">Nguyên liệu *</TableHeaderCell>
                                        <TableHeaderCell className="w-2/12">Định lượng *</TableHeaderCell>
                                        <TableHeaderCell className="w-2/12">Đơn vị *</TableHeaderCell>
                                        <TableHeaderCell className="w-2/12">Hao hụt (%)</TableHeaderCell>
                                        <TableHeaderCell className="w-1/12 text-center">Xóa</TableHeaderCell>
                                    </TableRow>
                                </TableHead>
                                <tbody>
                                    {formItems.map((row, index) => (
                                        <TableRow key={index} className="hover:bg-neutral-50/50">
                                            <UiTableCell>
                                                <SearchableDropdown
                                                    emptyText="Không tìm thấy nguyên liệu"
                                                    hasMore={ingredientDropdown.hasMore}
                                                    loading={ingredientDropdown.loading}
                                                    onChange={(value) => updateRowItem(index, "ingredientId", value)}
                                                    onLoadMore={ingredientDropdown.onLoadMore}
                                                    onSearch={ingredientDropdown.onSearch}
                                                    options={ingredientDropdown.selectableOptions}
                                                    selectedName={ingredientDropdown.findOption(row.ingredientId)?.name}
                                                    placeholder="-- Chọn nguyên liệu --"
                                                    value={row.ingredientId}
                                                />
                                            </UiTableCell>
                                            <UiTableCell>
                                                <TextInput
                                                    type="number"
                                                    step="any"
                                                    className="font-semibold"
                                                    placeholder="0.00"
                                                    value={row.quantity}
                                                    onChange={(e) => updateRowItem(index, "quantity", Number(e.target.value))}
                                                />
                                            </UiTableCell>
                                            <UiTableCell>
                                                {(() => {
                                                    const hasIngredient = Boolean(row.ingredientId);
                                                    const ingLoaded = hasIngredient && row.ingredientId in ingredientUnitMap;
                                                    const ingUnitId = ingLoaded ? ingredientUnitMap[row.ingredientId] : undefined;
                                                    const compatibleOptions = !hasIngredient || !ingLoaded
                                                        ? []
                                                        : getCompatibleUnits(ingUnitId, allUnits).map((u) => ({
                                                            id: String(u.id),
                                                            name: u.symbol ? `${u.name} (${u.symbol})` : u.name
                                                        }));
                                                    return (
                                                        <LocalSearchableDropdown
                                                            disabled={!hasIngredient}
                                                            emptyText={!hasIngredient ? "Chọn nguyên liệu trước" : "Không có đơn vị phù hợp"}
                                                            loading={hasIngredient && !ingLoaded}
                                                            onChange={(value) => updateRowItem(index, "unitId", value)}
                                                            options={compatibleOptions}
                                                            placeholder={!hasIngredient ? "-- Chọn NL trước --" : "-- Đơn vị --"}
                                                            selectedName={allUnits.find((unit) => String(unit.id) === row.unitId)?.name}
                                                            value={row.unitId}
                                                        />
                                                    );
                                                })()}
                                            </UiTableCell>
                                            <UiTableCell>
                                                <TextInput
                                                    type="number"
                                                    step="any"
                                                    min={0}
                                                    max={100}
                                                    placeholder="0"
                                                    value={row.wasteRate}
                                                    onChange={(e) => updateRowItem(index, "wasteRate", Number(e.target.value))}
                                                />
                                            </UiTableCell>
                                            <UiTableCell className="text-center">
                                                <IconButton aria-label="Xóa dòng" onClick={() => removeIngredientRow(index)}>
                                                    <Trash2 size={16} />
                                                </IconButton>
                                            </UiTableCell>
                                        </TableRow>
                                    ))}
                                </tbody>
                            </Table>
                        </div>
                    )}
                </div>
            </div>

            <footer className="mt-6 flex items-center justify-end gap-3 border-t border-pos-border pt-4">
                <Button disabled={formSubmitting} onClick={onClose}>
                    Hủy bỏ
                </Button>
                <Button disabled={formSubmitting || !pricingPreview.quote} type="submit" variant="primary">
                    {formSubmitting ? "Đang lưu..." : isEditMode ? "Lưu thay đổi" : "Tạo mới"}
                </Button>
            </footer>
        </form>
    );
}
