import { Sparkles } from "lucide-react";
import { Button } from "@/components/ui/Button";
import { formatCurrency } from "../../sales/services/money";
import { bundleLimits } from "../../sales/services/posCustomBundle.api";
import { formatKgPriceMeta } from "../../sales/components/custom-bundle/flexibleWeight";
import { AI_COMBINATION_LIMITS } from "../services/ingredientRecommendation.api";
import type {
  IngredientAvailability,
  IngredientRecommendations,
  IngredientRecommendationStatus,
  RecommendedIngredient,
  RequestedCombinationSize,
} from "../types/ingredientRecommendation.types";

interface IngredientRecommendationPanelProps {
  data: IngredientRecommendations | null;
  loading: boolean;
  error: string;
  selectedIngredientIds: string[];
  onRefresh?(): void;
  onAdd?(item: RecommendedIngredient): void;
  onAddAll(items: IngredientAvailability[]): void;
  requestedCombinationSize?: RequestedCombinationSize;
  onSizeChange?(size: RequestedCombinationSize): void;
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
  onAddAll,
  requestedCombinationSize = 2,
  onSizeChange,
}: IngredientRecommendationPanelProps) {
  const selectedSet = new Set(selectedIngredientIds);
  const sizeReached = Boolean(onSizeChange) && selectedSet.size >= requestedCombinationSize;
  const combinations = sizeReached ? [] : (data?.combinations ?? []).slice(0, 5);
  const atLimit = selectedSet.size >= bundleLimits.maxIngredients;
  const aiMaxNotice = `AI đã đạt giới hạn gợi ý tổ hợp. Bạn vẫn có thể thêm nguyên liệu thủ công, tối đa ${bundleLimits.maxIngredients} nguyên liệu cho gói trà.`;
  let notice = data ? statusNotice(data.status, data.validOrderCount) : null;
  if (combinations.length > 0) {
    notice = null;
  } else if (data?.combinationUnavailableReason === "SELECTION_UNAVAILABLE") {
    notice = "Có nguyên liệu đã chọn hết hàng hoặc không còn bán lẻ. Bỏ nguyên liệu đó để cập nhật gợi ý.";
  } else if (data?.combinationUnavailableReason === "SIZE_LIMIT_REACHED") {
    notice = aiMaxNotice;
  } else if (data?.combinationUnavailableReason === "SINGLE_INGREDIENT_FALLBACK") {
    notice = `Hiện chỉ còn 1 nguyên liệu phù hợp khả dụng nên chưa tạo được tổ hợp ${AI_COMBINATION_LIMITS.minSize}–${AI_COMBINATION_LIMITS.maxSize} nguyên liệu. Bạn vẫn có thể tìm và thêm nguyên liệu thủ công ở tab "Thêm nguyên liệu".`;
  } else if (data?.combinationUnavailableReason === "REQUESTED_SIZE_NOT_EXPANDABLE") {
    notice = "Hãy chọn số nguyên liệu lớn hơn số đang có trong gói trà để AI gợi ý thêm.";
  } else if (data?.combinationUnavailableReason === "NO_COMBINATION_FOR_REQUESTED_SIZE" ||
      (data && !combinations.length && !notice && onSizeChange)) {
    notice = `Chưa tìm được tổ hợp ${requestedCombinationSize ?? data?.requestedCombinationSize} nguyên liệu phù hợp. Bạn có thể chọn số lượng khác hoặc thêm nguyên liệu thủ công.`;
  } else if (data && !combinations.length && !notice) {
    notice = "Chưa có tổ hợp phù hợp. Bạn có thể tìm và thêm nguyên liệu thủ công ở tab \"Thêm nguyên liệu\".";
  }
  if (selectedSet.size >= AI_COMBINATION_LIMITS.maxSize) notice = aiMaxNotice;
  if (sizeReached) {
    notice = selectedSet.size === requestedCombinationSize
      ? `Gói đã đủ ${requestedCombinationSize} nguyên liệu. Chọn số lớn hơn nếu muốn AI gợi ý thêm.`
      : `Gói đang có ${selectedSet.size} nguyên liệu. Hãy xóa ${selectedSet.size - requestedCombinationSize} nguyên liệu để chọn tổ hợp ${requestedCombinationSize}.`;
  }

  return (
    <div className="grid min-w-0 gap-2.5 rounded-xl border border-emerald-200 bg-emerald-50/30 p-3">
      <div className="flex flex-wrap items-center justify-between gap-2 border-b border-emerald-100 pb-2">
        <div className="flex flex-wrap items-center gap-2">
          <Sparkles className="h-4 w-4 shrink-0 text-emerald-700" aria-hidden="true" />
          <span className="text-xs font-black uppercase tracking-wide text-slate-900">
            Gợi ý nguyên liệu cá nhân hóa
          </span>
          {loading && !sizeReached ? <span role="status" className="text-xs text-emerald-700">Đang cập nhật…</span> : null}
        </div>
      </div>

      {onSizeChange ? (
        <fieldset className="grid min-w-0 gap-2">
          <legend className="mb-2 text-xs font-bold text-slate-800">Số nguyên liệu trong tổ hợp:</legend>
          <div
            role="radiogroup"
            aria-label="Số nguyên liệu trong tổ hợp"
            className="flex flex-wrap gap-1.5"
            onKeyDown={(event) => {
              if (!["ArrowLeft", "ArrowRight", "ArrowUp", "ArrowDown", "Home", "End"].includes(event.key)) return;
              const controls = Array.from(event.currentTarget.querySelectorAll<HTMLButtonElement>("button:not(:disabled)"));
              const index = controls.indexOf(event.target as HTMLButtonElement);
              if (index < 0 || !controls.length) return;
              event.preventDefault();
              const next = event.key === "Home" ? 0 : event.key === "End" ? controls.length - 1 :
                (index + (["ArrowLeft", "ArrowUp"].includes(event.key) ? -1 : 1) + controls.length) % controls.length;
              controls[next].focus();
              controls[next].click();
            }}
          >
            {([2, 3, 4, 5] as const).map((size) => (
              <Button
                key={size}
                role="radio"
                aria-checked={requestedCombinationSize === size}
                aria-label={`${size} nguyên liệu`}
                tabIndex={requestedCombinationSize === size ? 0 : -1}
                variant={requestedCombinationSize === size ? "primary" : "secondary"}
                size="sm"
                onClick={() => onSizeChange(size)}
              >
                {size}
              </Button>
            ))}
          </div>
          {selectedSet.size > 0 && !sizeReached ? (
            <p className="text-xs text-slate-600">Gói đang có {selectedSet.size} nguyên liệu. AI gợi ý thêm {requestedCombinationSize - selectedSet.size} nguyên liệu để hoàn thành tổ hợp.</p>
          ) : null}
        </fieldset>
      ) : null}

      {error && !sizeReached ? (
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

      {(!error || sizeReached) && notice ? (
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

      {atLimit ? (
        <p className="text-xs font-semibold text-amber-700">
          Đã đạt giới hạn tối đa {bundleLimits.maxIngredients} nguyên liệu trong gói trà.
        </p>
      ) : null}
    </div>
  );
}
