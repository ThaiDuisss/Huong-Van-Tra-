import { Check, Plus, Sparkles } from "lucide-react";
import { Button } from "@/components/ui/Button";
import { formatCurrency } from "../../sales/services/money";
import { bundleLimits } from "../../sales/services/posCustomBundle.api";
import { formatKgPriceMeta } from "../../sales/components/custom-bundle/flexibleWeight";
import type {
  IngredientAvailability,
  IngredientRecommendations,
  IngredientRecommendationStatus,
  RecommendedIngredient,
} from "../types/ingredientRecommendation.types";

interface IngredientRecommendationPanelProps {
  data: IngredientRecommendations | null;
  loading: boolean;
  error: string;
  selectedIngredientIds: string[];
  onRefresh?(): void;
  onAdd(item: RecommendedIngredient): void;
  onAddAll(items: IngredientAvailability[]): void;
}

function statusNotice(status: IngredientRecommendationStatus, validOrderCount: number): string | null {
  switch (status) {
    case "INSUFFICIENT_VALID_ORDERS":
      return `Khách hàng hiện có ${validOrderCount}/5 đơn hợp lệ để bật AI gợi ý nguyên liệu cá nhân hóa.`;
    case "NO_INGREDIENT_EVIDENCE":
      return "Chưa đủ dữ liệu thành phần nguyên liệu từ lịch sử mua của khách.";
    case "NO_AVAILABLE_INGREDIENTS":
      return "Các nguyên liệu phù hợp hiện tạm hết hàng tại kho.";
    case "UPSTREAM_UNAVAILABLE":
      return "Chưa lấy được dữ liệu danh mục hoặc tồn kho nguyên liệu. Vui lòng thử lại sau.";
    case "FALLBACK_SIMILAR_RETAIL":
    case "OK":
      return null;
  }
}

function IngredientPriceAndStock({ item }: { item: IngredientAvailability }) {
  const price = formatKgPriceMeta(item.retailPricePerUnit, item.unitSymbol);
  const stock = item.availableQuantity.toLocaleString("vi-VN", { maximumFractionDigits: 3 });
  return (
    <div className="flex flex-wrap gap-x-2 text-xs font-semibold">
      <span className="font-bold text-emerald-700">
        {formatCurrency(price.price)} / {price.unitLabel}
      </span>
      <span className="text-slate-600">Tồn: {stock} {item.unitSymbol}</span>
    </div>
  );
}

export function IngredientRecommendationPanel({
  data,
  loading,
  error,
  selectedIngredientIds,
  onRefresh,
  onAdd,
  onAddAll,
}: IngredientRecommendationPanelProps) {
  const selectedSet = new Set(selectedIngredientIds);
  const combinations = data?.combinations ?? [];
  const legacyResponse = !data?.combinationModelVersion;
  const showIndividual = combinations.length === 0 &&
    (legacyResponse || data?.combinationUnavailableReason === "SINGLE_INGREDIENT_FALLBACK");
  const visibleItems = showIndividual ? (data?.items ?? []).slice(0, 5) : [];
  const unselectedItems = visibleItems.filter((item) => !selectedSet.has(item.ingredientId));
  const atLimit = selectedSet.size >= bundleLimits.maxIngredients;
  const canAddAll = legacyResponse && !loading && !error &&
    unselectedItems.length > 0 &&
    selectedSet.size + unselectedItems.length <= bundleLimits.maxIngredients;
  let notice = data ? statusNotice(data.status, data.validOrderCount) : null;
  if (combinations.length > 0) {
    notice = null;
  } else if (data?.combinationUnavailableReason === "SELECTION_UNAVAILABLE") {
    notice = "Có nguyên liệu đã chọn hết hàng hoặc không còn bán lẻ. Bỏ nguyên liệu đó để cập nhật gợi ý.";
  } else if (data?.combinationUnavailableReason === "SIZE_LIMIT_REACHED") {
    notice = "Gói trà đã đạt số nguyên liệu tối đa cho gợi ý tổ hợp.";
  } else if (data && !legacyResponse && !visibleItems.length && !notice) {
    notice = "Chưa có tổ hợp phù hợp để bổ sung vào gói trà.";
  }

  return (
    <div className="grid min-w-0 gap-2.5 rounded-xl border border-emerald-200 bg-emerald-50/30 p-3">
      <div className="flex flex-wrap items-center justify-between gap-2 border-b border-emerald-100 pb-2">
        <div className="flex flex-wrap items-center gap-2">
          <div className="flex items-center gap-1.5">
            <Sparkles className="h-4 w-4 shrink-0 text-emerald-700" aria-hidden="true" />
            <span className="text-xs font-black uppercase tracking-wide text-slate-900">
              AI gợi ý nguyên liệu
            </span>
          </div>
          {loading ? (
            <span
              role="status"
              className="rounded-full border border-emerald-200 bg-white px-2 py-0.5 text-[11px] font-semibold text-emerald-700"
            >
              Đang cập nhật…
            </span>
          ) : null}
        </div>
        <div className="flex items-center gap-1.5">
          {canAddAll ? (
            <Button
              size="xs"
              variant="secondary"
              onClick={() => onAddAll(unselectedItems)}
            >
              <Plus className="mr-1 h-3.5 w-3.5" aria-hidden="true" />
              Thêm tất cả ({unselectedItems.length})
            </Button>
          ) : null}
        </div>
      </div>

      {error ? (
        <div
          role="alert"
          className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-xs font-semibold text-red-700"
        >
          <span>{error}</span>
          {onRefresh ? (
            <Button size="xs" variant="secondary" onClick={onRefresh}>
              Thử lại
            </Button>
          ) : null}
        </div>
      ) : null}

      {!error && notice ? (
        <p
          role="status"
          className={`rounded-lg border px-3 py-2 text-xs font-semibold ${
            data?.status === "UPSTREAM_UNAVAILABLE"
              ? "border-amber-200 bg-amber-50 text-amber-800"
              : "border-emerald-200 bg-white text-slate-600"
          }`}
        >
          {notice}
        </p>
      ) : null}

      {!error && combinations.length > 0 ? (
        <div className="grid gap-2">
          {combinations.map((combination) => {
            const missing = combination.ingredientIds.filter((id) => !selectedSet.has(id));
            const addsToCurrentSelection = missing.length > 0 &&
              selectedSet.size + missing.length === combination.size;
            return (
              <article
                key={combination.combinationId}
                className="grid min-w-0 gap-2 rounded-xl border border-slate-200 bg-white px-3 py-2.5"
              >
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <h3 className="text-sm font-bold text-slate-900">
                    Tổ hợp {combination.rank} · {combination.size} nguyên liệu
                  </h3>
                  <Button
                    size="sm"
                    variant="primary"
                    disabled={loading || !addsToCurrentSelection || combination.size > bundleLimits.maxIngredients}
                    onClick={() => onAddAll(combination.ingredients)}
                  >
                    Chọn tổ hợp
                  </Button>
                </div>
                <ul className="grid gap-1 border-y border-slate-100 py-1.5">
                  {combination.ingredients.map((item) => (
                    <li key={item.ingredientId} className="grid gap-0.5">
                      <span className="break-words text-xs font-bold text-slate-900">
                        {item.ingredientName}
                        {selectedSet.has(item.ingredientId) ? (
                          <span className="ml-2 font-medium text-emerald-700">Đã chọn</span>
                        ) : null}
                      </span>
                      <IngredientPriceAndStock item={item} />
                    </li>
                  ))}
                </ul>
                <p className="text-xs leading-snug text-slate-600">{combination.reason}</p>
              </article>
            );
          })}
        </div>
      ) : null}

      {!error && visibleItems.length > 0 ? (
        <div className="grid grid-cols-1 gap-2">
          {visibleItems.map((item, idx) => {
            const isSelected = selectedSet.has(item.ingredientId);
            const addDisabled = !isSelected && atLimit;
            return (
              <article
                key={item.ingredientId}
                className={`flex min-w-0 items-center justify-between gap-3 rounded-xl border bg-white px-3 py-2.5 transition ${
                  isSelected
                    ? "border-emerald-400 bg-emerald-50/40"
                    : "border-slate-200 hover:border-emerald-300"
                }`}
              >
                <div className="min-w-0 flex-1 grid gap-1">
                  <div className="flex flex-wrap items-center gap-1.5">
                    <span className="inline-flex h-5 min-w-5 shrink-0 items-center justify-center rounded bg-emerald-100 px-1.5 text-[11px] font-black text-emerald-800">
                      #{idx + 1}
                    </span>
                    <span className="text-sm font-bold leading-tight text-slate-900 break-words">
                      {item.ingredientName}
                    </span>
                    <span className="shrink-0 rounded bg-slate-100 px-1.5 py-0.5 text-[11px] font-bold text-slate-600">
                      {item.unitSymbol}
                    </span>
                    {isSelected ? (
                      <span className="inline-flex shrink-0 items-center gap-0.5 rounded-full bg-emerald-100 px-2 py-0.5 text-[11px] font-bold text-emerald-800">
                        <Check className="h-3 w-3" aria-hidden="true" />
                        Đã chọn
                      </span>
                    ) : null}
                  </div>
                  <p className="text-xs leading-snug text-slate-600">{item.reason}</p>
                  <IngredientPriceAndStock item={item} />
                </div>

                <Button
                  size="sm"
                  variant={isSelected ? "secondary" : "primary"}
                  disabled={loading || addDisabled}
                  onClick={() => onAdd(item)}
                  className="shrink-0 whitespace-nowrap"
                >
                  <Plus className="mr-1 h-3.5 w-3.5" aria-hidden="true" />
                  {isSelected ? "Thêm nữa" : "Thêm"}
                </Button>
              </article>
            );
          })}
        </div>
      ) : null}

      {atLimit ? (
        <p className="text-xs font-semibold text-amber-700">
          Đã đạt giới hạn tối đa {bundleLimits.maxIngredients} nguyên liệu trong gói trà.
        </p>
      ) : null}
    </div>
  );
}
