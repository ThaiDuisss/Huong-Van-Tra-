import { formatStockQuantity } from "../../inventory/utils/inventory-format";
import {
  AlertTriangle,
  CheckCircle2,
  Clock,
  History,
  Loader2,
  ShieldAlert,
  Sparkles
} from "lucide-react";
import { useMemo, useRef, useState } from "react";
import { useQuery } from "@tanstack/react-query";

import { useAuthorization } from "@/auth/useAuthorization";
import { Button } from "@/components/ui/Button";
import { Dialog, DialogContent, DialogTitle } from "@/components/ui/dialog";
import { toast } from "@/components/ui/Toast";
import type { TasteTaxonomy } from "../../customer/services/tasteSurvey.api";
import { variantTasteApi } from "../services/variantTaste.api";
import type {
  VariantTasteProfileResponse,
  VariantTasteProfilesPageItem
} from "../types/variantTaste.types";
import { formatCurrency } from "../utils/product-formatters";
import {
  compareBomIngredients,
  extractBomIngredients,
  formatApproveErrorMessage,
  formatAssessorName,
  formatProfileStatus,
  formatSourceMethod,
  formatTasteDate,
  hasSensoryData,
  matchesTaxonomy,
  normalizeUnitLabel,
  summarizeVariantProfiles,
  type BomBasisDocument
} from "../utils/tasteProfileDisplay";
import { TasteSensoryGrid } from "./TasteSensoryGrid";

interface Props {
  item: VariantTasteProfilesPageItem;
  currentTaxonomy?: TasteTaxonomy | null;
  initialView?: "default" | "history";
  onClose(): void;
  onEdit(item: VariantTasteProfilesPageItem): void;
  onSaved(): void;
}

function defaultSelectedProfileId(
  profiles: VariantTasteProfileResponse[],
  currentTaxonomy?: TasteTaxonomy | null
): string | null {
  const summary = summarizeVariantProfiles(profiles, currentTaxonomy);
  // Ưu tiên bản nháp thuộc taxonomy hiện hành cần duyệt; sau đó tới hồ sơ đang áp dụng, STALE, rồi mới nhất.
  const preferred =
    summary.currentDrafts[0] ??
    summary.approvedCurrent ??
    summary.staleReevaluatable[0] ??
    summary.allProfilesSorted[0] ??
    null;
  return preferred ? preferred.id : null;
}

/**
 * Popup thống nhất duy nhất cho Xem chi tiết, Xem nháp, Phê duyệt và Lịch sử hồ sơ khẩu vị.
 * Giữ nguyên kiểm tra BOM, phân quyền, profileId, rowVersion (If-Match) và checkbox xác nhận.
 */
export function TasteReviewDialog({
  item,
  currentTaxonomy,
  initialView = "default",
  onClose,
  onEdit,
  onSaved
}: Props) {
  const { variant, profiles } = item;
  const { isManager, isSuperAdmin, hasPermission } = useAuthorization();
  const canApprove = isManager() || isSuperAdmin();
  const canAssess = canApprove || hasPermission("catalog:taste:assess");

  const summary = useMemo(
    () => summarizeVariantProfiles(profiles, currentTaxonomy),
    [profiles, currentTaxonomy]
  );

  const [viewMode, setViewMode] = useState<"detail" | "history">(
    initialView === "history" && summary.allProfilesSorted.length > 0 ? "history" : "detail"
  );
  const [selectedProfileId, setSelectedProfileId] = useState<string | null>(() =>
    defaultSelectedProfileId(profiles, currentTaxonomy)
  );
  const [confirmed, setConfirmed] = useState(false);
  const [saving, setSaving] = useState(false);
  const inFlightRef = useRef(false);

  const activeListProfile = useMemo(
    () =>
      summary.allProfilesSorted.find((profile) => profile.id === selectedProfileId) ??
      summary.allProfilesSorted[0] ??
      null,
    [summary.allProfilesSorted, selectedProfileId]
  );

  const reviewQuery = useQuery({
    queryKey: ["taste-review", activeListProfile?.id],
    queryFn: () => variantTasteApi.review(activeListProfile!.id),
    enabled: Boolean(activeListProfile && viewMode === "detail"),
    gcTime: 0,
    retry: false,
    refetchOnWindowFocus: false
  });

  const bomQuery = useQuery({
    queryKey: ["taste-review-bom", variant.id],
    queryFn: () => variantTasteApi.getVariantBom(String(variant.id)),
    retry: false
  });

  const reviewData = reviewQuery.data;
  const profile = reviewData?.profile ?? activeListProfile;

  const names = useMemo(() => {
    const map = new Map<string, string>();
    for (const line of bomQuery.data ?? []) {
      if (line.ingredient) map.set(line.ingredient.id, line.ingredient.name);
      if (line.unit) map.set(line.unit.id, line.unit.name);
    }
    return map;
  }, [bomQuery.data]);

  const isCurrentTax = Boolean(
    profile && (!currentTaxonomy || matchesTaxonomy(profile, currentTaxonomy))
  );
  const stale = profile?.status === "STALE";
  const same = Boolean(reviewData && profile?.compositionSha256 === reviewData.currentDigest);

  const allowedApprove = Boolean(
    viewMode === "detail" &&
      reviewData &&
      profile &&
      canApprove &&
      profile.status === "DRAFT" &&
      isCurrentTax &&
      reviewData.valid &&
      same &&
      profile.compositionRevision === reviewData.currentRevision &&
      hasSensoryData(profile.sensoryValues) &&
      profile.assessedBy &&
      profile.assessedAt
  );

  const allowedReevaluate = Boolean(
    viewMode === "detail" &&
      reviewData &&
      profile &&
      stale &&
      profile.approvedAt &&
      !reviewData.hasReplacement &&
      reviewData.valid &&
      same &&
      canAssess
  );

  const canSubmitAction = allowedApprove || allowedReevaluate;

  const bomIngredients = useMemo(() => {
    if (reviewData?.currentBasis || profile?.basisSnapshot) {
      return extractBomIngredients(
        (reviewData?.currentBasis ?? profile?.basisSnapshot) as BomBasisDocument | undefined,
        names
      );
    }
    return (bomQuery.data ?? []).map((line) => ({
      ingredientId: line.ingredient?.id ?? line.id,
      name: line.ingredient?.name || "Nguyên liệu trong định mức",
      quantity: String(line.quantity),
      unit: normalizeUnitLabel(line.unit?.name || line.ingredient?.unitName || "")
    }));
  }, [reviewData?.currentBasis, profile?.basisSnapshot, bomQuery.data, names]);

  const bomDiffs = useMemo(
    () =>
      same || !reviewData
        ? []
        : compareBomIngredients(
            profile?.basisSnapshot as BomBasisDocument | undefined,
            reviewData.currentBasis as BomBasisDocument | undefined,
            names
          ),
    [same, reviewData, profile?.basisSnapshot, names]
  );

  function selectProfile(profileId: string) {
    setSelectedProfileId(profileId);
    setViewMode("detail");
    setConfirmed(false);
  }

  async function handleSubmit() {
    if (!canSubmitAction || !confirmed || !reviewData || !profile || inFlightRef.current) return;
    inFlightRef.current = true;
    setSaving(true);
    try {
      if (allowedReevaluate) {
        const { preparationCode, preparationProtocol, sensoryValues, sourceMethod } = profile;
        await variantTasteApi.createRevision(profile.id, profile.rowVersion, {
          taxonomyVersion: profile.taxonomyVersion,
          reviewedBasis: { revision: reviewData.currentRevision, digest: reviewData.currentDigest },
          assessment: { preparationCode, preparationProtocol, sensoryValues, sourceMethod }
        });
        toast.success("Đã tạo bản nháp mới. Hồ sơ cũ được giữ nguyên.");
      } else {
        await variantTasteApi.approveProfile(profile.id, profile.rowVersion);
        toast.success("Đã phê duyệt hồ sơ khẩu vị.");
      }
      onSaved();
    } catch (error) {
      setConfirmed(false);
      toast.error(formatApproveErrorMessage(error));
    } finally {
      inFlightRef.current = false;
      setSaving(false);
    }
  }

  const hasMultipleVersions = summary.allProfilesSorted.length > 1;
  const hasMultipleCurrentDrafts = summary.currentDrafts.length > 1;

  return (
    <Dialog
      open
      onOpenChange={(open) => {
        if (!open && !saving) onClose();
      }}
    >
      <DialogContent scrollableLayout>
        {/* HEADER CỐ ĐỊNH */}
        <header className="shrink-0 border-b border-[#e2e9e5] bg-white px-5 py-3.5 pr-12">
          <div className="flex flex-wrap items-center gap-2.5">
            <DialogTitle className="text-lg font-black text-[#172317]">
              {variant.variantName}
            </DialogTitle>
            <span
              className={`inline-flex items-center gap-1 rounded-full px-2.5 py-0.5 text-xs font-bold ring-1 ring-inset ${
                (profile?.status ?? "NONE") === "APPROVED"
                  ? "bg-emerald-50 text-emerald-700 ring-emerald-600/20"
                  : (profile?.status ?? "NONE") === "DRAFT"
                    ? "bg-amber-50 text-amber-700 ring-amber-600/20"
                    : (profile?.status ?? "NONE") === "STALE"
                      ? "bg-orange-50 text-orange-700 ring-orange-600/20"
                      : "bg-neutral-100 text-neutral-600 ring-neutral-500/20"
              }`}
            >
              {profile?.status === "APPROVED" ? (
                <CheckCircle2 className="h-3.5 w-3.5" />
              ) : (
                <Clock className="h-3.5 w-3.5" />
              )}
              {formatProfileStatus(profile?.status ?? "NONE")}
            </span>
            {summary.hasNewDraftAlongsideApproved && profile?.status === "APPROVED" && (
              <span className="inline-flex items-center rounded-full bg-amber-50 px-2.5 py-0.5 text-xs font-bold text-amber-700 ring-1 ring-inset ring-amber-600/20">
                Có nháp mới chờ duyệt
              </span>
            )}
          </div>

          <div className="mt-1.5 flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-[#536078]">
            <span>
              SKU: <strong className="font-mono text-[#172317]">{variant.sku}</strong>
            </span>
            {variant.barcode && (
              <span>
                Mã vạch: <strong className="text-[#172317]">{variant.barcode}</strong>
              </span>
            )}
            <span>
              Sản phẩm gốc: <strong className="text-[#172317]">{variant.productName || "—"}</strong>
            </span>
            <span>
              Giá bán:{" "}
              <strong className="text-[#159734]">
                {formatCurrency(variant.sellingPrice || 0)} / {variant.unitName || "Hộp"}
              </strong>
            </span>
          </div>

          {/* CHUYỂN PHIÊN BẢN / LỊCH SỬ NGAY TRONG CÙNG POPUP */}
          {hasMultipleVersions && (
            <div className="mt-3 flex flex-wrap items-center gap-2">
              {summary.currentDrafts.map((draft, idx) => {
                const isSelected = viewMode === "detail" && activeListProfile?.id === draft.id;
                const draftLabel = hasMultipleCurrentDrafts
                  ? `Bản nháp chờ duyệt ${idx + 1}`
                  : "Bản nháp chờ duyệt";
                return (
                  <button
                    key={draft.id}
                    className={`rounded-lg px-3 py-1.5 text-xs font-bold transition-colors ${
                      isSelected
                        ? "bg-[#159734] text-white"
                        : "bg-amber-50 text-amber-800 hover:bg-amber-100"
                    }`}
                    disabled={saving}
                    onClick={() => selectProfile(draft.id)}
                    type="button"
                  >
                    {draftLabel}
                  </button>
                );
              })}

              {summary.approvedCurrent && (
                <button
                  className={`rounded-lg px-3 py-1.5 text-xs font-bold transition-colors ${
                    viewMode === "detail" && activeListProfile?.id === summary.approvedCurrent.id
                      ? "bg-[#159734] text-white"
                      : "bg-emerald-50 text-emerald-800 hover:bg-emerald-100"
                  }`}
                  disabled={saving}
                  onClick={() => selectProfile(summary.approvedCurrent!.id)}
                  type="button"
                >
                  Hồ sơ đang áp dụng
                </button>
              )}

              <button
                className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-bold transition-colors ${
                  viewMode === "history"
                    ? "bg-[#159734] text-white"
                    : "bg-[#f3f6f4] text-[#536078] hover:bg-[#e7efe9]"
                }`}
                disabled={saving}
                onClick={() => {
                  setViewMode("history");
                  setConfirmed(false);
                }}
                type="button"
              >
                <History className="h-3.5 w-3.5" />
                Lịch sử hồ sơ ({summary.allProfilesSorted.length})
              </button>
            </div>
          )}
        </header>

        {/* NỘI DUNG CUỘN ĐỘC LẬP */}
        <div className="min-h-0 flex-1 space-y-3.5 overflow-y-auto overscroll-contain px-5 py-4 text-sm">
          {viewMode === "history" ? (
            <div className="space-y-3">
              <p className="text-xs font-semibold text-[#536078]">
                Chọn một phiên bản để xem chi tiết thành phần, đặc tính cảm quan và thực hiện thao tác phù hợp.
              </p>
              {summary.allProfilesSorted.map((histProfile, index) => {
                const histCurrentTax = matchesTaxonomy(histProfile, currentTaxonomy);
                const isSelected = activeListProfile?.id === histProfile.id;
                return (
                  <div
                    key={histProfile.id}
                    className={`rounded-xl border p-4 space-y-2.5 ${
                      isSelected
                        ? "border-[#159734] bg-[#f4fbf5]"
                        : "border-[#e8eef0] bg-white"
                    }`}
                  >
                    <div className="flex flex-wrap items-start justify-between gap-2">
                      <div className="space-y-1">
                        <div className="flex flex-wrap items-center gap-2">
                          <span className="text-xs font-black text-[#172317]">
                            {index === 0
                              ? "Phiên bản mới nhất"
                              : `Phiên bản trước (${summary.allProfilesSorted.length - index})`}
                          </span>
                          <span
                            className={`inline-flex items-center rounded-full px-2 py-0.5 text-[11px] font-bold ring-1 ring-inset ${
                              histProfile.status === "APPROVED"
                                ? "bg-emerald-50 text-emerald-700 ring-emerald-600/20"
                                : histProfile.status === "DRAFT"
                                  ? "bg-amber-50 text-amber-700 ring-amber-600/20"
                                  : histProfile.status === "STALE"
                                    ? "bg-orange-50 text-orange-700 ring-orange-600/20"
                                    : "bg-neutral-100 text-neutral-600 ring-neutral-500/20"
                            }`}
                          >
                            {formatProfileStatus(histProfile.status)}
                          </span>
                          <span className="rounded-md bg-[#f3f6f4] px-2 py-0.5 text-[11px] font-semibold text-[#536078]">
                            {histCurrentTax ? "Bộ tiêu chí hiện hành" : "Bộ tiêu chí cũ"}
                          </span>
                        </div>
                        <p className="text-xs text-[#697684]">
                          Nguồn: {formatSourceMethod(histProfile.sourceMethod)} · Cập nhật{" "}
                          {formatTasteDate(histProfile.updatedAt || histProfile.createdAt)}
                        </p>
                      </div>

                      <Button
                        onClick={() => selectProfile(histProfile.id)}
                        size="sm"
                        variant={
                          canApprove && histProfile.status === "DRAFT" && histCurrentTax
                            ? "primary"
                            : "secondary"
                        }
                      >
                        {canApprove && histProfile.status === "DRAFT" && histCurrentTax
                          ? "Xem và duyệt"
                          : histProfile.status === "STALE" && histProfile.approvedAt
                            ? "Xem để đánh giá lại"
                            : "Xem phiên bản này"}
                      </Button>
                    </div>
                  </div>
                );
              })}
            </div>
          ) : !profile ? (
            <>
              <div className="rounded-xl border border-dashed border-[#dce5e1] bg-[#f8faf9] p-6 text-center">
                <p className="text-sm font-bold text-[#172317]">
                  Mặt hàng này chưa được thiết lập hồ sơ khẩu vị
                </p>
                <p className="mt-1 text-xs text-[#697684]">
                  Bấm nút &quot;Gán khẩu vị&quot; bên dưới để thiết lập đặc tính cảm quan cho sản phẩm.
                </p>
              </div>
              {bomIngredients.length > 0 && (
                <section className="space-y-2.5 rounded-xl border border-[#e8eef0] bg-white p-4">
                  <h3 className="text-xs font-black uppercase tracking-wide text-[#536078]">
                    Thành phần nguyên liệu hiện tại
                  </h3>
                  <ul className="divide-y divide-[#eef2f0] rounded-lg border border-[#eef2f0] text-xs">
                    {bomIngredients.map((bomItem) => (
                      <li
                        key={bomItem.ingredientId}
                        className="flex flex-wrap items-center justify-between gap-2 px-3 py-2"
                      >
                        <span className="font-semibold text-[#172317]">{bomItem.name}</span>
                        <span className="text-[#536078]">
                          {formatStockQuantity(Number(bomItem.quantity))} {bomItem.unit}
                        </span>
                      </li>
                    ))}
                  </ul>
                </section>
              )}
            </>
          ) : (
            <>
              {hasMultipleCurrentDrafts && profile.status === "DRAFT" && isCurrentTax && (
                <div className="flex items-start gap-2 rounded-xl border border-amber-200 bg-amber-50 px-3.5 py-2.5 text-xs font-semibold text-amber-900">
                  <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-amber-600" />
                  <span>
                    Mặt hàng này có {summary.currentDrafts.length} bản nháp thuộc bộ tiêu chí hiện hành. Vui lòng kiểm tra kỹ phiên bản đang chọn ở phía trên trước khi phê duyệt.
                  </span>
                </div>
              )}

              {/* A. THÔNG TIN HỒ SƠ & NGUỒN ĐÁNH GIÁ */}
              <section className="space-y-2 rounded-xl border border-[#e8eef0] bg-[#f8fbf8] p-3.5">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <h3 className="text-xs font-black uppercase tracking-wide text-[#315f3c]">
                    Thông tin hồ sơ khẩu vị
                  </h3>
                  <span className="rounded-md border border-[#e2e9e5] bg-white px-2 py-0.5 text-[11px] font-semibold text-[#536078]">
                    {isCurrentTax ? "Bộ tiêu chí hiện hành" : "Bộ tiêu chí cũ"}
                  </span>
                </div>

                <div className="grid gap-2.5 sm:grid-cols-2 lg:grid-cols-3 text-xs">
                  <div>
                    <span className="block text-[#697684]">Nguồn đánh giá</span>
                    <strong className="mt-0.5 block text-[#172317]">
                      {formatSourceMethod(profile.sourceMethod)}
                    </strong>
                  </div>
                  <div>
                    <span className="block text-[#697684]">Thời gian đánh giá</span>
                    <strong className="mt-0.5 block text-[#172317]">
                      {formatTasteDate(profile.assessedAt || profile.updatedAt)}
                    </strong>
                  </div>
                  <div>
                    <span className="block text-[#697684]">
                      {profile.approvedAt ? "Thời gian phê duyệt" : "Người đánh giá"}
                    </span>
                    <strong className="mt-0.5 block text-[#172317]">
                      {profile.approvedAt
                        ? formatTasteDate(profile.approvedAt)
                        : formatAssessorName(profile)}
                    </strong>
                  </div>
                </div>
              </section>

              {/* B. THÀNH PHẦN NGUYÊN LIỆU (BOM) */}
              <section className="space-y-2.5 rounded-xl border border-[#e8eef0] bg-white p-3.5">
                <h3 className="text-xs font-black uppercase tracking-wide text-[#536078]">
                  Thành phần nguyên liệu
                </h3>

                {reviewQuery.isPending ? (
                  <div className="flex items-center gap-2 py-3 text-xs text-[#697684]" role="status">
                    <Loader2 className="h-4 w-4 animate-spin text-[#159734]" />
                    <span>Đang đối chiếu thành phần nguyên liệu hiện tại...</span>
                  </div>
                ) : reviewQuery.isError ? (
                  <div
                    className="flex items-start gap-2 rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-xs font-semibold text-red-700"
                    role="alert"
                  >
                    <ShieldAlert className="mt-0.5 h-4 w-4 shrink-0" />
                    <span>Không tải được dữ liệu đối chiếu thành phần từ Catalog.</span>
                  </div>
                ) : same ? (
                  <>
                    <div className="flex items-center gap-2 rounded-lg border border-emerald-200 bg-emerald-50 px-3 py-2 text-xs font-bold text-emerald-800">
                      <CheckCircle2 className="h-4 w-4 shrink-0 text-emerald-600" />
                      <span>Thành phần sản phẩm không thay đổi.</span>
                    </div>
                    {bomIngredients.length > 0 ? (
                      <ul className="divide-y divide-[#eef2f0] rounded-lg border border-[#eef2f0] text-xs">
                        {bomIngredients.map((bomItem) => (
                          <li
                            key={bomItem.ingredientId}
                            className="flex flex-wrap items-center justify-between gap-2 px-3 py-2"
                          >
                            <span className="font-semibold text-[#172317]">{bomItem.name}</span>
                            <span className="text-[#536078]">
                              {formatStockQuantity(Number(bomItem.quantity))} {bomItem.unit}
                            </span>
                          </li>
                        ))}
                      </ul>
                    ) : (
                      <p className="text-xs italic text-[#697684]">
                        Chưa có danh sách nguyên liệu chi tiết.
                      </p>
                    )}
                  </>
                ) : (
                  <>
                    <div className="flex items-start gap-2 rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs font-bold text-amber-800">
                      <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-amber-600" />
                      <span>
                        Thành phần sản phẩm đã thay đổi so với hồ sơ trước đây. Cần đánh giá lại, không thể phê duyệt trực tiếp.
                      </span>
                    </div>
                    <div className="grid gap-3 md:grid-cols-2">
                      <div className="rounded-lg border border-[#e8eef0] p-3">
                        <h4 className="mb-2 text-xs font-black text-[#536078]">Thành phần trước đây</h4>
                        <ul className="space-y-1.5 text-xs">
                          {bomDiffs
                            .filter((diff) => diff.before)
                            .map((diff) => (
                              <li
                                key={`before-${diff.ingredientId}`}
                                className={`flex items-center justify-between gap-2 rounded-md px-2 py-1 ${
                                  diff.status === "removed"
                                    ? "bg-red-50 text-red-800 line-through"
                                    : diff.status === "changed"
                                      ? "bg-amber-50 text-amber-900"
                                      : "text-[#172317]"
                                }`}
                              >
                                <span className="font-semibold">{diff.before!.name}</span>
                                <span>
                                  {formatStockQuantity(Number(diff.before!.quantity))} {diff.before!.unit}
                                </span>
                              </li>
                            ))}
                        </ul>
                      </div>
                      <div className="rounded-lg border border-[#e8eef0] p-3">
                        <h4 className="mb-2 text-xs font-black text-[#172317]">Thành phần hiện tại</h4>
                        <ul className="space-y-1.5 text-xs">
                          {bomDiffs
                            .filter((diff) => diff.after)
                            .map((diff) => (
                              <li
                                key={`after-${diff.ingredientId}`}
                                className={`flex items-center justify-between gap-2 rounded-md px-2 py-1 ${
                                  diff.status === "added"
                                    ? "bg-emerald-50 font-semibold text-emerald-800"
                                    : diff.status === "changed"
                                      ? "bg-amber-50 font-semibold text-amber-900"
                                      : "text-[#172317]"
                                }`}
                              >
                                <span className="font-semibold">
                                  {diff.after!.name}
                                  {diff.status === "added" ? " (Mới)" : ""}
                                </span>
                                <span>
                                  {formatStockQuantity(Number(diff.after!.quantity))} {diff.after!.unit}
                                </span>
                              </li>
                            ))}
                        </ul>
                      </div>
                    </div>
                  </>
                )}

                {reviewData &&
                  (!reviewData.valid ||
                    !isCurrentTax ||
                    (stale && reviewData.hasReplacement) ||
                    (!stale &&
                      profile.status === "DRAFT" &&
                      profile.compositionRevision !== reviewData.currentRevision)) && (
                    <div className="flex items-start gap-2 rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-xs font-semibold text-red-700">
                      <ShieldAlert className="mt-0.5 h-4 w-4 shrink-0" />
                      <span>
                        {!isCurrentTax
                          ? "Hồ sơ thuộc bộ tiêu chí cũ, không thể phê duyệt trực tiếp."
                          : !reviewData.valid
                            ? "Công thức, trạng thái mặt hàng hoặc bộ tiêu chí hiện chưa đủ điều kiện phê duyệt."
                            : stale && reviewData.hasReplacement
                              ? "Mặt hàng này đã có bản nháp hoặc hồ sơ được duyệt mới hơn."
                              : "Bản nháp được lập trên định mức thành phần cũ, không thể phê duyệt trực tiếp."}
                      </span>
                    </div>
                  )}
              </section>

              {/* C. ĐẶC TÍNH CẢM QUAN */}
              <section className="space-y-2.5 rounded-xl border border-[#e8eef0] bg-white p-3.5">
                <h3 className="text-xs font-black uppercase tracking-wide text-[#536078]">
                  Đặc tính cảm quan
                </h3>
                <TasteSensoryGrid
                  currentTaxonomy={currentTaxonomy}
                  includeUnrated
                  sensoryValues={profile.sensoryValues}
                  taxonomySha256={profile.taxonomySha256}
                  taxonomyVersion={profile.taxonomyVersion}
                />
              </section>
            </>
          )}
        </div>

        {/* E. FOOTER CỐ ĐỊNH */}
        <footer className="shrink-0 space-y-2.5 border-t border-[#e2e9e5] bg-white px-5 py-3.5">
          {canSubmitAction && (
            <label className="flex cursor-pointer items-start gap-2.5 text-xs font-semibold text-[#172317]">
              <input
                checked={confirmed}
                className="mt-0.5 h-4 w-4 rounded border-gray-300 text-[#159734] focus:ring-[#159734]"
                disabled={saving}
                onChange={(event) => setConfirmed(event.target.checked)}
                type="checkbox"
              />
              <span>
                {allowedReevaluate
                  ? "Tôi đã đối chiếu thành phần và xác nhận tạo bản nháp mới giữ nguyên đặc tính cảm quan của hồ sơ này."
                  : "Tôi đã kiểm tra thông tin mặt hàng, thành phần nguyên liệu và đặc tính cảm quan của hồ sơ này."}
              </span>
            </label>
          )}
          <div className="flex flex-wrap items-center justify-end gap-2">
            <Button disabled={saving} onClick={onClose} variant="secondary">
              {canSubmitAction ? "Hủy" : "Đóng"}
            </Button>
            {canAssess && (
              <Button
                disabled={saving}
                onClick={() => onEdit(item)}
                variant={canSubmitAction ? "secondary" : "primary"}
              >
                <Sparkles className="mr-1.5 h-4 w-4" />
                Gán khẩu vị
              </Button>
            )}
            {canSubmitAction && (
              <Button
                disabled={!confirmed || saving}
                onClick={() => void handleSubmit()}
                variant="primary"
              >
                {saving ? (
                  <>
                    <Loader2 className="mr-1.5 h-4 w-4 animate-spin" />
                    Đang xử lý...
                  </>
                ) : allowedReevaluate ? (
                  "Tạo bản nháp mới"
                ) : (
                  "Phê duyệt"
                )}
              </Button>
            )}
          </div>
        </footer>
      </DialogContent>
    </Dialog>
  );
}
