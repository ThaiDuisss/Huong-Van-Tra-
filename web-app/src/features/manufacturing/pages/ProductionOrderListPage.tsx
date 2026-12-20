import { formatStockQuantity } from "../../inventory/utils/inventory-format";
import { Eye, Plus, Trash2 } from "lucide-react";
import { useCallback, useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";

import { useAuthorization } from "../../../auth/useAuthorization";
import { Button } from "../../../components/ui/Button";
import { type BadgeTone, StatusBadge } from "../../../components/ui/StatusBadge";
import { toast } from "../../../components/ui/Toast";
import { ConfirmDialog } from "../../product/components/ConfirmDialog";
import { routePaths } from "../../../routes/path";
import {
    InventoryResourceManagement,
    TableCell,
    type Column
} from "../../inventory/components/InventoryResourceManagement";
import { productionOrderApi } from "../services/production-order.api";
import type { ProductionOrder, ProductionOrderApiStatus } from "../types/production-order.types";

const columns: Column[] = [
    { key: "orderCode", label: "Mã lệnh sản xuất" },
    { key: "productVariantName", label: "Sản phẩm" },
    { align: "right", key: "plannedQuantity", label: "Số lượng kế hoạch" },
    { key: "status", label: "Trạng thái" },
    { key: "createdAt", label: "Ngày tạo" }
];

const STATUS_LABEL_MAP: Record<string, string> = {
    DRAFT: "Nháp",
    PENDING_APPROVAL: "Chờ duyệt",
    APPROVED: "Đã duyệt",
    REJECTED: "Từ chối",
    CANCELLED: "Đã hủy"
};

const STATUS_BADGE_TONE: Record<string, BadgeTone> = {
    DRAFT: "neutral",
    PENDING_APPROVAL: "violet",
    APPROVED: "info",
    REJECTED: "danger",
    CANCELLED: "danger"
};

function createStatusOptions(
    statuses: string[], counts?: Record<string, number>
): Array<{ label: string; value: "ALL" | ProductionOrderApiStatus }> {
    const total = counts && Object.values(counts).reduce((sum, count) => sum + count, 0);
    return [
        { label: total === undefined ? "Tất cả trạng thái" : `Tất cả (${total})`, value: "ALL" as const },
        ...statuses.map((s) => ({
            label: counts ? `${STATUS_LABEL_MAP[s] || s} (${counts[s]})` : STATUS_LABEL_MAP[s] || s,
            value: s as ProductionOrderApiStatus
        }))
    ] as Array<{ label: string; value: "ALL" | ProductionOrderApiStatus }>;
}

function StatusPill({ status }: { status: ProductionOrderApiStatus }) {
    return (
        <StatusBadge tone={STATUS_BADGE_TONE[status] ?? "neutral"}>
            {STATUS_LABEL_MAP[status] || status}
        </StatusBadge>
    );
}

function formatDateTime(value: string) {
    return new Date(value).toLocaleString("vi-VN");
}

export function ProductionOrderListPage() {
    const navigate = useNavigate();
    const { isSuperAdmin, isManager, keycloakSubject } = useAuthorization();
    const [deleteTarget, setDeleteTarget] = useState<ProductionOrder | null>(null);
    const [deleting, setDeleting] = useState(false);
    const [deleteError, setDeleteError] = useState("");

    const [search, setSearch] = useState("");
    // Admin / quản lý xem được mọi lệnh nên mặc định lọc lệnh chờ duyệt
    const [status, setStatus] = useState<"ALL" | ProductionOrderApiStatus>(() =>
        isSuperAdmin() || isManager() ? "PENDING_APPROVAL" : "ALL"
    );
    const [page, setPage] = useState(1);
    const [pageSize, setPageSize] = useState(10);
    const [refreshKey, setRefreshKey] = useState(0);

    const [orders, setOrders] = useState<ProductionOrder[]>([]);
    const [totalItems, setTotalItems] = useState(0);
    const [totalPages, setTotalPages] = useState(1);
    const [loading, setLoading] = useState(true);
    const [error, setError] = useState("");
    const [statusOptions, setStatusOptions] = useState<Array<{ label: string; value: "ALL" | ProductionOrderApiStatus }>>([
        { label: "Tất cả trạng thái", value: "ALL" }
    ]);

    useEffect(() => {
        let active = true;
        productionOrderApi
            .getStatusCounts()
            .then((counts) => {
                if (active) setStatusOptions(createStatusOptions(Object.keys(counts), counts));
            })
            .catch(async () => {
                if (!active) return;
                setStatusOptions(createStatusOptions(Object.keys(STATUS_LABEL_MAP)));
                const statuses = await productionOrderApi.getStatuses();
                if (active) setStatusOptions(createStatusOptions(statuses));
            })
            .catch(() => {
                if (active) toast.error("Không thể tải trạng thái phiếu sản xuất.");
            });
        return () => {
            active = false;
        };
    }, [refreshKey]);

    const loadOrders = useCallback(() => {
        let active = true;
        setLoading(true);
        setError("");
        productionOrderApi
            .list({
                page: page - 1,
                size: pageSize,
                search: search || undefined,
                status: status === "ALL" ? undefined : status
            })
            .then((res) => {
                if (!active) return;
                setOrders(res.content ?? []);
                setTotalItems(res.totalElements ?? 0);
                setTotalPages(res.totalPages ?? 1);
            })
            .catch((err: unknown) => {
                if (!active) return;
                setError(err instanceof Error ? err.message : "Không thể tải danh sách lệnh sản xuất.");
            })
            .finally(() => {
                if (active) setLoading(false);
            });
        return () => {
            active = false;
        };
    }, [page, pageSize, search, status, refreshKey]);

    useEffect(() => loadOrders(), [loadOrders]);

    const canDeleteOrder = (item: ProductionOrder) =>
        (item.status === "DRAFT" || item.status === "CANCELLED") &&
        (isManager() || (Boolean(keycloakSubject) && item.createdBy === keycloakSubject));

    const confirmDelete = async () => {
        if (!deleteTarget || deleting) return;
        setDeleting(true);
        setDeleteError("");
        try {
            await productionOrderApi.delete(deleteTarget.id);
            setDeleteTarget(null);
            toast.success(`Đã xóa lệnh sản xuất ${deleteTarget.orderCode}.`);
            setRefreshKey((v) => v + 1);
        } catch (err: unknown) {
            setDeleteError(err instanceof Error ? err.message : "Không thể xóa lệnh sản xuất.");
        } finally {
            setDeleting(false);
        }
    };

    return (
        <>
        <InventoryResourceManagement<ProductionOrder, ProductionOrderApiStatus>
            title="Lệnh sản xuất"
            description="Quản lý các lệnh sản xuất thành phẩm từ định mức nguyên liệu (BOM)."
            searchPlaceholder="Tìm theo mã lệnh sản xuất..."
            columns={columns}
            items={orders}
            loading={loading}
            error={error}
            query={search}
            status={status}
            statusOptions={statusOptions}
            page={page}
            pageCount={totalPages}
            totalItems={totalItems}
            totalItemsLabel="Tổng số lệnh sản xuất"
            pageSize={pageSize}
            onQueryChange={(value) => {
                setSearch(value);
                setPage(1);
            }}
            onStatusChange={(value) => {
                setStatus(value);
                setPage(1);
            }}
            onPageChange={setPage}
            onPageSizeChange={(size) => {
                setPageSize(size);
                setPage(1);
            }}
            onRefresh={() => setRefreshKey((v) => v + 1)}
            detailPath={(item) => routePaths.productionOrderDetail.replace(":id", String(item.id))}
            renderCells={(item) => (
                <>
                    <TableCell strong>{item.orderCode}</TableCell>
                    <TableCell>{item.productVariantName ?? "—"}</TableCell>
                    <TableCell className="text-right pr-[18px]">{formatStockQuantity(item.plannedQuantity)}</TableCell>
                    <TableCell>
                        <StatusPill status={item.status} />
                    </TableCell>
                    <TableCell>{formatDateTime(item.createdAt)}</TableCell>
                </>
            )}
            renderDetail={() => null}
            getExtraRowActions={(item) => [
                {
                    icon: <Eye size={14} />,
                    label: "Xem chi tiết",
                    onSelect: () => navigate(routePaths.productionOrderDetail.replace(":id", String(item.id)))
                },
                ...(canDeleteOrder(item)
                    ? [{
                        icon: <Trash2 size={14} />,
                        label: "Xóa",
                        onSelect: () => {
                            setDeleteError("");
                            setDeleteTarget(item);
                        },
                        tone: "danger" as const
                    }]
                    : [])
            ]}
            extraHeaderActions={
                <Button onClick={() => navigate(routePaths.productionOrderCreate)} size="lg" variant="primary">
                    <Plus size={17} aria-hidden="true" />
                    Tạo lệnh sản xuất
                </Button>
            }
        />

        {deleteTarget ? (
            <ConfirmDialog
                confirmLabel="Xóa lệnh"
                confirmVariant="danger"
                description={`Bạn có chắc chắn muốn xóa lệnh sản xuất ${deleteTarget.orderCode} không?`}
                error={deleteError}
                onCancel={() => setDeleteTarget(null)}
                onConfirm={() => void confirmDelete()}
                submitting={deleting}
                title="Xóa lệnh sản xuất"
            />
        ) : null}
        </>
    );
}
