import { formatStockQuantity } from "../../inventory/utils/inventory-format";
import { Download, Upload, Plus, Printer } from "lucide-react";
import { useCallback, useState, useMemo } from "react";
import { Link, generatePath, useNavigate, useParams } from "react-router-dom";
import { toast } from "../../../components/ui/Toast";
import { routePaths } from "../../../routes/path";
import { ActionButton } from "../../manufacturing/components/shared/ActionButton";
import { SearchableDropdown } from "../../manufacturing/components/shared/SearchableDropdown";
import { useLookupDropdown } from "../../manufacturing/components/shared/useLookupDropdown";
import { categoryApi } from "../services/category.api";

import {
    CatalogStatusBadge,
    DetailList,
    CatalogResourceManagement,
    TableCell
} from "../components/CatalogResourceManagement";
import { usePagedApiResource } from "../hooks/useApiResource";
import { useCatalogPageState } from "../hooks/useCatalogPageState";
import { productApi } from "../services/product.api";
import { productVariantApi } from "../services/productVariant.api";
import type { ProductVariant } from "../types/product.types";
import { formatCurrency } from "../utils/product-formatters";
import { BulkBarcodePrintModal } from "../components/BulkBarcodePrintModal";

export function ProductVariantListPage() {
    const { productId } = useParams();
    const navigate = useNavigate();
    const state = useCatalogPageState();

    const [filterCategoryId, setFilterCategoryId] = useState("");
    const [filterProductId, setFilterProductId] = useState(productId && productId !== "ALL" ? productId : "");


    // Searchable dropdown states for Category (bộ lọc)
    const categories = useLookupDropdown(categoryApi.filterOptions);
    const products = useLookupDropdown(productApi.filterOptions);

    const loadVariants = useCallback(
        () =>
            productVariantApi.list({
                page: state.page - 1,
                size: state.pageSize,
                keyword: state.query || undefined,
                productId: filterProductId || undefined,
                categoryId: filterCategoryId || undefined,
                status:
                    state.status === "ALL"
                        ? undefined
                        : state.status
            }),
        [
            filterProductId,
            filterCategoryId,
            state.page,
            state.pageSize,
            state.query,
            state.status
        ]
    );
    const resource = usePagedApiResource(loadVariants);
    const variants = useMemo(() => resource.data?.content ?? [], [resource.data]);

    const [selectedVariantIds, setSelectedVariantIds] = useState<Set<string | number>>(new Set());
    const [showBulkPrintModal, setShowBulkPrintModal] = useState(false);

    const handleToggleSelect = (id: string | number) => {
        setSelectedVariantIds((prev) => {
            const next = new Set(prev);
            if (next.has(id)) {
                next.delete(id);
            } else {
                next.add(id);
            }
            return next;
        });
    };

    const isAllSelected = variants.length > 0 && variants.every((v) => selectedVariantIds.has(v.id));

    const handleToggleSelectAll = () => {
        if (isAllSelected) {
            setSelectedVariantIds((prev) => {
                const next = new Set(prev);
                variants.forEach((v) => next.delete(v.id));
                return next;
            });
        } else {
            setSelectedVariantIds((prev) => {
                const next = new Set(prev);
                variants.forEach((v) => next.add(v.id));
                return next;
            });
        }
    };

    const selectedVariants = useMemo(() => {
        return variants.filter((v) => selectedVariantIds.has(v.id));
    }, [variants, selectedVariantIds]);

    const handleExport = async () => {
        try {
            const blob = await productVariantApi.export(filterProductId || undefined);
            const url = URL.createObjectURL(blob);
            const link = document.createElement("a");
            link.setAttribute("href", url);

            const now = new Date();
            const year = now.getFullYear();
            const month = String(now.getMonth() + 1).padStart(2, "0");
            const day = String(now.getDate()).padStart(2, "0");
            const hours = String(now.getHours()).padStart(2, "0");
            const minutes = String(now.getMinutes()).padStart(2, "0");
            const seconds = String(now.getSeconds()).padStart(2, "0");
            const filename = `Danh_sach_bien_the_san_pham_${year}${month}${day}_${hours}${minutes}${seconds}.xlsx`;

            link.setAttribute("download", filename);
            document.body.appendChild(link);
            link.click();
            document.body.removeChild(link);
        } catch (error) {
            console.error("Lỗi xuất file:", error);
            toast.error("Có lỗi xảy ra khi xuất file!");
        }
    };

    const handleDelete = async (item: ProductVariant) => {
        await productVariantApi.delete(String(item.id));
    };

    return (
        <>
            <CatalogResourceManagement
                title="Mặt hàng"
                description="Quản lý các phiên bản sản phẩm bán được, SKU và định mức nguyên liệu."
                searchPlaceholder="Tìm theo tên sản phẩm, tên mặt hàng, SKU..."
                totalItemsLabel="Tổng số Mặt hàng"
                extraHeaderActions={
                    <>
                        <ActionButton
                            variant={selectedVariantIds.size > 0 ? "primary" : "secondary"}
                            onClick={() => {
                                if (selectedVariantIds.size === 0) {
                                    toast.warning("Vui lòng tích chọn ít nhất một mặt hàng để in mã vạch hàng loạt.");
                                    return;
                                }
                                setShowBulkPrintModal(true);
                            }}
                        >
                            <Printer size={17} aria-hidden="true" />
                            In mã {selectedVariantIds.size > 0 ? `(${selectedVariantIds.size})` : ""}
                        </ActionButton>
                        <ActionButton variant="secondary" onClick={() => navigate(routePaths.productVariantImport)}>
                            <Upload size={17} aria-hidden="true" />
                            Nhập Excel
                        </ActionButton>
                        <ActionButton variant="secondary" onClick={handleExport}>
                            <Download size={17} aria-hidden="true" />
                            Xuất Excel
                        </ActionButton>
                        <ActionButton variant="primary" onClick={() => navigate(routePaths.productVariantCreate, {
                            state: { fromVariantPage: true }
                        })}>
                            <Plus size={17} aria-hidden="true" />
                            Tạo mặt hàng
                        </ActionButton>
                    </>
                }
                items={variants}
                loading={resource.loading}
                error={resource.error}
                query={state.query}
                status={state.status}
                page={(resource.data?.page ?? 0) + 1}
                pageCount={resource.data?.totalPages ?? 1}
                totalItems={resource.data?.totalElements ?? 0}
                pageSize={state.pageSize}
                onQueryChange={state.setQuery}
                onStatusChange={state.setStatus}
                onPageChange={state.setPage}
                onPageSizeChange={state.setPageSize}
                onRefresh={resource.refresh}
                onSubmit={async () => {}}
                onEdit={(item) => navigate(generatePath(routePaths.productVariantEdit, { id: String(item.id) }), {
                    state: { fromVariantPage: true }
                })}
                onChangeStatus={(item) =>
                    productVariantApi.updateStatus(
                        String(item.id),
                        item.status === "ACTIVE" ? "INACTIVE" : "ACTIVE"
                    ).then(() => undefined)
                }
                onDelete={handleDelete}
                filters={[
                    {
                        label: "Danh mục",
                        value: filterCategoryId,
                        options: [],
                        onChange: setFilterCategoryId,
                        render: (
                            <SearchableDropdown
                                value={filterCategoryId}
                                onChange={(val) => {
                                    setFilterCategoryId(val === "ALL" ? "" : val);
                                    state.setPage(1);
                                }}
                                {...categories}
                                placeholder="Chọn danh mục"
                            />
                        )
                    },
                    {
                        label: "Sản phẩm",
                        value: filterProductId,
                        options: [],
                        onChange: setFilterProductId,
                        render: (
                            <SearchableDropdown
                                value={filterProductId}
                                onChange={(val) => {
                                    setFilterProductId(val === "ALL" ? "" : val);
                                    state.setPage(1);
                                }}
                                {...products}
                                placeholder="Chọn sản phẩm"
                            />
                        )
                    }
                ]}
                secondaryFilter={undefined}
                columns={[
                    { key: "variant", label: "Tên Mặt hàng" },
                    { key: "sku", label: "SKU / Mã vạch" },
                    { key: "quantity", label: "Định lượng" },
                    { key: "selling", label: "Giá bán" },
                    { key: "status", label: "Trạng thái" }
                ]}
                selectable={true}
                selectedIds={selectedVariantIds}
                onToggleSelect={handleToggleSelect}
                onToggleSelectAll={handleToggleSelectAll}
                isAllSelected={isAllSelected}
                renderCells={(item) => (
                    <>
                        <TableCell>
                            <Link
                                className="font-bold text-gray-900 hover:text-[#07883a] hover:underline"
                                onClick={(event) => event.stopPropagation()}
                                to={`/system/product-variants/${item.id}`}
                            >
                                {item.variantName}
                            </Link>
                            <div className="text-xs text-gray-500">{item.productName}</div>
                        </TableCell>
                        <TableCell>
                            <div className="font-mono text-xs font-semibold text-gray-700">{item.sku}</div>
                            {item.barcode ? (
                                <div className="font-mono text-xs text-emerald-700 font-medium">{item.barcode}</div>
                            ) : (
                                <span className="text-[11px] text-gray-400 italic">Chưa có mã vạch</span>
                            )}
                        </TableCell>
                        <TableCell>{formatStockQuantity(item.quantity)}</TableCell>
                        <TableCell>{formatCurrency(item.sellingPrice)}</TableCell>
                        <TableCell>
                            <CatalogStatusBadge status={item.status} />
                        </TableCell>
                    </>
                )}
                detailPath={(item) => `/system/product-variants/${item.id}`}
                renderDetail={(item) => {
                    const unitText = item.unitName
                        ? `${item.unitName}${item.unitSymbol ? ` (${item.unitSymbol})` : ""}`
                        : `Mã đơn vị: ${item.unitId}`;
                    return (
                        <div className="grid gap-4">
                            <DetailList
                                items={[
                                    { label: "Sản phẩm", value: item.productName },
                                    { label: "SKU", value: item.sku },
                                    { label: "Mã vạch (Barcode)", value: item.barcode || "Chưa có mã vạch" },
                                    { label: "Tên Mặt hàng", value: item.variantName },
                                    { label: "Định lượng", value: String(item.quantity) },
                                    {
                                        label: "Giá bán",
                                        value: formatCurrency(item.sellingPrice)
                                    },
                                    {
                                        label: "Giá vốn",
                                        value: formatCurrency(item.costPrice)
                                    },
                                    {
                                        label: "Đơn vị bán",
                                        value: unitText
                                    },
                                    {
                                        label: "Chính sách tồn kho",
                                        value:
                                            item.inventoryPolicy === "TRACK_STOCK"
                                                ? "Theo dõi tồn kho"
                                                : "Không theo dõi"
                                    },
                                    {
                                        label: "Trạng thái",
                                        value: (
                                            <CatalogStatusBadge status={item.status} />
                                        )
                                    }
                                ]}
                            />
                            <div className="flex gap-2 justify-end border-t border-pos-border pt-4">
                                <Link
                                    to={`/system/product-variants/${item.id}`}
                                    className="flex items-center gap-1.5 rounded-xl border border-pos-border bg-white px-4 py-2 text-sm font-semibold text-gray-700 hover:bg-neutral-50 active:scale-95 transition-all cursor-pointer"
                                >
                                    Xem chi tiết nâng cao
                                </Link>
                            </div>
                        </div>
                    );
                }}
            />

            <BulkBarcodePrintModal
                isOpen={showBulkPrintModal}
                onClose={() => setShowBulkPrintModal(false)}
                variants={selectedVariants}
            />
        </>
    );
}
