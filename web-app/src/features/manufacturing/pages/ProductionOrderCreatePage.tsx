import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Link, useNavigate, useSearchParams } from "react-router-dom";

import { useAuthorization } from "../../../auth/role-utils";
import { ROLES } from "../../../auth/roles";
import { Button } from "../../../components/ui/Button";
import { TextInput } from "../../../components/ui/Field";
import { Table, TableCell, TableHead, TableHeaderCell, TableRow } from "../../../components/ui/Table";
import { routePaths } from "../../../routes/path";
import { useReplenishmentSuggestions } from "../../inventory/components/useReplenishmentSuggestions";
import { inventoryLocationApi } from "../../inventory/services/inventoryLocation.api";
import { productVariantApi } from "../../product/services/productVariant.api";
import { bomApi } from "../services/bom.api";
import { productionOrderApi } from "../services/production-order.api";
import { supplierApi } from "../services/supplier.api";
import { SearchableDropdown } from "../components/shared/SearchableDropdown";
import type { LookupItem } from "../components/shared/SearchableDropdown";
import type { BomItemResponse } from "../types/bom.types";
import type { ProductionMaterialCheck } from "../types/production-order.types";

function formatMaterialQuantity(value: number) {
    return value.toLocaleString("vi-VN", { maximumFractionDigits: 4 });
}

export function ProductionOrderCreatePage() {
    const navigate = useNavigate();
    const [searchParams] = useSearchParams();
    const prefillVariantId = searchParams.get("productVariantId")?.trim() ?? "";
    const prefillQtyParam = searchParams.get("suggestedQuantity");
    const parsedPrefillQty = prefillQtyParam !== null ? Number(prefillQtyParam) : NaN;
    const initialPlannedQuantity =
        Number.isFinite(parsedPrefillQty) && parsedPrefillQty > 0 ? Math.ceil(parsedPrefillQty) : 1;

    const { hasAnyRole } = useAuthorization();
    const isManagerOrAdmin = hasAnyRole([ROLES.SUPER_ADMIN, ROLES.MANAGER]);

    const [variantId, setVariantId] = useState(prefillVariantId);
    const [prefilledVariant, setPrefilledVariant] = useState<LookupItem | null>(null);
    const [variantOptions, setVariantOptions] = useState<LookupItem[]>([]);
    const [variantPage, setVariantPage] = useState(0);
    const [variantHasMore, setVariantHasMore] = useState(true);
    const [variantLoading, setVariantLoading] = useState(false);
    const variantSearchRef = useRef("");

    const [locationId, setLocationId] = useState("");
    const [locationOptions, setLocationOptions] = useState<LookupItem[]>([]);
    const [locationPage, setLocationPage] = useState(0);
    const [locationHasMore, setLocationHasMore] = useState(true);
    const [locationLoading, setLocationLoading] = useState(false);
    const locationSearchRef = useRef("");

    const [plannedQuantityInput, setPlannedQuantityInput] = useState(String(initialPlannedQuantity));
    const plannedQuantity = Number(plannedQuantityInput);
    const validPlannedQuantity = Number.isSafeInteger(plannedQuantity) && plannedQuantity > 0;
    const [note, setNote] = useState("");

    const [bomItems, setBomItems] = useState<BomItemResponse[] | null>(null);
    const [bomItemsLoading, setBomItemsLoading] = useState(Boolean(prefillVariantId));
    // Tách riêng lỗi gọi API (mạng/401/500...) khỏi trường hợp BOM thật sự rỗng — nếu gộp chung thì
    // 1 lỗi mạng thoáng qua sẽ hiển thị y hệt "sản phẩm chưa có BOM" dù dữ liệu BOM vẫn tồn tại.
    const [bomFetchError, setBomFetchError] = useState<string | null>(null);
    const bomItemsRequestRef = useRef(0);

    const [submitting, setSubmitting] = useState(false);
    const [error, setError] = useState("");
    const [materialCheckResult, setMaterialCheckResult] = useState<{ key: string; checks: ProductionMaterialCheck[] }>({
        key: "",
        checks: []
    });
    const [creatingReceipt, setCreatingReceipt] = useState(false);

    // Số lượng gợi ý theo ngưỡng tồn, dùng để điền sẵn khi chọn sản phẩm (danh sách cảnh báo nằm ở trang ngưỡng tồn).
    const productionSuggestions = useReplenishmentSuggestions("PRODUCTION");

    const loadVariantOptions = useCallback(async (search: string, page: number) => {
        try {
            setVariantLoading(true);
            const res = await productVariantApi.lookup(search, page, 20);
            setVariantOptions((prev) => (page === 0 ? (res.content ?? []) : [...prev, ...(res.content ?? [])]));
            setVariantHasMore(!res.last);
        } catch (err) {
            console.error("Lỗi tải danh sách sản phẩm", err);
            setVariantHasMore(false);
        } finally {
            setVariantLoading(false);
        }
    }, []);

    useEffect(() => {
        void loadVariantOptions("", 0);
    }, [loadVariantOptions]);

    const handleVariantSearch = useCallback(
        (term: string) => {
            variantSearchRef.current = term;
            setVariantPage(0);
            void loadVariantOptions(term, 0);
        },
        [loadVariantOptions]
    );

    const handleLoadMoreVariants = useCallback(() => {
        if (!variantLoading && variantHasMore) {
            const nextPage = variantPage + 1;
            setVariantPage(nextPage);
            void loadVariantOptions(variantSearchRef.current, nextPage);
        }
    }, [variantLoading, variantHasMore, variantPage, loadVariantOptions]);

    const loadLocationOptions = useCallback(async (search: string, page: number) => {
        try {
            setLocationLoading(true);
            const res = await inventoryLocationApi.lookupByType("WAREHOUSE", search, page, 20);
            const options = (res.content ?? []).map((loc) => ({
                id: String(loc.id),
                name: `${loc.name} (${loc.code})`
            }));
            setLocationOptions((prev) => (page === 0 ? options : [...prev, ...options]));
            setLocationHasMore(!res.last);
            if (page === 0 && options.length > 0) {
                setLocationId((current) => current || options[0].id);
            }
        } catch (err) {
            console.error("Lỗi tải danh sách kho sản xuất", err);
            setLocationHasMore(false);
        } finally {
            setLocationLoading(false);
        }
    }, []);

    useEffect(() => {
        void loadLocationOptions("", 0);
    }, [loadLocationOptions]);

    const handleLocationSearch = useCallback(
        (term: string) => {
            locationSearchRef.current = term;
            setLocationPage(0);
            void loadLocationOptions(term, 0);
        },
        [loadLocationOptions]
    );

    const handleLoadMoreLocations = useCallback(() => {
        if (!locationLoading && locationHasMore) {
            const nextPage = locationPage + 1;
            setLocationPage(nextPage);
            void loadLocationOptions(locationSearchRef.current, nextPage);
        }
    }, [locationLoading, locationHasMore, locationPage, loadLocationOptions]);

    const fetchBomItems = useCallback((forVariantId: string) => {
        const requestId = ++bomItemsRequestRef.current;
        setBomItemsLoading(true);
        setBomFetchError(null);
        bomApi
            .listByVariant(forVariantId)
            .then((items) => {
                if (bomItemsRequestRef.current !== requestId) return;
                setBomItems(items);
            })
            .catch((err) => {
                if (bomItemsRequestRef.current !== requestId) return;
                // Lỗi gọi API (mạng/401/500...) khác với "sản phẩm chưa có BOM" — giữ bomItems ở null
                // (chưa xác định) thay vì ép về [] để không hiển thị nhầm là BOM thật sự rỗng.
                setBomFetchError(
                    err instanceof Error ? err.message : "Không thể tải định mức nguyên liệu của sản phẩm này."
                );
                setBomItems(null);
            })
            .finally(() => {
                if (bomItemsRequestRef.current === requestId) setBomItemsLoading(false);
            });
    }, []);

    // Khi điều hướng từ trang cảnh báo tồn kho với ?productVariantId=...&suggestedQuantity=...
    // tự động nạp thông tin hiển thị cho dropdown và tải định mức nguyên liệu (BOM).
    useEffect(() => {
        if (!prefillVariantId) return;
        const requestId = ++bomItemsRequestRef.current;
        let active = true;

        bomApi
            .listByVariant(prefillVariantId)
            .then((items) => {
                if (!active || bomItemsRequestRef.current !== requestId) return;
                setBomItems(items);
                setBomFetchError(null);
            })
            .catch((err) => {
                if (!active || bomItemsRequestRef.current !== requestId) return;
                setBomFetchError(
                    err instanceof Error ? err.message : "Không thể tải định mức nguyên liệu của sản phẩm này."
                );
                setBomItems(null);
            })
            .finally(() => {
                if (active && bomItemsRequestRef.current === requestId) {
                    setBomItemsLoading(false);
                }
            });

        productVariantApi
            .detail(prefillVariantId)
            .then((variant) => {
                if (!active) return;
                setPrefilledVariant({
                    id: String(variant.id),
                    name: variant.sku ? `${variant.variantName} (${variant.sku})` : variant.variantName
                });
            })
            .catch(() => {
                // Nếu không tải được chi tiết mặt hàng, dropdown vẫn có thể khớp từ danh sách lookup nếu có.
            });

        return () => {
            active = false;
        };
    }, [prefillVariantId]);

    const displayedVariantOptions = useMemo(() => {
        if (!prefilledVariant || variantOptions.some((opt) => opt.id === prefilledVariant.id)) {
            return variantOptions;
        }
        return [prefilledVariant, ...variantOptions];
    }, [prefilledVariant, variantOptions]);

    // Khi chọn sản phẩm: tải luôn danh sách nguyên liệu (BOM) của sản phẩm đó để xem trước
    function handleVariantChange(newVariantId: string) {
        setVariantId(newVariantId);
        setBomFetchError(null);

        if (!newVariantId) {
            ++bomItemsRequestRef.current;
            setBomItems(null);
            return;
        }

        fetchBomItems(newVariantId);
    }

    const noBomAvailable = bomItems !== null && bomItems.length === 0;

    const materialPreviewRows = useMemo(() => {
        if (!bomItems || !validPlannedQuantity) return [];
        return bomItems.map((item) => {
            const wasteRate = item.wasteRate ?? 0;
            const requiredQuantity = item.quantity * plannedQuantity * (1 + wasteRate / 100);
            return {
                id: item.id,
                name: item.ingredient.name,
                unit: item.unit.symbol,
                requiredQuantity
            };
        });
    }, [bomItems, plannedQuantity, validPlannedQuantity]);

    const materialCheckKey =
        variantId && locationId && validPlannedQuantity && bomItems && bomItems.length > 0
            ? `${variantId}|${locationId}|${plannedQuantity}`
            : "";

    useEffect(() => {
        if (!materialCheckKey) return undefined;
        const [checkVariantId, checkLocationId, checkQuantity] = materialCheckKey.split("|");
        let active = true;
        const timer = window.setTimeout(() => {
            productionOrderApi
                .checkMaterials({
                    productVariantId: checkVariantId,
                    plannedQuantity: Number(checkQuantity),
                    locationId: checkLocationId
                })
                .then((checks) => {
                    if (active) setMaterialCheckResult({ key: materialCheckKey, checks: checks ?? [] });
                })
                .catch(() => {
                    if (active) setMaterialCheckResult({ key: materialCheckKey, checks: [] });
                });
        }, 400);
        return () => {
            active = false;
            window.clearTimeout(timer);
        };
    }, [materialCheckKey]);

    const materialShortages =
        materialCheckKey && materialCheckResult.key === materialCheckKey
            ? materialCheckResult.checks.filter((check) => check.shortageQuantity > 0)
            : [];

    async function handleCreateGoodsReceipt() {
        if (materialShortages.length === 0) return;
        setCreatingReceipt(true);
        try {
            const ingredientIds = Array.from(new Set(materialShortages.map((check) => check.ingredientId)));
            const commonSuppliers = await supplierApi.findCommonForIngredients(ingredientIds).catch(() => []);
            navigate(routePaths.goodsReceiptCreate, {
                state: {
                    ...(commonSuppliers.length > 0 ? { prefillSupplier: commonSuppliers[0] } : {}),
                    prefillItems: materialShortages.map((check) => ({
                        inventoryItemId: check.inventoryItemId,
                        quantity: Math.ceil(check.shortageQuantity * 10000) / 10000
                    }))
                }
            });
        } finally {
            setCreatingReceipt(false);
        }
    }

    const canSubmit =
        Boolean(variantId) &&
        Boolean(locationId) &&
        Boolean(bomItems && bomItems.length > 0) &&
        validPlannedQuantity &&
        !submitting;

    async function handleSave(submitAfterCreate: boolean) {
        if (!variantId) {
            setError("Vui lòng chọn sản phẩm cần sản xuất.");
            return;
        }
        if (!locationId) {
            setError("Vui lòng chọn kho/vị trí sản xuất.");
            return;
        }
        if (bomFetchError) {
            setError(bomFetchError);
            return;
        }
        if (!bomItems || bomItems.length === 0) {
            setError("Sản phẩm này chưa có định mức nguyên liệu (BOM) — vui lòng cập nhật BOM trước khi tạo lệnh sản xuất.");
            return;
        }
        if (!validPlannedQuantity) {
            setError("Số lượng kế hoạch phải là số nguyên dương (lớn hơn hoặc bằng 1).");
            return;
        }

        setError("");
        setSubmitting(true);
        try {
            const created = await productionOrderApi.create({
                productVariantId: variantId,
                plannedQuantity,
                locationId,
                note: note.trim() || undefined
            });

            if (submitAfterCreate) {
                await productionOrderApi.submit(created.id);
            }

            navigate(routePaths.productionOrderDetail.replace(":id", created.id));
        } catch (err) {
            setError(err instanceof Error ? err.message : "Tạo lệnh sản xuất thất bại.");
        } finally {
            setSubmitting(false);
        }
    }

    return (
        <section className="grid gap-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
                <Link className="text-sm font-black text-[#159734] hover:underline" to={routePaths.productionOrders}>
                    ← Quay lại danh sách lệnh sản xuất
                </Link>
            </div>

            <header className="grid gap-1 rounded-xl border border-[#e8eef0] bg-white p-5 shadow-pos-card">
                <h1 className="text-2xl font-black text-[#172317]">Tạo lệnh sản xuất</h1>
                <p className="text-sm font-semibold text-[#536078]">
                    Chọn sản phẩm cần sản xuất — hệ thống sẽ tự động lấy định mức nguyên liệu (BOM) đã khai báo cho sản phẩm đó.
                </p>
            </header>

            {error ? (
                <div className="rounded-xl border border-red-200 bg-red-50 p-4 text-sm font-bold text-red-700">
                    {error}
                </div>
            ) : null}

            <div className="grid gap-4 rounded-xl border border-[#e8eef0] bg-white p-5 shadow-pos-card">
                <h2 className="text-base font-black text-[#172317]">1. Thông tin chung</h2>
                <div className="grid gap-4 md:grid-cols-2">
                    <div className="grid gap-1.5">
                        <label className="text-xs font-bold text-[#536078]">Sản phẩm cần sản xuất</label>
                        <SearchableDropdown
                            value={variantId}
                            onChange={(value) => {
                                handleVariantChange(value);
                                // Chọn tay sản phẩm có gợi ý: điền số gợi ý nếu chưa sửa số lượng.
                                const suggestion = productionSuggestions.suggestions.find(
                                    (row) => row.productVariantId === value
                                );
                                if (suggestion && plannedQuantity === 1) {
                                    setPlannedQuantityInput(String(suggestion.suggestedQuantity));
                                }
                            }}
                            options={displayedVariantOptions}
                            onSearch={handleVariantSearch}
                            onLoadMore={handleLoadMoreVariants}
                            hasMore={variantHasMore}
                            loading={variantLoading}
                            placeholder="Tìm theo tên hoặc SKU..."
                            emptyText="Không tìm thấy sản phẩm"
                        />
                    </div>
                    <div className="grid gap-1.5">
                        <label className="text-xs font-bold text-[#536078]">Kho / vị trí sản xuất</label>
                        <SearchableDropdown
                            value={locationId}
                            onChange={setLocationId}
                            options={locationOptions}
                            onSearch={handleLocationSearch}
                            onLoadMore={handleLoadMoreLocations}
                            hasMore={locationHasMore}
                            loading={locationLoading}
                            placeholder="Tìm theo tên kho..."
                            emptyText="Không tìm thấy kho/vị trí"
                        />
                    </div>
                    <div className="grid gap-1.5">
                        <label className="text-xs font-bold text-[#536078]">Số lượng kế hoạch</label>
                        <TextInput
                            aria-invalid={plannedQuantityInput !== "" && !validPlannedQuantity}
                            min={1}
                            step={1}
                            type="number"
                            value={plannedQuantityInput}
                            onChange={(e) => setPlannedQuantityInput(e.target.value)}
                        />
                        {plannedQuantityInput !== "" && !validPlannedQuantity ? (
                            <p className="text-xs text-red-700">Số lượng kế hoạch phải là số nguyên dương.</p>
                        ) : null}
                    </div>
                    <div className="grid gap-1.5">
                        <label className="text-xs font-bold text-[#536078]">Ghi chú</label>
                        <TextInput
                            placeholder="Không bắt buộc"
                            type="text"
                            value={note}
                            onChange={(e) => setNote(e.target.value)}
                        />
                    </div>
                </div>
            </div>

            {variantId ? (
                <div className="grid gap-4 rounded-xl border border-[#e8eef0] bg-white p-5 shadow-pos-card">
                    <h2 className="text-base font-black text-[#172317]">2. Định mức nguyên liệu (BOM)</h2>

                    {bomItemsLoading ? (
                        <div className="text-sm font-semibold text-[#697684]">Đang tải định mức nguyên liệu...</div>
                    ) : bomFetchError ? (
                        <div className="grid gap-2 rounded-lg border border-red-200 bg-red-50 p-3 text-sm font-bold text-red-700">
                            <span>Không thể tải định mức nguyên liệu: {bomFetchError}</span>
                            <Button className="w-fit" onClick={() => fetchBomItems(variantId)} size="sm" variant="dangerOutline">
                                Thử lại
                            </Button>
                        </div>
                    ) : noBomAvailable ? (
                        <div className="rounded-lg border border-amber-200 bg-amber-50 p-3 text-sm font-bold text-amber-700">
                            Sản phẩm này chưa có định mức nguyên liệu (BOM). Vui lòng cập nhật BOM cho mặt hàng trước khi sản xuất.
                        </div>
                    ) : (
                        <div className="grid gap-2">
                            <h3 className="text-sm font-black text-[#172317]">Nguyên liệu dự kiến tiêu thụ</h3>
                            <div className="overflow-hidden rounded-xl border border-[#e8eef0]">
                                <Table>
                                    <TableHead>
                                        <TableRow>
                                            <TableHeaderCell>Nguyên liệu</TableHeaderCell>
                                            <TableHeaderCell className="text-right">Số lượng cần</TableHeaderCell>
                                            <TableHeaderCell>Đơn vị</TableHeaderCell>
                                        </TableRow>
                                    </TableHead>
                                    <tbody>
                                        {materialPreviewRows.map((row) => (
                                            <TableRow key={row.id}>
                                                <TableCell className="font-semibold">{row.name}</TableCell>
                                                <TableCell className="text-right font-mono">
                                                    {row.requiredQuantity.toLocaleString("vi-VN", { maximumFractionDigits: 4 })}
                                                </TableCell>
                                                <TableCell className="text-[#536078]">{row.unit}</TableCell>
                                            </TableRow>
                                        ))}
                                    </tbody>
                                </Table>
                            </div>
                            <p className="text-xs font-semibold italic text-[#697684]">
                                Số liệu chỉ để xem trước — số lượng chính thức sẽ được hệ thống tính lại khi tạo lệnh.
                            </p>
                            {materialShortages.length > 0 ? (
                                <div className="grid gap-2 rounded-lg border border-amber-200 bg-amber-50 p-3 text-sm font-semibold text-amber-800">
                                    <span className="font-black">Không đủ nguyên liệu để sản xuất</span>
                                    <ul className="grid gap-1">
                                        {materialShortages.map((check) => {
                                            const unit = check.unitSymbol ?? "";
                                            return (
                                                <li key={check.inventoryItemId}>
                                                    {check.ingredientName}: cần {formatMaterialQuantity(check.requiredQuantity)} {unit}, còn{" "}
                                                    {formatMaterialQuantity(check.availableQuantity)} {unit}, thiếu{" "}
                                                    {formatMaterialQuantity(check.shortageQuantity)} {unit}.{" "}
                                                    {check.pendingReceiptQuantity > 0
                                                        ? `Đang có phiếu nhập nguyên liệu ${check.pendingReceiptCodes.join(", ")} chờ nhập ${formatMaterialQuantity(check.pendingReceiptQuantity)} ${unit} nguyên liệu này.`
                                                        : "Chưa có phiếu nhập nguyên liệu nào đang chờ."}
                                                </li>
                                            );
                                        })}
                                    </ul>
                                    <Button
                                        className="w-fit"
                                        disabled={creatingReceipt}
                                        onClick={() => void handleCreateGoodsReceipt()}
                                        size="sm"
                                        variant="primary"
                                    >
                                        {creatingReceipt ? "Đang mở..." : "Tạo phiếu nhập nguyên liệu"}
                                    </Button>
                                </div>
                            ) : null}
                        </div>
                    )}
                </div>
            ) : null}

            <div className="flex flex-wrap items-center justify-end gap-2">
                <Button disabled={!canSubmit} onClick={() => void handleSave(false)}>
                    Lưu bản nháp
                </Button>
                <Button disabled={!canSubmit} onClick={() => void handleSave(true)} variant="primary">
                    {submitting ? "Đang xử lý..." : isManagerOrAdmin ? "Tạo & Duyệt ngay" : "Lưu & Gửi duyệt"}
                </Button>
            </div>
        </section>
    );
}
