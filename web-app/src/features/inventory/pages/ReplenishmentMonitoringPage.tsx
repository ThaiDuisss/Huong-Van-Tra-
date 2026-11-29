import {
    AlertTriangle,
    Boxes,
    CheckCircle2,
    Factory,
    PackagePlus,
    Settings2
} from "lucide-react";
import { useCallback, useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";

import { ListPageHeader } from "../../../components/shared/list/ListPageHeader";
import { TablePagination } from "../../../components/shared/list/TablePagination";
import { Button } from "../../../components/ui/Button";
import { SearchInput } from "../../../components/ui/SearchInput";
import { toast } from "../../../components/ui/Toast";
import { routePaths } from "../../../routes/path";
import { supplierApi } from "../../manufacturing/services/supplier.api";
import { replenishmentAlertApi } from "../services/replenishmentAlert.api";
import { replenishmentPolicyApi } from "../services/replenishmentPolicy.api";
import type {
    MonitoringCellStatus,
    ReplenishmentAlert,
    ReplenishmentAlertStatus,
    ReplenishmentAlertSummary,
    ReplenishmentAlertType,
    ReplenishmentMonitoringCell,
    ReplenishmentMonitoringRow
} from "../types/replenishment-policy.types";

type ActiveViewTab = "ALERTS" | "MONITORING";
type MonitoringItemTab = "PRODUCT_VARIANT" | "INGREDIENT";
type AlertActionGroup = "INGREDIENT_RECEIPT" | "SHELF_REPLENISHMENT" | "PRODUCTION";

function getAlertActionGroup(alert: ReplenishmentAlert): AlertActionGroup {
    if (
        alert.alertType === "REORDER_REQUIRED" ||
        (alert.alertType === "OUT_OF_STOCK" && alert.itemType === "INGREDIENT")
    ) {
        return "INGREDIENT_RECEIPT";
    }
    if (alert.alertType === "LOW_STOCK") {
        return "SHELF_REPLENISHMENT";
    }
    return "PRODUCTION";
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

function formatQty(value: number | null | undefined): string {
    if (value === null || value === undefined) return "—";
    return new Intl.NumberFormat("vi-VN", { maximumFractionDigits: 2 }).format(value);
}

function formatDateTime(value: string | null | undefined): string {
    if (!value) return "—";
    return new Date(value).toLocaleString("vi-VN", {
        day: "2-digit",
        month: "2-digit",
        year: "numeric",
        hour: "2-digit",
        minute: "2-digit"
    });
}

function alertTypeBadge(type: ReplenishmentAlertType) {
    switch (type) {
        case "OUT_OF_STOCK":
            return (
                <span className="inline-flex items-center rounded-full bg-red-100 px-2.5 py-0.5 text-xs font-semibold text-red-800">
                    Hết hàng
                </span>
            );
        case "REORDER_REQUIRED":
            return (
                <span className="inline-flex items-center rounded-full bg-amber-100 px-2.5 py-0.5 text-xs font-semibold text-amber-800">
                    Cần nhập NL
                </span>
            );
        case "PRODUCTION_REQUIRED":
            return (
                <span className="inline-flex items-center rounded-full bg-purple-100 px-2.5 py-0.5 text-xs font-semibold text-purple-800">
                    Cần sản xuất
                </span>
            );
        case "LOW_STOCK":
            return (
                <span className="inline-flex items-center rounded-full bg-sky-100 px-2.5 py-0.5 text-xs font-semibold text-sky-800">
                    Cần châm kệ
                </span>
            );
    }
}

function alertStatusBadge(status: ReplenishmentAlertStatus) {
    switch (status) {
        case "OPEN":
            return (
                <span className="inline-flex rounded-full bg-rose-100 px-2 py-0.5 text-xs font-medium text-rose-700">
                    Đang mở
                </span>
            );
        case "ACKNOWLEDGED":
            return (
                <span className="inline-flex rounded-full bg-amber-100 px-2 py-0.5 text-xs font-medium text-amber-800">
                    Đã tiếp nhận
                </span>
            );
        case "ORDERED":
            return (
                <span className="inline-flex rounded-full bg-blue-100 px-2 py-0.5 text-xs font-medium text-blue-800">
                    Đã tạo yêu cầu
                </span>
            );
        case "RESOLVED":
            return (
                <span className="inline-flex rounded-full bg-emerald-100 px-2 py-0.5 text-xs font-medium text-emerald-800">
                    Đã xử lý
                </span>
            );
    }
}

function monitoringStatusBadge(status: MonitoringCellStatus) {
    switch (status) {
        case "OUT_OF_STOCK":
            return (
                <span className="inline-flex rounded-full bg-red-100 px-2 py-0.5 text-xs font-semibold text-red-700">
                    Hết hàng
                </span>
            );
        case "BELOW_MINIMUM":
            return (
                <span className="inline-flex rounded-full bg-amber-100 px-2 py-0.5 text-xs font-semibold text-amber-800">
                    Dưới ngưỡng
                </span>
            );
        case "OK":
            return (
                <span className="inline-flex rounded-full bg-emerald-100 px-2 py-0.5 text-xs font-medium text-emerald-700">
                    Đủ tồn
                </span>
            );
        case "DISABLED":
            return (
                <span className="inline-flex rounded-full bg-stone-100 px-2 py-0.5 text-xs font-medium text-stone-500">
                    Đang tắt
                </span>
            );
        case "UNCONFIGURED":
        default:
            return (
                <span className="inline-flex rounded-full bg-stone-100 px-2 py-0.5 text-xs font-medium text-stone-500">
                    Chưa cấu hình
                </span>
            );
    }
}

export function ReplenishmentMonitoringPage() {
    const navigate = useNavigate();
    const [activeTab, setActiveTab] = useState<ActiveViewTab>("ALERTS");
    const [summary, setSummary] = useState<ReplenishmentAlertSummary>({
        openCount: 0,
        acknowledgedCount: 0,
        orderedCount: 0,
        totalActiveCount: 0
    });

    // Alerts tab state
    const [alerts, setAlerts] = useState<ReplenishmentAlert[]>([]);
    const [alertsLoading, setAlertsLoading] = useState(false);
    const [alertStatusFilter, setAlertStatusFilter] = useState<ReplenishmentAlertStatus | "ALL">("OPEN");
    const [alertTypeFilter, setAlertTypeFilter] = useState<ReplenishmentAlertType | "ALL">("ALL");
    const [alertSearch, setAlertSearch] = useState("");
    const [alertPage, setAlertPage] = useState(1);
    const [alertPageSize, setAlertPageSize] = useState(20);
    const [alertTotalPages, setAlertTotalPages] = useState(0);
    const [alertTotalElements, setAlertTotalElements] = useState(0);
    const [updatingAlertId, setUpdatingAlertId] = useState<string | null>(null);
    const [selectedAlertIds, setSelectedAlertIds] = useState<string[]>([]);
    const [bulkResolving, setBulkResolving] = useState(false);

    // Monitoring tab state
    const [monitoringTab, setMonitoringTab] = useState<MonitoringItemTab>("PRODUCT_VARIANT");
    const [onlyBelowThreshold, setOnlyBelowThreshold] = useState(false);
    const [monitoringRows, setMonitoringRows] = useState<ReplenishmentMonitoringRow[]>([]);
    const [monitoringLoading, setMonitoringLoading] = useState(false);
    const [monitoringSearch, setMonitoringSearch] = useState("");
    const [monitoringPage, setMonitoringPage] = useState(1);
    const [monitoringPageSize, setMonitoringPageSize] = useState(20);
    const [monitoringTotalPages, setMonitoringTotalPages] = useState(0);
    const [monitoringTotalElements, setMonitoringTotalElements] = useState(0);
    const [selectedMonitoringIds, setSelectedMonitoringIds] = useState<string[]>([]);

    const loadSummary = useCallback(async () => {
        try {
            const res = await replenishmentAlertApi.summary();
            setSummary(res);
        } catch {
            // ignore summary errors
        }
    }, []);

    const loadAlerts = useCallback(async () => {
        setAlertsLoading(true);
        try {
            const res = await replenishmentAlertApi.list({
                status: alertStatusFilter === "ALL" ? undefined : alertStatusFilter,
                alertType: alertTypeFilter === "ALL" ? undefined : alertTypeFilter,
                search: alertSearch.trim() || undefined,
                page: alertPage - 1,
                size: alertPageSize
            });
            setAlerts(res.content);
            setSelectedAlertIds([]);
            setAlertTotalPages(res.totalPages);
            setAlertTotalElements(res.totalElements);
        } catch (error) {
            toast.error(getErrorMessage(error, "Không thể tải danh sách cảnh báo tồn kho."));
        } finally {
            setAlertsLoading(false);
        }
    }, [alertStatusFilter, alertTypeFilter, alertSearch, alertPage, alertPageSize]);

    const loadMonitoring = useCallback(async () => {
        setMonitoringLoading(true);
        try {
            const res = await replenishmentPolicyApi.monitoring({
                itemType: monitoringTab,
                onlyBelowThreshold,
                search: monitoringSearch.trim() || undefined,
                page: monitoringPage - 1,
                size: monitoringPageSize
            });
            setMonitoringRows(res.content);
            setSelectedMonitoringIds([]);
            setMonitoringTotalPages(res.totalPages);
            setMonitoringTotalElements(res.totalElements);
        } catch (error) {
            toast.error(getErrorMessage(error, "Không thể tải dữ liệu giám sát ngưỡng tồn kho."));
        } finally {
            setMonitoringLoading(false);
        }
    }, [monitoringTab, onlyBelowThreshold, monitoringSearch, monitoringPage, monitoringPageSize]);

    useEffect(() => {
        void loadSummary();
    }, [loadSummary]);

    useEffect(() => {
        if (activeTab === "ALERTS") {
            void loadAlerts();
        } else {
            void loadMonitoring();
        }
    }, [activeTab, loadAlerts, loadMonitoring]);

    const handleUpdateAlertStatus = async (alertId: string, status: ReplenishmentAlertStatus) => {
        setUpdatingAlertId(alertId);
        try {
            await replenishmentAlertApi.updateStatus(alertId, status);
            toast.success("Đã cập nhật trạng thái cảnh báo.");
            await Promise.all([loadAlerts(), loadSummary()]);
        } catch (error) {
            toast.error(getErrorMessage(error, "Không thể cập nhật trạng thái cảnh báo."));
        } finally {
            setUpdatingAlertId(null);
        }
    };

    const [checkingSupplier, setCheckingSupplier] = useState(false);

    const navigateWithCommonSupplier = async (
        items: Array<{ inventoryItemId: string; ingredientId: string; quantity: number }>
    ) => {
        if (items.length === 0) return;
        const ingredientIds = Array.from(new Set(items.map((i) => i.ingredientId).filter(Boolean)));
        setCheckingSupplier(true);
        try {
            const commonSuppliers = await supplierApi.findCommonForIngredients(ingredientIds);
            if (!commonSuppliers || commonSuppliers.length === 0) {
                toast.error(
                    ingredientIds.length === 1
                        ? "Nguyên liệu này chưa được gán nhà cung cấp đang hoạt động."
                        : "Các nguyên liệu đã chọn không có nhà cung cấp chung. Vui lòng tách riêng theo từng nhà cung cấp."
                );
                return;
            }
            const firstSupplier = commonSuppliers[0];
            navigate(routePaths.goodsReceiptCreate, {
                state: {
                    prefillSupplier: firstSupplier,
                    prefillItems: items.map((i) => ({
                        inventoryItemId: i.inventoryItemId,
                        quantity: i.quantity > 0 ? i.quantity : 10
                    }))
                }
            });
        } catch (error) {
            toast.error(getErrorMessage(error, "Không thể kiểm tra nhà cung cấp chung cho nguyên liệu."));
        } finally {
            setCheckingSupplier(false);
        }
    };

    const goCreateGoodsReceipt = (
        inventoryItemId: string,
        ingredientId: string,
        suggestedQuantity: number
    ) => {
        void navigateWithCommonSupplier([
            {
                inventoryItemId,
                ingredientId,
                quantity: suggestedQuantity > 0 ? suggestedQuantity : 10
            }
        ]);
    };

    const goCreateProductionOrder = (productVariantId: string, suggestedQuantity: number) => {
        const params = new URLSearchParams({
            productVariantId,
            suggestedQuantity: String(suggestedQuantity > 0 ? suggestedQuantity : 1)
        });
        navigate(`${routePaths.inventoryProductionOrderCreate}?${params.toString()}`);
    };

    const goCreateShelfReplenishment = (
        productVariantId: string,
        itemName: string,
        suggestedQuantity: number
    ) => {
        navigate(routePaths.shelfReplenishmentCreate, {
            state: {
                prefillItems: [
                    {
                        productVariantId,
                        name: itemName,
                        quantity: suggestedQuantity > 0 ? suggestedQuantity : 1
                    }
                ]
            }
        });
    };

    const selectedAlerts = alerts.filter((a) => selectedAlertIds.includes(a.id));
    const activeAlertGroup: AlertActionGroup | null =
        selectedAlerts.length > 0 ? getAlertActionGroup(selectedAlerts[0]) : null;

    const toggleSelectAlert = (alert: ReplenishmentAlert) => {
        const group = getAlertActionGroup(alert);
        if (activeAlertGroup && group !== activeAlertGroup && !selectedAlertIds.includes(alert.id)) {
            toast.error("Chỉ có thể chọn nhiều cảnh báo cùng loại xử lý.");
            return;
        }
        setSelectedAlertIds((prev) =>
            prev.includes(alert.id) ? prev.filter((id) => id !== alert.id) : [...prev, alert.id]
        );
    };

    const toggleSelectAllAlerts = () => {
        if (selectedAlertIds.length > 0) {
            setSelectedAlertIds([]);
            return;
        }
        if (alerts.length === 0) return;
        const targetGroup = getAlertActionGroup(alerts[0]);
        setSelectedAlertIds(
            alerts.filter((a) => getAlertActionGroup(a) === targetGroup).map((a) => a.id)
        );
    };

    const handleBulkResolveAlerts = async () => {
        const toResolve = selectedAlerts.filter((a) => a.status !== "RESOLVED");
        if (toResolve.length === 0) return;
        setBulkResolving(true);
        try {
            await Promise.all(
                toResolve.map((a) => replenishmentAlertApi.updateStatus(a.id, "RESOLVED"))
            );
            toast.success(`Đã đóng ${toResolve.length} cảnh báo.`);
            setSelectedAlertIds([]);
            await Promise.all([loadAlerts(), loadSummary()]);
        } catch (error) {
            toast.error(getErrorMessage(error, "Có lỗi khi đóng hàng loạt cảnh báo."));
        } finally {
            setBulkResolving(false);
        }
    };

    const handleBulkAlertAction = () => {
        if (selectedAlerts.length === 0 || !activeAlertGroup) return;
        if (activeAlertGroup === "INGREDIENT_RECEIPT") {
            const byItem = new Map<string, { ingredientId: string; quantity: number }>();
            for (const a of selectedAlerts) {
                const prev = byItem.get(a.inventoryItemId);
                const qty = a.suggestedQuantity > 0 ? a.suggestedQuantity : 10;
                byItem.set(a.inventoryItemId, {
                    ingredientId: a.referenceId,
                    quantity: prev ? Math.max(prev.quantity, qty) : qty
                });
            }
            void navigateWithCommonSupplier(
                Array.from(byItem.entries()).map(([inventoryItemId, v]) => ({
                    inventoryItemId,
                    ingredientId: v.ingredientId,
                    quantity: v.quantity
                }))
            );
            return;
        }
        if (activeAlertGroup === "SHELF_REPLENISHMENT") {
            const byVariant = new Map<string, { name: string; quantity: number }>();
            for (const a of selectedAlerts) {
                const prev = byVariant.get(a.referenceId);
                const qty = a.suggestedQuantity > 0 ? a.suggestedQuantity : 1;
                byVariant.set(a.referenceId, {
                    name: a.itemName,
                    quantity: prev ? Math.max(prev.quantity, qty) : qty
                });
            }
            navigate(routePaths.shelfReplenishmentCreate, {
                state: {
                    prefillItems: Array.from(byVariant.entries()).map(([productVariantId, v]) => ({
                        productVariantId,
                        name: v.name,
                        quantity: v.quantity
                    }))
                }
            });
        }
    };

    const selectedMonitoringRows = monitoringRows.filter((r) =>
        selectedMonitoringIds.includes(r.inventoryItemId)
    );

    const toggleSelectMonitoringRow = (itemId: string) => {
        setSelectedMonitoringIds((prev) =>
            prev.includes(itemId) ? prev.filter((id) => id !== itemId) : [...prev, itemId]
        );
    };

    const toggleSelectAllMonitoring = () => {
        if (selectedMonitoringIds.length === monitoringRows.length) {
            setSelectedMonitoringIds([]);
        } else {
            setSelectedMonitoringIds(monitoringRows.map((r) => r.inventoryItemId));
        }
    };

    const handleBulkMonitoringAction = () => {
        if (selectedMonitoringRows.length === 0) return;
        if (monitoringTab === "INGREDIENT") {
            void navigateWithCommonSupplier(
                selectedMonitoringRows.map((r) => ({
                    inventoryItemId: r.inventoryItemId,
                    ingredientId: r.referenceId,
                    quantity: r.warehouse.suggestedQuantity > 0 ? r.warehouse.suggestedQuantity : 10
                }))
            );
            return;
        }
        navigate(routePaths.shelfReplenishmentCreate, {
            state: {
                prefillItems: selectedMonitoringRows.map((r) => ({
                    productVariantId: r.referenceId,
                    name: r.itemName,
                    quantity:
                        r.shelf && r.shelf.suggestedQuantity > 0 ? r.shelf.suggestedQuantity : 1
                }))
            }
        });
    };

    const renderMonitoringCell = (cell: ReplenishmentMonitoringCell | null) => {
        if (!cell) {
            return <span className="text-xs text-stone-400">—</span>;
        }
        return (
            <div className="space-y-1">
                <div className="flex items-center justify-between gap-2">
                    <span className="text-sm font-semibold text-stone-900">
                        {formatQty(cell.availableQuantity)}
                    </span>
                    {monitoringStatusBadge(cell.status)}
                </div>
                <div className="text-xs text-stone-500">
                    Ngưỡng: {formatQty(cell.minimumStock)}
                    {cell.maximumStock !== null && ` · Tối đa: ${formatQty(cell.maximumStock)}`}
                    {cell.productionBatchQuantity !== null && ` · Lô SX: ${formatQty(cell.productionBatchQuantity)}`}
                </div>
            </div>
        );
    };

    return (
        <div className="space-y-4">
            <ListPageHeader
                title="Cảnh báo tồn kho"
                description="Giám sát tồn kho thực tế so với ngưỡng tại Kho & Kệ, tiếp nhận cảnh báo và tạo nhanh phiếu nhập, lệnh sản xuất, phiếu nhập kệ."
                actions={
                    <Button
                        variant="secondary"
                        onClick={() => navigate(routePaths.inventoryReplenishmentPolicies)}
                    >
                        <Settings2 className="h-4 w-4" />
                        Cấu hình chính sách ngưỡng
                    </Button>
                }
            />

            {/* Summary KPI Bar */}
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-4">
                <div className="rounded-xl border border-rose-200 bg-rose-50/60 p-3.5">
                    <div className="text-xs font-medium text-rose-700">Cảnh báo đang mở</div>
                    <div className="mt-1 text-2xl font-bold text-rose-900">{summary.openCount}</div>
                </div>
                <div className="rounded-xl border border-amber-200 bg-amber-50/60 p-3.5">
                    <div className="text-xs font-medium text-amber-800">Đã tiếp nhận</div>
                    <div className="mt-1 text-2xl font-bold text-amber-950">{summary.acknowledgedCount}</div>
                </div>
                <div className="rounded-xl border border-blue-200 bg-blue-50/60 p-3.5">
                    <div className="text-xs font-medium text-blue-800">Đã tạo yêu cầu</div>
                    <div className="mt-1 text-2xl font-bold text-blue-950">{summary.orderedCount}</div>
                </div>
                <div className="rounded-xl border border-stone-200 bg-white p-3.5">
                    <div className="text-xs font-medium text-stone-600">Tổng cần theo dõi</div>
                    <div className="mt-1 text-2xl font-bold text-stone-900">{summary.totalActiveCount}</div>
                </div>
            </div>

            {/* Main View Tabs */}
            <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-stone-200 bg-white p-3 shadow-sm">
                <div className="inline-flex rounded-lg border border-stone-200 bg-stone-100 p-1">
                    <button
                        type="button"
                        onClick={() => setActiveTab("ALERTS")}
                        className={`inline-flex items-center gap-1.5 rounded-md px-4 py-1.5 text-sm font-medium transition-colors ${
                            activeTab === "ALERTS"
                                ? "bg-white text-emerald-800 shadow-sm"
                                : "text-stone-600 hover:text-stone-900"
                        }`}
                    >
                        <AlertTriangle className="h-4 w-4" />
                        Cảnh báo tồn kho
                        {summary.openCount > 0 && (
                            <span className="ml-1 rounded-full bg-rose-600 px-1.5 py-0.5 text-[11px] font-bold text-white">
                                {summary.openCount}
                            </span>
                        )}
                    </button>
                    <button
                        type="button"
                        onClick={() => setActiveTab("MONITORING")}
                        className={`inline-flex items-center gap-1.5 rounded-md px-4 py-1.5 text-sm font-medium transition-colors ${
                            activeTab === "MONITORING"
                                ? "bg-white text-emerald-800 shadow-sm"
                                : "text-stone-600 hover:text-stone-900"
                        }`}
                    >
                        <Boxes className="h-4 w-4" />
                        Giám sát Kho &amp; Kệ
                    </button>
                </div>

                {activeTab === "ALERTS" ? (
                    <div className="flex flex-wrap items-center gap-2">
                        <select
                            value={alertStatusFilter}
                            onChange={(e) => {
                                setAlertStatusFilter(e.target.value as ReplenishmentAlertStatus | "ALL");
                                setAlertPage(1);
                            }}
                            className="rounded-lg border border-stone-200 bg-white px-3 py-1.5 text-sm text-stone-700"
                        >
                            <option value="OPEN">Đang mở</option>
                            <option value="ACKNOWLEDGED">Đã tiếp nhận</option>
                            <option value="ORDERED">Đã tạo yêu cầu</option>
                            <option value="RESOLVED">Đã xử lý</option>
                            <option value="ALL">Tất cả trạng thái</option>
                        </select>
                        <select
                            value={alertTypeFilter}
                            onChange={(e) => {
                                setAlertTypeFilter(e.target.value as ReplenishmentAlertType | "ALL");
                                setAlertPage(1);
                            }}
                            className="rounded-lg border border-stone-200 bg-white px-3 py-1.5 text-sm text-stone-700"
                        >
                            <option value="ALL">Tất cả loại cảnh báo</option>
                            <option value="REORDER_REQUIRED">Cần nhập nguyên liệu</option>
                            <option value="OUT_OF_STOCK">Hết hàng</option>
                            <option value="PRODUCTION_REQUIRED">Cần sản xuất</option>
                            <option value="LOW_STOCK">Cần châm kệ</option>
                        </select>
                        <div className="w-64">
                            <SearchInput
                                value={alertSearch}
                                onChange={(val) => {
                                    setAlertSearch(val);
                                    setAlertPage(1);
                                }}
                                placeholder="Tìm mã hoặc tên mặt hàng..."
                            />
                        </div>
                    </div>
                ) : (
                    <div className="flex flex-wrap items-center gap-3">
                        <div className="inline-flex rounded-lg border border-stone-200 bg-stone-50 p-0.5">
                            <button
                                type="button"
                                onClick={() => {
                                    setMonitoringTab("PRODUCT_VARIANT");
                                    setMonitoringPage(1);
                                }}
                                className={`rounded-md px-3 py-1 text-xs font-medium ${
                                    monitoringTab === "PRODUCT_VARIANT"
                                        ? "bg-white text-emerald-800 shadow-xs"
                                        : "text-stone-600"
                                }`}
                            >
                                Thành phẩm (Kho &amp; Kệ)
                            </button>
                            <button
                                type="button"
                                onClick={() => {
                                    setMonitoringTab("INGREDIENT");
                                    setMonitoringPage(1);
                                }}
                                className={`rounded-md px-3 py-1 text-xs font-medium ${
                                    monitoringTab === "INGREDIENT"
                                        ? "bg-white text-emerald-800 shadow-xs"
                                        : "text-stone-600"
                                }`}
                            >
                                Nguyên liệu (Kho)
                            </button>
                        </div>

                        <label className="inline-flex cursor-pointer items-center gap-1.5 text-xs font-medium text-stone-700">
                            <input
                                type="checkbox"
                                checked={onlyBelowThreshold}
                                onChange={(e) => {
                                    setOnlyBelowThreshold(e.target.checked);
                                    setMonitoringPage(1);
                                }}
                                className="h-4 w-4 rounded border-stone-300 text-emerald-600 focus:ring-emerald-500"
                            />
                            Chỉ hiện mục dưới ngưỡng
                        </label>

                        <div className="w-64">
                            <SearchInput
                                value={monitoringSearch}
                                onChange={(val) => {
                                    setMonitoringSearch(val);
                                    setMonitoringPage(1);
                                }}
                                placeholder="Tìm mã hoặc tên mặt hàng..."
                            />
                        </div>
                    </div>
                )}
            </div>

            {activeTab === "ALERTS" ? (
                <div className="space-y-3">
                    {selectedAlertIds.length > 0 && (
                        <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-emerald-200 bg-emerald-50/70 px-4 py-2.5">
                            <span className="text-sm font-medium text-emerald-900">
                                Đã chọn {selectedAlertIds.length} cảnh báo
                                {activeAlertGroup === "INGREDIENT_RECEIPT"
                                    ? " (Nhập nguyên liệu)"
                                    : activeAlertGroup === "SHELF_REPLENISHMENT"
                                      ? " (Nhập kệ)"
                                      : " (Sản xuất)"}
                            </span>
                            <div className="flex flex-wrap items-center gap-2">
                                {activeAlertGroup === "INGREDIENT_RECEIPT" && (
                                    <Button size="sm" disabled={checkingSupplier} onClick={handleBulkAlertAction}>
                                        <Boxes className="h-4 w-4" />
                                        {checkingSupplier
                                            ? "Đang kiểm tra NCC..."
                                            : `Tạo phiếu nhập NL (${selectedAlertIds.length})`}
                                    </Button>
                                )}
                                {activeAlertGroup === "SHELF_REPLENISHMENT" && (
                                    <Button size="sm" onClick={handleBulkAlertAction}>
                                        <PackagePlus className="h-4 w-4" />
                                        Tạo phiếu nhập kệ ({selectedAlertIds.length})
                                    </Button>
                                )}
                                <Button
                                    size="sm"
                                    variant="secondary"
                                    disabled={bulkResolving}
                                    onClick={handleBulkResolveAlerts}
                                >
                                    <CheckCircle2 className="h-4 w-4 text-emerald-600" />
                                    {bulkResolving ? "Đang đóng..." : "Đóng đã chọn"}
                                </Button>
                                <Button
                                    size="sm"
                                    variant="ghost"
                                    onClick={() => setSelectedAlertIds([])}
                                >
                                    Bỏ chọn
                                </Button>
                            </div>
                        </div>
                    )}
                <div className="overflow-hidden rounded-xl border border-stone-200 bg-white shadow-sm">
                    <div className="overflow-x-auto">
                        <table className="min-w-full border-collapse text-sm">
                            <thead className="bg-stone-50 text-xs font-semibold uppercase text-stone-600">
                                <tr>
                                    <th className="w-10 border-b border-stone-200 px-2.5 py-2.5 text-center">
                                        <input
                                            type="checkbox"
                                            aria-label="Chọn tất cả cảnh báo cùng loại"
                                            checked={
                                                alerts.length > 0 && selectedAlertIds.length > 0
                                            }
                                            onChange={toggleSelectAllAlerts}
                                            disabled={alertsLoading || alerts.length === 0}
                                            className="h-4 w-4 cursor-pointer rounded border-stone-300 text-emerald-600 focus:ring-emerald-500"
                                        />
                                    </th>
                                    <th className="border-b border-stone-200 px-3 py-2.5 text-left">Mặt hàng</th>
                                    <th className="border-b border-stone-200 px-3 py-2.5 text-left">Vị trí</th>
                                    <th className="border-b border-stone-200 px-3 py-2.5 text-left">Loại cảnh báo</th>
                                    <th className="border-b border-stone-200 px-3 py-2.5 text-right">Tồn / Ngưỡng</th>
                                    <th className="border-b border-stone-200 px-3 py-2.5 text-right">SL đề xuất</th>
                                    <th className="border-b border-stone-200 px-3 py-2.5 text-left">Trạng thái</th>
                                    <th className="border-b border-stone-200 px-3 py-2.5 text-left">Thời điểm</th>
                                    <th className="border-b border-stone-200 px-3 py-2.5 text-right">Hành động</th>
                                </tr>
                            </thead>
                            <tbody className="divide-y divide-stone-100">
                                {alertsLoading ? (
                                    <tr>
                                        <td colSpan={9} className="px-4 py-10 text-center text-stone-500">
                                            Đang tải cảnh báo tồn kho...
                                        </td>
                                    </tr>
                                ) : alerts.length === 0 ? (
                                    <tr>
                                        <td colSpan={9} className="px-4 py-10 text-center text-stone-500">
                                            Không có cảnh báo nào phù hợp.
                                        </td>
                                    </tr>
                                ) : (
                                    alerts.map((alert) => {
                                        const isBusy = updatingAlertId === alert.id;
                                        const isSelected = selectedAlertIds.includes(alert.id);
                                        const rowGroup = getAlertActionGroup(alert);
                                        const incompatible =
                                            activeAlertGroup !== null &&
                                            rowGroup !== activeAlertGroup &&
                                            !isSelected;
                                        return (
                                            <tr
                                                key={alert.id}
                                                className={
                                                    isSelected
                                                        ? "bg-emerald-50/40"
                                                        : "hover:bg-stone-50/70"
                                                }
                                            >
                                                <td className="px-2.5 py-2.5 text-center">
                                                    <input
                                                        type="checkbox"
                                                        aria-label={`Chọn ${alert.itemName}`}
                                                        checked={isSelected}
                                                        disabled={incompatible || bulkResolving}
                                                        onChange={() => toggleSelectAlert(alert)}
                                                        className="h-4 w-4 cursor-pointer rounded border-stone-300 text-emerald-600 focus:ring-emerald-500 disabled:cursor-not-allowed disabled:opacity-40"
                                                    />
                                                </td>
                                                <td className="px-3 py-2.5">
                                                    <div className="font-medium text-stone-900">{alert.itemName}</div>
                                                    <div className="text-xs text-stone-500">{alert.itemCode}</div>
                                                </td>
                                                <td className="px-3 py-2.5">
                                                    <div className="text-stone-800">{alert.locationName}</div>
                                                    <div className="text-xs text-stone-500">
                                                        {alert.locationType === "WAREHOUSE" ? "Kho" : "Kệ"}
                                                    </div>
                                                </td>
                                                <td className="px-3 py-2.5">{alertTypeBadge(alert.alertType)}</td>
                                                <td className="px-3 py-2.5 text-right">
                                                    <span className="font-semibold text-rose-700">
                                                        {formatQty(alert.availableQuantitySnapshot)}
                                                    </span>
                                                    <span className="text-stone-400"> / </span>
                                                    <span className="text-stone-700">
                                                        {formatQty(alert.reorderPointSnapshot)}
                                                    </span>
                                                </td>
                                                <td className="px-3 py-2.5 text-right font-semibold text-emerald-700">
                                                    {formatQty(alert.suggestedQuantity)}
                                                </td>
                                                <td className="px-3 py-2.5">{alertStatusBadge(alert.status)}</td>
                                                <td className="px-3 py-2.5 text-xs text-stone-500">
                                                    {formatDateTime(alert.openedAt)}
                                                </td>
                                                <td className="px-3 py-2.5">
                                                    <div className="flex flex-wrap items-center justify-end gap-1.5">
                                                        {(alert.alertType === "REORDER_REQUIRED" ||
                                                            (alert.alertType === "OUT_OF_STOCK" &&
                                                                alert.itemType === "INGREDIENT")) && (
                                                            <Button
                                                                size="sm"
                                                                variant="secondary"
                                                                disabled={checkingSupplier}
                                                                onClick={() =>
                                                                    goCreateGoodsReceipt(
                                                                        alert.inventoryItemId,
                                                                        alert.referenceId,
                                                                        alert.suggestedQuantity
                                                                    )
                                                                }
                                                            >
                                                                <Boxes className="h-3.5 w-3.5" />
                                                                Nhập NL
                                                            </Button>
                                                        )}
                                                        {alert.alertType === "PRODUCTION_REQUIRED" && (
                                                            <Button
                                                                size="sm"
                                                                variant="secondary"
                                                                onClick={() =>
                                                                    goCreateProductionOrder(
                                                                        alert.referenceId,
                                                                        alert.suggestedQuantity
                                                                    )
                                                                }
                                                            >
                                                                <Factory className="h-3.5 w-3.5" />
                                                                Tạo lệnh SX
                                                            </Button>
                                                        )}
                                                        {alert.alertType === "LOW_STOCK" && (
                                                            <Button
                                                                size="sm"
                                                                variant="secondary"
                                                                onClick={() =>
                                                                    goCreateShelfReplenishment(
                                                                        alert.referenceId,
                                                                        alert.itemName,
                                                                        alert.suggestedQuantity
                                                                    )
                                                                }
                                                            >
                                                                <PackagePlus className="h-3.5 w-3.5" />
                                                                Nhập kệ
                                                            </Button>
                                                        )}
                                                        {alert.status !== "RESOLVED" && (
                                                            <Button
                                                                size="sm"
                                                                variant="ghost"
                                                                disabled={isBusy}
                                                                onClick={() =>
                                                                    handleUpdateAlertStatus(alert.id, "RESOLVED")
                                                                }
                                                            >
                                                                <CheckCircle2 className="h-3.5 w-3.5 text-emerald-600" />
                                                                Đóng
                                                            </Button>
                                                        )}
                                                    </div>
                                                </td>
                                            </tr>
                                        );
                                    })
                                )}
                            </tbody>
                        </table>
                    </div>
                    <TablePagination
                        page={alertPage}
                        totalPages={alertTotalPages}
                        totalItems={alertTotalElements}
                        pageSize={alertPageSize}
                        itemLabel="cảnh báo"
                        onPageChange={setAlertPage}
                        pageSizeOptions={[10, 20, 30, 50]}
                        onPageSizeChange={(next) => {
                            setAlertPageSize(next);
                            setAlertPage(1);
                        }}
                        disabled={alertsLoading}
                    />
                </div>
                </div>
            ) : (
                <div className="space-y-3">
                    {selectedMonitoringIds.length > 0 && (
                        <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-emerald-200 bg-emerald-50/70 px-4 py-2.5">
                            <span className="text-sm font-medium text-emerald-900">
                                Đã chọn {selectedMonitoringIds.length}{" "}
                                {monitoringTab === "INGREDIENT" ? "nguyên liệu" : "sản phẩm"}
                            </span>
                            <div className="flex flex-wrap items-center gap-2">
                                {monitoringTab === "INGREDIENT" ? (
                                    <Button size="sm" disabled={checkingSupplier} onClick={handleBulkMonitoringAction}>
                                        <Boxes className="h-4 w-4" />
                                        {checkingSupplier
                                            ? "Đang kiểm tra NCC..."
                                            : `Tạo phiếu nhập NL (${selectedMonitoringIds.length})`}
                                    </Button>
                                ) : (
                                    <Button size="sm" onClick={handleBulkMonitoringAction}>
                                        <PackagePlus className="h-4 w-4" />
                                        Tạo phiếu nhập kệ ({selectedMonitoringIds.length})
                                    </Button>
                                )}
                                <Button
                                    size="sm"
                                    variant="ghost"
                                    onClick={() => setSelectedMonitoringIds([])}
                                >
                                    Bỏ chọn
                                </Button>
                            </div>
                        </div>
                    )}
                <div className="overflow-hidden rounded-xl border border-stone-200 bg-white shadow-sm">
                    <div className="overflow-x-auto">
                        <table className="min-w-full border-collapse text-sm">
                            <thead className="bg-stone-50 text-xs font-semibold uppercase text-stone-600">
                                <tr>
                                    <th className="w-10 border-b border-stone-200 px-2.5 py-2.5 text-center">
                                        <input
                                            type="checkbox"
                                            aria-label="Chọn tất cả mặt hàng"
                                            checked={
                                                monitoringRows.length > 0 &&
                                                selectedMonitoringIds.length === monitoringRows.length
                                            }
                                            onChange={toggleSelectAllMonitoring}
                                            disabled={monitoringLoading || monitoringRows.length === 0}
                                            className="h-4 w-4 cursor-pointer rounded border-stone-300 text-emerald-600 focus:ring-emerald-500"
                                        />
                                    </th>
                                    <th className="border-b border-stone-200 px-3 py-2.5 text-left">
                                        {monitoringTab === "PRODUCT_VARIANT" ? "Biến thể sản phẩm" : "Nguyên liệu"}
                                    </th>
                                    <th className="border-b border-stone-200 bg-amber-50/60 px-3 py-2.5 text-left text-amber-900">
                                        Trong Kho (WAREHOUSE)
                                    </th>
                                    {monitoringTab === "PRODUCT_VARIANT" && (
                                        <th className="border-b border-stone-200 bg-sky-50/60 px-3 py-2.5 text-left text-sky-900">
                                            Trên Kệ (SHELF)
                                        </th>
                                    )}
                                    <th className="border-b border-stone-200 px-3 py-2.5 text-right">
                                        Tạo yêu cầu nhanh
                                    </th>
                                </tr>
                            </thead>
                            <tbody className="divide-y divide-stone-100">
                                {monitoringLoading ? (
                                    <tr>
                                        <td
                                            colSpan={monitoringTab === "PRODUCT_VARIANT" ? 5 : 4}
                                            className="px-4 py-10 text-center text-stone-500"
                                        >
                                            Đang tải dữ liệu giám sát...
                                        </td>
                                    </tr>
                                ) : monitoringRows.length === 0 ? (
                                    <tr>
                                        <td
                                            colSpan={monitoringTab === "PRODUCT_VARIANT" ? 5 : 4}
                                            className="px-4 py-10 text-center text-stone-500"
                                        >
                                            Không tìm thấy mặt hàng phù hợp.
                                        </td>
                                    </tr>
                                ) : (
                                    monitoringRows.map((row) => {
                                        const isSelected = selectedMonitoringIds.includes(row.inventoryItemId);
                                        return (
                                        <tr
                                            key={row.inventoryItemId}
                                            className={isSelected ? "bg-emerald-50/40" : "hover:bg-stone-50/70"}
                                        >
                                            <td className="px-2.5 py-2.5 text-center">
                                                <input
                                                    type="checkbox"
                                                    aria-label={`Chọn ${row.itemName}`}
                                                    checked={isSelected}
                                                    onChange={() => toggleSelectMonitoringRow(row.inventoryItemId)}
                                                    className="h-4 w-4 cursor-pointer rounded border-stone-300 text-emerald-600 focus:ring-emerald-500"
                                                />
                                            </td>
                                            <td className="px-3 py-2.5">
                                                <div className="font-medium text-stone-900">{row.itemName}</div>
                                                <div className="text-xs text-stone-500">{row.itemCode}</div>
                                            </td>
                                            <td className="bg-amber-50/15 px-3 py-2.5">
                                                {renderMonitoringCell(row.warehouse)}
                                            </td>
                                            {monitoringTab === "PRODUCT_VARIANT" && (
                                                <td className="bg-sky-50/15 px-3 py-2.5">
                                                    {renderMonitoringCell(row.shelf)}
                                                </td>
                                            )}
                                            <td className="px-3 py-2.5">
                                                <div className="flex flex-wrap items-center justify-end gap-1.5">
                                                    {row.itemType === "INGREDIENT" ? (
                                                        <Button
                                                            size="sm"
                                                            variant="secondary"
                                                            disabled={checkingSupplier}
                                                            onClick={() =>
                                                                goCreateGoodsReceipt(
                                                                    row.inventoryItemId,
                                                                    row.referenceId,
                                                                    row.warehouse.suggestedQuantity
                                                                )
                                                            }
                                                        >
                                                            <Boxes className="h-3.5 w-3.5" />
                                                            Nhập NL
                                                        </Button>
                                                    ) : (
                                                        <>
                                                            <Button
                                                                size="sm"
                                                                variant="secondary"
                                                                onClick={() =>
                                                                    goCreateProductionOrder(
                                                                        row.referenceId,
                                                                        row.warehouse.suggestedQuantity
                                                                    )
                                                                }
                                                            >
                                                                <Factory className="h-3.5 w-3.5" />
                                                                Sản xuất
                                                            </Button>
                                                            <Button
                                                                size="sm"
                                                                variant="secondary"
                                                                onClick={() =>
                                                                    goCreateShelfReplenishment(
                                                                        row.referenceId,
                                                                        row.itemName,
                                                                        row.shelf?.suggestedQuantity ?? 1
                                                                    )
                                                                }
                                                            >
                                                                <PackagePlus className="h-3.5 w-3.5" />
                                                                Nhập kệ
                                                            </Button>
                                                        </>
                                                    )}
                                                </div>
                                            </td>
                                        </tr>
                                        );
                                    })
                                )}
                            </tbody>
                        </table>
                    </div>
                    <TablePagination
                        page={monitoringPage}
                        totalPages={monitoringTotalPages}
                        totalItems={monitoringTotalElements}
                        pageSize={monitoringPageSize}
                        itemLabel={monitoringTab === "PRODUCT_VARIANT" ? "sản phẩm" : "nguyên liệu"}
                        onPageChange={setMonitoringPage}
                        pageSizeOptions={[10, 20, 30, 50]}
                        onPageSizeChange={(next) => {
                            setMonitoringPageSize(next);
                            setMonitoringPage(1);
                        }}
                        disabled={monitoringLoading}
                    />
                </div>
                </div>
            )}
        </div>
    );
}
