import { describe, expect, it } from "vitest";
import { getSalesHistoryCounts } from "./sales-history-counts";

describe("sales history server facet counts", () => {
  it("keeps whole-day counts on every page and under intersecting filters", () => {
    for (const number of [0, 1, 2]) {
      const page = { number, content: [], totalElements: 1, totalPages: 1, size: 10,
        statusCounts: { ALL: 6, COMPLETED: 1, PENDING_PAYMENT: 5, CANCELLED: 0 },
        paymentCounts: { ALL: 13, CASH: 12, BANK_TRANSFER: 1 } };
      expect(getSalesHistoryCounts(page)).toEqual({
        statusCounts: page.statusCounts, paymentCounts: page.paymentCounts });
      expect(getSalesHistoryCounts(page).paymentCounts.ALL).toBe(13);
    }
  });
  it("does not substitute page length or zero for missing older-server counts", () => {
    const counts = getSalesHistoryCounts({ content: [{ status: "CANCELLED" }], number: 0,
      totalElements: 35, totalPages: 4, size: 10 });
    expect(counts.statusCounts.CANCELLED).toBeUndefined();
    expect(counts.paymentCounts.ALL).toBeUndefined();
  });
  it("uses only known global summary counts on an older server", () => {
    const counts = getSalesHistoryCounts({ content: [], number: 0, size: 10, totalElements: 0, totalPages: 0 },
      { totalOrders: 23, completedOrders: 13, pendingPaymentOrders: 5, todayRevenue: 1300,
        averageOrderValue: 100, pendingAmount: 500 });
    expect(counts.statusCounts.ALL).toBe(23);
    expect(counts.statusCounts.CANCELLED).toBeUndefined();
    expect(counts.paymentCounts.ALL).toBeUndefined();
  });
});
