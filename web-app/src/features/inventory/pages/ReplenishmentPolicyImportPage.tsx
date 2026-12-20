import { StockQuantityInput } from "../components/StockQuantityInput";
import { useState } from "react";
import { Link, useNavigate, useSearchParams } from "react-router-dom";
import { Download, Trash2 } from "lucide-react";
import { TablePagination } from "../../../components/shared/list/TablePagination";
import { Button, IconButton } from "../../../components/ui/Button";
import {
  Table,
  TableRow,
  TableHead,
  TableHeaderCell,
  TableCell,
} from "../../../components/ui/Table";
import { toast } from "../../../components/ui/Toast";
import { routePaths } from "../../../routes/path";
import { ExcelUploadFields } from "../../product/components/ExcelUploadFields";
import { replenishmentPolicyApi } from "../services/replenishmentPolicy.api";
import type { ReplenishmentPolicyMatrixRow } from "../types/replenishment-policy.types";
import { columns, matrix, parse, review, selectImportRows, template, type Draft } from "../utils/policyImport";

export function ReplenishmentPolicyImportPage() {
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const kind = params.get("type") === "INGREDIENT" ? "INGREDIENT" : "PRODUCT_VARIANT";
  const back = routePaths.inventoryReplenishmentPolicies + "?type=" + kind;
  const [file, setFile] = useState<File | null>(null);
  const [rows, setRows] = useState<Draft[] | null>(null);
  const [items, setItems] = useState<ReplenishmentPolicyMatrixRow[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [page, setPage] = useState(0);
  const preview = review(rows ?? [], items, kind);
  const invalid = preview.filter((x) => x.error).length;
  const updates = preview.flatMap((x) => x.changes);
  const pages = Math.ceil(preview.length / 20);
  const current = Math.min(page, Math.max(0, pages - 1));
  const fields = columns(kind);
  async function run(action: () => Promise<void>) {
    if (busy) return;
    setError("");
    setBusy(true);
    try {
      await action();
    } catch (e) {
      setError(e instanceof Error ? e.message : "Không thể xử lý file Excel.");
    } finally {
      setBusy(false);
    }
  }
  async function analyze() {
    if (!file) return;
    const data = await parse(file, kind);
    const latest = await matrix(kind);
    setRows(selectImportRows(data, latest, kind));
    setItems(latest);
    setPage(0);
  }
  async function save() {
    if (!rows || invalid || !updates.length) return;
    const latest = await matrix(kind);
    const next = review(rows, latest, kind);
    if (
      next.some((x) => x.error) ||
      JSON.stringify(next.flatMap((x) => x.changes)) !== JSON.stringify(updates)
    ) {
      setItems(latest);
      throw Error("Dữ liệu kho đã thay đổi. Vui lòng kiểm tra lại trước khi lưu.");
    }
    await replenishmentPolicyApi.importPolicies({ items: updates });
    toast.success("Đã cập nhật " + updates.length + " chính sách ngưỡng tồn.");
    navigate(back, { replace: true });
  }
  function edit(row: Draft, idx: number, value: string) {
    setRows(
      (prev) =>
        prev?.map((r) =>
          r.line !== row.line
            ? r
            : idx === -1
              ? { ...r, code: value }
              : { ...r, values: r.values.map((v, i) => (i === idx ? value : v)) },
        ) ?? null,
    );
  }
  return (
    <section className="grid gap-4">
      <Link className="w-fit text-sm font-bold text-emerald-700 hover:underline" to={back}>
        ← Quay lại chính sách ngưỡng tồn kho
      </Link>
      <header className="grid gap-2 rounded-xl border border-stone-200 bg-white p-5 shadow-pos-card">
        <h1 className="text-2xl font-black text-stone-900">
          Nhập Excel — Ngưỡng tồn {kind === "INGREDIENT" ? "nguyên liệu" : "mặt hàng"}
        </h1>
        <p className="text-sm text-stone-600">
          Điền các cột màu xanh. Ô trống giữ nguyên giá trị hiện tại. Chính sách mới cần mức tối
          thiểu. Trạng thái nhận Bật hoặc Tắt. Tối đa 500 dòng thay đổi mỗi lần.
        </p>
      </header>
      {error && (
        <p role="alert" className="rounded-xl bg-red-50 p-4 text-red-700">
          {error}
        </p>
      )}
      {!rows ? (
        <div className="grid gap-4 rounded-xl border bg-white p-5 shadow-pos-card">
          <Button className="w-fit" disabled={busy} onClick={() => run(() => template(kind))}>
            <Download size={16} />
            Tải file mẫu
          </Button>
          <ExcelUploadFields
            selectedFile={file}
            uploading={busy}
            accept=".xlsx"
            onFileChange={(f) => {
              setError("");
              setFile(f);
            }}
            onUpload={() => run(analyze)}
          />
        </div>
      ) : (
        <>
          <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl bg-amber-50 p-4 text-sm font-semibold text-amber-900">
            <span>
              {file?.name} · {rows.length} dòng · {invalid} dòng lỗi · {updates.length} chính sách
              thay đổi
            </span>
            <Button
              disabled={busy}
              onClick={() => {
                setRows(null);
                setFile(null);
                setError("");
              }}
            >
              Chọn file khác
            </Button>
          </div>
          <datalist id="policy-codes">
            {items.map((i) => (
              <option key={i.inventoryItemId} value={i.itemCode}>
                {i.itemName}
              </option>
            ))}
          </datalist>
          <div className="overflow-hidden rounded-xl border bg-white shadow-pos-card">
            <div className="overflow-x-auto">
              <Table>
                <TableHead>
                  <TableRow>
                    {["Dòng", "Mã", "Tên", ...fields, "Kiểm tra", "Xóa"].map((h) => (
                      <TableHeaderCell key={h}>{h}</TableHeaderCell>
                    ))}
                  </TableRow>
                </TableHead>
                <tbody>
                  {preview
                    .slice(current * 20, current * 20 + 20)
                    .map(({ row, item, error: issue, changes }) => (
                      <TableRow key={row.line}>
                        <TableCell>{row.line}</TableCell>
                        <TableCell>
                          <input
                            disabled={busy}
                            list="policy-codes"
                            className="w-40 rounded-lg border p-2"
                            aria-label={"Mã dòng " + row.line}
                            value={row.code}
                            onChange={(e) => edit(row, -1, e.target.value)}
                          />
                        </TableCell>
                        <TableCell>{item?.itemName ?? "—"}</TableCell>
                        {fields.map((f, i) => (
                          <TableCell key={f}>
                            {f.endsWith("Trạng thái") ? (
                              <input
                                aria-label={f + " dòng " + row.line}
                                className="w-28 rounded-lg border p-2"
                                disabled={busy}
                                value={row.values[i]}
                                onChange={(e) => edit(row, i, e.target.value)}
                              />
                            ) : (
                              <StockQuantityInput
                                aria-label={f + " dòng " + row.line}
                                className="w-32! text-right"
                                disabled={busy}
                                value={row.values[i].replace(",", ".")}
                                onValueChange={(raw) => edit(row, i, raw)}
                              />
                            )}
                          </TableCell>
                        ))}
                        <TableCell>
                          <span className={issue ? "text-red-700" : "text-emerald-700"}>
                            {issue || (changes.length ? "Hợp lệ" : "Không đổi")}
                          </span>
                        </TableCell>
                        <TableCell>
                          <IconButton
                            aria-label={"Xóa dòng " + row.line}
                            disabled={busy}
                            onClick={() => setRows(rows.filter((r) => r.line !== row.line))}
                          >
                            <Trash2 size={16} />
                          </IconButton>
                        </TableCell>
                      </TableRow>
                    ))}
                </tbody>
              </Table>
            </div>
            <TablePagination
              page={current}
              totalPages={pages}
              totalItems={rows.length}
              pageSize={20}
              itemLabel="dòng"
              disabled={busy}
              onPageChange={setPage}
            />
            <div className="flex justify-end border-t p-4">
              <Button
                variant="primary"
                disabled={busy || !!invalid || !updates.length}
                onClick={() => run(save)}
              >
                Xác nhận cập nhật ngưỡng tồn
              </Button>
            </div>
          </div>
        </>
      )}
    </section>
  );
}
