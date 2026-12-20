import { ArrowLeft, Plus, Trash2 } from "lucide-react";
import { useEffect, useMemo, useState } from "react";
import type { FormEvent } from "react";
import { useLocation, useNavigate, useParams } from "react-router-dom";

import { Button, IconButton } from "../../../components/ui/Button";
import { Field, NativeSelect, TextInput } from "../../../components/ui/Field";
import { Table, TableCell, TableHead, TableHeaderCell, TableRow } from "../../../components/ui/Table";
import { routePaths } from "../../../routes/path";
import { SearchableDropdown } from "../../manufacturing/components/shared/SearchableDropdown";
import { useLookupDropdown } from "../../manufacturing/components/shared/useLookupDropdown";
import { productVariantApi } from "../../product/services/productVariant.api";
import { InventoryPageHeader } from "../components/InventoryManagementComponents";
import { useReplenishmentSuggestions } from "../components/useReplenishmentSuggestions";
import { shelfReplenishmentApi } from "../services/shelfReplenishment.api";
import { storeShelfApi } from "../services/storeShelf.api";
import type { InventoryLocationResponse } from "../types/inventory.types";
import type { ShelfReplenishmentLineInput, ShelfStockCheck } from "../types/shelfReplenishment.types";
import { shelfReplenishmentDetailPath } from "../utils/shelfReplenishment.utils";

interface FormLine {
    key: number;
    productVariantId: string;
    name: string;
    quantity: string;
}

let nextLineKey = 1;

function emptyLine(): FormLine {
    return { key: nextLineKey++, productVariantId: "", name: "", quantity: "1" };
}

function formatStockCheckQuantity(value: number) {
    return value.toLocaleString("vi-VN", { maximumFractionDigits: 2 });
}

function errorMessage(error: unknown, fallback: string) {
    return error instanceof Error && error.message ? error.message : fallback;
}

/** Tạo phiếu nhập kệ mới, hoặc sửa phiếu đang ở trạng thái nháp khi có `slipId` trên URL. */
export function ShelfReplenishmentFormPage() {
    const { slipId } = useParams<{ slipId: string }>();
    const navigate = useNavigate();
    const location = useLocation();
    const isEdit = Boolean(slipId);
    const [prefillItems] = useState(
        () =>
            !isEdit
                ? (
                      location.state as {
                          prefillItems?: Array<{ productVariantId: string; name?: string; quantity?: number }>;
                      } | null
                  )?.prefillItems
                : undefined
    );

    const [shelves, setShelves] = useState<InventoryLocationResponse[]>([]);
    const [shelfId, setShelfId] = useState("");
    const [note, setNote] = useState("");
    const [lines, setLines] = useState<FormLine[]>(() =>
        prefillItems && prefillItems.length > 0
            ? prefillItems.map((item) => ({
                  key: nextLineKey++,
                  productVariantId: item.productVariantId,
                  name: item.name ?? "",
                  quantity: String(item.quantity && item.quantity > 0 ? item.quantity : 1)
              }))
            : [emptyLine()]
    );
    const [loading, setLoading] = useState(isEdit);
    const [submitting, setSubmitting] = useState(false);
    const [error, setError] = useState("");
    const [stockCheckResult, setStockCheckResult] = useState<{ key: string; checks: ShelfStockCheck[] }>({
        key: "",
        checks: []
    });

    // Số lượng gợi ý theo ngưỡng tồn, dùng để điền sẵn khi chọn mặt hàng (danh sách cảnh báo nằm ở trang ngưỡng tồn).
    const shelfSuggestions = useReplenishmentSuggestions("SHELF");
    const suggestionByVariant = useMemo(
        () =>
            new Map(
                shelfSuggestions.suggestions
                    .filter((row) => row.productVariantId)
                    .map((row) => [row.productVariantId as string, row])
            ),
        [shelfSuggestions.suggestions]
    );

    const variantDropdown = useLookupDropdown(productVariantApi.lookup, {
        pinned: lines
            .filter((line) => line.productVariantId && line.name)
            .map((line) => ({ id: line.productVariantId, name: line.name }))
    });

    useEffect(() => {
        let active = true;
        storeShelfApi
            .list({ status: "ACTIVE", size: 200 })
            .then((page) => {
                if (active) setShelves(page.content ?? []);
            })
            .catch((loadError) => console.error("Error loading shelves", loadError));
        return () => {
            active = false;
        };
    }, []);

    useEffect(() => {
        if (!slipId) return undefined;
        let active = true;
        shelfReplenishmentApi
            .detail(slipId)
            .then((slip) => {
                if (!active) return;
                if (slip.status !== "DRAFT") {
                    navigate(shelfReplenishmentDetailPath(slip.id), { replace: true });
                    return;
                }
                setShelfId(slip.shelfId ?? "");
                setNote(slip.note ?? "");
                setLines(
                    slip.lines.length > 0
                        ? slip.lines.map((line) => ({
                              key: nextLineKey++,
                              productVariantId: line.productVariantId,
                              name: line.itemName,
                              quantity: String(line.quantity)
                          }))
                        : [emptyLine()]
                );
            })
            .catch((loadError) => {
                if (active) setError(errorMessage(loadError, "Không tải được phiếu nhập kệ."));
            })
            .finally(() => {
                if (active) setLoading(false);
            });
        return () => {
            active = false;
        };
    }, [navigate, slipId]);

    function updateLine(key: number, patch: Partial<FormLine>) {
        setLines((current) => current.map((line) => (line.key === key ? { ...line, ...patch } : line)));
    }

    function buildLines(): ShelfReplenishmentLineInput[] | null {
        const filled = lines.filter((line) => line.productVariantId);
        if (filled.length === 0) {
            setError("Vui lòng chọn ít nhất một mặt hàng.");
            return null;
        }
        const seen = new Set<string>();
        for (const [index, line] of filled.entries()) {
            const quantity = Number(line.quantity);
            if (!Number.isSafeInteger(quantity) || quantity <= 0) {
                setError(`Dòng ${index + 1}: số lượng phải là số nguyên dương.`);
                return null;
            }
            if (seen.has(line.productVariantId)) {
                setError("Không được chọn trùng mặt hàng trong cùng một phiếu.");
                return null;
            }
            seen.add(line.productVariantId);
        }
        return filled.map((line) => ({
            productVariantId: line.productVariantId,
            quantity: Number(line.quantity)
        }));
    }

    async function save(submit: boolean) {
        if (submitting) return;
        const payloadLines = buildLines();
        if (!payloadLines) return;

        setError("");
        setSubmitting(true);
        try {
            let slip;
            if (slipId) {
                slip = await shelfReplenishmentApi.update(slipId, {
                    shelfId: shelfId || null,
                    note: note.trim() || null,
                    lines: payloadLines
                });
                if (submit) {
                    slip = await shelfReplenishmentApi.submit(slipId);
                }
            } else {
                slip = await shelfReplenishmentApi.create({
                    shelfId: shelfId || null,
                    note: note.trim() || null,
                    submit,
                    lines: payloadLines
                });
            }
            navigate(shelfReplenishmentDetailPath(slip.id));
        } catch (saveError) {
            setError(errorMessage(saveError, "Không lưu được phiếu nhập kệ."));
        } finally {
            setSubmitting(false);
        }
    }

    const stockCheckLines = useMemo(() => {
        const byVariant = new Map<string, number>();
        for (const line of lines) {
            const quantity = Number(line.quantity);
            if (!line.productVariantId || !Number.isSafeInteger(quantity) || quantity <= 0) continue;
            byVariant.set(line.productVariantId, (byVariant.get(line.productVariantId) ?? 0) + quantity);
        }
        return Array.from(byVariant.entries()).map(([productVariantId, quantity]) => ({ productVariantId, quantity }));
    }, [lines]);
    const stockCheckKey =
        loading || stockCheckLines.length === 0
            ? ""
            : JSON.stringify({ slipId: slipId ?? null, shelfId: shelfId || null, lines: stockCheckLines });

    useEffect(() => {
        if (!stockCheckKey) return undefined;
        let active = true;
        const timer = window.setTimeout(() => {
            shelfReplenishmentApi
                .checkStock(JSON.parse(stockCheckKey))
                .then((checks) => {
                    if (active) setStockCheckResult({ key: stockCheckKey, checks: checks ?? [] });
                })
                .catch(() => {
                    if (active) setStockCheckResult({ key: stockCheckKey, checks: [] });
                });
        }, 400);
        return () => {
            active = false;
            window.clearTimeout(timer);
        };
    }, [stockCheckKey]);

    const stockShortages =
        stockCheckKey && stockCheckResult.key === stockCheckKey
            ? stockCheckResult.checks.filter((check) => check.shortageQuantity > 0)
            : [];

    function goCreateProductionOrder(check: ShelfStockCheck) {
        const params = new URLSearchParams({
            productVariantId: check.productVariantId,
            suggestedQuantity: String(Math.max(1, Math.ceil(check.shortageQuantity)))
        });
        navigate(`${routePaths.productionOrderCreate}?${params.toString()}`);
    }

    function handleSubmit(event: FormEvent) {
        event.preventDefault();
        void save(true);
    }

    const disabled = loading || submitting;

    return (
        <section className="grid gap-5">
            <InventoryPageHeader
                actions={
                    <Button onClick={() => navigate(routePaths.shelfReplenishments)}>
                        <ArrowLeft aria-hidden="true" size={16} />
                        Danh sách phiếu
                    </Button>
                }
                description="Chọn kệ cần bổ sung và các mặt hàng lấy từ kho. Lưu nháp để điền sau, hoặc gửi ngay để Quản lý duyệt."
                eyebrow="Kho / Phiếu nhập kệ"
                title={isEdit ? "Sửa phiếu nhập kệ" : "Tạo phiếu nhập kệ"}
            />

            <form
                className="grid gap-5 rounded-xl border border-[#e8eef0] bg-white p-5 shadow-pos-card"
                noValidate
                onSubmit={handleSubmit}
            >
                {error ? (
                    <p
                        className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-sm font-semibold text-red-700"
                        role="alert"
                    >
                        {error}
                    </p>
                ) : null}

                <div className="grid gap-4 md:grid-cols-2">
                    <Field label="Kệ nhận hàng">
                        <NativeSelect
                            disabled={disabled}
                            onChange={(event) => setShelfId(event.target.value)}
                            value={shelfId}
                        >
                            <option value="">Tự chọn kệ đang bày mặt hàng</option>
                            {shelves.map((shelf) => (
                                <option key={shelf.id} value={shelf.id}>
                                    {shelf.name} ({shelf.code})
                                </option>
                            ))}
                        </NativeSelect>
                    </Field>
                    <Field label="Ghi chú">
                        <TextInput
                            disabled={disabled}
                            maxLength={500}
                            onChange={(event) => setNote(event.target.value)}
                            placeholder="Ví dụ: bổ sung kệ trước giờ cao điểm"
                            type="text"
                            value={note}
                        />
                    </Field>
                </div>

                <div className="grid gap-3">
                    <div className="flex items-center justify-between">
                        <h2 className="text-base font-black text-[#172317]">Mặt hàng cần đưa lên kệ</h2>
                        <Button
                            disabled={disabled}
                            onClick={() => setLines((current) => [...current, emptyLine()])}
                            size="sm"
                        >
                            <Plus aria-hidden="true" size={14} />
                            Thêm dòng
                        </Button>
                    </div>

                    <div className="overflow-x-auto rounded-xl border border-pos-border">
                        <Table className="min-w-[560px]">
                            <TableHead>
                                <TableRow>
                                    <TableHeaderCell>Mặt hàng</TableHeaderCell>
                                    <TableHeaderCell className="w-40">Số lượng</TableHeaderCell>
                                    <TableHeaderCell className="w-16 text-center">Xóa</TableHeaderCell>
                                </TableRow>
                            </TableHead>
                            <tbody>
                                {lines.map((line) => (
                                    <TableRow key={line.key}>
                                        <TableCell>
                                            <SearchableDropdown
                                                disabled={disabled}
                                                emptyText="Không tìm thấy mặt hàng"
                                                hasMore={variantDropdown.hasMore}
                                                loading={variantDropdown.loading}
                                                onChange={(value) => {
                                                    const suggestion = suggestionByVariant.get(value);
                                                    updateLine(line.key, {
                                                        productVariantId: value,
                                                        name: variantDropdown.findOption(value)?.name ?? "",
                                                        // Chọn tay một mặt hàng có gợi ý: điền số gợi ý nếu chưa sửa số lượng.
                                                        ...(suggestion && line.quantity === "1"
                                                            ? { quantity: String(suggestion.suggestedQuantity) }
                                                            : {})
                                                    });
                                                }}
                                                onLoadMore={variantDropdown.onLoadMore}
                                                onSearch={variantDropdown.onSearch}
                                                options={variantDropdown.options}
                                                placeholder="-- Chọn mặt hàng --"
                                                value={line.productVariantId}
                                            />
                                        </TableCell>
                                        <TableCell>
                                            <TextInput
                                                aria-label="Số lượng"
                                                disabled={disabled}
                                                min={1}
                                                onChange={(event) =>
                                                    updateLine(line.key, { quantity: event.target.value })
                                                }
                                                step={1}
                                                type="number"
                                                value={line.quantity}
                                            />
                                        </TableCell>
                                        <TableCell className="text-center">
                                            <IconButton
                                                aria-label="Xóa dòng"
                                                disabled={disabled || lines.length === 1}
                                                onClick={() =>
                                                    setLines((current) =>
                                                        current.filter((candidate) => candidate.key !== line.key)
                                                    )
                                                }
                                                tone="danger"
                                            >
                                                <Trash2 aria-hidden="true" size={16} />
                                            </IconButton>
                                        </TableCell>
                                    </TableRow>
                                ))}
                            </tbody>
                        </Table>
                    </div>

                    {stockShortages.length > 0 ? (
                        <div className="grid gap-2 rounded-lg border border-amber-200 bg-amber-50 p-3 text-sm font-semibold text-amber-800">
                            <span className="font-black">Kho không đủ hàng để đưa lên kệ</span>
                            <ul className="grid gap-2">
                                {stockShortages.map((check) => (
                                    <li className="flex flex-wrap items-center justify-between gap-2" key={check.productVariantId}>
                                        <span>
                                            {check.itemName}: cần {formatStockCheckQuantity(check.requestedQuantity)}, kho còn{" "}
                                            {formatStockCheckQuantity(check.availableQuantity)}, thiếu{" "}
                                            {formatStockCheckQuantity(check.shortageQuantity)}.{" "}
                                            {check.pendingProductionQuantity > 0
                                                ? `Có các phiếu sản xuất đang chờ ${check.pendingProductionCodes.join(", ")} với ${formatStockCheckQuantity(check.pendingProductionQuantity)} sản phẩm.`
                                                : "Chưa có phiếu sản xuất nào đang chờ."}
                                        </span>
                                        <Button
                                            className="shrink-0"
                                            onClick={() => goCreateProductionOrder(check)}
                                            size="sm"
                                            variant="primary"
                                        >
                                            Tạo phiếu sản xuất
                                        </Button>
                                    </li>
                                ))}
                            </ul>
                        </div>
                    ) : null}
                </div>

                <footer className="flex flex-wrap justify-end gap-3 border-t border-pos-border pt-4">
                    <Button disabled={disabled} onClick={() => void save(false)}>
                        Lưu nháp
                    </Button>
                    <Button disabled={disabled} type="submit" variant="primary">
                        {submitting ? "Đang lưu..." : "Lưu và gửi duyệt"}
                    </Button>
                </footer>
            </form>
        </section>
    );
}
