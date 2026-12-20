import { useQueryClient } from "@tanstack/react-query";
import { Download, Trash2 } from "lucide-react";
import { useState, type FormEvent } from "react";
import { Link, useNavigate, useSearchParams } from "react-router-dom";
import { TablePagination } from "../../../components/shared/list/TablePagination";
import { Button, IconButton } from "../../../components/ui/Button";
import { TextInput } from "../../../components/ui/Field";
import { Table, TableCell, TableHead, TableHeaderCell, TableRow } from "../../../components/ui/Table";
import { toast } from "../../../components/ui/Toast";
import { routePaths } from "../../../routes/path";
import { SearchableDropdown } from "../../manufacturing/components/shared/SearchableDropdown";
import { useLookupDropdown, withPinned } from "../../manufacturing/components/shared/useLookupDropdown";
import { ExcelUploadFields } from "../components/ExcelUploadFields";
import { ingredientPriceFields, variantPriceFields } from "../price-config-fields";
import { priceConfigApi, type PricingImportRow, type PricingItemType, type PricingUpdate } from "../services/priceConfig.api";

const pageSize = 20;

export function PriceConfigImportPage() {
    const [params] = useSearchParams();
    const navigate = useNavigate();
    const client = useQueryClient();
    const type: PricingItemType = params.get("type") === "INGREDIENT" ? "INGREDIENT" : "PRODUCT_VARIANT";
    const ingredient = type === "INGREDIENT";
    const itemLabel = ingredient ? "nguyên liệu" : "mặt hàng";
    const fields = ingredient ? ingredientPriceFields : variantPriceFields;
    const lookup = useLookupDropdown(async (search, page, size) => {
        const result = await priceConfigApi.list(type, search, page, size);
        return {
            content: result.content.flatMap(({ code, name }) => code ? [{ id: code, name: `${code} · ${name}` }] : []),
            last: result.last
        };
    }, { lazy: true });
    const backTo = `${routePaths.priceConfig}?type=${type}`;
    const [file, setFile] = useState<File | null>(null);
    const [rows, setRows] = useState<PricingImportRow[] | null>(null);
    const [page, setPage] = useState(0);
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState("");
    const totalPages = Math.ceil((rows?.length ?? 0) / pageSize);
    const currentPage = Math.min(page, Math.max(0, totalPages - 1));

    async function downloadTemplate() {
        setError("");
        try {
            const blob = await priceConfigApi.template(type);
            const url = URL.createObjectURL(blob);
            const link = document.createElement("a");
            link.href = url;
            link.download = ingredient ? "mau_cap_nhat_gia_nguyen_lieu.xlsx" : "mau_cap_nhat_gia_mat_hang.xlsx";
            link.click();
            window.setTimeout(() => URL.revokeObjectURL(url), 1000);
        } catch (cause) {
            setError(cause instanceof Error ? cause.message : "Không thể tải file mẫu.");
        }
    }

    async function analyze() {
        if (!file || busy) return;
        setError("");
        setBusy(true);
        try {
            const preview = await priceConfigApi.previewImport(type, file);
            if (!preview.length) {
                setError(ingredient ? "File Excel chưa có thay đổi về giá." : "File Excel chưa có dòng mặt hàng.");
                return;
            }
            setRows(preview);
            setPage(0);
        } catch (cause) {
            setError(cause instanceof Error ? cause.message : "Không thể phân tích file Excel.");
        } finally {
            setBusy(false);
        }
    }

    function changeValue(rowNumber: number, field: "code" | typeof fields[number]["name"], value: string) {
        setRows((current) => current?.map((row) => row.rowNumber === rowNumber ? { ...row, [field]: value } : row) ?? null);
    }

    async function updatePrices(event: FormEvent<HTMLFormElement>) {
        event.preventDefault();
        if (!rows?.length || busy) return;
        const changes: PricingUpdate[] = [];
        const seen = new Set<string>();
        for (const [index, row] of rows.entries()) {
            const code = row.code.trim();
            const key = code.toUpperCase();
            if (!code || seen.has(key)) {
                setPage(Math.floor(index / pageSize));
                setError(code ? `Dòng ${row.rowNumber}: Mã ${code} bị trùng.` : `Dòng ${row.rowNumber}: Vui lòng chọn mã.`);
                return;
            }
            seen.add(key);
            const priceValues = fields.flatMap(({ name }) => {
                const value = row[name].trim();
                if (!value || (name === "sellingPrice" && value === row.unchangedSellingPrice)
                    || (name === "purchasePrice" && value === row.unchangedPurchasePrice)
                    || (name === "productionCost" && value === row.unchangedProductionCost)
                    || (name === "profitPercent" && value === row.unchangedProfitPercent)) return [];
                return [[name, value]] as const;
            });
            if (!priceValues.length) continue;
            changes.push({ ...(row.id ? { id: row.id } : { code }), ...Object.fromEntries(priceValues) });
        }

        if (!changes.length || changes.length > 500) {
            setError(changes.length ? "Mỗi lần chỉ được cập nhật tối đa 500 dòng giá." : "Chưa có giá nào thay đổi.");
            return;
        }
        setError("");
        setBusy(true);
        try {
            const result = await priceConfigApi.importPrices(type, changes);
            await client.invalidateQueries({ queryKey: ["price-config"] });
            toast.success(`Đã cập nhật ${result.updated} dòng cấu hình giá.`);
            navigate(backTo);
        } catch (cause) {
            setError(cause instanceof Error ? cause.message : "Không thể cập nhật cấu hình giá.");
        } finally {
            setBusy(false);
        }
    }

    return (
        <section className="grid gap-4">
            <Link className="w-fit text-sm font-black text-[#159734] hover:underline" to={backTo}>
                ← Quay lại cấu hình giá
            </Link>
            <header className="grid gap-1 rounded-xl border border-[#e8eef0] bg-white p-5 shadow-pos-card">
                <h1 className="text-2xl font-black text-[#172317]">Nhập Excel — Giá {itemLabel}</h1>
                <p className="text-sm font-semibold text-[#536078]">
                    File mẫu chứa toàn bộ danh sách. Giá chưa có hiển thị là 0. Chỉ lưu các ô đã sửa, tối đa 500 dòng mỗi lần.
                    {!ingredient && " Chỉ dùng một dòng SKU “Mặc định” để sửa chi phí sản xuất và lợi nhuận."}
                </p>
            </header>

            {error && (
                <div className="rounded-xl border border-red-200 bg-red-50 p-4 text-sm font-bold text-red-700" role="alert">
                    {error}
                </div>
            )}

            {rows ? (
                <>
                    <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-amber-200 bg-amber-50 p-4 text-sm font-bold text-amber-800">
                        <span>Đã phân tích {rows.length} dòng từ {file?.name}.</span>
                        <Button disabled={busy} size="sm" onClick={() => {
                            setRows(null);
                            setFile(null);
                            setError("");
                        }}>
                            Nhập file khác
                        </Button>
                    </div>
                    <form onSubmit={(event) => void updatePrices(event)} className="overflow-hidden rounded-xl border border-pos-border bg-white shadow-pos-card">
                        <div className="overflow-x-auto">
                            <Table>
                                <TableHead>
                                    <TableRow>
                                        <TableHeaderCell>Dòng Excel</TableHeaderCell>
                                        <TableHeaderCell>{ingredient ? "Mã nguyên liệu" : "SKU"}</TableHeaderCell>
                                        {fields.map((field) => <TableHeaderCell key={field.name}>{field.label}</TableHeaderCell>)}
                                        <TableHeaderCell className="w-12 text-center">Bỏ</TableHeaderCell>
                                    </TableRow>
                                </TableHead>
                                <tbody>
                                    {rows.slice(currentPage * pageSize, (currentPage + 1) * pageSize).map((row) => (
                                        <TableRow key={row.rowNumber}>
                                            <TableCell>{row.rowNumber}</TableCell>
                                            <TableCell>
                                                {row.id ? <strong>{row.code}</strong> : (
                                                    <div className="min-w-60">
                                                        <SearchableDropdown {...lookup}
                                                            value={row.code}
                                                            options={withPinned(lookup.options, { id: row.code, name: row.code })}
                                                            placeholder={ingredient ? "Tìm mã hoặc tên nguyên liệu" : "Tìm SKU hoặc tên mặt hàng"}
                                                            disabled={busy}
                                                            onChange={(code) => changeValue(row.rowNumber, "code", code)} />
                                                    </div>
                                                )}
                                            </TableCell>
                                            {fields.map((field) => (
                                                <TableCell key={field.name}>
                                                    <TextInput controlSize="sm" type="number" min={field.name === "sellingPrice" && row.sellingPrice === row.unchangedSellingPrice ? 0 : field.min}
                                                        step={field.step}
                                                        value={row[field.name]} disabled={busy || (!!row.id && field.name === "sellingPrice")} className="text-right tabular-nums"
                                                        aria-label={`${field.label} · dòng ${row.rowNumber}`}
                                                        onChange={(event) => changeValue(row.rowNumber, field.name, event.target.value)} />
                                                </TableCell>
                                            ))}
                                            <TableCell className="text-center">
                                                <IconButton aria-label={`Bỏ dòng ${row.rowNumber}`} disabled={busy} size="sm"
                                                    onClick={() => setRows((current) => current?.filter(
                                                        (item) => item.rowNumber !== row.rowNumber
                                                    ) ?? null)}>
                                                    <Trash2 size={15} aria-hidden="true" />
                                                </IconButton>
                                            </TableCell>
                                        </TableRow>
                                    ))}
                                    {!rows.length && <TableRow><TableCell colSpan={fields.length + 3} className="text-center">
                                        Chưa có dòng để cập nhật.
                                    </TableCell></TableRow>}
                                </tbody>
                            </Table>
                        </div>
                        <TablePagination page={currentPage} totalPages={totalPages} totalItems={rows.length}
                            pageSize={pageSize} itemLabel="dòng" disabled={busy} onPageChange={setPage} />
                        <div className="flex justify-end border-t border-pos-border p-4">
                            <Button type="submit" disabled={!rows.length || busy}>
                                {busy ? "Đang cập nhật…" : "Xác nhận cập nhật giá"}
                            </Button>
                        </div>
                    </form>
                </>
            ) : (
                <div className="grid gap-4 rounded-xl border border-[#e8eef0] bg-white p-5 shadow-pos-card">
                    <Button className="w-fit" disabled={busy} onClick={() => void downloadTemplate()}>
                        <Download size={16} aria-hidden="true" />
                        Tải file mẫu
                    </Button>
                    <ExcelUploadFields selectedFile={file} uploading={busy} accept=".xlsx"
                        onFileChange={(value) => { setFile(value); setError(""); }}
                        onUpload={() => void analyze()} />
                </div>
            )}
        </section>
    );
}
