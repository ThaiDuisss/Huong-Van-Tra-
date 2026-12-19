import * as XLSX from "xlsx";

export function exportInventoryReport(filename: string, summary: Array<[string, string | number]>, headers: string[], rows: Array<Array<string | number>>) {
  const workbook = XLSX.utils.book_new();
  const sheet = XLSX.utils.aoa_to_sheet([["Tổng hợp"], ...summary, [], headers, ...rows]);
  XLSX.utils.book_append_sheet(workbook, sheet, "Báo cáo");
  XLSX.writeFile(workbook, filename);
}

export function reportFilename(slug: string) {
  const date = new Date().toLocaleDateString("en-CA", { timeZone: "Asia/Ho_Chi_Minh" }).replaceAll("-", "");
  return `bao-cao-${slug}-${date}.xlsx`;
}
