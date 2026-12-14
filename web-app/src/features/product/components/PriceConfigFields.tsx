import { Calculator } from "lucide-react";
import { useId, useState } from "react";
import { TextInput } from "../../../components/ui/Field";
import type { PriceConfigInput, PriceConfigQuote } from "../types/product.types";

interface PriceConfigFieldsProps {
    pricing: PriceConfigInput;
    quote: PriceConfigQuote | null;
    loading?: boolean;
    error?: string | null;
    readOnly?: boolean;
    onRecalculate?(): void;
    onChange(pricing: PriceConfigInput): void;
}

function inputNumber(value: string) {
    return value === "" ? null : Number(value);
}

export function PriceConfigFields({
    pricing, quote, loading, error, readOnly = false, onChange, onRecalculate
}: PriceConfigFieldsProps) {
    const sellingPriceId = useId();
    const [clearingCost, setClearingCost] = useState(false);
    const manual = pricing.manualSellingPrice !== null;
    const profit = quote?.profitPercent;
    return (
        <div className="col-span-full grid grid-cols-1 gap-4 sm:grid-cols-2">
            <label className="grid content-start gap-1.5 text-sm font-bold text-gray-500">
                Giá vốn nguyên liệu (₫)
                <TextInput disabled readOnly type="number" value={quote?.costPrice ?? ""} />
                <span className="text-xs font-normal">Tính theo định mức, đơn vị quy đổi và hao hụt.</span>
            </label>
            <label className="grid content-start gap-1.5 text-sm font-bold text-gray-500">
                Chi phí sản xuất (₫)
                <TextInput
                    readOnly={readOnly}
                    min={0}
                    step={0.01}
                    type="number"
                    value={readOnly ? (quote?.productionCost ?? "") : (pricing.productionCost ?? (clearingCost ? "" : quote?.productionCost ?? ""))}
                    onBlur={() => setClearingCost(false)}
                    onChange={(e) => {
                        setClearingCost(e.target.value === "");
                        onChange({ ...pricing, productionCost: inputNumber(e.target.value) });
                    }}
                />
            </label>
            <label className="grid content-start gap-1.5 text-sm font-bold text-gray-500">
                Lợi nhuận (%)
                <TextInput
                    readOnly={readOnly}
                    min={-100}
                    step={0.000001}
                    type="number"
                    placeholder={profit == null ? undefined : String(profit)}
                    value={readOnly ? (profit ?? "") : (manual ? (profit ?? "") : (pricing.profitPercent ?? ""))}
                    onChange={(e) => onChange({
                        ...pricing,
                        profitPercent: inputNumber(e.target.value),
                        manualSellingPrice: null
                    })}
                />
            </label>
            <div className="grid content-start gap-1.5 text-sm font-bold text-gray-500">
                <label htmlFor={sellingPriceId}>Giá bán (₫)</label>
                <div className="relative">
                    <TextInput
                        id={sellingPriceId}
                        className={!readOnly && (manual || onRecalculate) ? "pr-14" : ""}
                        readOnly={readOnly}
                        min={0}
                        step={0.01}
                        type="number"
                        value={pricing.manualSellingPrice ?? quote?.sellingPrice ?? ""}
                        onChange={(e) => onChange({ ...pricing, manualSellingPrice: inputNumber(e.target.value) })}
                    />
                    {!readOnly && (manual || onRecalculate) && (
                        <button type="button" aria-label="Tính giá theo cấu hình" title="Tính giá theo cấu hình"
                            className="absolute inset-y-0 right-0 grid w-12 cursor-pointer place-items-center rounded-r-lg bg-[#07883a] text-white hover:bg-green-800 focus-visible:ring-2 focus-visible:ring-green-600 disabled:cursor-wait disabled:opacity-70"
                            disabled={loading}
                            onClick={() => {
                                if (manual) onChange({ ...pricing, manualSellingPrice: null });
                                else onRecalculate?.();
                            }}>
                            <Calculator size={22} aria-hidden="true" />
                        </button>
                    )}
                </div>
            </div>
            {loading && <p className="col-span-full text-xs text-gray-500" role="status">Đang tính giá…</p>}
            {error && <p className="col-span-full text-xs font-semibold text-red-600" role="alert">{error}</p>}
        </div>
    );
}
