import { ArrowLeft, Trash2 } from "lucide-react";
import { useEffect, useState } from "react";
import { generatePath, useNavigate, useParams } from "react-router-dom";

import { ListPageHeader } from "../../../components/shared/list/ListPageHeader";
import { Button } from "../../../components/ui/Button";
import { Field, TextArea, TextInput } from "../../../components/ui/Field";
import { toast } from "../../../components/ui/Toast";
import { routePaths } from "../../../routes/path";
import { formatCurrency } from "../../sales/services/money";
import type { SaleProductPreview } from "../../sales/types/sale.types";
import { CustomerPicker, type PickedCustomer } from "../components/CustomerPicker";
import { ProductSearch } from "../components/ProductSearch";
import { ShippingAddressInput, type ShippingAddressErrors } from "../components/ShippingAddressInput";
import {
    EMPTY_SHIPPING_ADDRESS,
    formatShippingAddress,
    parseShippingAddress,
    type ShippingAddressValue
} from "../services/address-kit.api";
import { quotationApi } from "../services/quotation.api";
import { formatQuantity, getErrorMessage, itemDisplayName, joinProductVariantName } from "../services/quotation.format";
import type { Quotation } from "../types/quotation.types";

interface FormLine {
    productVariantId: string;
    name: string;
    sku: string;
    productPrice: number;
    quantity: number;
    /** Có sau khi lưu: số lượng thiếu so với tồn khả dụng. */
    shortQuantity?: number;
}

interface FormErrors {
    customer?: string;
    shippingAddress?: ShippingAddressErrors;
    items?: string;
}

function linesFromQuotation(quotation: Quotation): FormLine[] {
    return quotation.items.map((item) => ({
        productVariantId: item.productVariantId,
        name: itemDisplayName(item),
        sku: item.sku ?? "",
        productPrice: Number(item.productPrice),
        quantity: Number(item.quantity),
        shortQuantity: Number(item.shortQuantity)
    }));
}

function productName(product: SaleProductPreview) {
    return joinProductVariantName(product.name, product.variant);
}

/** Lập / sửa báo giá nháp: khách, thông tin giao hàng, sản phẩm + số lượng. Giá lấy theo giá sản phẩm. */
export function QuotationFormPage() {
    const { quotationId } = useParams();
    const navigate = useNavigate();
    const editing = Boolean(quotationId);

    const [loading, setLoading] = useState(editing);
    const [loadError, setLoadError] = useState("");
    const [customer, setCustomer] = useState<PickedCustomer | null>(null);
    const [recipientName, setRecipientName] = useState("");
    const [recipientPhone, setRecipientPhone] = useState("");
    const [shippingAddress, setShippingAddress] = useState<ShippingAddressValue>(EMPTY_SHIPPING_ADDRESS);
    const [urgent, setUrgent] = useState(false);
    const [note, setNote] = useState("");
    const [lines, setLines] = useState<FormLine[]>([]);
    const [errors, setErrors] = useState<FormErrors>({});
    const [saving, setSaving] = useState(false);
    const [saveError, setSaveError] = useState("");

    useEffect(() => {
        if (!quotationId) return;
        let cancelled = false;
        quotationApi
            .getById(quotationId)
            .then(async (quotation) => {
                if (cancelled) return;
                if (quotation.status !== "DRAFT") {
                    setLoadError("Chỉ sửa được báo giá ở trạng thái Nháp. Báo giá đã chốt cần Manager mở lại.");
                    return;
                }
                setCustomer({
                    id: quotation.customerId,
                    name: quotation.customerName,
                    phone: quotation.customerPhone ?? ""
                });
                setRecipientName(quotation.recipientName);
                setRecipientPhone(quotation.recipientPhone);
                const address = await parseShippingAddress(quotation.shippingAddress ?? "");
                if (cancelled) return;
                setShippingAddress(address);
                setUrgent(quotation.urgent);
                setNote(quotation.note ?? "");
                setLines(linesFromQuotation(quotation));
            })
            .catch((error: unknown) => {
                if (!cancelled) setLoadError(getErrorMessage(error, "Không tải được báo giá."));
            })
            .finally(() => {
                if (!cancelled) setLoading(false);
            });
        return () => {
            cancelled = true;
        };
    }, [quotationId]);

    function addProduct(product: SaleProductPreview) {
        const variantId = product.productVariantId ?? product.id;
        setLines((current) => {
            const existing = current.find((line) => line.productVariantId === variantId);
            if (existing) {
                return current.map((line) =>
                    line.productVariantId === variantId ? { ...line, quantity: line.quantity + 1 } : line);
            }
            return [
                ...current,
                { productVariantId: variantId, name: productName(product), sku: product.sku, productPrice: product.price, quantity: 1 }
            ];
        });
        setErrors((current) => ({ ...current, items: undefined }));
    }

    function changeQuantity(variantId: string, raw: string) {
        const quantity = Number(raw.replace(",", "."));
        setLines((current) => current.map((line) =>
            line.productVariantId === variantId
                ? { ...line, quantity: Number.isFinite(quantity) ? quantity : 0, shortQuantity: undefined }
                : line));
    }

    function removeLine(variantId: string) {
        setLines((current) => current.filter((line) => line.productVariantId !== variantId));
    }

    function validate(): FormErrors {
        const next: FormErrors = {};
        if (!customer) next.customer = "Vui lòng chọn khách hàng.";
        const addressErrors: ShippingAddressErrors = {
            province: shippingAddress.provinceCode ? undefined : "Vui lòng chọn tỉnh/thành phố.",
            ward: shippingAddress.wardCode ? undefined : "Vui lòng chọn phường/xã.",
            detail: shippingAddress.detail.trim() ? undefined : "Vui lòng nhập số nhà, tên đường."
        };
        if (Object.values(addressErrors).some(Boolean)) next.shippingAddress = addressErrors;
        if (lines.length === 0) next.items = "Báo giá phải có ít nhất một sản phẩm.";
        else if (lines.some((line) => !(line.quantity > 0))) next.items = "Số lượng mỗi dòng phải lớn hơn 0.";
        return next;
    }

    async function save() {
        const nextErrors = validate();
        setErrors(nextErrors);
        if (Object.values(nextErrors).some(Boolean) || !customer) return;

        setSaving(true);
        setSaveError("");
        const input = {
            customerId: customer.id,
            recipientName: recipientName.trim() || undefined,
            recipientPhone: recipientPhone.trim() || undefined,
            shippingAddress: formatShippingAddress(shippingAddress),
            urgent,
            note: note.trim() || undefined,
            items: lines.map((line) => ({ productVariantId: line.productVariantId, quantity: line.quantity }))
        };
        try {
            const saved = quotationId
                ? await quotationApi.update(quotationId, input)
                : await quotationApi.create(input);
            toast.success(editing ? `Đã lưu báo giá ${saved.quotationCode}.` : `Đã tạo báo giá ${saved.quotationCode}.`);
            navigate(generatePath(routePaths.remoteOrderDetail, { quotationId: saved.id }));
        } catch (error) {
            setSaveError(getErrorMessage(error, "Không lưu được báo giá. Vui lòng thử lại."));
            setSaving(false);
        }
    }

    const total = lines.reduce((sum, line) => sum + line.productPrice * (line.quantity > 0 ? line.quantity : 0), 0);
    const backTarget = quotationId
        ? generatePath(routePaths.remoteOrderDetail, { quotationId })
        : routePaths.remoteOrders;

    if (loading) {
        return <p className="p-8 text-center text-sm font-semibold text-[#697684]">Đang tải báo giá...</p>;
    }

    if (loadError) {
        return (
            <div className="grid gap-3 p-8">
                <p className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-sm font-semibold text-red-700" role="alert">
                    {loadError}
                </p>
                <div>
                    <Button onClick={() => navigate(backTarget)}>Quay lại</Button>
                </div>
            </div>
        );
    }

    return (
        <div className="grid h-full min-h-0 grid-rows-[auto_1fr] gap-4 p-5">
            <ListPageHeader
                actions={
                    <>
                        <Button disabled={saving} onClick={() => navigate(backTarget)}>
                            <ArrowLeft aria-hidden="true" size={16} />
                            Quay lại
                        </Button>
                        <Button disabled={saving} onClick={() => void save()} variant="primary">
                            {saving ? "Đang lưu..." : "Lưu báo giá nháp"}
                        </Button>
                    </>
                }
                description="Giá điền theo giá sản phẩm hiện tại. Manager sẽ xem và chốt giá trước khi gửi khách."
                title={editing ? "Sửa báo giá" : "Tạo báo giá"}
            />

            <div className="grid min-h-0 content-start gap-4 overflow-y-auto pb-4 xl:grid-cols-[380px_1fr]">
                <section className="grid content-start gap-3 rounded-2xl bg-white p-4 shadow-pos-panel">
                    <h2 className="text-base font-black text-[#172317]">Khách hàng và giao hàng</h2>
                    <CustomerPicker
                        error={errors.customer}
                        onChange={(next) => {
                            setCustomer(next);
                            setErrors((current) => ({ ...current, customer: undefined }));
                        }}
                        value={customer}
                    />
                    <Field hint="Để trống thì dùng tên khách hàng." label="Người nhận">
                        <TextInput
                            maxLength={255}
                            onChange={(event) => setRecipientName(event.target.value)}
                            placeholder={customer?.name}
                            value={recipientName}
                        />
                    </Field>
                    <Field hint="Để trống thì dùng SĐT khách hàng." label="SĐT người nhận">
                        <TextInput
                            inputMode="tel"
                            maxLength={30}
                            onChange={(event) => setRecipientPhone(event.target.value)}
                            placeholder={customer?.phone}
                            value={recipientPhone}
                        />
                    </Field>
                    <ShippingAddressInput
                        errors={errors.shippingAddress}
                        onChange={(next) => {
                            setShippingAddress(next);
                            setErrors((current) => ({ ...current, shippingAddress: undefined }));
                        }}
                        value={shippingAddress}
                    />
                    <label className="flex items-center gap-2 text-sm font-bold text-[#3d4b5c]">
                        <input checked={urgent} onChange={(event) => setUrgent(event.target.checked)} type="checkbox" />
                        Khách cần giao gấp
                    </label>
                    <Field hint="Chỉ nhân viên xem, không in lên báo giá gửi khách." label="Ghi chú nội bộ">
                        <TextArea
                            controlSize="sm"
                            maxLength={1000}
                            onChange={(event) => setNote(event.target.value)}
                            value={note}
                        />
                    </Field>
                </section>

                <section className="grid content-start gap-3 rounded-2xl bg-white p-4 shadow-pos-panel">
                    <h2 className="text-base font-black text-[#172317]">Sản phẩm</h2>
                    <ProductSearch onPick={addProduct} />
                    {errors.items ? (
                        <p className="text-xs font-semibold text-red-600" role="alert">{errors.items}</p>
                    ) : null}

                    <div className="overflow-x-auto">
                        <table className="w-full min-w-[640px] text-sm">
                            <thead className="text-left text-xs font-bold text-[#697684]">
                                <tr className="border-b border-[#edf0f4]">
                                    <th className="py-2 pr-3">Sản phẩm</th>
                                    <th className="w-28 py-2 pr-3 text-right">Số lượng</th>
                                    <th className="py-2 pr-3 text-right">Giá sản phẩm</th>
                                    <th className="py-2 pr-3 text-right">Thành tiền</th>
                                    <th className="w-10 py-2" />
                                </tr>
                            </thead>
                            <tbody>
                                {lines.length === 0 ? (
                                    <tr>
                                        <td className="py-6 text-center font-semibold text-[#697684]" colSpan={5}>
                                            Tìm và thêm sản phẩm khách muốn đặt.
                                        </td>
                                    </tr>
                                ) : (
                                    lines.map((line) => (
                                        <tr className="border-b border-[#edf0f4]" key={line.productVariantId}>
                                            <td className="py-2 pr-3">
                                                <p className="font-bold text-[#172317]">{line.name}</p>
                                                <p className="text-xs font-semibold text-[#697684]">
                                                    {line.sku}
                                                    {line.shortQuantity && line.shortQuantity > 0 ? (
                                                        <span className="ml-2 font-black text-amber-700">
                                                            Thiếu {formatQuantity(line.shortQuantity)}
                                                        </span>
                                                    ) : null}
                                                </p>
                                            </td>
                                            <td className="py-2 pr-3">
                                                <TextInput
                                                    aria-label={`Số lượng ${line.name}`}
                                                    className="text-right tabular-nums"
                                                    controlSize="sm"
                                                    inputMode="decimal"
                                                    min={0}
                                                    onChange={(event) => changeQuantity(line.productVariantId, event.target.value)}
                                                    step="any"
                                                    type="number"
                                                    value={line.quantity}
                                                />
                                            </td>
                                            <td className="py-2 pr-3 text-right tabular-nums">{formatCurrency(line.productPrice)}</td>
                                            <td className="py-2 pr-3 text-right font-black tabular-nums">
                                                {formatCurrency(line.productPrice * (line.quantity > 0 ? line.quantity : 0))}
                                            </td>
                                            <td className="py-2 text-right">
                                                <Button
                                                    aria-label={`Xoá ${line.name}`}
                                                    onClick={() => removeLine(line.productVariantId)}
                                                    size="xs"
                                                    variant="ghost"
                                                >
                                                    <Trash2 aria-hidden="true" size={14} />
                                                </Button>
                                            </td>
                                        </tr>
                                    ))
                                )}
                            </tbody>
                        </table>
                    </div>

                    <div className="flex items-center justify-between border-t border-[#edf0f4] pt-3">
                        <p className="text-sm font-semibold text-[#697684]">Miễn phí giao hàng</p>
                        <p className="text-lg font-black tabular-nums text-[#172317]">Tạm tính {formatCurrency(total)}</p>
                    </div>

                    {saveError ? (
                        <p className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-sm font-semibold text-red-700" role="alert">
                            {saveError}
                        </p>
                    ) : null}
                </section>
            </div>
        </div>
    );
}
