import { Download, Package, Upload } from "lucide-react";
import { useCallback, useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";

import { toast } from "../../../components/ui/Toast";
import { ActionButton } from "../../manufacturing/components/shared/ActionButton";
import { routePaths } from "../../../routes/path";
import {
    CatalogStatusBadge,
    DetailList,
    type FormValues,
    CatalogResourceManagement,
    TableCell
} from "../../product/components/CatalogResourceManagement";
import { LocalSearchableDropdown } from "../../product/components/LocalSearchableDropdown";
import { usePagedApiResource } from "../../product/hooks/useApiResource";
import { useCatalogPageState } from "../../product/hooks/useCatalogPageState";
import { ingredientApi } from "../../product/services/ingredient.api";
import { unitApi } from "../../product/services/unit.api";
import type {
    CatalogStatus,
    Ingredient,
    Unit
} from "../../product/types/product.types";
import {
    getString
} from "../../product/utils/form-values";
import { formatCurrency } from "../../product/utils/product-formatters";

const ingredientTypes = [
    { value: "1", label: "Nguyên liệu trà" },
    { value: "2", label: "Bao bì" }
];

/** Giá bán lẻ theo đơn vị tính, vd "1.200 ₫ / g"; chưa có giá thì nguyên liệu không bán lẻ trong bundle. */
const purchasePriceFormat = new Intl.NumberFormat("vi-VN", {
    style: "currency",
    currency: "VND",
    maximumFractionDigits: 6
});

function formatPurchasePrice(item: Ingredient) {
    if (item.purchasePricePerUnit == null) return "Chưa khai báo";
    const price = purchasePriceFormat.format(item.purchasePricePerUnit);
    return item.unitSymbol ? `${price} / ${item.unitSymbol}` : price;
}

function formatRetailPrice(item: Ingredient) {
    if (item.retailPricePerUnit == null) return "Không bán lẻ";
    const price = formatCurrency(item.retailPricePerUnit);
    return item.unitSymbol ? `${price} / ${item.unitSymbol}` : price;
}

export function RawMaterialListPage() {
    const navigate = useNavigate();
    const state = useCatalogPageState();
    const ingredientType = state.secondaryValue === "ALL" ? undefined : Number(state.secondaryValue);
    const [units, setUnits] = useState<Unit[]>([]);

    useEffect(() => {
        unitApi.listBases()
            .then((res) => setUnits(res || []))
            .catch((err) => console.error("Lỗi tải danh sách đơn vị tính:", err));
    }, []);
    
    const loadIngredients = useCallback(
        () =>
            ingredientApi.list({
                page: state.page - 1,
                size: state.pageSize,
                ingredientType,
                keyword: state.query || undefined,
                status:
                    state.status === "ALL"
                        ? undefined
                        : state.status
            }),
        [
            ingredientType,
            state.page,
            state.pageSize,
            state.query,
            state.status
        ]
    );

    const resource = usePagedApiResource(loadIngredients);
    const ingredients = resource.data?.content ?? [];

    async function submit(
        values: FormValues,
        editingItem: Ingredient | null
    ) {
        const unitIdVal = getString(values, "unitId");
        const retailPriceVal = getString(values, "retailPricePerUnit");
        const purchasePriceVal = getString(values, "purchasePricePerUnit");
        const imageUrl = getString(values, "imageFile") || null;
        const input = {
            name: getString(values, "name"),
            imageUrl: imageUrl,
            unitId: unitIdVal ? unitIdVal : null,
            retailPricePerUnit: retailPriceVal ? Number(retailPriceVal) : null,
            purchasePricePerUnit: purchasePriceVal ? Number(purchasePriceVal) : null,
            type: Number(getString(values, "type") || "1"),
            clearPurchasePrice: !purchasePriceVal && editingItem?.purchasePricePerUnit != null,
            status: getString(values, "status") as CatalogStatus
        };

        if (editingItem) {
            await ingredientApi.update(String(editingItem.id), input);
        } else {
            await ingredientApi.create(input);
        }
    }

    const handleExport = async () => {
        try {
            const blob = await ingredientApi.export({
                ingredientType,
                keyword: state.query || undefined,
                status: state.status === "ALL" ? undefined : state.status
            });
            const url = URL.createObjectURL(blob);
            const link = document.createElement("a");
            link.setAttribute("href", url);
            
            const now = new Date();
            const year = now.getFullYear();
            const month = String(now.getMonth() + 1).padStart(2, '0');
            const day = String(now.getDate()).padStart(2, '0');
            const hours = String(now.getHours()).padStart(2, '0');
            const minutes = String(now.getMinutes()).padStart(2, '0');
            const seconds = String(now.getSeconds()).padStart(2, '0');
            const timestamp = `${year}${month}${day}_${hours}${minutes}${seconds}`;
            
            link.setAttribute("download", `Danh sách nguyên liệu_${timestamp}.xlsx`);
            document.body.appendChild(link);
            link.click();
            document.body.removeChild(link);
        } catch (error) {
            console.error("Lỗi xuất file:", error);
            toast.error("Có lỗi xảy ra khi xuất file!");
        }
    };

    const handleDelete = async (item: Ingredient) => {
        await ingredientApi.delete(String(item.id));
    };

    return (
        <>
            <CatalogResourceManagement
                title="Nguyên liệu"
                description="Quản lý danh sách nguyên liệu và trạng thái sử dụng trong sản xuất."
                createLabel="Tạo nguyên liệu"
                searchPlaceholder="Tìm kiếm nguyên liệu..."
                totalItemsLabel="Tổng số nguyên liệu"
                extraHeaderActions={
                    <>
                        <ActionButton variant="secondary" onClick={() => navigate(routePaths.ingredientImport)}>
                            <Upload size={17} aria-hidden="true" />
                            Nhập Excel
                        </ActionButton>
                        <ActionButton variant="secondary" onClick={handleExport}>
                            <Download size={17} aria-hidden="true" />
                            Xuất Excel
                        </ActionButton>
                    </>
                }
                items={ingredients}
                loading={resource.loading}
                error={resource.error}
                query={state.query}
                filters={[
                    {
                        label: "Loại nguyên liệu",
                        value: state.secondaryValue,
                        options: [{ label: "Tất cả", value: "ALL" }, ...ingredientTypes],
                        onChange: state.setSecondaryValue
                    },
                    {
                        label: "Trạng thái",
                        value: state.status,
                        options: [
                            { label: "Tất cả", value: "ALL" },
                            { label: "Đang hoạt động", value: "ACTIVE" },
                            { label: "Ngừng hoạt động", value: "INACTIVE" }
                        ],
                        onChange: (val) => state.setStatus(val as any)
                    }
                ]}
                page={(resource.data?.page ?? 0) + 1}
                pageCount={resource.data?.totalPages ?? 1}
                totalItems={resource.data?.totalElements ?? 0}
                pageSize={state.pageSize}
                onQueryChange={state.setQuery}
                onPageChange={state.setPage}
                onPageSizeChange={state.setPageSize}
                onRefresh={resource.refresh}
                onSubmit={submit}
                onChangeStatus={(item: Ingredient) =>
                    ingredientApi.updateStatus(
                        String(item.id),
                        item.status === "ACTIVE" ? "INACTIVE" : "ACTIVE"
                    ).then(() => undefined)
                }
                onDelete={handleDelete}
                getInitialValues={(item: Ingredient) => ({
                    name: item.name,
                    imageFile: item.imageUrl ?? "",
                    unitId: item.unitId ? String(item.unitId) : "",
                    retailPricePerUnit: item.retailPricePerUnit != null ? String(item.retailPricePerUnit) : "",
                    purchasePricePerUnit: item.purchasePricePerUnit != null ? String(item.purchasePricePerUnit) : "",
                    type: String(item.type ?? 1),
                    status: item.status
                })}
                columns={[
                    { key: "image", label: "Ảnh" },
                    { key: "ingredientCode", label: "Mã nguyên liệu" },
                    { key: "name", label: "Tên nguyên liệu" },
                    { key: "unit", label: "Đơn vị tính" },
                    { key: "purchasePricePerUnit", label: "Giá nhập / đơn vị" },
                    { key: "retailPricePerUnit", label: "Giá bán lẻ" },
                    { key: "status", label: "Trạng thái" }
                ]}
                renderCells={(item: Ingredient) => (
                    <>
                        <TableCell>
                            {item.imageUrl ? (
                                <img
                                    src={item.imageUrl}
                                    alt=""
                                    className="size-12 rounded-xl object-cover"
                                />
                            ) : (
                                <span className="grid size-12 place-items-center rounded-xl bg-neutral-100 text-gray-500">
                                    <Package size={20} />
                                </span>
                            )}
                        </TableCell>
                        <TableCell className="font-bold text-gray-500">
                            {item.ingredientCode}
                        </TableCell>
                        <TableCell className="font-semibold text-gray-700">
                            {item.name}
                        </TableCell>
                        <TableCell className="text-gray-600">
                            {item.unitName ? `${item.unitName} (${item.unitSymbol || ""})` : "-"}
                        </TableCell>
                        <TableCell className="font-medium text-gray-600">
                            {formatPurchasePrice(item)}
                        </TableCell>
                        <TableCell className="font-medium text-gray-600">
                            {formatRetailPrice(item)}
                        </TableCell>
                        <TableCell>
                            <CatalogStatusBadge status={item.status} />
                        </TableCell>
                    </>
                )}
                renderDetail={(item: Ingredient) => (
                    <div className="grid gap-6">
                        {item.imageUrl ? (
                            <img
                                src={item.imageUrl}
                                alt={item.name}
                                className="h-40 w-full rounded-2xl object-cover"
                            />
                        ) : (
                            <div className="grid h-40 place-items-center rounded-2xl bg-neutral-100 text-gray-500">
                                <Package size={34} />
                            </div>
                        )}
                        <DetailList
                            items={[
                                { label: "Mã nguyên liệu", value: item.ingredientCode },
                                { label: "Tên nguyên liệu", value: item.name },
                                { label: "Đơn vị tính", value: item.unitName ? `${item.unitName} (${item.unitSymbol || ""})` : "-" },
                                { label: "Loại", value: ingredientTypes.find(option => option.value === String(item.type ?? 1))?.label ?? "—" },
                                { label: "Giá nhập / đơn vị", value: formatPurchasePrice(item) },
                                { label: "Giá bán lẻ", value: formatRetailPrice(item) },
                                {
                                    label: "Trạng thái",
                                    value: <CatalogStatusBadge status={item.status} />
                                }
                            ]}
                        />
                    </div>
                )}
                formFields={(editingItem) => [
                    {
                        name: "name",
                        label: "Tên nguyên liệu",
                        required: true,
                        placeholder: "Nhập tên nguyên liệu..."
                    },
                    {
                        name: "type",
                        label: "Loại nguyên liệu",
                        type: "select",
                        required: true,
                        options: ingredientTypes
                    },
                    {
                        name: "unitId",
                        label: "Đơn vị tính",
                        type: "select",
                        render: (value, onChange) => (
                            <LocalSearchableDropdown
                                options={units.map((u) => ({ id: String(u.id), name: `${u.name} (${u.symbol})` }))}
                                value={value}
                                selectedName={value === String(editingItem?.unitId) ? editingItem?.unitName ?? undefined : undefined}
                                onChange={onChange}
                                placeholder="Chọn đơn vị tính..."
                            />
                        )
                    },
                    {
                        name: "status",
                        label: "Trạng thái",
                        type: "select",
                        required: true,
                        options: [
                            { label: "Đang hoạt động", value: "ACTIVE" },
                            { label: "Ngừng hoạt động", value: "INACTIVE" }
                        ]
                    },
                    {
                        name: "purchasePricePerUnit",
                        label: "Giá nhập / đơn vị (₫)",
                        type: "number",
                        min: 0,
                        step: 0.000001
                    },
                    {
                        name: "retailPricePerUnit",
                        label: "Giá bán lẻ / đơn vị (₫)",
                        type: "number",
                        min: 0.01,
                        step: 0.01,
                        placeholder: "Để trống nếu không bán lẻ"
                    },
                    {
                        name: "imageFile",
                        label: "Hình ảnh nguyên liệu",
                        type: "file",
                        purpose: "PRODUCT_IMAGE"
                    }
                ]}
            />
        </>
    );
}
