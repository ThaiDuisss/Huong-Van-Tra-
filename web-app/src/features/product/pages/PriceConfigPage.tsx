import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Pencil, Save, Upload } from "lucide-react";
import { useState, type FormEvent } from "react";
import { useNavigate, useSearchParams } from "react-router-dom";
import { ListPageHeader } from "../../../components/shared/list/ListPageHeader";
import { TablePagination } from "../../../components/shared/list/TablePagination";
import { Button } from "../../../components/ui/Button";
import { Field, TextInput } from "../../../components/ui/Field";
import { ModalShell } from "../../../components/ui/Overlay";
import { SearchInput } from "../../../components/ui/SearchInput";
import { Table, TableCell, TableHead, TableHeaderCell, TableRow } from "../../../components/ui/Table";
import { routePaths } from "../../../routes/path";
import { ingredientPriceFields, variantPriceFields } from "../price-config-fields";
import { toast } from "../../../components/ui/Toast";
import { priceConfigApi, type PricingField, type PricingItemType, type PricingRow, type PricingTarget, type PricingValues, type PricingUpdate } from "../services/priceConfig.api";

interface Draft {
    target: PricingTarget;
    values: PricingValues;
}

function targetOf(row: PricingRow): PricingTarget {
    return row.code === null ? { id: row.id } : { code: row.code };
}

const defaultFields = variantPriceFields.slice(0, 2);
const maxSelectedRows = 500;
const checkboxClass = "size-4 accent-emerald-700";
const numberFormat = new Intl.NumberFormat("vi-VN", { maximumFractionDigits: 6 });
const cellClass = "border border-stone-200 px-3 py-2";

function persistedValue(row: PricingRow, field: PricingField) {
    return field === "purchasePrice" ? row.costPrice : row[field];
}

export function PriceConfigPage() {
    const client = useQueryClient();
    const navigate = useNavigate();
    const [params] = useSearchParams();
    const [type, setType] = useState<PricingItemType>(
        params.get("type") === "INGREDIENT" ? "INGREDIENT" : "PRODUCT_VARIANT"
    );
    const [page, setPage] = useState(0);
    const [size, setSize] = useState(20);
    const [search, setSearch] = useState("");
    const [drafts, setDrafts] = useState<Record<PricingItemType, Record<string, Draft>>>({
        PRODUCT_VARIANT: {},
        INGREDIENT: {}
    });
    const [saving, setSaving] = useState(false);
    const [selected, setSelected] = useState<Map<string, PricingTarget>>(() => new Map());
    const [editorOpen, setEditorOpen] = useState(false);
    const [editorError, setEditorError] = useState("");
    const isVariant = type === "PRODUCT_VARIANT";
    const fields = isVariant ? variantPriceFields : ingredientPriceFields;
    const itemLabel = isVariant ? "mặt hàng" : "nguyên liệu";
    const changes: PricingUpdate[] = Object.values(drafts[type]).flatMap(({ target, values }) => {
        const fieldsToSave = Object.entries(values).filter(([, value]) => value !== "");
        return fieldsToSave.length ? [{ ...target, ...Object.fromEntries(fieldsToSave) }] : [];
    });
    const hasDrafts = Object.keys(drafts[type]).length > 0;
    const matrix = useQuery({
        queryKey: ["price-config", type, search.trim(), page, size],
        queryFn: () => priceConfigApi.list(type, search.trim(), page, size)
    });

    const rows = matrix.data?.content ?? [];
    const selectedOnPage = rows.filter((row) => selected.has(row.id)).length;
    const pageSelected = rows.length > 0 && selectedOnPage === rows.length;
    const includesDefaults = [...selected.values()].some((target) => "id" in target);
    const editorFields = includesDefaults ? defaultFields : fields;

    function toggleSelection(rowsToToggle: PricingRow[], checked: boolean) {
        const next = new Map(selected);
        for (const row of rowsToToggle) {
            if (checked) next.set(row.id, targetOf(row));
            else next.delete(row.id);
        }
        if (next.size > maxSelectedRows) {
            toast.error(`Chỉ có thể chọn tối đa ${maxSelectedRows} dòng mỗi lần.`);
            return;
        }
        setSelected(next);
    }

    function openEditor() {
        setEditorError("");
        setEditorOpen(true);
    }

    async function applyEditor(event: FormEvent<HTMLFormElement>) {
        event.preventDefault();
        if (saving) return;
        const form = new FormData(event.currentTarget);
        const values: PricingValues = {};
        for (const field of editorFields) {
            const value = String(form.get(field.name) ?? "").trim();
            if (value !== "") values[field.name] = value;
        }
        if (!Object.keys(values).length || !selected.size) {
            setEditorError("Vui lòng chọn dòng và nhập ít nhất một giá trị.");
            return;
        }

        setSaving(true);
        setEditorError("");
        try {
            const changes = [...selected.values()].map((target) => ({ ...target, ...values }));
            const { updated } = await priceConfigApi.update(type, changes);
            setSelected(new Map());
            setEditorOpen(false);
            await client.invalidateQueries({ queryKey: ["price-config"] });
            toast.success(`Đã cập nhật ${updated} dòng cấu hình giá.`);
        } catch (error) {
            setEditorError(error instanceof Error ? error.message : "Không thể cập nhật cấu hình giá.");
        } finally {
            setSaving(false);
        }
    }

    function setField(row: PricingRow, field: PricingField, value: string) {
        setDrafts((all) => {
            const values = { ...all[type][row.id]?.values };
            if (value !== "" && Number(value) === persistedValue(row, field)) {
                delete values[field];
            } else {
                values[field] = value;
            }
            const next = { ...all[type] };
            if (Object.keys(values).length) next[row.id] = { target: targetOf(row), values };
            else delete next[row.id];
            return { ...all, [type]: next };
        });
    }

    async function save() {
        if (!changes.length || saving) return;
        setSaving(true);
        try {
            const result = await priceConfigApi.update(type, changes);
            setDrafts((all) => ({ ...all, [type]: {} }));
            await client.invalidateQueries({ queryKey: ["price-config"] });
            toast.success(`Đã cập nhật ${result.updated} dòng cấu hình giá.`);
        } catch (error) {
            toast.error(error instanceof Error ? error.message : "Không thể cập nhật giá.");
        } finally {
            setSaving(false);
        }
    }

    return (
        <div className="space-y-4">
            <ListPageHeader title="Cấu hình giá" actions={
                <div className="flex flex-wrap gap-2">
                    <Button variant="secondary" disabled={saving || hasDrafts}
                        onClick={() => navigate(`${routePaths.priceConfigImport}?type=${type}`)}>
                        <Upload size={16} /> Nhập Excel
                    </Button>
                    {selected.size > 0 && (
                        <Button variant="secondary" onClick={openEditor} disabled={saving || hasDrafts}>
                            <Pencil size={16} /> Sửa hàng loạt ({selected.size})
                        </Button>
                    )}
                    {hasDrafts && (
                        <Button variant="secondary" disabled={saving}
                            onClick={() => setDrafts((all) => ({ ...all, [type]: {} }))}>
                            Bỏ thay đổi
                        </Button>
                    )}
                    {changes.length > 0 && (
                        <Button disabled={saving} onClick={() => void save()}>
                            <Save size={16} /> {saving ? "Đang lưu…" : `Lưu tất cả (${changes.length})`}
                        </Button>
                    )}
                </div>
            } />

            <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-stone-200 bg-white p-3 shadow-sm">
                <div className="flex gap-1 rounded-lg bg-stone-100 p-1" aria-label="Nhóm cấu hình giá">
                    {([["PRODUCT_VARIANT", "Mặt hàng"], ["INGREDIENT", "Nguyên liệu"]] as const).map(([key, label]) => (
                        <Button key={key} variant={type === key ? "primary" : "ghost"} size="sm"
                            aria-pressed={type === key} disabled={saving} onClick={() => {
                                setType(key);
                                setSelected(new Map());
                                setPage(0);
                                setSearch("");
                            }}>
                            {label}
                        </Button>
                    ))}
                </div>
                <div className="w-full sm:w-80">
                    <SearchInput value={search} placeholder={`Tìm theo mã hoặc tên ${itemLabel}…`}
                        onChange={(value) => { setSearch(value); setPage(0); }} />
                </div>
            </div>
            {isVariant && (
                <p className="text-sm text-stone-600">
                    Giá bán tự tính từ giá vốn, chi phí sản xuất và lợi nhuận mong muốn. Khi sửa giá bán, hệ thống tính lại tỷ lệ lợi nhuận.
                </p>
            )}

            <div className="overflow-hidden rounded-xl border border-stone-300 bg-white shadow-sm">
                <div className="overflow-x-auto">
                    <Table className="min-w-full border-collapse">
                        <TableHead>
                            <TableRow>
                                <TableHeaderCell rowSpan={2} className={`${cellClass} w-10 bg-stone-100 text-center`}>
                                    <input type="checkbox" className={checkboxClass} aria-label="Chọn các dòng trên trang"
                                        checked={pageSelected} disabled={saving || !rows.length}
                                        ref={(input) => { if (input) input.indeterminate = selectedOnPage > 0 && !pageSelected; }}
                                        onChange={(event) => toggleSelection(rows, event.target.checked)} />
                                </TableHeaderCell>
                                <TableHeaderCell rowSpan={2} className={`${cellClass} min-w-48 bg-stone-100`}>
                                    {isVariant ? "Mặt hàng" : "Nguyên liệu"}
                                </TableHeaderCell>
                                <TableHeaderCell rowSpan={2} className={`${cellClass} bg-stone-100`}>Đơn vị</TableHeaderCell>
                                <TableHeaderCell colSpan={isVariant ? 3 : 1} className={`${cellClass} bg-amber-50 text-center text-amber-900`}>
                                    {isVariant ? "Giá vốn và sản xuất" : "Giá gốc"}
                                </TableHeaderCell>
                                <TableHeaderCell colSpan={1} className={`${cellClass} bg-sky-50 text-center text-sky-900`}>
                                    Giá bán
                                </TableHeaderCell>
                            </TableRow>
                            <TableRow>
                                {isVariant && (
                                    <TableHeaderCell className={`${cellClass} bg-amber-50 text-right`}>Giá gốc · Vốn nguyên liệu (₫)</TableHeaderCell>
                                )}
                                {fields.map((field) => (
                                    <TableHeaderCell key={field.name}
                                        className={`${cellClass} min-w-32 text-right ${field.name === "sellingPrice" ? "bg-sky-50" : "bg-amber-50"}`}>
                                        {field.label}
                                    </TableHeaderCell>
                                ))}
                            </TableRow>
                        </TableHead>
                        <tbody>
                            {rows.map((row) => (
                                <TableRow key={row.id} className={drafts[type][row.id] ? "bg-amber-50/40" : ""}>
                                    <TableCell className={`${cellClass} text-center`}>
                                        <input type="checkbox" className={checkboxClass} aria-label={`Chọn ${row.code ?? row.name}`}
                                            checked={selected.has(row.id)} disabled={saving}
                                            onChange={(event) => toggleSelection([row], event.target.checked)} />
                                    </TableCell>
                                    <TableCell className={cellClass}>
                                        <div className="font-semibold text-stone-900">{row.name}</div>
                                        <div className="text-xs text-stone-500">
                                            {row.code ?? "Áp dụng khi mặt hàng chưa có cấu hình riêng."}
                                        </div>
                                    </TableCell>
                                    <TableCell className={cellClass}>{row.unit ?? "—"}</TableCell>
                                    {isVariant && <TableCell className={`${cellClass} text-right tabular-nums`}>
                                        {row.costPrice == null ? "—" : numberFormat.format(row.costPrice)}
                                    </TableCell>}
                                    {fields.map((field) => (
                                        <TableCell key={field.name} className={cellClass}>
                                            {row.code === null && field.name === "sellingPrice" ? (
                                                <span className="block text-right">—</span>
                                            ) : (
                                                <TextInput type="number" min={field.min} step={field.step} controlSize="sm"
                                                    className="text-right tabular-nums" disabled={saving}
                                                    aria-label={`${field.label} · ${row.code ?? row.name}`}
                                                    value={drafts[type][row.id]?.values[field.name] ?? persistedValue(row, field.name) ?? ""}
                                                    placeholder={String(persistedValue(row, field.name) ?? "")}
                                                    onChange={(event) => setField(row, field.name, event.target.value)} />
                                            )}
                                        </TableCell>
                                    ))}
                                </TableRow>
                            ))}
                            {!rows.length && (
                                <TableRow>
                                    <TableCell colSpan={isVariant ? 7 : 5} className="py-10 text-center text-stone-600">
                                        {matrix.isPending ? "Đang tải cấu hình giá…" : matrix.isError
                                            ? "Không thể tải cấu hình giá." : `Không tìm thấy ${itemLabel}.`}
                                    </TableCell>
                                </TableRow>
                            )}
                        </tbody>
                    </Table>
                </div>
                <TablePagination page={page} pageSize={size}
                    totalPages={matrix.data?.totalPages ?? 0} totalItems={matrix.data?.totalElements ?? 0}
                    itemLabel={itemLabel} disabled={saving || matrix.isPending} onPageChange={setPage}
                    pageSizeOptions={[20, 50, 100]} onPageSizeChange={(value) => { setSize(value); setPage(0); }} />
            </div>

            {editorOpen && (
                <ModalShell className="w-full max-w-lg p-5" labelledBy="pricing-editor-title"
                    onClose={() => { if (!saving) setEditorOpen(false); }}>
                    <form onSubmit={(event) => void applyEditor(event)}>
                        <h2 className="text-lg font-semibold" id="pricing-editor-title">
                            Sửa giá {selected.size} dòng
                        </h2>
                        <p className="my-3 text-sm text-stone-600">
                            {includesDefaults
                                ? "Khi chọn dòng mặc định, chỉ có thể sửa chi phí sản xuất và tỷ lệ lợi nhuận."
                                : "Chỉ nhập các trường cần cập nhật trên những dòng đã chọn."}
                        </p>
                        <div className="grid gap-3">
                            {editorFields.map((field) => (
                                <Field label={field.label} key={field.name}>
                                    <TextInput name={field.name} type="number" min={field.min} step={field.step}
                                        disabled={saving} />
                                </Field>
                            ))}
                        </div>
                        {editorError && <p className="mt-3 text-sm text-red-600" role="alert">{editorError}</p>}
                        <div className="mt-5 flex justify-end gap-2">
                            <Button variant="secondary" disabled={saving} onClick={() => setEditorOpen(false)}>Hủy</Button>
                            <Button disabled={saving} type="submit">{saving ? "Đang lưu…" : "Lưu thay đổi"}</Button>
                        </div>
                    </form>
                </ModalShell>
            )}

        </div>
    );
}
