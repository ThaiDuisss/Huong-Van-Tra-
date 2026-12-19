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
  const [bulkApprovalItems, setBulkApprovalItems] = useState<VariantTasteProfilesPageItem[] | null>(null);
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
        profileStatuses: ["APPROVED", "DRAFT", "STALE", "RETIRED"],
        profileStatus: state.secondaryValue === "ALL" ? undefined : state.secondaryValue
      }),
    [state.page, state.pageSize, state.query, state.secondaryValue]
  );

  const resource = usePagedApiResource(loadVariantProfiles);
  const items = useMemo(() => resource.data?.content ?? [], [resource.data]);

  // Selection belongs to this exact page/filter/data snapshot.
  const selectionScope = JSON.stringify([
    state.page, state.pageSize, state.query, state.secondaryValue,
    canApprove, canAssess, currentTaxonomy
  ]);
  const [selection, setSelection] = useState<{
    scope: string;
    data: typeof resource.data;
    ids: Set<string | number>;
  } | null>(null);
  const selectedVariantIds = useMemo(
    () => selection?.scope === selectionScope && selection.data === resource.data
      && !resource.loading && !resource.error ? selection.ids : new Set<string | number>(),
    [selection, selectionScope, resource.data, resource.loading, resource.error]
  );
  const itemsById = useMemo(
    () => new Map(items.map((item) => [String(item.id), item])),
    [items]
  );
  const selectableItems = useMemo(
    () => state.secondaryValue === "DRAFT"
      ? items.filter((item) => canApprove &&
          classifySelectedForBulkApproval([item], currentTaxonomy).candidates.length > 0)
      : items,
    [items, state.secondaryValue, canApprove, currentTaxonomy]
  );
  const selectableIds = new Set(selectableItems.map((item) => item.id));
  const handleToggleSelect = (id: string | number) => {
    if (!selectableIds.has(String(id)) || resource.loading || resource.error) return;
    const ids = new Set(selectedVariantIds);
    if (ids.has(id)) ids.delete(id);
    else ids.add(id);
    setSelection({ scope: selectionScope, data: resource.data, ids });
  };
  const isAllSelected = selectableItems.length > 0 &&
    selectableItems.every((item) => selectedVariantIds.has(item.id));
  const handleToggleSelectAll = () => {
    setSelection({
      scope: selectionScope,
      data: resource.data,
      ids: new Set(isAllSelected ? [] : selectableItems.map((item) => item.id))
    });
  };
  const selectedItems = useMemo(
    () => items.filter((item) => selectedVariantIds.has(item.id)),
    [items, selectedVariantIds]
  );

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
            setSelection(null);
            state.setPage(1);
            resource.refresh();
          }}
        />
      )}

      {bulkApprovalItems && canApprove && (
        <BulkTasteApprovalDialog
          currentTaxonomy={currentTaxonomy}
          onClose={() => setBulkApprovalItems(null)}
          onCompleted={() => {
            setSelection(null);
            state.setPage(1);
            resource.refresh();
          }}
          selectedItems={bulkApprovalItems}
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
        filterLayout="full-width"
        secondaryFilter={{
          label: "Trạng thái hồ sơ",
          value: state.secondaryValue,
          options: ["NONE", "DRAFT", "APPROVED", "STALE", "RETIRED"].map((value) => ({
            value,
            label: formatProfileStatus(value as Parameters<typeof formatProfileStatus>[0])
          })),
          onChange: (value) => {
            setSelection(null);
            state.setSecondaryValue(value);
          }
        }}
        page={(resource.data?.page ?? 0) + 1}
        pageCount={resource.data?.totalPages ?? 1}
        totalItems={resource.data?.totalElements ?? 0}
        pageSize={state.pageSize}
        onQueryChange={(value) => {
          setSelection(null);
          state.setQuery(value);
        }}
        onPageChange={(value) => {
          setSelection(null);
          state.setPage(value);
        }}
        onPageSizeChange={(value) => {
          setSelection(null);
          state.setPageSize(value);
        }}
        editLabel="Gán khẩu vị"
        editIcon={<Sparkles size={14} />}
        onEdit={handleOpenEdit}
        onViewDetail={(item) => setActiveDialog({ item, initialView: "default" })}
        onRefresh={() => {
          setSelection(null);
          resource.refresh();
        }}
        onSubmit={async () => {}}
        renderDetail={() => null}
        selectable={canApprove || canAssess}
        isRowSelectable={(item) => selectableIds.has(item.id)}
        selectedIds={selectedVariantIds}
        onToggleSelect={handleToggleSelect}
        onToggleSelectAll={handleToggleSelectAll}
        isAllSelected={isAllSelected}
        extraHeaderActions={
          <>
            <span className="text-sm text-neutral-600" role="status">
              Đã chọn {selectedVariantIds.size} mặt hàng trên trang này
            </span>
            {canApprove && (
              <ActionButton
                disabled={preEligibleApprovalCount === 0}
                onClick={() => {
                  if (!canApprove || preEligibleApprovalCount === 0) return;
                  setBulkApprovalItems(selectedItems);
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
                      Có nháp mới (Chờ phê duyệt)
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
