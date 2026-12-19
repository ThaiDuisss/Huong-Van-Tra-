import { useQuery } from "@tanstack/react-query";

import {
  tasteSurveyApi,
  type TasteTaxonomy
} from "../../customer/services/tasteSurvey.api";
import {
  buildSensoryDisplayRows,
  matchesTaxonomy
} from "../utils/tasteProfileDisplay";

interface TasteSensoryGridProps {
  sensoryValues?: Record<string, string[]> | null;
  taxonomyVersion: string;
  taxonomySha256: string;
  currentTaxonomy?: TasteTaxonomy | null;
  includeUnrated?: boolean;
  compact?: boolean;
}

/**
 * Hiển thị đặc tính cảm quan dạng lưới 2-3 cột hoàn toàn bằng tiếng Việt,
 * tái sử dụng chung giữa Xem chi tiết, Xem & phê duyệt và Phê duyệt hàng loạt.
 */
export function TasteSensoryGrid({
  sensoryValues,
  taxonomyVersion,
  taxonomySha256,
  currentTaxonomy,
  includeUnrated = false,
  compact = false
}: TasteSensoryGridProps) {
  const exactCurrent = matchesTaxonomy(
    { taxonomyVersion, taxonomySha256 },
    currentTaxonomy
  );

  const releaseQuery = useQuery({
    queryKey: ["taste-taxonomy-release", taxonomyVersion, taxonomySha256],
    queryFn: ({ signal }) =>
      tasteSurveyApi.taxonomyRelease(taxonomyVersion, taxonomySha256, signal),
    enabled: !exactCurrent && Boolean(taxonomyVersion && taxonomySha256),
    retry: false,
    staleTime: Infinity
  });

  const resolvedTaxonomy = exactCurrent ? currentTaxonomy : releaseQuery.data;

  if (!resolvedTaxonomy && releaseQuery.isPending) {
    return (
      <p className="text-xs text-[#697684]" role="status">
        Đang tải nhãn đặc tính cảm quan...
      </p>
    );
  }

  if (!resolvedTaxonomy && releaseQuery.isError) {
    return (
      <p className="text-xs text-amber-700" role="alert">
        Không tải được bộ nhãn cảm quan tương ứng của hồ sơ này.
      </p>
    );
  }

  const rows = buildSensoryDisplayRows(sensoryValues, resolvedTaxonomy, {
    includeUnrated
  });

  if (rows.length === 0) {
    return (
      <p className="text-xs italic text-[#697684]">
        Chưa có đặc tính cảm quan nào được đánh giá.
      </p>
    );
  }

  return (
    <dl
      className={
        compact
          ? "grid grid-cols-1 gap-2 sm:grid-cols-2 lg:grid-cols-3"
          : "grid grid-cols-1 gap-2.5 sm:grid-cols-2 lg:grid-cols-3"
      }
    >
      {rows.map((row) => (
        <div
          key={row.code}
          className={
            compact
              ? "rounded-lg border border-[#e8eef0] bg-[#f8fbf8] px-3 py-2"
              : "rounded-xl border border-[#e8eef0] bg-[#f8fbf8] px-3.5 py-2.5"
          }
        >
          <dt className="text-[11px] font-bold text-[#536078]">{row.label}</dt>
          <dd
            className={`mt-0.5 text-xs font-semibold leading-snug ${
              row.kind === "unrated" || row.kind === "not_applicable"
                ? "italic text-[#697684]"
                : row.kind === "none"
                  ? "text-[#475569]"
                  : "text-[#172317]"
            }`}
          >
            {row.displayValue}
          </dd>
        </div>
      ))}
    </dl>
  );
}
