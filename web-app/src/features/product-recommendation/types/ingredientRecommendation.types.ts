export type IngredientRecommendationStatus =
  | "OK"
  | "INSUFFICIENT_VALID_ORDERS"
  | "NO_INGREDIENT_EVIDENCE"
  | "NO_AVAILABLE_INGREDIENTS"
  | "FALLBACK_SIMILAR_RETAIL"
  | "UPSTREAM_UNAVAILABLE";

export type RequestedCombinationSize = 2 | 3 | 4 | 5;

export type IngredientEvidenceSource =
  | "PRODUCT_BOM_PROXY"
  | "DIRECT_CUSTOM_BUNDLE_COMPONENT"
  | "CATALOG_BOM_CO_OCCURRENCE"
  | "CATALOG_BOM_PRIOR";

export interface IngredientAvailability {
  ingredientId: string;
  ingredientCode: string;
  ingredientName: string;
  unitId: string;
  unitSymbol: string;
  retailPricePerUnit: number;
  availableQuantity: number;
}

export interface RecommendedIngredient extends IngredientAvailability {
  behavioralScore: number;
  pairScore: number;
  priorScore: number;
  finalScore: number;
  reason: string;
  evidenceSources: IngredientEvidenceSource[];
  sourceQuality?: "CURRENT_BOM_PROXY";
}

export interface RecommendedIngredientCombination {
  combinationId: string;
  rank: number;
  ingredientIds: string[];
  ingredients: IngredientAvailability[];
  size: number;
  behavioralScore: number;
  pairScore: number;
  priorScore: number;
  finalScore: number;
  evidenceSources: IngredientEvidenceSource[];
  reason: string;
  selectedIngredientIds: string[];
}

export interface IngredientRecommendations {
  customerId: string;
  status: IngredientRecommendationStatus;
  validOrderCount: number;
  modelVersion: string;
  items: RecommendedIngredient[];
  unavailableSource?: "CATALOG" | "INVENTORY";
  combinationModelVersion?: "hvtra-ingredient-combo-v1";
  combinations?: RecommendedIngredientCombination[];
  recommendedSizes?: number[];
  sizeInferenceSource?: "RELEVANT_BOMS" | "GLOBAL_BOMS" | "DEFAULT_SIZES" | "NONE";
  requestedCombinationSize?: RequestedCombinationSize;
  combinationUnavailableReason?:
    | "SINGLE_INGREDIENT_FALLBACK"
    | "SELECTION_UNAVAILABLE"
    | "SIZE_LIMIT_REACHED"
    | "REQUESTED_SIZE_NOT_EXPANDABLE"
    | "NO_COMBINATION_FOR_REQUESTED_SIZE";
}
