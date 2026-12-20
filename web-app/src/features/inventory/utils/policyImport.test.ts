import { describe, expect, it, vi } from "vitest";
import xlsx from "xlsx-js-style";
import { columns, parse, review, selectImportRows, template, type Draft } from "./policyImport";
import { replenishmentPolicyApi } from "../services/replenishmentPolicy.api";
import type { ReplenishmentPolicyMatrixRow } from "../types/replenishment-policy.types";
vi.mock("../services/replenishmentPolicy.api", () => ({
  replenishmentPolicyApi: { matrix: vi.fn() },
}));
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
  it.each(["PRODUCT_VARIANT", "INGREDIENT"] as const)("điền sẵn mẫu %s", async (kind) => {
    const product = kind === "PRODUCT_VARIANT";
    const configured = {
      ...item,
      itemType: kind,
      warehousePolicy: product
        ? item.warehousePolicy
        : {
            id: "w",
            minimumStock: 0,
            maximumStock: null,
            productionBatchQuantity: null,
            enabled: false,
          },
      shelfPolicy: product
        ? {
            id: "s",
            minimumStock: 2,
            maximumStock: 8,
            productionBatchQuantity: null,
            enabled: true,
          }
        : null,
    };
    vi.mocked(replenishmentPolicyApi.matrix).mockResolvedValueOnce({
      content: [
        configured,
        { ...configured, itemCode: "B", warehousePolicy: null, shelfPolicy: null },
      ],
      page: 0,
      size: 500,
      totalElements: 2,
      totalPages: 1,
      first: true,
      last: true,
    });
    const write = vi.spyOn(xlsx, "writeFile").mockImplementation(() => {});
    try {
      await template(kind);
      const book = write.mock.calls[0][0];
      const sheet = book.Sheets[book.SheetNames[0]];
      expect(xlsx.utils.sheet_to_json(sheet, { header: 1, defval: "" })).toEqual([
        [product ? "SKU" : "Mã nguyên liệu", "Tên", ...columns(kind)],
        ["A", "Trà", ...(product ? [5, 10, 3, "Tắt", 2, 8, "Bật"] : [0, "", "Tắt"])],
        ["B", "Trà", ...columns(kind).map(() => "")],
      ]);
      const file = new File([xlsx.write(book, { type: "array", bookType: "xlsx" })], "kho.xlsx");
      const rows = await parse(file, kind);
      expect(review(rows, [configured], kind)).toMatchObject([{ changes: [], error: "" }]);
    } finally {
      write.mockRestore();
    }
  });
  it("chỉ tính giới hạn sau khi bỏ dòng giữ nguyên", () => {
    const items = Array.from({ length: 501 }, (_, i) => ({ ...item, itemCode: String(i) }));
    const rows = items.map((x) => ({ ...draft("5", "10", "3", "Tắt"), code: x.itemCode }));
    rows[500].values[0] = "6";
    expect(selectImportRows(rows, items, "PRODUCT_VARIANT")).toEqual([rows[500]]);
    expect(() => selectImportRows(rows, [], "PRODUCT_VARIANT")).toThrow("500");
  });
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
