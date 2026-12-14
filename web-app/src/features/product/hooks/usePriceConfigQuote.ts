import { useEffect, useState } from "react";
import { productVariantApi } from "../services/productVariant.api";
import type { PriceConfigQuote, PriceConfigQuoteInput } from "../types/product.types";

interface QuoteResult {
    key: string;
    quote: PriceConfigQuote | null;
    error: string | null;
}

export function usePriceConfigQuote(input: PriceConfigQuoteInput, enabled: boolean) {
    const [revision, setRevision] = useState(0);
    const payload = JSON.stringify(input);
    const key = `${revision}:${payload}`;
    const [result, setResult] = useState<QuoteResult | null>(null);
    const validBom = input.bomItems?.every((line) =>
        line.ingredientId && line.unitId && line.quantity >= 0.01 && line.wasteRate >= 0 && line.wasteRate <= 100
    ) ?? true;
    const canQuote = enabled && validBom;

    useEffect(() => {
        if (!canQuote) return;
        let active = true;
        const timeout = window.setTimeout(() => {
            productVariantApi.quotePricing(JSON.parse(payload) as PriceConfigQuoteInput)
                .then((quote) => {
                    if (active) setResult({ key, quote, error: null });
                })
                .catch((error: unknown) => {
                    if (active) {
                        setResult({
                            key,
                            quote: null,
                            error: error instanceof Error ? error.message : "Không thể tính giá mặt hàng."
                        });
                    }
                });
        }, 200);
        return () => {
            active = false;
            window.clearTimeout(timeout);
        };
    }, [canQuote, key, payload]);

    const current = canQuote && result?.key === key ? result : null;
    return {
        refresh: () => setRevision((value) => value + 1),
        quote: current?.quote ?? null,
        previousQuote: result?.quote ?? null,
        loading: canQuote && !current,
        error: current?.error ?? (enabled && !validBom ? "Hoàn tất các dòng định mức để tính giá." : null)
    };
}
