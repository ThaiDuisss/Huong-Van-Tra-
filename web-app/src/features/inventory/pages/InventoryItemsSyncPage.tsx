import { StockQuantityInput } from "../components/StockQuantityInput";
import { ArrowLeft, ArrowRightLeft } from "lucide-react";
import { Button } from "../../../components/ui/Button";
import { StatusBadge } from "../../../components/ui/StatusBadge";
import { ModalShell } from "../../../components/ui/Overlay";
import { SearchInput } from "../../../components/ui/SearchInput";
import {
  Table,
  TableHead,
  TableRow,
  TableCell,
  TableHeaderCell,
} from "../../../components/ui/Table";
import { TablePagination } from "../../../components/shared/list/TablePagination";
import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { apiClient } from "../../../api/api-client";
import { ListPageHeader } from "../../../components/shared/list/ListPageHeader";
import { routePaths } from "../../../routes/path";
import { SearchableDropdown } from "../../manufacturing/components/shared/SearchableDropdown";
import { useLookupDropdown } from "../../manufacturing/components/shared/useLookupDropdown";
import { productApi } from "../../product/services/product.api";

type Gap = {
  target: "INVENTORY" | "CATALOG";
  item: {
    id: string;
    type: "INGREDIENT" | "PRODUCT_VARIANT";
    code: string;
    name: string;
    status: string;
  };
  conflict?: string;
};

const endpoint = "/inventory/inventory-items/sync";
const field = "block w-full rounded-lg border border-gray-300 p-2";

const keyOf = (row: Gap) => row.item.type + ":" + row.item.id;
type Result = { id: string; type: string; success: boolean; error?: string };

function SyncFields({ row }: { row: Gap }) {
  const prefix = keyOf(row);
  const [quantity, setQuantity] = useState("");
  const variant = row.target === "CATALOG" && row.item.type === "PRODUCT_VARIANT";
  const [productId, setProductId] = useState("");
  const products = useLookupDropdown(productApi.lookup, { enabled: variant, lazy: true });
  return (
    <div className="grid gap-2 rounded-xl bg-stone-50 p-3 text-sm">
      <strong>
        {row.item.code} · {row.item.name}
      </strong>
      {variant && (
        <>
          <input type="hidden" name={prefix + "productId"} value={productId} />
          <SearchableDropdown
            {...products}
            value={productId}
            onChange={setProductId}
            placeholder="Chọn sản phẩm cha"
          />
          <div className="grid gap-3 sm:grid-cols-3">
            <label>
              Định lượng
              <input type="hidden" name={prefix + "quantity"} value={quantity} />
              <StockQuantityInput
                className={field}
                value={quantity}
                onValueChange={setQuantity}
                required
                min="0.01"
                step="0.01"
              />
            </label>
            <label>
              Giá bán
              <input
                className={field}
                name={prefix + "sellingPrice"}
                required
                type="number"
                min="0"
                step="0.01"
              />
            </label>
            <label>
              Giá vốn
              <input
                className={field}
                name={prefix + "costPrice"}
                required
                type="number"
                min="0"
                step="0.01"
              />
            </label>
          </div>
        </>
      )}
      {row.target === "CATALOG" && !variant && (
        <label>
          Loại nguyên liệu
          <select className={field} name={prefix + "ingredientType"} required defaultValue="">
            <option value="">Chọn loại</option>
            <option value="1">Dùng cho ăn uống</option>
            <option value="2">Đóng gói</option>
          </select>
        </label>
      )}
    </div>
  );
}

export function InventoryItemsSyncPage() {
  const [rows, setRows] = useState<Gap[]>([]);
  const [target, setTarget] = useState<Gap["target"]>("INVENTORY");
  const [selected, select] = useState<Gap[]>();
  const [checked, setChecked] = useState<string[]>([]);
  const [failures, setFailures] = useState<string[]>([]);
  const [bulk, setBulk] = useState(false);
  const [busy, setBusy] = useState(true);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [search, setSearch] = useState("");
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(20);
  const visible = rows.filter(
    (row) =>
      row.target === target &&
      [row.item.code, row.item.name].join(" ").toLowerCase().includes(search.trim().toLowerCase()),
  );
  const pages = Math.ceil(visible.length / size);
  const current = Math.max(0, Math.min(page, pages - 1));

  const pageRows = visible.slice(current * size, (current + 1) * size);
  const keys = pageRows.filter((row) => !row.conflict).map(keyOf);
  const all = keys.length > 0 && keys.every((k) => checked.includes(k));
  const partial = !all && keys.some((k) => checked.includes(k));
  function toggle(ids: string[], value: boolean) {
    const next = value
      ? [...new Set([...checked, ...ids])]
      : checked.filter((k) => !ids.includes(k));
    if (next.length > 50) {
      setError("Chỉ chọn tối đa 50 dòng mỗi lần.");
      return;
    }
    setChecked(next);
    setError("");
  }
  function load() {
    setChecked([]);
    setBusy(true);
    setError("");
    select(undefined);
    return fetchRows();
  }

  async function fetchRows(signal?: AbortSignal) {
    try {
      const results = await apiClient.get<Gap[]>(endpoint, { cache: "no-store", signal });
      if (!signal?.aborted) setRows(results);
    } catch (e) {
      if (signal?.aborted) return;
      setRows([]);
      setError(e instanceof Error ? e.message : "Không tải được dữ liệu");
    } finally {
      if (!signal?.aborted) setBusy(false);
    }
  }

  useEffect(() => {
    const controller = new AbortController();
    void fetchRows(controller.signal);
    return () => controller.abort();
  }, []);

  async function sync(form: FormData) {
    if (!selected || busy) return;
    setBusy(true);
    setError("");
    try {
      const data = selected.map((row) => {
        const prefix = keyOf(row);
        const base = { id: row.item.id, type: row.item.type, target };
        if (target === "INVENTORY") return base;
        if (row.item.type === "INGREDIENT")
          return { ...base, ingredientType: Number(form.get(prefix + "ingredientType")) };
        const productId = form.get(prefix + "productId");
        if (!productId || productId === "ALL")
          throw new Error("Chọn sản phẩm cha cho " + row.item.code);
        return {
          ...base,
          productId,
          quantity: Number(form.get(prefix + "quantity")),
          sellingPrice: Number(form.get(prefix + "sellingPrice")),
          costPrice: Number(form.get(prefix + "costPrice")),
        };
      });
      if (bulk) {
        const results = await apiClient.post<Result[], typeof data>(endpoint + "/bulk", data);
        const failed = results.filter((r) => !r.success);
        setFailures(
          failed.map(
            (r) =>
              (selected.find((x) => x.item.id === r.id && x.item.type === r.type)?.item.code ??
                r.id) +
              " · " +
              r.error,
          ),
        );
        setNotice(
          "Đồng bộ thành công " +
            (results.length - failed.length) +
            "/" +
            results.length +
            " dòng.",
        );
      } else {
        await apiClient.post<void, (typeof data)[number]>(endpoint, data[0]);
        setNotice("Đã đồng bộ " + selected[0].item.code);
      }
      await load();
    } catch (e) {
      setError(e instanceof Error ? e.message : "Đồng bộ thất bại");
      setBusy(false);
    }
  }

  return (
    <section className="grid gap-5">
      <ListPageHeader
        title="Đồng bộ dữ liệu"
        description="Đối chiếu sản phẩm ở trang Mặt hàng với trang Tồn kho tổng"
        breadcrumb={
          <Link
            className="inline-flex items-center gap-2 text-sm font-bold text-emerald-700"
            to={routePaths.warehouseInventory}
          >
            <ArrowLeft size={16} />
            Tồn kho kho tổng
          </Link>
        }
        actions={
          checked.length > 0 && (
            <div className="flex flex-wrap items-center gap-2">
              <Button disabled={busy} onClick={() => toggle(checked, false)}>
                Bỏ chọn
              </Button>
              <Button
                variant="secondary"
                disabled={busy}
                onClick={() => {
                  setBulk(true);
                  select(rows.filter((r) => r.target === target && checked.includes(keyOf(r))));
                  setError("");
                  setNotice("");
                  setFailures([]);
                }}
              >
                <ArrowRightLeft size={16} />
                Đồng bộ đã chọn ({checked.length})
              </Button>
            </div>
          )
        }
      />
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-stone-200 bg-white p-3 shadow-sm">
        <div className="inline-flex rounded-lg border border-stone-200 bg-stone-100 p-1">
          {(["INVENTORY", "CATALOG"] as const).map((t) => (
            <button
              type="button"
              key={t}
              aria-pressed={t === target}
              className={`rounded-md px-4 py-1.5 text-sm font-medium transition-colors ${target === t ? "bg-white text-emerald-800 shadow-sm" : "text-stone-600 hover:text-stone-900"}`}
              onClick={() => {
                setTarget(t);
                setChecked([]);
                setFailures([]);
                setError("");
                setPage(0);
                setSearch("");
                setNotice("");
              }}
            >
              {t === "INVENTORY" ? "Chỉ có ở trang Mặt hàng" : "Chỉ có ở trang Tồn kho"} (
              {rows.filter((r) => r.target === t).length})
            </button>
          ))}
        </div>
        <div className="w-full sm:w-80">
          <SearchInput
            value={search}
            onChange={(v) => {
              setSearch(v);
              setPage(0);
            }}
            placeholder="Tìm theo mã hoặc tên..."
          />
        </div>
      </div>
      {failures.length > 0 && (
        <div role="alert" className="rounded-xl bg-red-50 p-4 text-red-700">
          {failures.map((x) => (
            <p key={x}>{x}</p>
          ))}
        </div>
      )}
      {notice && (
        <p role="status" className="rounded-xl bg-emerald-50 p-4 text-emerald-800">
          {notice}
        </p>
      )}
      {error && !selected && (
        <p role="alert" className="rounded-xl bg-red-50 p-4 text-red-700">
          {error}
        </p>
      )}
      <div className="overflow-hidden rounded-2xl border border-stone-200 bg-white shadow-sm">
        <div className="overflow-x-auto">
          <Table>
            <TableHead>
              <TableRow>
                <TableHeaderCell>
                  <input
                    type="checkbox"
                    aria-label="Chọn tất cả trên trang"
                    className="size-4 accent-emerald-700"
                    ref={(el) => {
                      if (el) el.indeterminate = partial;
                    }}
                    checked={all}
                    disabled={busy || !keys.length}
                    onChange={(e) => toggle(keys, e.target.checked)}
                  />
                </TableHeaderCell>
                {["Mã", "Tên", "Loại", "Trạng thái", "Thao tác"].map((h) => (
                  <TableHeaderCell key={h}>{h}</TableHeaderCell>
                ))}
              </TableRow>
            </TableHead>
            <tbody>
              {busy ? (
                <TableRow>
                  <TableCell colSpan={6}>Đang tải dữ liệu…</TableCell>
                </TableRow>
              ) : !visible.length ? (
                <TableRow>
                  <TableCell colSpan={6} className="py-10 text-center text-stone-500">
                    {error
                      ? "Không tải được danh sách."
                      : search
                        ? "Không tìm thấy kết quả."
                        : "Không có dữ liệu cần đồng bộ theo chiều này."}
                  </TableCell>
                </TableRow>
              ) : (
                pageRows.map((row) => (
                  <TableRow key={keyOf(row)}>
                    <TableCell>
                      <input
                        type="checkbox"
                        className="size-4 accent-emerald-700"
                        aria-label={"Chọn " + row.item.code}
                        disabled={!!row.conflict}
                        checked={checked.includes(keyOf(row))}
                        onChange={(e) => toggle([keyOf(row)], e.target.checked)}
                      />
                    </TableCell>
                    <TableCell className="font-bold text-emerald-800">{row.item.code}</TableCell>
                    <TableCell>{row.item.name}</TableCell>
                    <TableCell>
                      {row.item.type === "INGREDIENT" ? "Nguyên liệu" : "Mặt hàng"}
                    </TableCell>
                    <TableCell>
                      <StatusBadge tone={row.item.status === "ACTIVE" ? "success" : "neutral"}>
                        {row.item.status === "ACTIVE" ? "Đang hoạt động" : "Ngừng hoạt động"}
                      </StatusBadge>
                    </TableCell>
                    <TableCell>
                      {row.conflict ? (
                        <span className="text-amber-700">{row.conflict}</span>
                      ) : (
                        <Button
                          size="sm"
                          onClick={() => {
                            setError("");
                            setBulk(false);
                            select([row]);
                            setFailures([]);
                            setNotice("");
                          }}
                        >
                          <ArrowRightLeft size={15} />
                          Đồng bộ
                        </Button>
                      )}
                    </TableCell>
                  </TableRow>
                ))
              )}
            </tbody>
          </Table>
        </div>
        <TablePagination
          page={current}
          pageSize={size}
          totalItems={visible.length}
          totalPages={pages}
          itemLabel="dòng"
          onPageChange={setPage}
          pageSizeOptions={[10, 20, 50]}
          onPageSizeChange={(v) => {
            setSize(v);
            setPage(0);
          }}
        />
      </div>
      {selected && (
        <ModalShell
          ariaLabel="Xác nhận đồng bộ"
          className="max-h-[85vh] max-w-xl overflow-y-auto p-6"
          onClose={() => {
            if (!busy) {
              select(undefined);
              setError("");
            }
          }}
        >
          <form
            className="grid gap-4"
            onSubmit={(e) => {
              e.preventDefault();
              void sync(new FormData(e.currentTarget));
            }}
          >
            <h2 className="text-xl font-bold">
              Đồng bộ sang {target === "INVENTORY" ? "kho tổng" : "Catalog"}
            </h2>
            {error && (
              <p role="alert" className="text-red-700">
                {error}
              </p>
            )}
            {selected.map((row) => (
              <SyncFields key={keyOf(row)} row={row} />
            ))}
            <div className="flex justify-end gap-2">
              <Button
                disabled={busy}
                onClick={() => {
                  select(undefined);
                  setError("");
                }}
              >
                Hủy
              </Button>
              <Button type="submit" variant="primary" disabled={busy}>
                {busy ? "Đang đồng bộ…" : "Xác nhận đồng bộ"}
              </Button>
            </div>
          </form>
        </ModalShell>
      )}
    </section>
  );
}
