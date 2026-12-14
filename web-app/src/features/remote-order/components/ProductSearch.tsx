import { useEffect, useState } from "react";

import { SearchInput } from "../../../components/ui/SearchInput";
import { formatCurrency } from "../../sales/services/money";
import { posProductApi } from "../../sales/services/posProduct.api";
import type { SaleProductPreview } from "../../sales/types/sale.types";

interface ProductSearchProps {
    onPick: (product: SaleProductPreview) => void;
    disabled?: boolean;
}

function productLabel(product: SaleProductPreview) {
    const variant = product.variant?.trim();
    return variant && variant.toLowerCase() !== product.name.toLowerCase() ? `${product.name} - ${variant}` : product.name;
}

/** Tìm sản phẩm theo tên / SKU / mã vạch để thêm vào báo giá. Bỏ qua sản phẩm tự chọn (giỏ quà theo yêu cầu). */
export function ProductSearch({ onPick, disabled = false }: ProductSearchProps) {
    const [keyword, setKeyword] = useState("");
    const [results, setResults] = useState<SaleProductPreview[]>([]);
    const [searching, setSearching] = useState(false);

    useEffect(() => {
        const query = keyword.trim();
        if (!query) return;
        let cancelled = false;
        const timer = window.setTimeout(() => {
            setSearching(true);
            posProductApi
                .search(query, 0, 20)
                .then((products) => {
                    if (cancelled) return;
                    setResults(products.filter((product) =>
                        product.productType !== "CUSTOMER" && product.priceAvailable !== false && product.price > 0));
                })
                .catch(() => {
                    if (!cancelled) setResults([]);
                })
                .finally(() => {
                    if (!cancelled) setSearching(false);
                });
        }, 300);
        return () => {
            cancelled = true;
            window.clearTimeout(timer);
        };
    }, [keyword]);

    function changeKeyword(next: string) {
        setKeyword(next);
        if (!next.trim()) setResults([]);
    }

    return (
        <div className="relative">
            <SearchInput
                aria-label="Tìm sản phẩm"
                controlSize="md"
                disabled={disabled}
                onChange={changeKeyword}
                placeholder="Thêm sản phẩm: tên, SKU hoặc mã vạch"
                value={keyword}
            />
            {keyword.trim() ? (
                <ul className="absolute left-0 right-0 top-11 z-20 max-h-72 overflow-y-auto rounded-lg border border-[#dfe6ee] bg-white shadow-lg">
                    {searching ? (
                        <li className="px-3 py-2 text-sm font-semibold text-[#697684]">Đang tìm...</li>
                    ) : results.length === 0 ? (
                        <li className="px-3 py-2 text-sm font-semibold text-[#697684]">Không tìm thấy sản phẩm có giá bán.</li>
                    ) : (
                        results.map((product) => (
                            <li key={product.id}>
                                <button
                                    className="flex w-full items-center justify-between gap-3 px-3 py-2 text-left text-sm hover:bg-[#f2f7f4]"
                                    onClick={() => {
                                        onPick(product);
                                        setKeyword("");
                                        setResults([]);
                                    }}
                                    type="button"
                                >
                                    <span className="min-w-0">
                                        <span className="block truncate font-bold text-[#172317]">{productLabel(product)}</span>
                                        <span className="text-xs font-semibold text-[#697684]">{product.sku}</span>
                                    </span>
                                    <span className="shrink-0 font-black tabular-nums text-[#172317]">
                                        {formatCurrency(product.price)}
                                    </span>
                                </button>
                            </li>
                        ))
                    )}
                </ul>
            ) : null}
        </div>
    );
}

