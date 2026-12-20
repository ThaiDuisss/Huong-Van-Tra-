import { StockQuantityInput } from "../components/StockQuantityInput";
import { Plus, Trash2 } from "lucide-react";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Link, useLocation, useNavigate, useParams } from "react-router-dom";

import { useAuthorization } from "../../../auth/useAuthorization";
import { TablePagination } from "../../../components/shared/list/TablePagination";
import { Button, IconButton } from "../../../components/ui/Button";
import { buttonClassName } from "../../../components/ui/button-styles";
import { Field, TextInput } from "../../../components/ui/Field";
import { Table, TableCell, TableHead, TableHeaderCell, TableRow } from "../../../components/ui/Table";
import { goodsReceiptApi } from "../services/goodsReceipt.api";
import { supplierApi } from "../../manufacturing/services/supplier.api";
import { inventoryLocationApi } from "../services/inventoryLocation.api";
import { unitApi } from "../../product/services/unit.api";
import type { Unit } from "../../product/types/product.types";
import { useLookupDropdown } from "../../manufacturing/components/shared/useLookupDropdown";
import type {
    GoodsReceiptCreateInput,
    GoodsReceiptDetail,
    GoodsReceiptMaterialOption,
    GoodsReceiptPendingMaterial,
    GoodsReceiptOptions
} from "../types/goods-receipt.types";
import { formatStockQuantity, todayVietnamInputDate } from "../utils/inventory-format";
import { useReplenishmentSuggestions } from "../components/useReplenishmentSuggestions";
import { SearchableDropdown } from "../../manufacturing/components/shared/SearchableDropdown";
import type { LookupItem } from "../../manufacturing/components/shared/SearchableDropdown";

interface CreateLine {
    id: string;
    materialId: string;
    savedMaterialName?: string;
    savedUnitName?: string;
    unitId: string;
    note: string;
    orderedQuantity: number;
    acceptedPendingQuantity?: number;
    pendingSuggestionDismissed?: boolean;
}

function emptyLine(materialId = "", unitId = ""): CreateLine {
    return {
        id: `line-${Date.now()}-${Math.random().toString(36).substring(2, 7)}`,
        materialId,
        unitId,
        note: "",
        orderedQuantity: 10
    };
}

const EDITABLE_STATUSES = new Set(["DRAFT", "REJECTED"]);

export function GoodsReceiptCreatePage() {
    const navigate = useNavigate();
    // Có receiptId trên URL (/receipts/:receiptId/edit) => chế độ chỉnh sửa phiếu DRAFT/REJECTED
    const { receiptId } = useParams<{ receiptId: string }>();
    const isEdit = Boolean(receiptId);
    // Phiếu truyền sẵn từ trang chi tiết (router state) — có thì dùng luôn, không gọi lại API.
    // F5 / mở link trực tiếp / đi từ danh sách thì không có state => vẫn tải theo receiptId.
    const location = useLocation();
    const [prefetchedReceipt] = useState(
        () => (location.state as { receipt?: GoodsReceiptDetail } | null)?.receipt
    );
    const [prefillItems] = useState(
        () =>
            !isEdit
                ? (
                      location.state as {
                          prefillItems?: Array<{ inventoryItemId: string; quantity?: number }>;
                      } | null
                  )?.prefillItems
                : undefined
    );
    const [prefillSupplier] = useState(
        () =>
            !isEdit
                ? (
                      location.state as {
                          prefillSupplier?: { id: string; name: string };
                      } | null
                  )?.prefillSupplier
                : undefined
    );
    const [loadingReceipt, setLoadingReceipt] = useState(isEdit);
    const [receiptCode, setReceiptCode] = useState("");
    const [rejectionReason, setRejectionReason] = useState("");
    const [editBlocked, setEditBlocked] = useState(false);
    // Keycloak subject của người tạo phiếu (null khi tạo mới / chưa tải xong)
    const [receiptCreatorId, setReceiptCreatorId] = useState<string | null>(null);
    const { isSuperAdmin, keycloakSubject } = useAuthorization();
    const editForbidden = receiptCreatorId !== null && !isSuperAdmin() && receiptCreatorId !== keycloakSubject;
    const [options, setOptions] = useState<GoodsReceiptOptions>({
        locations: [],
        materials: [],
        suppliers: []
    });
    const [loadingMaterials, setLoadingMaterials] = useState(false);
    const [submitting, setSubmitting] = useState(false);
    const [error, setError] = useState("");

    const [materialSearch, setMaterialSearch] = useState("");
    const [allUnits, setAllUnits] = useState<Unit[]>([]);

    useEffect(() => {
        let active = true;
        unitApi
            .listAll()
            .then((units) => {
                if (active) setAllUnits(units);
            })
            .catch(() => {
                // fallback: hiển thị đơn vị mặc định của nguyên liệu nếu không tải được danh sách ĐVT
            });
        return () => {
            active = false;
        };
    }, []);

    const unitById = useMemo(() => {
        const map = new Map<string, Unit>();
        for (const u of allUnits) {
            if (u?.id != null) {
                map.set(String(u.id), u);
            }
        }
        return map;
    }, [allUnits]);

    // Chỉ cho phép chọn đơn vị gốc của nguyên liệu hoặc đơn vị con/dẫn xuất từ đơn vị gốc đó
    const getAllowedUnitOptions = useCallback(
        (baseUnitId?: string, fallbackName?: string): LookupItem[] => {
            if (!baseUnitId) return [];
            const isSelfOrChild = (unit: Unit): boolean => {
                let currentId: string | null | undefined = String(unit.id);
                const visited = new Set<string>();
                while (currentId && !visited.has(currentId)) {
                    if (currentId === baseUnitId) return true;
                    visited.add(currentId);
                    const node = unitById.get(currentId);
                    if (!node) return false;
                    currentId = node.baseUnitId != null ? String(node.baseUnitId) : null;
                }
                return false;
            };
            const matched = allUnits
                .filter((u) => u.status === "ACTIVE")
                .filter(isSelfOrChild)
                .map((u) => ({
                    id: String(u.id),
                    name: u.symbol ? `${u.name} (${u.symbol})` : u.name
                }));
            if (matched.length === 0 && fallbackName && !unitById.has(baseUnitId)) {
                return [{ id: baseUnitId, name: fallbackName }];
            }
            return matched;
        },
        [allUnits, unitById]
    );

    // Phân trang danh sách dòng nguyên liệu
    const [page, setPage] = useState(1);
    const [pageSize, setPageSize] = useState(5);

    const [form, setForm] = useState({
        expectedDate: todayVietnamInputDate(),
        note: "",
        purchaseOrderCode: "",
        receivingLocationId: "",
        supplierId: prefillSupplier?.id ?? ""
    });

    const [lines, setLines] = useState<CreateLine[]>(() =>
        prefillItems && prefillItems.length > 0
            ? prefillItems.map((item) => ({
                  ...emptyLine(item.inventoryItemId),
                  orderedQuantity: item.quantity && item.quantity > 0 ? item.quantity : 10
              }))
            : [emptyLine()]
    );

    // Dropdown NCC & kho: lookup phân trang (chỉ id + name), tải thêm khi cuộn
    const [selectedSupplier, setSelectedSupplier] = useState<LookupItem | null>(
        () => prefillSupplier ?? null
    );
    const [selectedLocation, setSelectedLocation] = useState<LookupItem | null>(null);
    const supplierDropdown = useLookupDropdown(supplierApi.lookup, { pinned: [selectedSupplier] });
    const lookupWarehouseLocations = useCallback(
        (search: string, page: number, size: number) =>
            inventoryLocationApi.lookupLocations(search, page, size, { type: "WAREHOUSE" }),
        []
    );
    const locationDropdown = useLookupDropdown(lookupWarehouseLocations, { pinned: [selectedLocation] });
    const { findOption: findSupplierOption } = supplierDropdown;

    // Trả về danh sách nguyên liệu khả dụng cho 1 dòng cụ thể (loại bỏ các nguyên liệu đã được chọn ở các dòng khác)
    const getAvailableMaterialOptions = useCallback(
        (currentLineId: string, currentMaterialId: string): LookupItem[] => {
            const q = materialSearch.toLowerCase().trim();
            const otherSelectedIds = new Set(
                lines
                    .filter((l) => l.id !== currentLineId && Boolean(l.materialId))
                    .map((l) => l.materialId)
            );

            return (options.materials || [])
                .filter((m) => Boolean(m && m.id))
                .filter((m) => m.id === currentMaterialId || !otherSelectedIds.has(m.id))
                .filter(
                    (m) =>
                        !q ||
                        (m.name || "").toLowerCase().includes(q) ||
                        (m.skuCode || "").toLowerCase().includes(q)
                )
                .map((m) => ({
                    id: String(m.id),
                    name: m.skuCode ? `${m.name} (${m.skuCode})` : m.name
                }));
        },
        [lines, options.materials, materialSearch]
    );

    // Kiểm tra xem tất cả nguyên liệu của NCC đã được chọn hết chưa
    const isAllMaterialsSelected = useMemo(() => {
        if (!options.materials || options.materials.length === 0) return false;
        const selectedIds = new Set(lines.map((l) => l.materialId).filter(Boolean));
        return options.materials.every((m) => selectedIds.has(m.id));
    }, [options.materials, lines]);

    // Chưa chọn kho thì mặc định kho đầu tiên của danh sách
    const receivingLocationId = form.receivingLocationId || locationDropdown.options[0]?.id || "";

    const [pendingState, setPendingState] = useState<{ locationId: string; byMaterial: Record<string, GoodsReceiptPendingMaterial>; failed?: boolean }>({
        locationId: "",
        byMaterial: {}
    });
    const pendingByMaterial = pendingState.locationId === receivingLocationId ? pendingState.byMaterial : {};

    useEffect(() => {
        if (!receivingLocationId) return undefined;
        let active = true;
        goodsReceiptApi
            .getPendingMaterials(receivingLocationId, receiptId)
            .then((rows) => {
                if (!active) return;
                const byMaterial: Record<string, GoodsReceiptPendingMaterial> = {};
                rows.forEach((row) => {
                    byMaterial[row.inventoryItemId] = row;
                });
                setPendingState({ locationId: receivingLocationId, byMaterial });
            })
            .catch((err: unknown) => {
                if (!active) return;
                setPendingState({ locationId: receivingLocationId, byMaterial: {}, failed: true });
                console.error("[GoodsReceiptCreatePage] Lỗi tải số nguyên liệu còn thiếu:", err);
            });
        return () => {
            active = false;
        };
    }, [receivingLocationId, receiptId]);

    const getUnitFactor = useCallback(
        (unitId?: string): number | null => {
            if (!unitId) return null;
            let factor = 1;
            let currentId: string | null = unitId;
            const visited = new Set<string>();
            while (currentId && !visited.has(currentId)) {
                visited.add(currentId);
                const node = unitById.get(currentId);
                if (!node) return null;
                if (node.baseUnitId == null) return factor;
                const rate = Number(node.conversionRate);
                if (!rate || rate <= 0) return null;
                factor *= rate;
                currentId = String(node.baseUnitId);
            }
            return null;
        },
        [unitById]
    );

    function toLineUnitQuantity(pending: number, materialUnitId?: string, lineUnitId?: string): number | null {
        if (!lineUnitId || !materialUnitId || lineUnitId === materialUnitId) return pending;
        const materialFactor = getUnitFactor(materialUnitId);
        const lineFactor = getUnitFactor(lineUnitId);
        if (!materialFactor || !lineFactor) return null;
        return Math.ceil((pending * materialFactor / lineFactor) * 10000) / 10000;
    }

    function acceptPendingSuggestion(line: CreateLine, pending: number, suggested: number) {
        updateLine(line.id, {
            orderedQuantity: Math.max(line.orderedQuantity, suggested),
            acceptedPendingQuantity: pending
        });
    }

    const handleSupplierChange = useCallback((supplierId: string) => {
        setForm((cur) => ({ ...cur, supplierId }));
        setSelectedSupplier(findSupplierOption(supplierId));
        setError("");

        if (!supplierId) {
            setOptions((cur) => ({
                ...cur,
                materials: []
            }));
            setLines([emptyLine("")]);
            setPage(1);
            return;
        }

        setLoadingMaterials(true);
        void goodsReceiptApi
            .getGoodsReceiptOptions(supplierId)
            .then((response) => {
                setOptions((cur) => ({
                    ...cur,
                    materials: response.materials
                }));
                const firstMat = response.materials[0];
                setLines([emptyLine(firstMat?.id || "", firstMat?.unitId || "")]);
                setPage(1);
            })
            .catch((err: unknown) => {
                console.error("[GoodsReceiptCreatePage] Lỗi tải nguyên liệu của NCC:", err);
                setError(
                    err instanceof Error
                        ? err.message
                        : "Không thể tải danh sách nguyên liệu của nhà cung cấp này."
                );
            })
            .finally(() => {
                setLoadingMaterials(false);
            });
    }, [findSupplierOption]);

    const autoSelectedSupplierRef = useRef(false);
    useEffect(() => {
        if (
            !isEdit &&
            !autoSelectedSupplierRef.current &&
            !form.supplierId &&
            (!prefillItems || prefillItems.length === 0) &&
            supplierDropdown.options.length > 0
        ) {
            autoSelectedSupplierRef.current = true;
            handleSupplierChange(supplierDropdown.options[0].id);
        }
    }, [isEdit, form.supplierId, prefillItems, supplierDropdown.options, handleSupplierChange]);

    // Nạp danh sách nguyên liệu của NCC được prefill từ màn hình cảnh báo/giám sát (giữ nguyên lines đã prefill)
    useEffect(() => {
        if (isEdit || !prefillSupplier?.id) return undefined;
        let active = true;
        setLoadingMaterials(true);
        void goodsReceiptApi
            .getGoodsReceiptOptions(prefillSupplier.id)
            .then((response) => {
                if (active) {
                    setOptions((cur) => ({ ...cur, materials: response.materials }));
                }
            })
            .catch((err: unknown) => {
                if (active) {
                    setError(
                        err instanceof Error
                            ? err.message
                            : "Không thể tải danh sách nguyên liệu của nhà cung cấp."
                    );
                }
            })
            .finally(() => {
                if (active) setLoadingMaterials(false);
            });
        return () => {
            active = false;
        };
    }, [isEdit, prefillSupplier]);

    // Chế độ chỉnh sửa: nạp phiếu hiện có + danh sách nguyên liệu của NCC (không reset dòng như khi đổi NCC)
    useEffect(() => {
        if (!receiptId) return undefined;
        let active = true;

        void (async () => {
            try {
                const receipt = prefetchedReceipt?.id === receiptId
                    ? prefetchedReceipt
                    : await goodsReceiptApi.getGoodsReceipt(receiptId);
                if (!active) return;

                setReceiptCode(receipt.code);
                setReceiptCreatorId(receipt.createdBy.id);
                if (!EDITABLE_STATUSES.has(receipt.status)) {
                    setEditBlocked(true);
                    setError("Chỉ có thể chỉnh sửa phiếu nhập kho ở trạng thái Bản nháp hoặc Từ chối.");
                    return;
                }

                setRejectionReason(
                    receipt.status === "REJECTED"
                        ? receipt.auditEvents.find((event) => event.type === "Từ chối" || event.type === "REJECT")?.reason ?? ""
                        : ""
                );
                setForm({
                    expectedDate: receipt.expectedDate
                        ? receipt.expectedDate.split("T")[0]
                        : todayVietnamInputDate(),
                    note: receipt.note ?? "",
                    purchaseOrderCode: receipt.purchaseOrderCode ?? "",
                    receivingLocationId: receipt.receivingLocation.id,
                    supplierId: receipt.supplier.id
                });
                setSelectedSupplier({ id: receipt.supplier.id, name: receipt.supplier.name });
                setSelectedLocation({ id: receipt.receivingLocation.id, name: receipt.receivingLocation.name });
                setLines(
                    receipt.lines.length > 0
                        ? receipt.lines.map((line) => ({
                            ...emptyLine(line.materialId, line.unitId ?? ""),
                            savedMaterialName: line.materialName,
                            savedUnitName: line.unit,
                            note: line.qc.inspectionNote ?? "",
                            orderedQuantity: line.orderedQuantity ?? 0
                        }))
                        : [emptyLine()]
                );

                if (receipt.supplier.id) {
                    setLoadingMaterials(true);
                    // Lỗi tải nguyên liệu chỉ báo lỗi, không khóa form (phiếu đã tải được)
                    try {
                        const response = await goodsReceiptApi.getGoodsReceiptOptions(receipt.supplier.id);
                        if (active) {
                            setOptions((cur) => ({ ...cur, materials: response.materials }));
                        }
                    } catch (materialError) {
                        if (active) {
                            setError(
                                materialError instanceof Error
                                    ? materialError.message
                                    : "Không thể tải danh sách nguyên liệu của nhà cung cấp."
                            );
                        }
                    }
                }
            } catch (err) {
                if (active) {
                    setEditBlocked(true);
                    setError(err instanceof Error ? err.message : "Không thể tải phiếu nhập kho cần chỉnh sửa.");
                }
            } finally {
                if (active) {
                    setLoadingReceipt(false);
                    setLoadingMaterials(false);
                }
            }
        })();

        return () => {
            active = false;
        };
    }, [receiptId, prefetchedReceipt]);

    // Số lượng gợi ý theo ngưỡng tồn, dùng để điền sẵn khi chọn nguyên liệu (danh sách cảnh báo nằm ở trang ngưỡng tồn).
    const purchaseSuggestions = useReplenishmentSuggestions("PURCHASE");

    const totals = useMemo(() => {
        const totalOrderedQuantity = lines.reduce(
            (sum, l) => sum + (Number(l.orderedQuantity) || 0),
            0
        );
        return {
            totalLines: lines.length,
            totalOrderedQuantity
        };
    }, [lines]);

    function getMaterial(materialId: string): GoodsReceiptMaterialOption | undefined {
        return options.materials.find((m) => m.id === materialId);
    }

    function addLine() {
        if (!form.supplierId) {
            setError("Vui lòng chọn Nhà cung cấp trước khi thêm nguyên liệu.");
            return;
        }
        if (options.materials.length === 0) {
            setError("Nhà cung cấp đã chọn chưa có nguyên liệu nào để thêm.");
            return;
        }

        const selectedIds = new Set(lines.map((l) => l.materialId).filter(Boolean));
        const nextAvailable = options.materials.find((m) => !selectedIds.has(m.id));

        if (!nextAvailable && options.materials.length > 0 && lines.length >= options.materials.length) {
            setError("Tất cả nguyên liệu của nhà cung cấp này đã được thêm vào danh sách.");
            return;
        }

        const newLine = emptyLine(nextAvailable ? nextAvailable.id : "");
        const nextLines = [...lines, newLine];
        setLines(nextLines);
        setError("");

        // Chuyển tới trang chứa dòng vừa thêm
        const targetPage = Math.ceil(nextLines.length / pageSize);
        setPage(targetPage);
    }

    function removeLine(id: string) {
        if (lines.length <= 1) return;
        const nextLines = lines.filter((l) => l.id !== id);
        setLines(nextLines);
        const nextTotalPages = Math.max(1, Math.ceil(nextLines.length / pageSize));
        if (page > nextTotalPages) {
            setPage(nextTotalPages);
        }
    }

    function updateLine(id: string, patch: Partial<CreateLine>) {
        setLines((cur) =>
            cur.map((l) => (l.id === id ? { ...l, ...patch } : l))
        );
    }

    function renderPendingSuggestion(line: CreateLine, material?: GoodsReceiptMaterialOption) {
        const row = pendingByMaterial[line.materialId];
        if (!row || line.acceptedPendingQuantity || line.pendingSuggestionDismissed) return null;
        const baseUnitName = material?.unit ?? "";
        const suggested = toLineUnitQuantity(row.suggestedQuantity, material?.unitId, line.unitId || material?.unitId);
        return (
            <div className="flex items-center justify-between gap-3 rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-left text-xs font-semibold text-amber-800">
                <span>
                    Còn thiếu {formatStockQuantity(row.pendingQuantity)} {baseUnitName} · Đang chờ nhập {formatStockQuantity(row.incomingQuantity)} {baseUnitName} · Đề xuất nhập thêm {formatStockQuantity(row.suggestedQuantity)} {baseUnitName}.
                    {suggested == null && row.suggestedQuantity > 0 && " Chọn đơn vị gốc để áp dụng gợi ý."}
                </span>
                <div className="flex shrink-0 gap-2">
                    {suggested != null && suggested > line.orderedQuantity ? (
                        <Button
                            size="sm"
                            variant="primary"
                            onClick={() => acceptPendingSuggestion(line, row.suggestedQuantity, suggested)}
                        >
                            Đồng ý
                        </Button>
                    ) : null}
                    <Button
                        size="sm"
                        onClick={() => updateLine(line.id, { pendingSuggestionDismissed: true })}
                    >
                        Bỏ qua
                    </Button>
                </div>
            </div>
        );
    }

    async function handleSave(submit: boolean) {
        setError("");

        if (!form.supplierId) {
            setError("Vui lòng chọn Nhà cung cấp.");
            return;
        }

        if (!receivingLocationId) {
            setError("Vui lòng chọn Kho nhận hàng.");
            return;
        }

        if (lines.length === 0) {
            setError("Vui lòng thêm ít nhất một nguyên liệu cần nhập.");
            return;
        }

        for (const line of lines) {
            if (!line.materialId) {
                setError("Vui lòng chọn nguyên liệu cho tất cả các dòng.");
                return;
            }
            if (!line.orderedQuantity || line.orderedQuantity <= 0) {
                setError("Số lượng đặt của nguyên liệu phải lớn hơn 0.");
                return;
            }
        }

        // Kiểm tra xem có trùng lặp nguyên liệu không
        const matSet = new Set<string>();
        for (const line of lines) {
            if (matSet.has(line.materialId)) {
                setError("Có nguyên liệu bị trùng lặp trong danh sách. Vui lòng kiểm tra lại.");
                return;
            }
            matSet.add(line.materialId);
        }

        const payload: GoodsReceiptCreateInput = {
            deliveryPerson: "",
            evidence: [],
            lines: lines.map((l) => ({
                countryOfOrigin: "Việt Nam",
                expiryDate: "",
                initialDamagedQuantity: 0,
                manufacturedAt: "",
                materialId: l.materialId,
                orderedQuantity: l.orderedQuantity,
                receivedQuantity: l.orderedQuantity,
                supplierLot: l.note,
                unitId: l.unitId || undefined,
                acceptedPendingQuantity: l.acceptedPendingQuantity
            })),
            note: form.note || undefined,
            outsidePo: !form.purchaseOrderCode,
            purchaseOrderCode: form.purchaseOrderCode || undefined,
            receivedAt: form.expectedDate,
            receivingLocationId,
            submit,
            supplierId: form.supplierId
        };

        try {
            setSubmitting(true);
            const saved = receiptId
                ? await goodsReceiptApi.updateGoodsReceipt(receiptId, payload)
                : await goodsReceiptApi.createGoodsReceipt(payload);
            navigate(`/management/inventory/receipts/${saved.id}`);
        } catch (err) {
            setError(
                err instanceof Error
                    ? err.message
                    : isEdit
                        ? "Không thể cập nhật phiếu nhập nguyên liệu."
                        : "Không thể tạo phiếu nhập nguyên liệu."
            );
        } finally {
            setSubmitting(false);
        }
    }

    // Tính toán phân trang
    const totalPages = Math.max(1, Math.ceil(lines.length / pageSize));
    const safePage = Math.min(page, totalPages);
    const startIndex = (safePage - 1) * pageSize;
    const paginatedLines = lines.slice(startIndex, startIndex + pageSize);

    return (
        <section className="grid gap-4">
            <header className="flex flex-col gap-2">
                <div className="flex flex-col gap-2 lg:flex-row lg:items-center lg:justify-between">
                    <div>
                        <h1 className="text-2xl font-black text-[#172317]">
                            {isEdit
                                ? `Chỉnh sửa phiếu nhập ${receiptCode}`.trim()
                                : "Tạo phiếu nhập nguyên liệu "}
                        </h1>
                        <p className="text-sm font-semibold text-[#697684]">
                            Giai đoạn 1: Lập kế hoạch tiếp nhận nguyên liệu từ Nhà cung cấp. Thông tin thực nhận, Lô và QC sẽ được ghi nhận khi hàng về kho.
                        </p>
                    </div>
                    <Link
                        className={buttonClassName({ size: "sm" })}
                        to={receiptId ? `/management/inventory/receipts/${receiptId}` : "/management/inventory/receipts"}
                    >
                        Hủy & Quay lại
                    </Link>
                </div>
            </header>

            {error ? (
                <div className="rounded-xl border border-red-200 bg-red-50 px-4 py-3 text-sm font-bold text-red-700">
                    {error}
                </div>
            ) : null}

            {editForbidden ? (
                <div className="rounded-xl border border-red-200 bg-red-50 px-4 py-3 text-sm font-bold text-red-700">
                    Chỉ ADMIN hoặc người tạo phiếu mới được chỉnh sửa phiếu nhập kho này.
                </div>
            ) : null}

            {isEdit && loadingReceipt ? (
                <div className="rounded-lg border border-blue-200 bg-blue-50 p-3 text-xs font-bold text-blue-800">
                    Đang tải phiếu nhập kho...
                </div>
            ) : null}

            {rejectionReason ? (
                <div className="rounded-xl border border-amber-200 bg-amber-50 px-4 py-3 text-sm font-semibold text-amber-800">
                    Phiếu đã bị từ chối với lý do: <strong>{rejectionReason}</strong>. Sau khi lưu, phiếu sẽ quay về trạng thái Bản nháp.
                </div>
            ) : null}

            {/* THÔNG TIN CHUNG */}
            <div className="grid gap-4 rounded-xl border border-[#e8eef0] bg-white p-5 shadow-pos-card">
                <h2 className="text-base font-black text-[#172317] border-b border-[#eef2f0] pb-2">
                    1. Thông tin phiếu nhập
                </h2>
                <div className="grid gap-4 md:grid-cols-2 lg:grid-cols-4">
                    <div className="grid gap-1.5 text-xs font-black text-[#536078]">
                        <span>Nhà cung cấp <span className="text-red-500">*</span></span>
                        <SearchableDropdown
                            value={form.supplierId}
                            onChange={handleSupplierChange}
                            options={supplierDropdown.selectableOptions}
                            selectedName={selectedSupplier?.id === form.supplierId ? selectedSupplier.name : undefined}
                            onSearch={supplierDropdown.onSearch}
                            onLoadMore={supplierDropdown.onLoadMore}
                            hasMore={supplierDropdown.hasMore}
                            loading={supplierDropdown.loading}
                            placeholder="Chọn nhà cung cấp..."
                            emptyText="Không tìm thấy nhà cung cấp"
                        />
                    </div>

                    <div className="grid gap-1.5 text-xs font-black text-[#536078]">
                        <span>Kho nhận hàng <span className="text-red-500">*</span></span>
                        <SearchableDropdown
                            value={receivingLocationId}
                            onChange={(val) => {
                                setForm((cur) => ({
                                    ...cur,
                                    receivingLocationId: val
                                }));
                                setLines((cur) => cur.map((l) => ({ ...l, acceptedPendingQuantity: undefined, pendingSuggestionDismissed: undefined })));
                            }}
                            options={locationDropdown.options}
                            onSearch={locationDropdown.onSearch}
                            onLoadMore={locationDropdown.onLoadMore}
                            hasMore={locationDropdown.hasMore}
                            loading={locationDropdown.loading}
                            placeholder="Chọn kho nhận hàng..."
                            emptyText="Không tìm thấy kho hàng"
                        />
                    </div>

                    <Field label="Ngày dự kiến giao">
                        <TextInput
                            onChange={(e) =>
                                setForm((cur) => ({
                                    ...cur,
                                    expectedDate: e.target.value
                                }))
                            }
                            type="date"
                            value={form.expectedDate}
                        />
                    </Field>

                    {/* <label className="grid gap-1.5 text-xs font-black text-[#536078]">
                        Mã đơn đặt hàng (PO)
                        <input
                            className="h-10 rounded-lg border border-[#dce5e1] px-3 text-sm font-bold text-[#172317] outline-none focus:border-[#159734]"
                            placeholder="Ví dụ: PO-2026-001 (Nếu có)"
                            onChange={(e) =>
                                setForm((cur) => ({
                                    ...cur,
                                    purchaseOrderCode: e.target.value
                                }))
                            }
                            value={form.purchaseOrderCode}
                        />
                    </label> */}

                    <Field className="md:col-span-2 lg:col-span-4" label="Ghi chú phiếu">
                        <TextInput
                            placeholder="Ghi chú về lô hàng, phương thức vận chuyển hoặc điều kiện đặc biệt..."
                            onChange={(e) =>
                                setForm((cur) => ({
                                    ...cur,
                                    note: e.target.value
                                }))
                            }
                            value={form.note}
                        />
                    </Field>
                </div>
            </div>

            {/* DANH SÁCH NGUYÊN LIỆU */}
            <div className="grid gap-4 rounded-xl border border-[#e8eef0] bg-white p-5 shadow-pos-card">
                <div className="flex items-center justify-between border-b border-[#eef2f0] pb-2">
                    <div>
                        <h2 className="text-base font-black text-[#172317]">
                            2. Danh sách nguyên liệu dự kiến nhập
                        </h2>
                        <p className="text-xs font-semibold text-[#697684]">
                            Chỉ chọn các nguyên liệu do nhà cung cấp đã chọn cung cấp (mỗi nguyên liệu chỉ được chọn một lần).
                        </p>
                    </div>
                    <Button
                        disabled={!form.supplierId || loadingMaterials || isAllMaterialsSelected}
                        onClick={addLine}
                        size="sm"
                        title={isAllMaterialsSelected ? "Đã chọn tất cả nguyên liệu của nhà cung cấp này" : "Thêm nguyên liệu"}
                    >
                        <Plus size={15} />
                        Thêm dòng {options.materials.length > 0 ? `(${lines.length}/${options.materials.length})` : ""}
                    </Button>
                </div>

                {!form.supplierId ? (
                    <div className="rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs font-bold text-amber-800">
                        ⚠️ Vui lòng chọn <strong>Nhà cung cấp</strong> ở mục 1 trước để tải và chọn danh sách nguyên liệu.
                    </div>
                ) : loadingMaterials ? (
                    <div className="rounded-lg border border-blue-200 bg-blue-50 p-3 text-xs font-bold text-blue-800">
                        ⏳ Đang tải danh sách nguyên liệu từ nhà cung cấp...
                    </div>
                ) : options.materials.length === 0 ? (
                    <div className="rounded-lg border border-red-200 bg-red-50 p-3 text-xs font-bold text-red-700">
                        ⚠️ Nhà cung cấp này hiện chưa có nguyên liệu nào được liên kết trong hệ thống.
                    </div>
                ) : null}

                {pendingState.locationId === receivingLocationId && pendingState.failed && (
                    <p role="alert" className="text-sm text-amber-800">Chưa lấy được gợi ý nhập nguyên liệu. Số lượng đã nhập được giữ nguyên.</p>
                )}
                <div className="overflow-x-auto">
                    <Table className="min-w-[750px]">
                        <TableHead>
                            <TableRow>
                                <TableHeaderCell className="w-12">#</TableHeaderCell>
                                <TableHeaderCell className="w-[300px] min-w-[260px]">Nguyên liệu <span className="text-red-500">*</span></TableHeaderCell>
                                <TableHeaderCell className="w-40">ĐVT</TableHeaderCell>
                                <TableHeaderCell className="text-right w-44">Số lượng đặt <span className="text-red-500">*</span></TableHeaderCell>
                                <TableHeaderCell className="min-w-[420px]">Ghi chú dòng</TableHeaderCell>
                                <TableHeaderCell className="text-center w-16">Xóa</TableHeaderCell>
                            </TableRow>
                        </TableHead>
                        <tbody>
                            {paginatedLines.map((line, index) => {
                                const globalIndex = startIndex + index;
                                const material = getMaterial(line.materialId);
                                const isMaterialDisabled = !form.supplierId || loadingMaterials || options.materials.length === 0;
                                const lineMaterialOptions = getAvailableMaterialOptions(line.id, line.materialId);

                                return (
                                    <TableRow key={line.id}>
                                        <TableCell className="text-xs font-bold text-[#697684]">
                                            {globalIndex + 1}
                                        </TableCell>
                                        <TableCell className="w-[300px] min-w-[260px]">
                                            <SearchableDropdown
                                                selectedName={line.savedMaterialName}
                                                value={line.materialId}
                                                onChange={(val) => {
                                                    const suggestion = purchaseSuggestions.suggestions.find(
                                                        (row) => row.inventoryItemId === val
                                                    );
                                                    const nextMat = getMaterial(val);
                                                    updateLine(line.id, {
                                                        materialId: val,
                                                        savedMaterialName: undefined,
                                                        savedUnitName: undefined,
                                                        unitId: nextMat?.unitId ?? "",
                                                        acceptedPendingQuantity: undefined,
                                                        pendingSuggestionDismissed: undefined,
                                                        // Chọn tay nguyên liệu có gợi ý: điền số gợi ý nếu chưa sửa số lượng.
                                                        ...(suggestion && line.orderedQuantity === emptyLine().orderedQuantity
                                                            ? { orderedQuantity: suggestion.suggestedQuantity }
                                                            : {})
                                                    });
                                                }}
                                                options={lineMaterialOptions}
                                                onSearch={setMaterialSearch}
                                                onLoadMore={() => { }}
                                                hasMore={false}
                                                loading={loadingMaterials}
                                                placeholder={
                                                    !form.supplierId
                                                        ? "Vui lòng chọn NCC trước"
                                                        : loadingMaterials
                                                            ? "Đang tải nguyên liệu..."
                                                            : options.materials.length === 0
                                                                ? "Không có nguyên liệu"
                                                                : "Chọn nguyên liệu..."
                                                }
                                                emptyText="Không tìm thấy nguyên liệu"
                                                disabled={isMaterialDisabled}
                                            />
                                        </TableCell>
                                        <TableCell className="min-w-[160px]">
                                            <SearchableDropdown
                                                selectedName={line.savedUnitName}
                                                value={line.unitId || material?.unitId || ""}
                                                onChange={(val) =>
                                                    updateLine(line.id, {
                                                        unitId: val,
                                                        acceptedPendingQuantity: undefined,
                                                        pendingSuggestionDismissed: undefined,
                                                        savedUnitName: undefined
                                                    })
                                                }
                                                options={getAllowedUnitOptions(material?.unitId, material?.unit)}
                                                onSearch={() => { }}
                                                onLoadMore={() => { }}
                                                hasMore={false}
                                                loading={false}
                                                placeholder={material?.unit || "Chọn ĐVT"}
                                                emptyText="Không có đơn vị phù hợp"
                                                disabled={isMaterialDisabled || !line.materialId}
                                            />
                                        </TableCell>
                                        <TableCell className="text-right">
                                            <StockQuantityInput
                                                className="text-right"
                                                disabled={isMaterialDisabled || !line.materialId}
                                                min="0.01"
                                                step="any"
                                                onValueChange={(raw) =>
                                                    updateLine(line.id, {
                                                        acceptedPendingQuantity: undefined,
                                                        orderedQuantity: Number(raw) || 0
                                                    })
                                                }
                                                value={line.orderedQuantity || ""}
                                            />
                                        </TableCell>
                                        <TableCell className="min-w-[420px]">
                                            {renderPendingSuggestion(line, material) ?? (
                                            <TextInput
                                                disabled={isMaterialDisabled || !line.materialId}
                                                placeholder="Quy cách bao gói, yêu cầu..."
                                                onChange={(e) =>
                                                    updateLine(line.id, {
                                                        note: e.target.value
                                                    })
                                                }
                                                value={line.note}
                                            />
                                            )}
                                            {line.acceptedPendingQuantity ? (
                                                <p className="mt-1 text-left text-xs font-semibold text-[#159734]">
                                                    Đã áp dụng gợi ý {formatStockQuantity(line.acceptedPendingQuantity)} {material?.unit ?? ""}.
                                                </p>
                                            ) : null}
                                        </TableCell>
                                        <TableCell className="text-center">
                                            <IconButton
                                                aria-label="Xóa dòng"
                                                disabled={lines.length <= 1}
                                                onClick={() => removeLine(line.id)}
                                                title="Xóa dòng"
                                                tone="danger"
                                            >
                                                <Trash2 size={16} />
                                            </IconButton>
                                        </TableCell>
                                    </TableRow>
                                );
                            })}
                        </tbody>
                    </Table>
                </div>

                {/* PHÂN TRANG DANH SÁCH NGUYÊN LIỆU */}
                <TablePagination
                    itemLabel="dòng"
                    onPageChange={(nextPage) => setPage(nextPage + 1)}
                    onPageSizeChange={(size) => {
                        setPageSize(size);
                        setPage(1);
                    }}
                    page={safePage - 1}
                    pageSize={pageSize}
                    pageSizeOptions={[5, 10, 20]}
                    totalItems={lines.length}
                    totalPages={totalPages}
                />

                {/* TỔNG KẾT DÒNG */}
                <div className="flex flex-wrap items-center justify-between gap-3 rounded-lg bg-[#f8fbf8] p-3 border border-[#e8f2e9]">
                    <span className="text-xs font-bold text-[#536078]">
                        Tổng số dòng nguyên liệu: <strong className="text-[#172317]">{totals.totalLines}</strong>
                    </span>
                    <span className="text-sm font-bold text-[#315f3c]">
                        Tổng số lượng đặt hàng: <strong className="text-base font-black text-[#159734]">{formatStockQuantity(totals.totalOrderedQuantity)}</strong>
                    </span>
                </div>
            </div>

            {/* HÀNH ĐỘNG CUỐI TRANG */}
            <footer className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-[#e8eef0] bg-white p-4 shadow-pos-card">
                <Link
                    className={buttonClassName()}
                    to={receiptId ? `/management/inventory/receipts/${receiptId}` : "/management/inventory/receipts"}
                >
                    Hủy bỏ
                </Link>
                <div className="flex flex-wrap gap-2">
                    <Button
                        disabled={submitting || loadingReceipt || editBlocked || editForbidden}
                        onClick={() => void handleSave(false)}
                    >
                        {submitting ? "Đang lưu..." : "Lưu bản nháp"}
                    </Button>
                    <Button
                        disabled={submitting || loadingReceipt || editBlocked || editForbidden}
                        onClick={() => void handleSave(true)}
                        variant="primary"
                    >
                        {submitting ? "Đang xử lý..." : "Lưu & Gửi duyệt"}
                    </Button>
                </div>
            </footer>
        </section>
    );
}

