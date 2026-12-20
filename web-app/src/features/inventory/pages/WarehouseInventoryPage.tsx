import { useAuthorization } from "../../../auth/useAuthorization";
import { RefreshCw } from "lucide-react";
import { Button } from "../../../components/ui/Button";
import { useNavigate } from "react-router-dom";
import { routePaths } from "../../../routes/path";
import { useCallback, useEffect, useState } from "react";
import { ListPageHeader } from "../../../components/shared/list/ListPageHeader";
import { SearchInput } from "../../../components/ui/SearchInput";
import { BatchDetailDrawer } from "../components/BatchDetailDrawer";
import { ProductInventorySummaryTable } from "../components/ProductInventorySummaryTable";
import { Pagination } from "../../manufacturing/components/shared/Pagination";
import type { WarehouseInventorySummary } from "../services/warehouseInventory.api";
import { warehouseInventoryApi } from "../services/warehouseInventory.api";

export function WarehouseInventoryPage() {
    const navigate = useNavigate();
    const { isSuperAdmin, isManager } = useAuthorization();
    const [products, setProducts] = useState<WarehouseInventorySummary[]>([]);
    const [loading, setLoading] = useState(false);
    const [keyword, setKeyword] = useState("");
    const [filterItemType, setFilterItemType] = useState<"PRODUCT_VARIANT" | "INGREDIENT">("PRODUCT_VARIANT");
    const isIngredient = filterItemType === "INGREDIENT";
    const [page, setPage] = useState(1);
    const [pageSize, setPageSize] = useState(10);
    const [totalPages, setTotalPages] = useState(0);
    const [totalElements, setTotalElements] = useState(0);

    // Drawer state
    const [drawerOpen, setDrawerOpen] = useState(false);
    const [selectedItemId, setSelectedItemId] = useState<string | null>(null);
    const [selectedLocationId, setSelectedLocationId] = useState<string | null>(null);
    const [selectedLocationName, setSelectedLocationName] = useState<string>("");
    const [selectedItemName, setSelectedItemName] = useState<string>("");

    // Load products
    useEffect(() => {
        let active = true;
        const loadProducts = async () => {
            setLoading(true);
            try {
                // TODO: Get branchId from context
                const branchId = "00000000-0000-0000-0000-000000000001"; // Placeholder
                const data = await warehouseInventoryApi.getProductInventorySummary(branchId, {
                    keyword: keyword || undefined,
                    itemType: filterItemType,
                    page: page - 1,
                    size: pageSize
                });
                if (!active) return;
                setProducts(data.content);
                setTotalPages(data.totalPages);
                setTotalElements(data.totalElements);
            } catch (err) {
                if (!active) return;
                setProducts([]);
                setTotalPages(0);
                setTotalElements(0);
                console.error("Error loading products:", err);
            } finally {
                if (active) setLoading(false);
            }
        };

        loadProducts();
        return () => {
            active = false;
        };
    }, [keyword, filterItemType, page, pageSize]);

    // Load location details when viewing product
    const handleLocationSelect = useCallback(
        async (itemId: string, locationId: string, locationName: string) => {
            try {
                // Find product
                const product = products.find((p) => p.inventoryItemId === itemId);
                if (!product) return;

                // Open drawer
                setSelectedItemId(itemId);
                setSelectedLocationId(locationId);
                setSelectedLocationName(locationName);
                setSelectedItemName(product.itemName);
                setDrawerOpen(true);
            } catch (err) {
                console.error("Error loading location details:", err);
            }
        },
        [products]
    );

    const handleSearch = (value: string) => {
        setKeyword(value);
        setPage(1);
        setDrawerOpen(false);
    };

    return (
        <section className="grid gap-5">
            {/* Header */}
            <ListPageHeader
                description="Theo dõi tồn kho theo mặt hàng, vị trí và lô hàng"
                title="Tồn kho kho tổng"
                actions={
                    (isSuperAdmin() || isManager()) && <Button variant="secondary" onClick={() => navigate(routePaths.inventoryItemsSync)}>
                        <RefreshCw size={16} /> Đồng bộ dữ liệu
                    </Button>
                }
            />

            {/* Search & Filter Card */}
            <div className={`rounded-2xl bg-white p-4 shadow-pos-card transition-all duration-300 ${drawerOpen ? "opacity-50 pointer-events-none" : ""}`}>
                <div className="flex flex-col sm:flex-row items-stretch sm:items-center gap-3 justify-between">
                    <div className="inline-flex rounded-lg border border-stone-200 bg-stone-100 p-1">
                        {(["PRODUCT_VARIANT", "INGREDIENT"] as const).map((type) => (
                            <button
                                type="button"
                                key={type}
                                aria-pressed={filterItemType === type}
                                className={`flex-1 whitespace-nowrap rounded-md px-4 py-1.5 text-sm font-medium transition-colors ${filterItemType === type ? "bg-white text-emerald-800 shadow-sm" : "text-stone-600 hover:text-stone-900"}`}
                                onClick={() => {
                                    if (type === filterItemType) return;
                                    setFilterItemType(type);
                                    setLoading(true);
                                    setPage(1);
                                    setTotalPages(0);
                                    setDrawerOpen(false);
                                }}
                            >
                                {type === "INGREDIENT" ? "Nguyên liệu" : "Mặt hàng"}
                            </button>
                        ))}
                    </div>
                    <SearchInput
                        onChange={handleSearch}
                        placeholder="Tìm theo SKU hoặc tên..."
                        type="text"
                        value={keyword}
                    />
                </div>
            </div>

            {/* Table Card */}
            <div className={`rounded-2xl bg-white shadow-pos-card overflow-hidden transition-all duration-300 ${drawerOpen ? "opacity-50 pointer-events-none" : ""}`}>
                <ProductInventorySummaryTable
                    key={filterItemType}
                    isIngredient={isIngredient}
                    products={products}
                    loading={loading}
                    onLocationSelect={handleLocationSelect}
                    isDetailPanelOpen={drawerOpen}
                />

                {/* Pagination */}
                {totalPages > 0 && (
                    <Pagination
                        page={page}
                        pageCount={totalPages}
                        totalItems={totalElements}
                        pageSize={pageSize}
                        onPageChange={setPage}
                        onPageSizeChange={(size) => {
                            setPageSize(size);
                            setPage(1);
                        }}
                        totalItemsLabel={isIngredient ? "Tổng số nguyên liệu" : "Tổng số mặt hàng"}
                    />
                )}
            </div>

            {/* Batch Detail Drawer (Slide in từ phải) */}
            {selectedItemId && selectedLocationId && (
                <BatchDetailDrawer
                    open={drawerOpen}
                    onClose={() => setDrawerOpen(false)}
                    itemId={selectedItemId}
                    locationId={selectedLocationId}
                    locationName={selectedLocationName}
                    itemName={selectedItemName}
                />
            )}
        </section>
    );
}
