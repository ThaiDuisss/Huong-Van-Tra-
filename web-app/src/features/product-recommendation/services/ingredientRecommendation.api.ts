import { apiClient } from "@/api/api-client";
import type { ApiClient } from "@/lib/api-client";
import type {
  IngredientAvailability,
  IngredientRecommendations,
  IngredientRecommendationStatus,
  RecommendedIngredient,
  RecommendedIngredientCombination,
  RequestedCombinationSize,
} from "../types/ingredientRecommendation.types";
import { recommendationRequestOptions } from "./productRecommendation.api";

const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const VALID_STATUSES: ReadonlySet<IngredientRecommendationStatus> = new Set([
  "OK",
  "INSUFFICIENT_VALID_ORDERS",
  "NO_INGREDIENT_EVIDENCE",
  "NO_AVAILABLE_INGREDIENTS",
  "FALLBACK_SIMILAR_RETAIL",
  "UPSTREAM_UNAVAILABLE",
]);

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null;
}

export const AI_COMBINATION_LIMITS = { minSize: 2, maxSize: 5 } as const;

function isUuid(value: unknown): value is string {
  return typeof value === "string" && UUID_PATTERN.test(value);
}

function isSize(value: unknown): value is number {
  return (
    typeof value === "number" &&
    Number.isInteger(value) &&
    value >= AI_COMBINATION_LIMITS.minSize &&
    value <= AI_COMBINATION_LIMITS.maxSize
  );
}

function isScore(value: unknown): value is number {
  return typeof value === "number" && value >= 0 && value <= 1;
}

function isValidAvailability(value: unknown): value is IngredientAvailability {
  if (!isRecord(value)) return false;
  return (
    isUuid(value.ingredientId) &&
    typeof value.ingredientCode === "string" &&
    value.ingredientCode.trim().length > 0 &&
    typeof value.ingredientName === "string" &&
    value.ingredientName.trim().length > 0 &&
    isUuid(value.unitId) &&
    typeof value.unitSymbol === "string" &&
    value.unitSymbol.trim().length > 0 &&
    typeof value.retailPricePerUnit === "number" &&
    Number.isFinite(value.retailPricePerUnit) &&
    value.retailPricePerUnit > 0 &&
    typeof value.availableQuantity === "number" &&
    Number.isFinite(value.availableQuantity) &&
    value.availableQuantity > 0
  );
}

function hasScoring(value: Record<string, unknown>): boolean {
  return (
    isScore(value.behavioralScore) &&
    isScore(value.pairScore) &&
    isScore(value.priorScore) &&
    isScore(value.finalScore) &&
    typeof value.reason === "string" &&
    Array.isArray(value.evidenceSources) &&
    value.evidenceSources.every((source: unknown) =>
      source === "PRODUCT_BOM_PROXY" || source === "DIRECT_CUSTOM_BUNDLE_COMPONENT" ||
      source === "CATALOG_BOM_CO_OCCURRENCE" || source === "CATALOG_BOM_PRIOR",
    )
  );
}

function isValidIngredientItem(value: unknown): value is RecommendedIngredient {
  return isRecord(value) && hasScoring(value) && isValidAvailability(value);
}

function isValidCombination(
  value: unknown,
  index: number,
  selectedIds: string[],
): value is RecommendedIngredientCombination {
  if (!isRecord(value) || !isUuid(value.combinationId) || value.rank !== index + 1 ||
      !isSize(value.size) || !hasScoring(value) ||
      !Array.isArray(value.ingredientIds) || value.ingredientIds.length !== value.size ||
      !value.ingredientIds.every(isUuid) ||
      !Array.isArray(value.ingredients) || value.ingredients.length !== value.size ||
      !value.ingredients.every(isValidAvailability) ||
      !Array.isArray(value.selectedIngredientIds) || !value.selectedIngredientIds.every(isUuid)) {
    return false;
  }

  const members = new Set(value.ingredientIds);
  const selected = new Set(value.selectedIngredientIds);
  return members.size === value.size &&
    new Set(value.ingredients.map((item) => item.ingredientId)).size === value.size &&
    value.ingredients.every((item) => members.has(item.ingredientId)) &&
    selected.size === selectedIds.length && selected.size === value.selectedIngredientIds.length &&
    selected.size < members.size &&
    selectedIds.every((id) => selected.has(id) && members.has(id));
}

function validateIngredientRecommendations(
  value: unknown,
  customerId: string,
  selectedIds: string[],
  requestedSize?: RequestedCombinationSize | null,
): IngredientRecommendations {
  if (
    !isRecord(value) ||
    value.customerId !== customerId ||
    !VALID_STATUSES.has(value.status as IngredientRecommendationStatus) ||
    typeof value.validOrderCount !== "number" ||
    !Number.isInteger(value.validOrderCount) ||
    value.validOrderCount < 0 ||
    typeof value.modelVersion !== "string" ||
    !Array.isArray(value.items) ||
    value.items.length > 10 ||
    !value.items.every(isValidIngredientItem) ||
    (value.requestedCombinationSize !== undefined && (
      !isSize(value.requestedCombinationSize) || value.requestedCombinationSize !== requestedSize
    )) ||
    (value.combinationModelVersion !== undefined && value.combinationModelVersion !== "hvtra-ingredient-combo-v1") ||
    (value.combinations !== undefined && (
      !Array.isArray(value.combinations) || value.combinations.length > 5 ||
      !value.combinations.every((combination, index) => isValidCombination(combination, index, selectedIds)) ||
      (requestedSize != null && value.combinations.some((combination) => combination.size !== requestedSize)) ||
      new Set(value.combinations.map((combination) => combination.combinationId)).size !== value.combinations.length ||
      new Set(value.combinations.map((combination) =>
        [...combination.ingredientIds].sort().join(","),
      )).size !== value.combinations.length
    )) ||
    (value.recommendedSizes !== undefined && (
      !Array.isArray(value.recommendedSizes) || value.recommendedSizes.length > 3 ||
      !value.recommendedSizes.every(isSize) ||
      new Set(value.recommendedSizes).size !== value.recommendedSizes.length
    )) ||
    (value.sizeInferenceSource !== undefined &&
      value.sizeInferenceSource !== "RELEVANT_BOMS" && value.sizeInferenceSource !== "GLOBAL_BOMS" &&
      value.sizeInferenceSource !== "DEFAULT_SIZES" && value.sizeInferenceSource !== "NONE") ||
    (value.combinationUnavailableReason !== undefined &&
      value.combinationUnavailableReason !== "SINGLE_INGREDIENT_FALLBACK" &&
      value.combinationUnavailableReason !== "SELECTION_UNAVAILABLE" &&
      value.combinationUnavailableReason !== "SIZE_LIMIT_REACHED" &&
      value.combinationUnavailableReason !== "REQUESTED_SIZE_NOT_EXPANDABLE" &&
      value.combinationUnavailableReason !== "NO_COMBINATION_FOR_REQUESTED_SIZE")
  ) {
    throw new Error("Phản hồi gợi ý nguyên liệu không hợp lệ.");
  }

  return value as unknown as IngredientRecommendations;
}

export interface IngredientRecommendationQuery {
  branchId?: string | null;
  selectedIngredientIds?: string[];
  limit?: number;
  signal?: AbortSignal;
  requestedCombinationSize?: RequestedCombinationSize | null;
}

export function createIngredientRecommendationApi(client: ApiClient = apiClient) {
  return {
    async list(
      customerId: string,
      options: IngredientRecommendationQuery = {},
    ): Promise<IngredientRecommendations> {
      if (!UUID_PATTERN.test(customerId)) {
        throw new Error("Không xác định được khách hàng.");
      }
      customerId = customerId.toLowerCase();

      const requestedSize = options.requestedCombinationSize;
      if (requestedSize != null && !isSize(requestedSize)) {
        throw new Error("Số nguyên liệu trong tổ hợp phải từ 2 đến 5.");
      }

      const limit = Math.min(Math.max(Math.trunc(options.limit ?? 5), 1), 10);
      const branchId =
        options.branchId && UUID_PATTERN.test(options.branchId) ? options.branchId.toLowerCase() : undefined;
      const selectedIngredientIds = Array.from(
        new Set(
          (options.selectedIngredientIds ?? []).filter(isUuid).map((id) => id.toLowerCase()),
        ),
      ).sort();

      const response = await client.get<unknown>(
        `/recommendation/recommendations/${encodeURIComponent(customerId)}/ingredients`,
        {
          ...recommendationRequestOptions,
          timeoutMs: 20_000,
          signal: options.signal,
          query: {
            limit,
            branchId,
            requestedCombinationSize: requestedSize ?? undefined,
            selectedIngredientIds:
              selectedIngredientIds.length > 0 ? selectedIngredientIds : undefined,
          },
        },
      );

      return validateIngredientRecommendations(response, customerId.toLowerCase(), selectedIngredientIds, requestedSize);
    },
  };
}

export const ingredientRecommendationApi = createIngredientRecommendationApi();
