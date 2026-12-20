import xlsx from "xlsx-js-style";
import type {
  BulkReplenishmentPolicyItem,
  ReplenishmentPolicyMatrixRow as Matrix,
  ReplenishmentPolicyCell,
} from "../types/replenishment-policy.types";
import { replenishmentPolicyApi } from "../services/replenishmentPolicy.api";

export type Kind = "PRODUCT_VARIANT" | "INGREDIENT";
export type Draft = { line: number; code: string; values: string[] };
export function columns(kind: Kind) {
  return [
    "Kho · Tối thiểu",
    "Kho · Tối đa",
    ...(kind === "PRODUCT_VARIANT"
      ? ["Kho · SL lô SX", "Kho · Trạng thái", "Kệ · Tối thiểu", "Kệ · Tối đa", "Kệ · Trạng thái"]
      : ["Kho · Trạng thái"]),
  ];
}
function headers(kind: Kind) {
  return [
    kind === "INGREDIENT" ? "Mã nguyên liệu" : "SKU",
    "Tên",
    ...columns(kind),
  ];
}
export async function matrix(kind: Kind) {
  const rows: Matrix[] = [];
  for (let page = 0; ; page++) {
    const data = await replenishmentPolicyApi.matrix({
      itemType: kind,
      page,
      size: 500,
      sort: "id,asc",
    });
    rows.push(...data.content);
    if (data.last || !data.content.length || page + 1 >= data.totalPages) return rows;
  }
}
export async function template(kind: Kind) {
  const items = await matrix(kind);
  const policyValues = (cell: ReplenishmentPolicyCell | null, batch: boolean) => [
    cell?.minimumStock ?? "",
    cell?.maximumStock ?? "",
    ...(batch ? [cell?.productionBatchQuantity ?? ""] : []),
    cell ? (cell.enabled ? "Bật" : "Tắt") : "",
  ];
  const labels = headers(kind);
  const sheet = xlsx.utils.aoa_to_sheet([
    labels,
    ...items.map((x) => [
      x.itemCode,
      x.itemName,
      ...policyValues(x.warehousePolicy, kind === "PRODUCT_VARIANT"),
      ...(kind === "PRODUCT_VARIANT" ? policyValues(x.shelfPolicy, false) : []),
    ]),
  ]);
  sheet["!cols"] = labels.map((label, index) => ({
    wch: index === 1 ? 42 : Math.max(22, label.length + 4),
  }));
  labels.forEach((_, i) => {
    sheet[xlsx.utils.encode_cell({ r: 0, c: i })].s = {
      font: { bold: true, color: { rgb: "FFFFFF" } },
      fill: { fgColor: { rgb: i >= 2 ? "15803D" : "334155" } },
    };
  });
  const book = xlsx.utils.book_new();
  xlsx.utils.book_append_sheet(book, sheet, "Ngưỡng tồn kho");
  xlsx.writeFile(
    book,
    kind === "INGREDIENT" ? "nguong-ton-nguyen-lieu.xlsx" : "nguong-ton-mat-hang.xlsx",
  );
}
export async function parse(file: File, kind: Kind) {
  if (!/\.xlsx$/i.test(file.name) || file.size > 5 * 1024 * 1024)
    throw Error("Chọn file .xlsx tối đa 5 MB.");
  const book = xlsx.read(await file.arrayBuffer(), { type: "array", sheets: 0 });
  const sheet = book.Sheets[book.SheetNames[0]];
  if (!sheet?.["!ref"]) throw Error("File trống.");
  const read = (r: number, c: number) => {
    const cell = sheet[xlsx.utils.encode_cell({ r, c })];
    if (cell?.f || cell?.t === "e")
      throw Error("Dòng " + (r + 1) + " có công thức hoặc lỗi Excel. Hãy nhập giá trị trực tiếp.");
    return String(cell?.v ?? "").trim();
  };
  const count = columns(kind).length;
  if (headers(kind).some((h, c) => read(0, c) !== h))
    throw Error("Sai mẫu Excel. Hãy tải mẫu đúng loại và giữ nguyên tiêu đề.");
  const end = xlsx.utils.decode_range(sheet["!ref"]).e.r;
  if (end > 50000) throw Error("File vượt quá 50.000 dòng. Hãy tách file.");
  const rows: Draft[] = [];
  for (let r = 1; r <= end; r++) {
    const values = Array.from({ length: count }, (_, i) => read(r, i + 2));
    if (values.some(Boolean)) rows.push({ line: r + 1, code: read(r, 0), values });
  }
  if (!rows.length) throw Error("Chưa có giá trị mới trong các cột màu xanh.");
  return rows;
}

const key = (code: string) => code?.trim().toUpperCase();
export function review(rows: Draft[], items: Matrix[], kind: Kind) {
  const byCode = new Map<string, Matrix | null>();
  for (const item of items) {
    const code = key(item.itemCode);
    byCode.set(code, byCode.has(code) ? null : item);
  }
  const counts = new Map<string, number>();
  for (const row of rows) counts.set(key(row.code), (counts.get(key(row.code)) ?? 0) + 1);
  return rows.map((row) => {
    const changes: BulkReplenishmentPolicyItem[] = [];
    const code = key(row.code);
    const item = byCode.get(code);
    try {
      if (!code || item === undefined) throw Error("Mã không tồn tại hoặc đã ngừng hoạt động.");
      if (!item || counts.get(code)! > 1) throw Error("Trùng mã.");
      function cell(
        offset: number,
        locationType: "WAREHOUSE" | "SHELF",
        old: ReplenishmentPolicyCell | null,
      ) {
        const batch = kind === "PRODUCT_VARIANT" && locationType === "WAREHOUSE";
        const part = row.values.slice(offset, offset + (batch ? 4 : 3)).map((v) => v.trim());
        if (!part.some(Boolean)) return;
        const label = locationType === "WAREHOUSE" ? "Kho" : "Kệ";
        const number = (text: string, previous: number | null) => {
          if (!text) return previous;
          if (!/^\d{1,13}([.,]\d{1,2})?$/.test(text))
            throw Error(label + " cần số không âm, tối đa 2 chữ số thập phân.");
          return Number(text.replace(",", "."));
        };
        const min = number(part[0], old?.minimumStock ?? null);
        const max = number(part[1], old?.maximumStock ?? null);
        const lot = batch ? number(part[2], old?.productionBatchQuantity ?? null) : null;
        if (min === null) throw Error(label + " cần tồn tối thiểu.");
        if (max !== null && max <= min) throw Error(label + " cần tồn tối đa lớn hơn tối thiểu.");
        if (lot !== null && lot <= 0) throw Error("SL lô sản xuất phải lớn hơn 0.");
        const status = part[part.length - 1].normalize("NFC").toLowerCase();
        const enabled = !status
          ? (old?.enabled ?? true)
          : ["bật", "1", "true", "đang hoạt động", "active"].includes(status)
            ? true
            : ["tắt", "0", "false", "ngừng hoạt động", "inactive"].includes(status)
              ? false
              : null;
        if (enabled === null) throw Error(label + " chỉ nhận trạng thái Bật hoặc Tắt.");
        if (
          old &&
          min === old.minimumStock &&
          max === old.maximumStock &&
          lot === old.productionBatchQuantity &&
          enabled === old.enabled
        )
          return;
        changes.push({
          inventoryItemId: item!.inventoryItemId,
          locationType,
          minimumStock: min,
          maximumStock: max,
          productionBatchQuantity: lot,
          enabled,
        });
      }
      cell(0, "WAREHOUSE", item.warehousePolicy);
      if (kind === "PRODUCT_VARIANT") cell(4, "SHELF", item.shelfPolicy);
      return { row, item, changes, error: "" };
    } catch (e) {
      return {
        row,
        item,
        changes: [],
        error: e instanceof Error ? e.message : "Dữ liệu không hợp lệ",
      };
    }
  });
}

export function selectImportRows(rows: Draft[], items: Matrix[], kind: Kind) {
  const pending = review(rows, items, kind).filter((x) => x.error || x.changes.length);
  if (pending.length > 500) throw Error("Chỉ nhập tối đa 500 dòng thay đổi mỗi lần.");
  if (!pending.length) throw Error("Không có thay đổi so với ngưỡng tồn hiện tại.");
  return pending.map((x) => x.row);
}
