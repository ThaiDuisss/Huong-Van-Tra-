import { apiClient } from "@/api/api-client";
import type { PageResponse } from "../../customer/types/customer.types";
import type { TasteTaxonomy } from "../../customer/services/tasteSurvey.api";
import type { CatalogQuery, PageResult } from "../types/product.types";
import type {
  AssessmentPayload,
  TasteReview,
  BulkDraftPayload,
  BulkDraftResponse,
  CreateTasteProfileDraft,
  VariantTasteProfileResponse,
  VariantTasteProfilesPageItem
} from "../types/variantTaste.types";

export interface BomItemDetail {
  id: string;
  ingredient: {
    id: string;
    ingredientCode: string;
    name: string;
    unitName?: string;
    type?: number;
  };
  quantity: number;
  wasteRate?: number;
  unit?: {
    id: string;
    name: string;
  };
}

export const variantTasteApi = {
  review(id: string) {
    return apiClient.get<TasteReview>(`/catalog/taste-profiles/${encodeURIComponent(id)}/review`, { cache: "no-store" });
  },

  currentTaxonomy() {
    return apiClient.get<TasteTaxonomy>("/catalog/taste-taxonomies/current");
  },

  getVariantProfiles(variantId: string, page = 0, size = 20) {
    return apiClient.get<PageResponse<VariantTasteProfileResponse>>(
      `/catalog/product-variants/${encodeURIComponent(variantId)}/taste-profiles`,
      { query: { page, size } }
    );
  },

  listVariantProfiles(
    query: CatalogQuery & { profileStatuses?: string[]; profileStatus?: string } = {}
  ) {
    return apiClient.get<PageResult<VariantTasteProfilesPageItem>>(
      "/catalog/taste-profiles",
      {
        query: {
          page: query.page,
          size: query.size,
          keyword: query.keyword,
          status: query.status,
          profileStatuses: query.profileStatuses,
          profileStatus: query.profileStatus
        }
      }
    );
  },

  getProfileDetail(profileId: string) {
    return apiClient.get<VariantTasteProfileResponse>(
      `/catalog/taste-profiles/${encodeURIComponent(profileId)}`
    );
  },

  createProfile(variantId: string, payload: CreateTasteProfileDraft) {
    return apiClient.post<VariantTasteProfileResponse>(
      `/catalog/product-variants/${encodeURIComponent(variantId)}/taste-profiles`,
      payload
    );
  },

  bulkDraft(payload: BulkDraftPayload) {
    return apiClient.post<BulkDraftResponse>(
      "/catalog/taste-profiles/bulk-draft",
      payload
    );
  },

  updateProfile(profileId: string, version: number, payload: AssessmentPayload) {
    return apiClient.patch<VariantTasteProfileResponse>(
      `/catalog/taste-profiles/${encodeURIComponent(profileId)}`,
      payload,
      {
        headers: {
          "If-Match": `"${version}"`
        }
      }
    );
  },

  createRevision(profileId: string, version: number, payload: CreateTasteProfileDraft) {
    return apiClient.post<VariantTasteProfileResponse>(
      `/catalog/taste-profiles/${encodeURIComponent(profileId)}/revisions`,
      payload,
      { headers: { "If-Match": `"${version}"` } }
    );
  },

  approveProfile(profileId: string, version: number) {
    return apiClient.post<VariantTasteProfileResponse>(
      `/catalog/taste-profiles/${encodeURIComponent(profileId)}/approve`,
      undefined,
      {
        headers: {
          "If-Match": `"${version}"`
        }
      }
    );
  },

  retireProfile(profileId: string, version: number) {
    return apiClient.post<VariantTasteProfileResponse>(
      `/catalog/taste-profiles/${encodeURIComponent(profileId)}/retire`,
      undefined,
      {
        headers: {
          "If-Match": `"${version}"`
        }
      }
    );
  },

  getVariantBom(variantId: string) {
    return apiClient.get<BomItemDetail[]>(
      `/catalog/product-variants/${encodeURIComponent(variantId)}/bom-items`
    );
  }
};

/**
 * Chuẩn bị payload lưu nháp cho một biến thể, giữ nguyên metadata cách pha
 * và nguồn đánh giá của hồ sơ hiện có hoặc áp dụng mặc định hệ thống cho hồ sơ mới.
 */
export function buildSingleDraftAssessment(
  existingProfile: VariantTasteProfileResponse | null,
  sensoryValues: Record<string, string[]>,
  defaultSourceMethod: string
): AssessmentPayload {
  const existingProtocol = existingProfile?.preparationProtocol as
    | (Record<string, unknown> & { description?: string; instructions?: string; servingBasis?: string })
    | undefined;

  const hasInstructions =
    typeof existingProtocol?.instructions === "string" &&
    existingProtocol.instructions.trim().length > 0;
  const hasServingBasis =
    typeof existingProtocol?.servingBasis === "string" &&
    existingProtocol.servingBasis.trim().length > 0;

  const protocol: Record<string, unknown> = { ...(existingProtocol ?? {}) };
  if (!hasInstructions) {
    const desc =
      typeof existingProtocol?.description === "string" ? existingProtocol.description.trim() : "";
    protocol.instructions = desc || "Pha theo tiêu chuẩn";
  }
  if (!hasServingBasis) {
    protocol.servingBasis = "100ml";
  }

  return {
    preparationCode: existingProfile?.preparationCode || "HOT_BREW",
    preparationProtocol: protocol as AssessmentPayload["preparationProtocol"],
    sensoryValues,
    sourceMethod: existingProfile?.sourceMethod || defaultSourceMethod
  };
}

/** Chuẩn bị payload cập nhật khẩu vị hàng loạt chỉ cập nhật các thuộc tính cảm quan đã chọn. */
export function buildBulkDraftPayload(params: {
  variantIds: string[];
  taxonomyVersion: string;
  sensoryValues: Record<string, string[]>;
  enabledAttributes: string[];
  sourceMethod: string;
}): BulkDraftPayload {
  return {
    variantIds: params.variantIds,
    taxonomyVersion: params.taxonomyVersion,
    preparationCode: undefined,
    updatePreparationCode: false,
    sensoryValues: params.sensoryValues,
    enabledAttributes: params.enabledAttributes,
    waterTemperatureCelsius: undefined,
    updateWaterTemperatureCelsius: false,
    steepTimeSeconds: undefined,
    updateSteepTimeSeconds: false,
    description: undefined,
    updateDescription: false,
    sourceMethod: params.sourceMethod
  };
}
