import { apiClient } from "@/api/api-client";
import { ApiError } from "@/lib/api-client";

export interface TastePreviewRequest {
  taxonomyVersion: string;
  taxonomySha256: string;
  preparationCode?: string;
  requestSequence: number;
  limit: number;
  hardGroups: Array<{ attribute: string; allowedValues: string[] }>;
  softGroups?: Array<{ attribute: string; priorities: Array<{ value: string; weight: number }> }>;
  notApplicableAttributes?: string[];
}

export interface TastePreviewVariant {
  variantId: string;
  variantName: string;
  sku: string;
  preparationCode?: string | null;
  matchedHard: Array<{ attribute: string; matchedValues: string[] }>;
  matchedSoft?: TastePreviewSoftResult[];
  unmatchedSoft?: TastePreviewSoftResult[];
  reason: string;
}

interface TastePreviewSoftResult {
  attribute: string;
  value: string;
  status: "MATCHED" | "NOT_MATCHED" | "UNKNOWN";
}

export interface TastePreviewProduct {
  productId: string;
  productName: string;
  score?: string;
  compatibleVariants: TastePreviewVariant[];
}

interface TastePreviewResponse {
  reasonCode?: "NO_ELIGIBLE_PROFILE" | "OUT_OF_STOCK" | null;
  taxonomyVersion: string;
  taxonomySha256: string;
  preparationCode: string | null;
  requestSequence: number;
  status: "OK" | "INSUFFICIENT_MATCHES" | "NO_MATCH" | "NO_CRITERIA" |
    "TASTE_PROFILE_NOT_READY" | "TASTE_CATALOG_UNAVAILABLE" | "TAXONOMY_MAPPING_REQUIRED";
  items: TastePreviewProduct[];
}

export function tasteProfileMessage(result: TastePreviewResponse) {
  if (result.reasonCode === "OUT_OF_STOCK") return "Các sản phẩm có hồ sơ khẩu vị đủ điều kiện đều đã hết hàng.";
  if (result.reasonCode === "NO_ELIGIBLE_PROFILE") {
    return result.preparationCode
      ? "Chưa có hồ sơ khẩu vị đủ điều kiện cho cách pha này."
      : "Chưa có hồ sơ khẩu vị đủ điều kiện để tư vấn.";
  }
  return "Chưa có sản phẩm còn tồn với hồ sơ khẩu vị đủ điều kiện.";
}

export async function fetchTastePreview(input: TastePreviewRequest, signal: AbortSignal) {
  const result = await apiClient.post<TastePreviewResponse, TastePreviewRequest>(
    "/recommendation/taste/preview", input,
    { cache: "no-store", retry: false, retryOnUnauthorized: false, timeoutMs: 8000, signal },
  );
  if (result.requestSequence !== input.requestSequence || result.taxonomyVersion !== input.taxonomyVersion ||
      result.taxonomySha256 !== input.taxonomySha256 ||
      (result.preparationCode ?? null) !== (input.preparationCode ?? null) ||
      !Array.isArray(result.items)) {
    throw new Error("Phản hồi tư vấn không khớp yêu cầu hiện tại.");
  }
  return result;
}

export function tastePreviewError(error: unknown) {
  if (error instanceof ApiError) {
    if (error.status === 401) return "Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.";
    if (error.status === 403) return "Bạn chưa có quyền sử dụng tư vấn chọn trà.";
    if (error.status === 503) return "Dữ liệu tư vấn chưa sẵn sàng. Vui lòng thử lại sau.";
    if (error.isNetworkError) return "Không kết nối được để tải dữ liệu tư vấn. Vui lòng thử lại.";
  }
  return "Không tải được dữ liệu tư vấn. Vui lòng thử lại.";
}

export async function fetchTasteVariantDetails(productId: string, variantId: string, signal: AbortSignal) {
  const variant = await apiClient.get<{ id: string; productId: string; unitName?: string; imageUrl?: string | null }>(
    `/catalog/product-variants/${encodeURIComponent(variantId)}`,
    { cache: "no-store", retry: false, retryOnUnauthorized: false, timeoutMs: 8000, signal },
  );
  return variant.id === variantId && variant.productId === productId ? variant : null;
}
