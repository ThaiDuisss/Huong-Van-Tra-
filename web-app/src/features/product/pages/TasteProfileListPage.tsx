import { useQuery } from "@tanstack/react-query";
import {
  CheckCircle2,
  CircleCheck,
  Clock,
  Eye,
  Pencil,
  RefreshCw,
  Sparkles
} from "lucide-react";
import { useCallback, useMemo, useState } from "react";
import { useNavigate } from "react-router-dom";

import { useAuthorization } from "@/auth/useAuthorization";
import { Button } from "@/components/ui/Button";
import { toast } from "@/components/ui/Toast";
import { routePaths } from "@/routes/path";
import { ActionButton } from "../../manufacturing/components/shared/ActionButton";
import { BulkTasteApprovalDialog } from "../components/BulkTasteApprovalDialog";
import {
  CatalogResourceManagement,
  TableCell,
  type Column
} from "../components/CatalogResourceManagement";
import { TasteReviewDialog } from "../components/TasteReviewDialog";
import { usePagedApiResource } from "../hooks/useApiResource";
import { useCatalogPageState } from "../hooks/useCatalogPageState";
import { variantTasteApi } from "../services/variantTaste.api";
import type { VariantTasteProfilesPageItem } from "../types/variantTaste.types";
import { formatCurrency } from "../utils/product-formatters";
import {
  classifySelectedForBulkApproval,
  formatProfileStatus,
  summarizeVariantProfiles
} from "../utils/tasteProfileDisplay";

export function TasteProfileListPage() {
  const navigate = useNavigate();
  const { isManager, isSuperAdmin, hasPermission } = useAuthorization();
  const canApprove = isManager() || isSuperAdmin();
  const canAssess = canApprove || hasPermission("catalog:taste:assess");

  const [activeDialog, setActiveDialog] = useState<{
    item: VariantTasteProfilesPageItem;
    initialView: "default" | "history";
  } | null>(null);
  const [showBulkApprove, setShowBulkApprove] = useState(false);
  const state = useCatalogPageState();

  const taxonomyQuery = useQuery({
    queryKey: ["taste-current-taxonomy"],
    queryFn: () => variantTasteApi.currentTaxonomy(),
    staleTime: 60_000,
    retry: false
  });
  const currentTaxonomy = taxonomyQuery.data ?? null;

  const loadVariantProfiles = useCallback(
    () =>
      variantTasteApi.listVariantProfiles({
        page: state.page - 1,
        size: state.pageSize,
        keyword: state.query || undefined,
        status: state.status === "ALL" ? undefined : state.status,
        profileStatuses: ["APPROVED", "DRAFT", "STALE"]
      }),
    [state.page, state.pageSize, state.query, state.status]
  );

  const resource = usePagedApiResource(loadVariantProfiles);
  const items = useMemo(() => resource.data?.content ?? [], [resource.data]);

  // Multi-select state for bulk update & bulk approval (preserved across pagination)
  const [selectedVariantIds, setSelectedVariantIds] = useState<Set<string | number>>(new Set());
  const [selectedItemsCache, setSelectedItemsCache] = useState<
    Record<string, VariantTasteProfilesPageItem>
  >({});

  const itemsById = useMemo(
    () => new Map(items.map((item) => [String(item.id), item])),
    [items]
  );

  const handleToggleSelect = (id: string | number) => {
    const key = String(id);
    const wasSelected = selectedVariantIds.has(id);
    const matched = itemsById.get(key);
    setSelectedVariantIds((prev) => {
      const next = new Set(prev);
      if (wasSelected) {
        next.delete(id);
      } else {
        next.add(id);
      }
      return next;
    });
    setSelectedItemsCache((prev) => {
      const next = { ...prev };
      if (wasSelected) {
        delete next[key];
      } else if (matched) {
        next[key] = matched;
      }
      return next;
    });
  };

  const isAllSelected = items.length > 0 && items.every((item) => selectedVariantIds.has(item.id));

  const handleToggleSelectAll = () => {
    if (isAllSelected) {
      setSelectedVariantIds((prev) => {
        const next = new Set(prev);
        items.forEach((item) => next.delete(item.id));
        return next;
      });
      setSelectedItemsCache((prev) => {
        const next = { ...prev };
        items.forEach((item) => {
          delete next[String(item.id)];
        });
        return next;
      });
    } else {
      setSelectedVariantIds((prev) => {
        const next = new Set(prev);
        items.forEach((item) => next.add(item.id));
        return next;
      });
      setSelectedItemsCache((prev) => {
        const next = { ...prev };
        items.forEach((item) => {
          next[String(item.id)] = item;
        });
        return next;
      });
    }
  };

  const selectedItems = useMemo(() => {
    const list: VariantTasteProfilesPageItem[] = [];
    for (const id of selectedVariantIds) {
      const key = String(id);
      const item = itemsById.get(key) ?? selectedItemsCache[key];
      if (item) list.push(item);
    }
    return list;
  }, [selectedVariantIds, itemsById, selectedItemsCache]);

  const selectedVariants = useMemo(
    () => selectedItems.map((item) => item.variant),
    [selectedItems]
  );

  const preEligibleApprovalCount = useMemo(
    () => classifySelectedForBulkApproval(selectedItems, currentTaxonomy).candidates.length,
    [selectedItems, currentTaxonomy]
  );

  const columns: Column[] = [
    { key: "variant", label: "Mặt hàng / Biến thể" },
    { key: "product", label: "Sản phẩm gốc" },
    { key: "price", label: "Đơn vị & Giá" },
    { key: "status", label: "Trạng thái hồ sơ" }
  ];

  const handleOpenEdit = (item: VariantTasteProfilesPageItem) => {
    setActiveDialog(null);
    navigate(`/system/taste-profiles/edit/${item.variant.id}`, {
      state: { variant: item.variant }
    });
  };

  return (
    <>
      {activeDialog && (
        <TasteReviewDialog
          currentTaxonomy={currentTaxonomy}
          initialView={activeDialog.initialView}
          item={itemsById.get(String(activeDialog.item.id)) ?? activeDialog.item}
          key={`${activeDialog.item.id}-${activeDialog.initialView}`}
          onClose={() => setActiveDialog(null)}
          onEdit={handleOpenEdit}
          onSaved={() => {
            setActiveDialog(null);
            resource.refresh();
          }}
        />
      )}

      {showBulkApprove && canApprove && (
        <BulkTasteApprovalDialog
          currentTaxonomy={currentTaxonomy}
          onClose={() => setShowBulkApprove(false)}
          onCompleted={(approvedVariantIds) => {
            if (approvedVariantIds.length > 0) {
              const approvedSet = new Set(approvedVariantIds);
              setSelectedVariantIds((prev) => {
                const next = new Set<string | number>();
                prev.forEach((id) => {
                  if (!approvedSet.has(String(id))) next.add(id);
                });
                return next;
              });
              setSelectedItemsCache((prev) => {
                const next = { ...prev };
                approvedVariantIds.forEach((id) => {
                  delete next[id];
                });
                return next;
              });
            }
            resource.refresh();
          }}
          selectedItems={selectedItems}
        />
      )}

      <CatalogResourceManagement
        title="Tiêu chuẩn khẩu vị Sản phẩm"
        description="Thiết lập tiêu chí đánh giá khẩu vị (vị, hương, nhóm trà) và đối chiếu định mức nguyên liệu (BOM) cho từng mặt hàng trà."
        searchPlaceholder="Tìm theo tên sản phẩm, tên mặt hàng, SKU..."
        totalItemsLabel="Tổng số Mặt hàng"
        columns={columns}
        items={items}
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
        editLabel="Gán khẩu vị"
        editIcon={<Sparkles size={14} />}
        onEdit={handleOpenEdit}
        onViewDetail={(item) => setActiveDialog({ item, initialView: "default" })}
        onRefresh={() => {
          resource.refresh();
        }}
        onSubmit={async () => {}}
        renderDetail={() => null}
        selectable={canApprove || canAssess}
        selectedIds={selectedVariantIds}
        onToggleSelect={handleToggleSelect}
        onToggleSelectAll={handleToggleSelectAll}
        isAllSelected={isAllSelected}
        extraHeaderActions={
          <>
            {canApprove && (
              <ActionButton
                disabled={preEligibleApprovalCount === 0}
                onClick={() => {
                  if (!canApprove || preEligibleApprovalCount === 0) return;
                  setShowBulkApprove(true);
                }}
                variant="primary"
              >
                <CheckCircle2 size={17} aria-hidden="true" />
                Phê duyệt hàng loạt
                {preEligibleApprovalCount > 0 ? ` (${preEligibleApprovalCount})` : ""}
              </ActionButton>
            )}
            {canAssess && (
              <ActionButton
                variant={selectedVariantIds.size > 0 && !canApprove ? "primary" : "secondary"}
                onClick={() => {
                  if (selectedVariantIds.size === 0) {
                    toast.warning(
                      "Vui lòng tích chọn ít nhất một mặt hàng để cập nhật khẩu vị hàng loạt."
                    );
                    return;
                  }
                  navigate(routePaths.tasteProfileEdit, {
                    state: {
                      variantIds: Array.from(selectedVariantIds),
                      variants: selectedVariants
                    }
                  });
                }}
              >
                <Sparkles size={17} aria-hidden="true" />
                Cập nhật khẩu vị hàng loạt{" "}
                {selectedVariantIds.size > 0 ? `(${selectedVariantIds.size})` : ""}
              </ActionButton>
            )}
          </>
        }
        renderRowActions={(item) => {
          const summary = summarizeVariantProfiles(item.profiles, currentTaxonomy);
          const hasDraftToApprove =
            summary.primaryStatus === "DRAFT" || summary.hasNewDraftAlongsideApproved;

          const actionButtonClass =
            "h-[34px] w-[140px] justify-center gap-1.5 whitespace-nowrap px-3 text-[13px] font-medium hover:border-[#07883a] hover:bg-[#eaf7ec] hover:text-[#07883a]";

          if (summary.primaryStatus === "NONE") {
            return canAssess ? (
              <Button
                className={actionButtonClass}
                onClick={() => handleOpenEdit(item)}
                size="sm"
                variant="secondary"
              >
                <Pencil className="h-4 w-4 shrink-0" />
                <span>Gán khẩu vị</span>
              </Button>
            ) : (
              <Button
                className={actionButtonClass}
                onClick={() => setActiveDialog({ item, initialView: "default" })}
                size="sm"
                variant="secondary"
              >
                <Eye className="h-4 w-4 shrink-0" />
                <span>Xem chi tiết</span>
              </Button>
            );
          }

          if (hasDraftToApprove && canApprove) {
            return (
              <Button
                className={actionButtonClass}
                onClick={() => setActiveDialog({ item, initialView: "default" })}
                size="sm"
                variant="secondary"
              >
                <CircleCheck className="h-4 w-4 shrink-0" />
                <span>Xem và duyệt</span>
              </Button>
            );
          }

          if (summary.primaryStatus === "STALE" && canAssess) {
            return (
              <Button
                className={actionButtonClass}
                onClick={() => setActiveDialog({ item, initialView: "default" })}
                size="sm"
                variant="secondary"
              >
                <RefreshCw className="h-4 w-4 shrink-0" />
                <span>Đánh giá lại</span>
              </Button>
            );
          }

          return (
            <Button
              className={actionButtonClass}
              onClick={() => setActiveDialog({ item, initialView: "default" })}
              size="sm"
              variant="secondary"
            >
              <Eye className="h-4 w-4 shrink-0" />
              <span>Xem chi tiết</span>
            </Button>
          );
        }}
        renderCells={(item) => {
          const { variant, profiles: profs } = item;
          const summary = summarizeVariantProfiles(profs, currentTaxonomy);

          return (
            <>
              <TableCell className="min-w-[230px]">
                <div className="font-bold text-gray-900">{variant.variantName}</div>
                <div className="mt-0.5 flex items-center gap-2">
                  <span className="font-mono text-xs text-neutral-500">{variant.sku}</span>
                  {variant.barcode && (
                    <span className="text-xs text-neutral-400">· {variant.barcode}</span>
                  )}
                </div>
              </TableCell>

              <TableCell className="min-w-[160px]">
                <div className="text-sm text-neutral-800">{variant.productName || "—"}</div>
              </TableCell>

              <TableCell className="w-[130px] whitespace-nowrap">
                <div className="text-sm font-medium text-neutral-900">
                  {formatCurrency(variant.sellingPrice || 0)}
                </div>
                <div className="text-xs text-neutral-500">ĐVT: {variant.unitName || "Hộp"}</div>
              </TableCell>

              <TableCell className="w-[168px] whitespace-nowrap">
                <div className="flex flex-wrap items-center gap-1.5">
                  {summary.primaryStatus === "APPROVED" ? (
                    <span className="inline-flex items-center gap-1.5 rounded-full bg-emerald-50 px-2.5 py-1 text-xs font-semibold text-emerald-700 ring-1 ring-inset ring-emerald-600/20">
                      <CheckCircle2 className="h-3.5 w-3.5 text-emerald-600" />
                      {formatProfileStatus("APPROVED")}
                    </span>
                  ) : summary.primaryStatus === "DRAFT" ? (
                    <span className="inline-flex items-center gap-1.5 rounded-full bg-amber-50 px-2.5 py-1 text-xs font-semibold text-amber-700 ring-1 ring-inset ring-amber-600/20">
                      <Clock className="h-3.5 w-3.5 text-amber-600" />
                      {formatProfileStatus("DRAFT")}
                    </span>
                  ) : summary.primaryStatus === "STALE" ? (
                    <span className="inline-flex items-center gap-1.5 rounded-full bg-orange-50 px-2.5 py-1 text-xs font-semibold text-orange-700 ring-1 ring-inset ring-orange-600/20">
                      <Clock className="h-3.5 w-3.5 text-orange-600" />
                      {formatProfileStatus("STALE")}
                    </span>
                  ) : (
                    <span className="inline-flex items-center gap-1.5 rounded-full bg-neutral-100 px-2.5 py-1 text-xs font-medium text-neutral-600 ring-1 ring-inset ring-neutral-500/20">
                      {formatProfileStatus(summary.primaryStatus)}
                    </span>
                  )}

                  {summary.hasNewDraftAlongsideApproved && (
                    <span className="inline-flex items-center rounded-full bg-amber-50 px-2 py-0.5 text-[11px] font-semibold text-amber-700 ring-1 ring-inset ring-amber-600/20">
                      Có nháp mới
                    </span>
                  )}
                </div>
              </TableCell>
            </>
          );
        }}
      />
    </>
  );
}
