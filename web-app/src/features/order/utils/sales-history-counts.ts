import type { SalesHistoryPageResponse, SalesHistorySummary } from "../types/sales-history.types";

// Counts are server facets. An older server can only supply the known unfiltered summary badges.
export function getSalesHistoryCounts<T>(page: SalesHistoryPageResponse<T>, summary?: SalesHistorySummary | null) {
  const statusCounts = page.statusCounts ?? (summary ? {
    ALL: summary.totalOrders, COMPLETED: summary.completedOrders,
    PENDING_PAYMENT: summary.pendingPaymentOrders,
  } : {});
  return { statusCounts, paymentCounts: page.paymentCounts ?? {} };
}
