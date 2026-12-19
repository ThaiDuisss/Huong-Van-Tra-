import type { StocktakeLine } from "../types/stocktake.types";
import { formatVietnamNumber } from "./inventory-format";

export function formatVarianceByUnit(
  lines: Pick<StocktakeLine, "unit" | "varianceQuantity">[],
  direction: "shortage" | "surplus",
): string {
  const totals = new Map<string, number>();
  for (const line of lines) {
    const variance = line.varianceQuantity ?? 0;
    const quantity = direction === "shortage" ? Math.max(-variance, 0) : Math.max(variance, 0);
    if (quantity) totals.set(line.unit, (totals.get(line.unit) ?? 0) + quantity);
  }
  if (!totals.size) return "0";
  return [...totals].map(([unit, quantity]) => `${formatVietnamNumber(quantity)} ${unit}`).join(" · ");
}
