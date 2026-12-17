import { useEffect, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { ApiError } from "@/lib/api-client";
import {
  loadRecommendedProduct,
  productRecommendationApi,
} from "../services/productRecommendation.api";
import type {
  ProductRecommendations,
  ProductRecommendationMode,
  RecommendedProductView,
} from "../types/productRecommendation.types";

interface RecommendationState {
  loading: boolean;
  result: ProductRecommendations | null;
  products: RecommendedProductView[];
  error: string;
}
function errorMessage(error: unknown) {
  if (error instanceof ApiError && [401, 403].includes(error.status ?? 0))
    return "Phiên đăng nhập chưa được cấp quyền xem gợi ý sản phẩm.";
  return "Không tải được gợi ý sản phẩm. Bạn vẫn có thể tiếp tục bán hàng và thanh toán.";
}

/** Fetch ranking once, then publish each independent POS metadata result as it arrives. */
export function useProductRecommendations(
  customerId: string | null, mode: ProductRecommendationMode, requestScope?: string,
): RecommendationState {
  const [localScope] = useState(() => crypto.randomUUID());
  const metadataContext = `${requestScope ?? localScope}:${customerId ?? "guest"}:${mode}`;
  const query = useQuery({
    queryKey: ["product-recommendations", customerId ?? "guest", mode, requestScope ?? localScope],
    queryFn: ({ signal }) => {
      return mode === "EXPLORE" || mode === "FAMILIAR"
        ? productRecommendationApi.getPersonalized(customerId ?? "", mode, signal)
        : productRecommendationApi.get(customerId, mode, crypto.randomUUID(), signal);
    },
    // Refetch on remount; rankings depend on mutable history, surveys, Catalog and stock.
    staleTime: 0,
    gcTime: 5 * 60_000,
    retry: false,
    refetchOnWindowFocus: false,
  });

  const result = query.isFetching || query.isError ? null : query.data ?? null;
  const [metadata, setMetadata] = useState<{
    context: string; result: ProductRecommendations; products: Record<string, RecommendedProductView>;
  } | null>(null);
  useEffect(() => {
    if (!result) return;
    let active = true;
    const controller = new AbortController();
    for (const recommendation of result.items) {
      void loadRecommendedProduct(recommendation, controller.signal).then((product) => {
        if (!active || controller.signal.aborted) return;
        setMetadata((previous) => ({
          context: metadataContext, result,
          products: {
            ...(previous?.result === result && previous.context === metadataContext ? previous.products : {}),
            [recommendation.productId]: product,
          },
        }));
      });
    }
    return () => { active = false; controller.abort(); };
  }, [result, metadataContext]);

  if (query.isPending || query.isFetching) {
    return {
      loading: true,
      result: null,
      products: [],
      error: "",
    };
  }
  if (query.isError) {
    return {
      loading: false,
      result: null,
      products: [],
      error: errorMessage(query.error),
    };
  }
  return {
    loading: false,
    result,
    products: (result?.items ?? []).map((recommendation) =>
      (metadata?.result === result && metadata.context === metadataContext ? metadata.products[recommendation.productId] : undefined) ??
      { recommendation, variants: [], loading: true },
    ),
    error: "",
  };
}
