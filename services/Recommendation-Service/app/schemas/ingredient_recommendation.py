from decimal import Decimal
from typing import Annotated, Literal
from uuid import UUID

from pydantic import BaseModel, Field, PlainSerializer

EvidenceSource = Literal["PRODUCT_BOM_PROXY", "DIRECT_CUSTOM_BUNDLE_COMPONENT",
                         "CATALOG_BOM_CO_OCCURRENCE", "CATALOG_BOM_PRIOR"]
SizeInferenceSource = Literal["RELEVANT_BOMS", "GLOBAL_BOMS", "DEFAULT_SIZES", "NONE"]
Score = Annotated[float, Field(ge=0, le=1, allow_inf_nan=False)]
PositiveDecimal = Annotated[Decimal, Field(gt=0, allow_inf_nan=False), PlainSerializer(float, when_used="json")]


class IngredientAvailability(BaseModel):
    ingredientId: UUID
    ingredientCode: str
    ingredientName: str
    unitId: UUID
    unitSymbol: str
    retailPricePerUnit: PositiveDecimal
    availableQuantity: PositiveDecimal


class IngredientRecommendationItem(IngredientAvailability):
    behavioralScore: Score
    pairScore: Score
    priorScore: Score
    finalScore: Score
    reason: str
    evidenceSources: list[EvidenceSource]
    sourceQuality: Literal["CURRENT_BOM_PROXY"] | None = None


class RecommendedIngredientCombination(BaseModel):
    combinationId: UUID
    rank: int = Field(ge=1, le=5)
    ingredientIds: list[UUID] = Field(min_length=2, max_length=5)
    ingredients: list[IngredientAvailability] = Field(min_length=2, max_length=5)
    size: int = Field(ge=2, le=5)
    behavioralScore: Score
    pairScore: Score
    priorScore: Score
    finalScore: Score
    evidenceSources: list[EvidenceSource]
    reason: str
    selectedIngredientIds: list[UUID] = Field(default_factory=list, max_length=4)


class IngredientRecommendations(BaseModel):
    customerId: UUID
    status: Literal["OK", "INSUFFICIENT_VALID_ORDERS", "NO_INGREDIENT_EVIDENCE",
                    "NO_AVAILABLE_INGREDIENTS", "FALLBACK_SIMILAR_RETAIL", "UPSTREAM_UNAVAILABLE"]
    validOrderCount: int = Field(ge=0)
    modelVersion: Literal["hvtra-ingredient-baseline-v1"] = "hvtra-ingredient-baseline-v1"
    items: list[IngredientRecommendationItem] = Field(default_factory=list, max_length=10)
    unavailableSource: Literal["CATALOG", "INVENTORY"] | None = None
    combinationModelVersion: Literal["hvtra-ingredient-combo-v1"] = "hvtra-ingredient-combo-v1"
    combinations: list[RecommendedIngredientCombination] = Field(default_factory=list, max_length=5)
    recommendedSizes: list[Annotated[int, Field(ge=2, le=5)]] = Field(default_factory=list, max_length=3)
    sizeInferenceSource: SizeInferenceSource = "NONE"
    requestedCombinationSize: int | None = Field(default=None, ge=2, le=5)
    combinationUnavailableReason: Literal["SINGLE_INGREDIENT_FALLBACK", "SELECTION_UNAVAILABLE",
                                          "SIZE_LIMIT_REACHED", "REQUESTED_SIZE_NOT_EXPANDABLE",
                                          "NO_COMBINATION_FOR_REQUESTED_SIZE"] | None = None
