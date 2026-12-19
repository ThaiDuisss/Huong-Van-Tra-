import { describe, expect, it, vi } from "vitest";
import xlsx from "xlsx-js-style";
import { columns, parse, review, type Draft } from "./policyImport";
import type { ReplenishmentPolicyMatrixRow } from "../types/replenishment-policy.types";
vi.mock("../services/replenishmentPolicy.api", () => ({ replenishmentPolicyApi: {} }));
const item: ReplenishmentPolicyMatrixRow = {
  inventoryItemId: "1",
  itemCode: "A",
  itemName: "Trà",
  itemType: "PRODUCT_VARIANT",
  warehousePolicy: {
    id: "p",
    minimumStock: 5,
    maximumStock: 10,
    productionBatchQuantity: 3,
    enabled: false,
  },
  shelfPolicy: null,
};
const draft = (...values: string[]): Draft => ({ line: 2, code: "a", values });
describe("Nhập ngưỡng tồn kho", () => {
  it("giữ nguyên các ô trống và trạng thái tắt", () => {
    const [row] = review([draft("0", "", "", "", "", "", "")], [item], "PRODUCT_VARIANT");
    expect(row.changes).toEqual([
      {
        inventoryItemId: "1",
        locationType: "WAREHOUSE",
        minimumStock: 0,
        maximumStock: 10,
        productionBatchQuantity: 3,
        enabled: false,
      },
    ]);
  });
  it("đọc đúng tệp Excel và chỉ cập nhật kệ", async () => {
    const book = xlsx.utils.book_new();
    xlsx.utils.book_append_sheet(
      book,
      xlsx.utils.aoa_to_sheet([
        ["SKU", "Tên", ...columns("PRODUCT_VARIANT")],
        ["B", "B"],
        ["A", "Trà", "", "", "", "", "1,5", 6, "Bật"],
      ]),
      "Kho",
    );
    const file = new File([xlsx.write(book, { type: "array", bookType: "xlsx" })], "kho.xlsx");
    const rows = await parse(file, "PRODUCT_VARIANT");
    expect(rows).toHaveLength(1);
    expect(rows[0].line).toBe(3);
    expect(review(rows, [item], "PRODUCT_VARIANT")[0].changes).toMatchObject([
      { locationType: "SHELF", minimumStock: 1.5, maximumStock: 6, enabled: true },
    ]);
    await expect(parse(file, "INGREDIENT")).rejects.toThrow("Sai mẫu");
  });
  it("nguyên liệu chỉ áp dụng kho", () => {
    const [row] = review(
      [draft("2", "4", "Tắt")],
      [{ ...item, itemType: "INGREDIENT", warehousePolicy: null }],
      "INGREDIENT",
    );
    expect(row.changes).toMatchObject([
      { locationType: "WAREHOUSE", enabled: false, productionBatchQuantity: null },
    ]);
  });
  it("chặn sai ngưỡng, số lô, trạng thái và mã trùng", () => {
    for (const values of [
      ["10", "9"],
      ["-1"],
      ["", "", "0"],
      ["", "", "", "sai"],
      ["", "", "", "", "", "9"],
    ]) {
      expect(review([draft(...values)], [item], "PRODUCT_VARIANT")[0].error).toBeTruthy();
    }
    expect(review([draft("3"), draft("5")], [item], "PRODUCT_VARIANT").every((r) => r.error)).toBe(
      true,
    );
  });
});
