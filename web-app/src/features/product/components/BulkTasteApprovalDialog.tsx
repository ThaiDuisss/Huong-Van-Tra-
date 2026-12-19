import {
  AlertTriangle,
  CheckCircle2,
  Clock,
  Loader2,
  ShieldAlert,
  XCircle
} from "lucide-react";
import { useEffect, useMemo, useRef, useState } from "react";

import { useAuthorization } from "@/auth/useAuthorization";
import { Button } from "@/components/ui/Button";
import { Dialog, DialogContent, DialogTitle } from "@/components/ui/dialog";
import { toast } from "@/components/ui/Toast";
import type { TasteTaxonomy } from "../../customer/services/tasteSurvey.api";
import { variantTasteApi } from "../services/variantTaste.api";
import type {
  TasteReview,
  VariantTasteProfilesPageItem
} from "../types/variantTaste.types";
import {
  classifySelectedForBulkApproval,
  evaluateReviewForApproval,
  formatProfileStatus,
  formatSourceMethod,
  formatTasteDate,
  runSequentialBulkApproval,
  type BulkApprovalRunResult,
  type BulkApprovalTarget,
  type BulkIneligibleItem
} from "../utils/tasteProfileDisplay";
import { TasteSensoryGrid } from "./TasteSensoryGrid";

interface BulkTasteApprovalDialogProps {
  selectedItems: VariantTasteProfilesPageItem[];
  currentTaxonomy?: TasteTaxonomy | null;
  onClose(): void;
  onCompleted(approvedVariantIds: string[]): void;
}

interface ReviewedDraftOption {
  profileId: string;
  rowVersion: number;
  review: TasteReview;
}

interface AmbiguousVariantGroup {
  variantId: string;
  sku: string;
  variantName: string;
  productName: string;
  options: ReviewedDraftOption[];
}

const REVIEW_CONCURRENCY = 3;

async function fetchReviewsBounded(
  profileIds: string[]
): Promise<Map<string, { review?: TasteReview; error?: string }>> {
  const results = new Map<string, { review?: TasteReview; error?: string }>();
  let cursor = 0;

  async function worker() {
    while (cursor < profileIds.length) {
      const idx = cursor++;
      const profileId = profileIds[idx];
      try {
        const review = await variantTasteApi.review(profileId);
        results.set(profileId, { review });
      } catch (error) {
        results.set(profileId, {
          error:
            error instanceof Error
              ? error.message
              : "Không thể tải dữ liệu đối chiếu hồ sơ từ Catalog."
        });
      }
    }
  }

  const workers = Array.from(
    { length: Math.min(REVIEW_CONCURRENCY, profileIds.length) },
    () => worker()
  );
  await Promise.all(workers);
  return results;
}

export function BulkTasteApprovalDialog({
  selectedItems,
  currentTaxonomy,
  onClose,
  onCompleted
}: BulkTasteApprovalDialogProps) {
  const { isManager, isSuperAdmin } = useAuthorization();
  const canApprove = isManager() || isSuperAdmin();

  const [loadingReviews, setLoadingReviews] = useState(true);
  const [singleEligibleTargets, setSingleEligibleTargets] = useState<BulkApprovalTarget[]>([]);
  const [ambiguousGroups, setAmbiguousGroups] = useState<AmbiguousVariantGroup[]>([]);
  const [selectedAmbiguous, setSelectedAmbiguous] = useState<Record<string, string>>({});
  const [baseIneligible, setBaseIneligible] = useState<BulkIneligibleItem[]>([]);

  const [confirmed, setConfirmed] = useState(false);
  const [running, setRunning] = useState(false);
  const [progress, setProgress] = useState<{ current: number; total: number; sku: string } | null>(
    null
  );
  const [runResult, setRunResult] = useState<BulkApprovalRunResult | null>(null);
  const inFlightRef = useRef(false);

  useEffect(() => {
    let active = true;

    async function inspectCandidates() {
      const { candidates, ineligible } = classifySelectedForBulkApproval(
        selectedItems,
        currentTaxonomy
      );
      if (!currentTaxonomy || candidates.length === 0) {
        if (active) {
          setSingleEligibleTargets([]);
          setAmbiguousGroups([]);
          setBaseIneligible(ineligible);
          setLoadingReviews(false);
        }
        return;
      }

      const profileIds = candidates.flatMap((c) => c.currentDrafts.map((d) => d.id));
      const reviewMap = await fetchReviewsBounded(profileIds);
      if (!active) return;

      const nextEligible: BulkApprovalTarget[] = [];
      const nextAmbiguous: AmbiguousVariantGroup[] = [];
      const nextIneligible: BulkIneligibleItem[] = [...ineligible];

      for (const candidate of candidates) {
        const validOptions: ReviewedDraftOption[] = [];
        const failureReasons: string[] = [];

        for (const draft of candidate.currentDrafts) {
          const outcome = reviewMap.get(draft.id);
          if (!outcome?.review) {
            failureReasons.push(outcome?.error || "Không tải được dữ liệu kiểm tra hồ sơ.");
            continue;
          }
          const check = evaluateReviewForApproval(outcome.review, currentTaxonomy);
          if (check.eligible) {
            validOptions.push({
              profileId: outcome.review.profile.id,
              rowVersion: outcome.review.profile.rowVersion,
              review: outcome.review
            });
          } else if (check.reason) {
            failureReasons.push(check.reason);
          }
        }

        if (validOptions.length === 1) {
          const chosen = validOptions[0];
          nextEligible.push({
            variantId: candidate.variantId,
            sku: candidate.sku,
            variantName: candidate.variantName,
            productName: candidate.productName,
            profileId: chosen.profileId,
            rowVersion: chosen.rowVersion,
            profile: chosen.review.profile
          });
        } else if (validOptions.length > 1) {
          // Tuyệt đối không tự chọn tùy ý khi một biến thể có nhiều bản nháp hợp lệ.
          nextAmbiguous.push({
            variantId: candidate.variantId,
            sku: candidate.sku,
            variantName: candidate.variantName,
            productName: candidate.productName,
            options: validOptions
          });
        } else {
          nextIneligible.push({
            variantId: candidate.variantId,
            sku: candidate.sku,
            variantName: candidate.variantName,
            productName: candidate.productName,
            statusLabel: formatProfileStatus("DRAFT"),
            reason:
              failureReasons[0] || "Hồ sơ không đáp ứng điều kiện phê duyệt hiện tại."
          });
        }
      }

      setSingleEligibleTargets(nextEligible);
      setAmbiguousGroups(nextAmbiguous);
      setBaseIneligible(nextIneligible);
      setLoadingReviews(false);
    }

    void inspectCandidates();
    return () => {
      active = false;
    };
  }, [selectedItems, currentTaxonomy]);

  // Hợp nhất danh sách đủ điều kiện cuối cùng (chỉ bao gồm ambiguous sau khi người dùng chủ động chọn đúng 1 bản nháp).
  const finalTargets = useMemo(() => {
    const resolvedFromAmbiguous: BulkApprovalTarget[] = [];
    for (const group of ambiguousGroups) {
      const pickedId = selectedAmbiguous[group.variantId];
      if (!pickedId) continue;
      const option = group.options.find((opt) => opt.profileId === pickedId);
      if (option) {
        resolvedFromAmbiguous.push({
          variantId: group.variantId,
          sku: group.sku,
          variantName: group.variantName,
          productName: group.productName,
          profileId: option.profileId,
          rowVersion: option.rowVersion,
          profile: option.review.profile
        });
      }
    }
    return [...singleEligibleTargets, ...resolvedFromAmbiguous];
  }, [singleEligibleTargets, ambiguousGroups, selectedAmbiguous]);

  const unresolvedAmbiguousIneligible = useMemo<BulkIneligibleItem[]>(() => {
    return ambiguousGroups
      .filter((group) => !selectedAmbiguous[group.variantId])
      .map((group) => ({
        variantId: group.variantId,
        sku: group.sku,
        variantName: group.variantName,
        productName: group.productName,
        statusLabel: formatProfileStatus("DRAFT"),
        reason:
          "Mặt hàng có nhiều bản nháp hợp lệ — cần chọn chính xác 1 bản nháp bên trên hoặc bỏ qua."
      }));
  }, [ambiguousGroups, selectedAmbiguous]);

  const allIneligible = useMemo(
    () => [...baseIneligible, ...unresolvedAmbiguousIneligible],
    [baseIneligible, unresolvedAmbiguousIneligible]
  );

  async function handleConfirmApprove() {
    if (
      !canApprove ||
      !confirmed ||
      loadingReviews ||
      finalTargets.length === 0 ||
      inFlightRef.current ||
      runResult
    ) {
      return;
    }

    inFlightRef.current = true;
    setRunning(true);
    setProgress({ current: 0, total: finalTargets.length, sku: finalTargets[0].sku });

    try {
      const result = await runSequentialBulkApproval(
        finalTargets,
        (profileId, rowVersion) => variantTasteApi.approveProfile(profileId, rowVersion),
        (current, total, currentTarget) => {
          setProgress({ current, total, sku: currentTarget.sku });
        }
      );

      setRunResult(result);
      onCompleted(result.succeeded.map((item) => item.variantId));

      if (result.failed.length === 0) {
        toast.success(`Đã phê duyệt thành công ${result.succeeded.length} hồ sơ khẩu vị.`);
      } else if (result.succeeded.length > 0) {
        toast.warning(
          `Đã phê duyệt ${result.succeeded.length} hồ sơ, ${result.failed.length} hồ sơ thất bại.`
        );
      } else {
        toast.error(`Không phê duyệt được hồ sơ nào (${result.failed.length} thất bại).`);
      }
    } finally {
      inFlightRef.current = false;
      setRunning(false);
    }
  }

  return (
    <Dialog
      open
      onOpenChange={(open) => {
        if (!open && !running) onClose();
      }}
    >
      <DialogContent scrollableLayout>
        {/* HEADER CỐ ĐỊNH */}
        <header className="shrink-0 border-b border-[#e2e9e5] bg-white px-5 py-3.5 pr-12">
          <DialogTitle className="text-lg font-black text-[#172317]">
            Phê duyệt khẩu vị hàng loạt
          </DialogTitle>
          <p className="mt-1 text-xs font-semibold text-[#536078]">
            Chỉ phê duyệt từng hồ sơ nháp đủ điều kiện và giữ nguyên toàn bộ đặc tính cảm quan riêng của từng sản phẩm.
          </p>
        </header>

        {/* NỘI DUNG CUỘN */}
        <div className="min-h-0 flex-1 space-y-3.5 overflow-y-auto overscroll-contain px-5 py-4 text-sm">
          {!canApprove ? (
            <div
              className="flex items-start gap-2.5 rounded-xl border border-red-200 bg-red-50 p-4 text-xs font-semibold text-red-700"
              role="alert"
            >
              <ShieldAlert className="mt-0.5 h-4 w-4 shrink-0" />
              <span>Chỉ quản lý cửa hàng hoặc quản trị hệ thống mới có quyền phê duyệt hồ sơ khẩu vị.</span>
            </div>
          ) : loadingReviews ? (
            <div
              className="flex items-center justify-center gap-2 py-12 text-xs font-semibold text-[#697684]"
              role="status"
            >
              <Loader2 className="h-4 w-4 animate-spin text-[#159734]" />
              <span>
                Đang đối chiếu điều kiện phê duyệt cho {selectedItems.length} mặt hàng đã chọn...
              </span>
            </div>
          ) : (
            <>
              {/* TỔNG QUAN SỐ LƯỢNG */}
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
                <div className="rounded-xl border border-[#e8eef0] bg-[#f8faf9] px-4 py-3">
                  <span className="text-[11px] font-bold uppercase text-[#697684]">
                    Tổng mặt hàng đã chọn
                  </span>
                  <div className="mt-1 text-xl font-black text-[#172317]">
                    {selectedItems.length}
                  </div>
                </div>
                <div className="rounded-xl border border-emerald-200 bg-emerald-50/70 px-4 py-3">
                  <span className="text-[11px] font-bold uppercase text-emerald-800">
                    Đủ điều kiện phê duyệt
                  </span>
                  <div className="mt-1 text-xl font-black text-emerald-700">
                    {finalTargets.length}
                  </div>
                </div>
                <div className="rounded-xl border border-amber-200 bg-amber-50/70 px-4 py-3">
                  <span className="text-[11px] font-bold uppercase text-amber-800">
                    Không đủ điều kiện / Bỏ qua
                  </span>
                  <div className="mt-1 text-xl font-black text-amber-700">
                    {allIneligible.length}
                  </div>
                </div>
              </div>

              {/* TIẾN TRÌNH ĐANG CHẠY */}
              {running && progress && (
                <div
                  className="space-y-2 rounded-xl border border-emerald-200 bg-emerald-50 p-4"
                  role="status"
                >
                  <div className="flex items-center justify-between text-xs font-bold text-emerald-900">
                    <span className="inline-flex items-center gap-2">
                      <Loader2 className="h-4 w-4 animate-spin text-[#159734]" />
                      Đang phê duyệt {progress.current}/{progress.total} ({progress.sku})
                    </span>
                    <span>
                      {Math.round((progress.current / Math.max(progress.total, 1)) * 100)}%
                    </span>
                  </div>
                  <div className="h-2 overflow-hidden rounded-full bg-emerald-100">
                    <div
                      className="h-full bg-[#159734] transition-all"
                      style={{
                        width: `${Math.round((progress.current / Math.max(progress.total, 1)) * 100)}%`
                      }}
                    />
                  </div>
                </div>
              )}

              {/* KẾT QUẢ SAU KHI CHẠY XONG */}
              {runResult && (
                <section className="space-y-3 rounded-xl border border-[#dce5e1] bg-[#f8fbf8] p-4">
                  <h3 className="text-xs font-black uppercase tracking-wide text-[#172317]">
                    Kết quả phê duyệt hàng loạt
                  </h3>
                  <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-3 text-xs">
                    <div className="flex items-center gap-2 rounded-lg border border-emerald-200 bg-white px-3 py-2.5">
                      <CheckCircle2 className="h-4 w-4 text-emerald-600" />
                      <span>
                        Thành công: <strong className="text-emerald-700">{runResult.succeeded.length}</strong>
                      </span>
                    </div>
                    <div className="flex items-center gap-2 rounded-lg border border-red-200 bg-white px-3 py-2.5">
                      <XCircle className="h-4 w-4 text-red-600" />
                      <span>
                        Thất bại: <strong className="text-red-700">{runResult.failed.length}</strong>
                      </span>
                    </div>
                    <div className="flex items-center gap-2 rounded-lg border border-amber-200 bg-white px-3 py-2.5">
                      <Clock className="h-4 w-4 text-amber-600" />
                      <span>
                        Bỏ qua: <strong className="text-amber-700">{allIneligible.length}</strong>
                      </span>
                    </div>
                  </div>

                  {runResult.failed.length > 0 && (
                    <div className="space-y-1.5 pt-1">
                      <h4 className="text-xs font-bold text-red-700">
                        Danh sách mặt hàng phê duyệt thất bại
                      </h4>
                      <ul className="divide-y divide-red-100 rounded-lg border border-red-200 bg-white text-xs">
                        {runResult.failed.map((item) => (
                          <li key={item.profileId} className="px-3 py-2">
                            <div className="font-bold text-[#172317]">
                              {item.variantName}{" "}
                              <span className="font-mono font-normal text-[#536078]">
                                ({item.sku})
                              </span>
                            </div>
                            <p className="mt-0.5 text-red-700">{item.reason}</p>
                          </li>
                        ))}
                      </ul>
                    </div>
                  )}
                </section>
              )}

              {/* CHỌN CHÍNH XÁC HỒ SƠ KHI MỘT BIẾN THỂ CÓ NHIỀU BẢN NHÁP HỢP LỆ */}
              {!runResult && ambiguousGroups.length > 0 && (
                <section className="space-y-3 rounded-xl border border-amber-200 bg-amber-50/40 p-4">
                  <div className="flex items-start gap-2">
                    <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-amber-600" />
                    <div>
                      <h3 className="text-xs font-black text-amber-900">
                        Mặt hàng có nhiều bản nháp hợp lệ — vui lòng chọn chính xác hồ sơ cần duyệt
                      </h3>
                      <p className="mt-0.5 text-xs text-amber-800">
                        Hệ thống không tự động chọn thay. Nếu không chọn, mặt hàng sẽ được bỏ qua.
                      </p>
                    </div>
                  </div>

                  {ambiguousGroups.map((group) => (
                    <div
                      key={group.variantId}
                      className="space-y-2.5 rounded-lg border border-amber-200 bg-white p-3.5"
                    >
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <div>
                          <div className="text-xs font-black text-[#172317]">
                            {group.variantName}
                          </div>
                          <div className="font-mono text-[11px] text-[#697684]">{group.sku}</div>
                        </div>
                        {selectedAmbiguous[group.variantId] && (
                          <button
                            className="text-xs font-bold text-[#697684] underline hover:text-[#172317]"
                            disabled={running}
                            onClick={() => {
                              setConfirmed(false);
                              setSelectedAmbiguous((prev) => {
                                const next = { ...prev };
                                delete next[group.variantId];
                                return next;
                              });
                            }}
                            type="button"
                          >
                            Bỏ chọn (bỏ qua)
                          </button>
                        )}
                      </div>

                      <div className="space-y-2">
                        {group.options.map((opt, idx) => {
                          const checked = selectedAmbiguous[group.variantId] === opt.profileId;
                          return (
                            <div
                              key={opt.profileId}
                              className={`rounded-lg border p-2.5 text-xs ${
                                checked
                                  ? "border-[#159734] bg-[#f0fbef]"
                                  : "border-[#e8eef0] bg-[#fafcfa]"
                              }`}
                            >
                              <label className="flex cursor-pointer items-start gap-2">
                                <input
                                  checked={checked}
                                  className="mt-0.5 h-4 w-4 text-[#159734] focus:ring-[#159734]"
                                  disabled={running}
                                  name={`ambiguous-${group.variantId}`}
                                  onChange={() => {
                                    setConfirmed(false);
                                    setSelectedAmbiguous((prev) => ({
                                      ...prev,
                                      [group.variantId]: opt.profileId
                                    }));
                                  }}
                                  type="radio"
                                />
                                <div className="flex-1">
                                  <div className="font-bold text-[#172317]">
                                    Bản nháp {idx + 1} · Cập nhật{" "}
                                    {formatTasteDate(
                                      opt.review.profile.updatedAt || opt.review.profile.createdAt
                                    )}
                                  </div>
                                  <div className="text-[11px] text-[#536078]">
                                    Nguồn: {formatSourceMethod(opt.review.profile.sourceMethod)}
                                  </div>
                                </div>
                              </label>
                              <details className="mt-2 pl-6">
                                <summary className="cursor-pointer text-[11px] font-bold text-[#315f3c]">
                                  Xem đặc tính cảm quan
                                </summary>
                                <div className="mt-2">
                                  <TasteSensoryGrid
                                    compact
                                    currentTaxonomy={currentTaxonomy}
                                    sensoryValues={opt.review.profile.sensoryValues}
                                    taxonomySha256={opt.review.profile.taxonomySha256}
                                    taxonomyVersion={opt.review.profile.taxonomyVersion}
                                  />
                                </div>
                              </details>
                            </div>
                          );
                        })}
                      </div>
                    </div>
                  ))}
                </section>
              )}

              {/* DANH SÁCH HỒ SƠ ĐỦ ĐIỀU KIỆN PHÊ DUYỆT */}
              {!runResult && (
                <section className="space-y-2.5">
                  <h3 className="text-xs font-black uppercase tracking-wide text-[#315f3c]">
                    Danh sách hồ sơ đủ điều kiện phê duyệt ({finalTargets.length})
                  </h3>

                  {finalTargets.length === 0 ? (
                    <div className="rounded-xl border border-dashed border-[#dce5e1] bg-[#f8faf9] p-5 text-center text-xs font-semibold text-[#697684]">
                      Không có bản nháp nào đủ điều kiện phê duyệt trong danh sách đã chọn.
                    </div>
                  ) : (
                    <div className="space-y-2.5">
                      {finalTargets.map((target) => (
                        <div
                          key={target.profileId}
                          className="rounded-xl border border-[#e8eef0] bg-white p-3.5 space-y-2"
                        >
                          <div className="flex flex-wrap items-start justify-between gap-2">
                            <div>
                              <div className="text-xs font-black text-[#172317]">
                                {target.variantName}
                              </div>
                              <div className="mt-0.5 flex flex-wrap items-center gap-x-3 gap-y-0.5 text-[11px] text-[#536078]">
                                <span className="font-mono font-semibold">{target.sku}</span>
                                <span>
                                  Cập nhật:{" "}
                                  {formatTasteDate(
                                    target.profile.assessedAt || target.profile.updatedAt
                                  )}
                                </span>
                                <span>Nguồn: {formatSourceMethod(target.profile.sourceMethod)}</span>
                              </div>
                            </div>
                            <span className="inline-flex items-center gap-1 rounded-full bg-amber-50 px-2.5 py-0.5 text-[11px] font-bold text-amber-700 ring-1 ring-inset ring-amber-600/20">
                              <Clock className="h-3 w-3" />
                              {formatProfileStatus(target.profile.status)}
                            </span>
                          </div>

                          <details className="rounded-lg border border-[#eef2f0] bg-[#fafcfa] px-3 py-2">
                            <summary className="cursor-pointer text-xs font-bold text-[#315f3c]">
                              Xem đặc tính cảm quan trước khi duyệt
                            </summary>
                            <div className="mt-2.5">
                              <TasteSensoryGrid
                                compact
                                currentTaxonomy={currentTaxonomy}
                                sensoryValues={target.profile.sensoryValues}
                                taxonomySha256={target.profile.taxonomySha256}
                                taxonomyVersion={target.profile.taxonomyVersion}
                              />
                            </div>
                          </details>
                        </div>
                      ))}
                    </div>
                  )}
                </section>
              )}

              {/* DANH SÁCH KHÔNG ĐỦ ĐIỀU KIỆN */}
              {allIneligible.length > 0 && (
                <section className="space-y-2.5">
                  <h3 className="text-xs font-black uppercase tracking-wide text-amber-800">
                    Danh sách không đủ điều kiện / bỏ qua ({allIneligible.length})
                  </h3>
                  <ul className="divide-y divide-[#eef2f0] rounded-xl border border-[#e8eef0] bg-white text-xs">
                    {allIneligible.map((item) => (
                      <li
                        key={item.variantId}
                        className="flex flex-wrap items-start justify-between gap-2 px-3.5 py-2.5"
                      >
                        <div>
                          <div className="font-bold text-[#172317]">
                            {item.variantName}{" "}
                            <span className="font-mono font-normal text-[#697684]">
                              ({item.sku})
                            </span>
                          </div>
                          <p className="mt-0.5 text-[#536078]">{item.reason}</p>
                        </div>
                        <span className="rounded-full bg-neutral-100 px-2.5 py-0.5 text-[11px] font-semibold text-neutral-600">
                          {item.statusLabel}
                        </span>
                      </li>
                    ))}
                  </ul>
                </section>
              )}
            </>
          )}
        </div>

        {/* FOOTER CỐ ĐỊNH */}
        <footer className="shrink-0 space-y-2.5 border-t border-[#e2e9e5] bg-white px-5 py-3.5">
          {canApprove && !loadingReviews && !runResult && finalTargets.length > 0 && (
            <label className="flex cursor-pointer items-start gap-2.5 text-xs font-semibold text-[#172317]">
              <input
                checked={confirmed}
                className="mt-0.5 h-4 w-4 rounded border-gray-300 text-[#159734] focus:ring-[#159734]"
                disabled={running}
                onChange={(event) => setConfirmed(event.target.checked)}
                type="checkbox"
              />
              <span>
                Tôi đã kiểm tra các hồ sơ được chọn và xác nhận phê duyệt {finalTargets.length} hồ sơ khẩu vị (giữ nguyên đặc tính cảm quan riêng của từng sản phẩm).
              </span>
            </label>
          )}
          <div className="flex flex-wrap items-center justify-end gap-2">
            <Button disabled={running} onClick={onClose} variant="secondary">
              {runResult ? "Đóng" : "Hủy"}
            </Button>
            {canApprove && !runResult && (
              <Button
                disabled={!confirmed || finalTargets.length === 0 || running || loadingReviews}
                onClick={() => void handleConfirmApprove()}
                variant="primary"
              >
                {running ? (
                  <>
                    <Loader2 className="mr-1.5 h-4 w-4 animate-spin" />
                    Đang phê duyệt...
                  </>
                ) : (
                  `Xác nhận phê duyệt (${finalTargets.length})`
                )}
              </Button>
            )}
          </div>
        </footer>
      </DialogContent>
    </Dialog>
  );
}
