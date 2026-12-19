import {
  orderedTasteAttributes,
  type TasteTaxonomy
} from "../../customer/services/tasteSurvey.api";
import type {
  TasteReview,
  VariantTasteProfileResponse,
  VariantTasteProfilesPageItem,
  VariantTasteProfileStatus
} from "../types/variantTaste.types";

export interface SensoryDisplayRow {
  code: string;
  label: string;
  displayValue: string;
  kind: "value" | "none" | "not_applicable" | "unrated";
}

export interface BomIngredientView {
  ingredientId: string;
  name: string;
  quantity: string;
  unit: string;
}

export interface BomDiffEntry {
  ingredientId: string;
  name: string;
  status: "unchanged" | "added" | "removed" | "changed";
  before?: BomIngredientView;
  after?: BomIngredientView;
}

export interface BomBasisDocument {
  quantity?: string;
  ingredients?: Array<{
    ingredientId: string;
    quantity: string;
    wasteRate?: string;
    unit?: Array<{ unitId: string }>;
  }>;
}

export interface VariantProfileSummary {
  approvedCurrent: VariantTasteProfileResponse | null;
  currentDrafts: VariantTasteProfileResponse[];
  staleReevaluatable: VariantTasteProfileResponse[];
  legacyProfiles: VariantTasteProfileResponse[];
  allProfilesSorted: VariantTasteProfileResponse[];
  primaryStatus: "APPROVED" | "DRAFT" | "STALE" | "RETIRED" | "NONE";
  hasNewDraftAlongsideApproved: boolean;
  quickReviewDraft: VariantTasteProfileResponse | null;
  primaryProfileForDetail: VariantTasteProfileResponse | null;
}

export interface BulkCandidateItem {
  variantId: string;
  sku: string;
  variantName: string;
  productName: string;
  currentDrafts: VariantTasteProfileResponse[];
}

export interface BulkIneligibleItem {
  variantId: string;
  sku: string;
  variantName: string;
  productName: string;
  statusLabel: string;
  reason: string;
}

export interface BulkApprovalTarget {
  variantId: string;
  sku: string;
  variantName: string;
  productName: string;
  profileId: string;
  rowVersion: number;
  profile: VariantTasteProfileResponse;
}

export interface BulkApprovalItemOutcome {
  variantId: string;
  sku: string;
  variantName: string;
  profileId: string;
  rowVersion: number;
  success: boolean;
  reason?: string;
}

export interface BulkApprovalRunResult {
  succeeded: BulkApprovalItemOutcome[];
  failed: BulkApprovalItemOutcome[];
}

const SOURCE_METHOD_LABELS: Record<string, string> = {
  PROTOTYPE_SIMULATED: "Hồ sơ mô phỏng",
  INTERNAL_PANEL: "Đánh giá nội bộ",
  EXPERT_TASTING: "Chuyên gia cảm quan (QC)",
  WEB_REFERENCED: "Tham khảo tài liệu",
  WEB_REFERENCED_ENRICHMENT: "Tham khảo tài liệu"
};

const STATUS_LABELS: Record<VariantTasteProfileStatus, string> = {
  DRAFT: "Chờ phê duyệt",
  APPROVED: "Đã phê duyệt",
  STALE: "Cần đánh giá lại",
  RETIRED: "Ngừng sử dụng"
};

export function formatSourceMethod(sourceMethod?: string | null): string {
  if (!sourceMethod) return "Đánh giá nội bộ";
  return SOURCE_METHOD_LABELS[sourceMethod] ?? "Đánh giá nội bộ";
}

export function normalizeUnitLabel(unit?: string | null): string {
  if (!unit) return "";
  const trimmed = unit.trim();
  if (/^grams?$/i.test(trimmed)) return "g";
  return trimmed;
}

export function formatAssessorName(profile?: VariantTasteProfileResponse | null): string {
  const candidate = profile as (VariantTasteProfileResponse & { assessedByName?: string }) | null | undefined;
  const name = candidate?.assessedByName;
  if (typeof name === "string" && name.trim().length > 0) {
    return name.trim();
  }
  return "Chưa xác định";
}
export function formatProfileStatus(status?: VariantTasteProfileStatus | "NONE" | null): string {
  if (!status || status === "NONE") return "Chưa thiết lập";
  return STATUS_LABELS[status] ?? "Chưa thiết lập";
}

export function formatTasteDate(value?: string | null): string {
  if (!value) return "—";
  const parsed = new Date(value);
  if (Number.isNaN(parsed.getTime())) return "—";
  return parsed.toLocaleString("vi-VN", {
    day: "2-digit",
    month: "2-digit",
    year: "numeric",
    hour: "2-digit",
    minute: "2-digit"
  });
}

export function matchesTaxonomy(
  profile: Pick<VariantTasteProfileResponse, "taxonomyVersion" | "taxonomySha256">,
  taxonomy?: Pick<TasteTaxonomy, "versionCode" | "manifestSha256"> | null
): boolean {
  if (!taxonomy) return false;
  return (
    profile.taxonomyVersion === taxonomy.versionCode &&
    profile.taxonomySha256 === taxonomy.manifestSha256
  );
}

export function hasSensoryData(sensoryValues?: Record<string, string[]> | null): boolean {
  if (!sensoryValues || typeof sensoryValues !== "object") return false;
  return Object.values(sensoryValues).some(
    (values) => Array.isArray(values) && values.some((val) => typeof val === "string" && val.trim().length > 0)
  );
}

/**
 * Chuyển đổi sensoryValues thành danh sách hiển thị tiếng Việt dựa trên đúng
 * taxonomy của hồ sơ (không fallback về mã enum kỹ thuật).
 */
export function buildSensoryDisplayRows(
  sensoryValues: Record<string, string[]> | null | undefined,
  taxonomy: TasteTaxonomy | null | undefined,
  options: { includeUnrated?: boolean } = {}
): SensoryDisplayRow[] {
  const { includeUnrated = false } = options;
  if (!taxonomy) return [];

  const attrs = orderedTasteAttributes(taxonomy);
  const rows: SensoryDisplayRow[] = [];

  for (const attr of attrs) {
    const rawValues = sensoryValues?.[attr.attributeCode];
    const cleanValues = Array.isArray(rawValues)
      ? Array.from(new Set(rawValues.filter((val) => typeof val === "string" && val.trim().length > 0)))
      : [];

    if (cleanValues.length === 0) {
      if (includeUnrated) {
        rows.push({
          code: attr.attributeCode,
          label: attr.label,
          displayValue: "Chưa đánh giá",
          kind: "unrated"
        });
      }
      continue;
    }

    if (cleanValues.length === 1 && cleanValues[0] === "NOT_APPLICABLE") {
      rows.push({
        code: attr.attributeCode,
        label: attr.label,
        displayValue: "Không áp dụng",
        kind: "not_applicable"
      });
      continue;
    }

    const valueMap = new Map(attr.values.map((item) => [item.valueCode, item.label]));
    const mappedLabels: string[] = [];
    for (const code of cleanValues) {
      const label = valueMap.get(code);
      if (label) {
        mappedLabels.push(label);
      } else if (code === "NONE") {
        mappedLabels.push("Không có");
      } else if (code === "NOT_APPLICABLE") {
        mappedLabels.push("Không áp dụng");
      } else {
        mappedLabels.push("Chưa xác định");
      }
    }

    const isNoneOnly = cleanValues.length === 1 && cleanValues[0] === "NONE";
    rows.push({
      code: attr.attributeCode,
      label: attr.label,
      displayValue: mappedLabels.join(", "),
      kind: isNoneOnly ? "none" : "value"
    });
  }

  return rows;
}

export function extractBomIngredients(
  basis: BomBasisDocument | null | undefined,
  names: Map<string, string>
): BomIngredientView[] {
  const list = basis?.ingredients ?? [];
  return list.map((line) => {
    const unitId = line.unit?.[0]?.unitId;
    return {
      ingredientId: line.ingredientId,
      name: names.get(line.ingredientId) ?? "Nguyên liệu trong định mức",
      quantity: line.quantity,
      unit: normalizeUnitLabel(unitId ? names.get(unitId) : undefined)
    };
  });
}

export function compareBomIngredients(
  beforeBasis: BomBasisDocument | null | undefined,
  afterBasis: BomBasisDocument | null | undefined,
  names: Map<string, string>
): BomDiffEntry[] {
  const beforeList = extractBomIngredients(beforeBasis, names);
  const afterList = extractBomIngredients(afterBasis, names);
  const beforeRaw = new Map((beforeBasis?.ingredients ?? []).map((item) => [item.ingredientId, item.wasteRate ?? ""]));
  const afterRaw = new Map((afterBasis?.ingredients ?? []).map((item) => [item.ingredientId, item.wasteRate ?? ""]));

  const beforeMap = new Map(beforeList.map((item) => [item.ingredientId, item]));
  const afterMap = new Map(afterList.map((item) => [item.ingredientId, item]));
  const orderedIds = Array.from(new Set([...beforeMap.keys(), ...afterMap.keys()]));

  return orderedIds.map((ingredientId) => {
    const before = beforeMap.get(ingredientId);
    const after = afterMap.get(ingredientId);
    if (!before && after) {
      return { ingredientId, name: after.name, status: "added", after };
    }
    if (before && !after) {
      return { ingredientId, name: before.name, status: "removed", before };
    }
    const changed =
      before!.quantity !== after!.quantity ||
      before!.unit !== after!.unit ||
      beforeRaw.get(ingredientId) !== afterRaw.get(ingredientId);
    return {
      ingredientId,
      name: after!.name,
      status: changed ? "changed" : "unchanged",
      before,
      after
    };
  });
}

/**
 * Tổng hợp trạng thái nghiệp vụ của một biến thể trên màn danh sách,
 * phân biệt rõ bộ tiêu chí hiện hành với phiên bản cũ (V3/V4).
 */
export function summarizeVariantProfiles(
  profiles: VariantTasteProfileResponse[],
  currentTaxonomy?: Pick<TasteTaxonomy, "versionCode" | "manifestSha256"> | null
): VariantProfileSummary {
  const sorted = [...profiles].sort((a, b) => b.profileRevision - a.profileRevision);

  const inCurrent = currentTaxonomy
    ? sorted.filter((profile) => matchesTaxonomy(profile, currentTaxonomy))
    : sorted;
  const legacy = currentTaxonomy
    ? sorted.filter((profile) => !matchesTaxonomy(profile, currentTaxonomy))
    : [];

  const approvedCurrent = inCurrent.find((profile) => profile.status === "APPROVED") ?? null;
  const currentDrafts = inCurrent.filter((profile) => profile.status === "DRAFT");
  const staleReevaluatable = sorted.filter(
    (profile) => profile.status === "STALE" && Boolean(profile.approvedAt)
  );
  const anyStale = sorted.some((profile) => profile.status === "STALE");
  const anyRetired = sorted.some((profile) => profile.status === "RETIRED");

  let primaryStatus: VariantProfileSummary["primaryStatus"] = "NONE";
  if (approvedCurrent) {
    primaryStatus = "APPROVED";
  } else if (currentDrafts.length > 0) {
    primaryStatus = "DRAFT";
  } else if (anyStale) {
    primaryStatus = "STALE";
  } else if (anyRetired) {
    primaryStatus = "RETIRED";
  } else if (legacy.some((profile) => profile.status === "APPROVED")) {
    primaryStatus = "APPROVED";
  } else if (legacy.some((profile) => profile.status === "DRAFT")) {
    primaryStatus = "STALE";
  }

  const quickReviewDraft = currentDrafts.length === 1 ? currentDrafts[0] : null;
  const primaryProfileForDetail =
    approvedCurrent ??
    currentDrafts[0] ??
    staleReevaluatable[0] ??
    sorted[0] ??
    null;

  return {
    approvedCurrent,
    currentDrafts,
    staleReevaluatable,
    legacyProfiles: legacy,
    allProfilesSorted: sorted,
    primaryStatus,
    hasNewDraftAlongsideApproved: Boolean(approvedCurrent && currentDrafts.length > 0),
    quickReviewDraft,
    primaryProfileForDetail
  };
}

/**
 * Phân loại danh sách dòng người dùng đã tick chọn trước khi gọi API /review.
 */
export function classifySelectedForBulkApproval(
  selectedItems: VariantTasteProfilesPageItem[],
  currentTaxonomy?: Pick<TasteTaxonomy, "versionCode" | "manifestSha256"> | null
): {
  candidates: BulkCandidateItem[];
  ineligible: BulkIneligibleItem[];
} {
  const candidates: BulkCandidateItem[] = [];
  const ineligible: BulkIneligibleItem[] = [];

  for (const item of selectedItems) {
    const { variant, profiles } = item;
    const summary = summarizeVariantProfiles(profiles, currentTaxonomy);

    if (!currentTaxonomy) {
      ineligible.push({
        variantId: String(variant.id),
        sku: variant.sku,
        variantName: variant.variantName,
        productName: variant.productName || "",
        statusLabel: formatProfileStatus(summary.primaryStatus),
        reason: "Chưa tải được bộ tiêu chí khẩu vị hiện hành để kiểm tra điều kiện duyệt."
      });
      continue;
    }

    if (summary.currentDrafts.length > 0) {
      candidates.push({
        variantId: String(variant.id),
        sku: variant.sku,
        variantName: variant.variantName,
        productName: variant.productName || "",
        currentDrafts: summary.currentDrafts
      });
      continue;
    }

    let reason = "Mặt hàng chưa có bản nháp khẩu vị để phê duyệt.";
    if (summary.approvedCurrent) {
      reason = "Hồ sơ thuộc bộ tiêu chí hiện hành đã được phê duyệt.";
    } else if (summary.legacyProfiles.some((p) => p.status === "DRAFT")) {
      reason = "Chỉ có bản nháp thuộc bộ tiêu chí cũ, không thuộc bộ tiêu chí hiện hành.";
    } else if (profiles.some((p) => p.status === "STALE")) {
      reason = "Hồ sơ đang ở trạng thái cần đánh giá lại (không duyệt trực tiếp).";
    } else if (profiles.some((p) => p.status === "RETIRED")) {
      reason = "Hồ sơ đã ngừng sử dụng.";
    }

    ineligible.push({
      variantId: String(variant.id),
      sku: variant.sku,
      variantName: variant.variantName,
      productName: variant.productName || "",
      statusLabel: formatProfileStatus(summary.primaryStatus),
      reason
    });
  }

  return { candidates, ineligible };
}

/**
 * Kiểm tra đầy đủ điều kiện duyệt từ phản hồi GET /review giống TasteReviewDialog + VariantTasteService.approve().
 */
export function evaluateReviewForApproval(
  review: TasteReview,
  currentTaxonomy: Pick<TasteTaxonomy, "versionCode" | "manifestSha256">
): { eligible: boolean; reason?: string } {
  const { profile } = review;

  if (profile.status !== "DRAFT") {
    return {
      eligible: false,
      reason: `Hồ sơ đang ở trạng thái "${formatProfileStatus(profile.status)}", không thể phê duyệt.`
    };
  }
  if (!matchesTaxonomy(profile, currentTaxonomy)) {
    return {
      eligible: false,
      reason: "Hồ sơ không thuộc bộ tiêu chí khẩu vị hiện hành."
    };
  }
  if (!review.valid) {
    return {
      eligible: false,
      reason: "Thành phần nguyên liệu, mặt hàng hoặc bộ tiêu chí chưa đủ điều kiện phê duyệt."
    };
  }
  if (
    profile.compositionRevision !== review.currentRevision ||
    profile.compositionSha256 !== review.currentDigest
  ) {
    return {
      eligible: false,
      reason: "Thành phần nguyên liệu (BOM) đã thay đổi so với lúc lập bản nháp. Cần đánh giá lại."
    };
  }
  if (!hasSensoryData(profile.sensoryValues) || !profile.assessedBy || !profile.assessedAt) {
    return {
      eligible: false,
      reason: "Bản nháp chưa có dữ liệu đánh giá cảm quan hợp lệ."
    };
  }
  return { eligible: true };
}

export function formatApproveErrorMessage(error: unknown): string {
  const raw = error instanceof Error ? error.message : String(error || "");
  const lowered = raw.toLowerCase();
  if (
    lowered.includes("412") ||
    lowered.includes("if-match") ||
    lowered.includes("precondition") ||
    lowered.includes("rowversion") ||
    lowered.includes("phiên bản") ||
    lowered.includes("đã thay đổi")
  ) {
    return "Hồ sơ đã thay đổi sau khi mở hộp thoại. Vui lòng đóng và xem lại trước khi duyệt.";
  }
  if (lowered.includes("403") || lowered.includes("quyền") || lowered.includes("denied")) {
    return "Tài khoản không có quyền phê duyệt hồ sơ khẩu vị.";
  }
  return raw.trim() || "Không thể phê duyệt hồ sơ. Vui lòng kiểm tra lại.";
}

/**
 * Phê duyệt tuần tự từng hồ sơ theo đúng profileId và rowVersion đã kiểm tra,
 * không tự động retry và không làm mất kết quả của các hồ sơ đã duyệt thành công.
 */
export async function runSequentialBulkApproval(
  targets: BulkApprovalTarget[],
  approveFn: (profileId: string, rowVersion: number) => Promise<unknown>,
  onProgress?: (current: number, total: number, currentTarget: BulkApprovalTarget) => void
): Promise<BulkApprovalRunResult> {
  const succeeded: BulkApprovalItemOutcome[] = [];
  const failed: BulkApprovalItemOutcome[] = [];

  for (let index = 0; index < targets.length; index++) {
    const target = targets[index];
    onProgress?.(index + 1, targets.length, target);
    try {
      await approveFn(target.profileId, target.rowVersion);
      succeeded.push({
        variantId: target.variantId,
        sku: target.sku,
        variantName: target.variantName,
        profileId: target.profileId,
        rowVersion: target.rowVersion,
        success: true
      });
    } catch (error) {
      failed.push({
        variantId: target.variantId,
        sku: target.sku,
        variantName: target.variantName,
        profileId: target.profileId,
        rowVersion: target.rowVersion,
        success: false,
        reason: formatApproveErrorMessage(error)
      });
    }
  }

  return { succeeded, failed };
}
