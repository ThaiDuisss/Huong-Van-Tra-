import { ArrowLeft } from "lucide-react";
import { useCallback } from "react";
import { useLocation, useNavigate, useParams } from "react-router-dom";
import { Button } from "../../../components/ui/Button";
import { toast } from "../../../components/ui/Toast";
import { routePaths } from "../../../routes/path";
import { ProductVariantForm } from "../components/ProductVariantForm";
import { useApiResource } from "../hooks/useApiResource";
import { productVariantApi } from "../services/productVariant.api";
import type { ProductVariantInput } from "../types/product.types";

export function ProductVariantFormPage() {
    const { id } = useParams();
    return <VariantEditor key={id ?? "new"} id={id} />;
}

function VariantEditor({ id }: { id?: string }) {
    const navigate = useNavigate();
    const location = useLocation();
    const load = useCallback(async () => id ? productVariantApi.detail(id) : null, [id]);
    const { data, loading, error, refresh } = useApiResource(load);

    function close() {
        if (location.state?.fromVariantPage) navigate(-1);
        else navigate(routePaths.productVariants, { replace: true });
    }

    async function save(input: ProductVariantInput) {
        if (id) {
            await productVariantApi.update(id, input);
            toast.success("Đã cập nhật mặt hàng.");
        } else {
            await productVariantApi.create(input);
            toast.success("Đã tạo mặt hàng.");
        }
    }

    return (
        <section className="grid w-full min-w-0 grid-cols-1 gap-4">
            <header className="flex items-center gap-3">
                <Button onClick={close} aria-label="Quay lại"><ArrowLeft size={18} /></Button>
                <div>
                    <h1 className="text-2xl font-black text-[#172317]">{id ? "Chỉnh sửa mặt hàng" : "Tạo mặt hàng"}</h1>
                    {data && <p className="text-sm font-semibold text-gray-500">{data.sku} · {data.variantName}</p>}
                </div>
            </header>
            <div className="rounded-xl border border-pos-border bg-white p-4 shadow-pos-card md:p-6">
                {id && loading && <p role="status">Đang tải mặt hàng…</p>}
                {error && (
                    <div className="flex items-center justify-between gap-3">
                        <p role="alert" className="text-sm text-red-600">{error}</p>
                        <Button onClick={refresh}>Thử lại</Button>
                    </div>
                )}
                {(!id || data) && <ProductVariantForm editingItem={data} onClose={close} onSave={save} />}
            </div>
        </section>
    );
}
