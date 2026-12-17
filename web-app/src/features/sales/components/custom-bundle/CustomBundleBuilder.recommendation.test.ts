import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { afterEach, describe, expect, it, vi } from "vitest";
import { createApiClient } from "@/lib/api-client";
import { IngredientRecommendationPanel } from "../../../product-recommendation/components/IngredientRecommendationPanel";
import { createIngredientRecommendationApi } from "../../../product-recommendation/services/ingredientRecommendation.api";
import type {
  IngredientRecommendations,
  RecommendedIngredient,
} from "../../../product-recommendation/types/ingredientRecommendation.types";
import { defaultBundleQuantity } from "../../services/posCustomBundle.api";
import { CustomBundleBuilder } from "./CustomBundleBuilder";
import {
  addFlexibleWeightStep,
  formatKgPriceMeta,
  parseFlexibleWeightInput,
} from "./flexibleWeight";

const customerId = "11111111-1111-4111-8111-111111111111";
const ingredientA = "22222222-2222-4222-8222-222222222222";
const ingredientB = "33333333-3333-4333-8333-333333333333";
const unitG = "44444444-4444-4444-8444-444444444444";

function combinationResponse(): IngredientRecommendations {
  return {
    customerId,
    status: "OK",
    validOrderCount: 6,
    modelVersion: "hvtra-ingredient-baseline-v1",
    combinationModelVersion: "hvtra-ingredient-combo-v1",
    items: [item({ ingredientName: "Nguyên liệu từ danh sách cũ" })],
    recommendedSizes: [2],
    sizeInferenceSource: "GLOBAL_BOMS",
    combinations: [{
      combinationId: "55555555-5555-5555-8555-555555555555",
      rank: 1,
      ingredientIds: [ingredientA, ingredientB],
      ingredients: [
        item(),
        item({ ingredientId: ingredientB, ingredientName: "Hoa nhài" }),
      ],
      size: 2,
      behavioralScore: 0.85,
      pairScore: 0.4,
      priorScore: 0.5,
      finalScore: 0.7025,
      evidenceSources: ["PRODUCT_BOM_PROXY"],
      reason: "Có nguyên liệu trong BOM hiện hành",
      selectedIngredientIds: [ingredientA],
    }],
  };
}

function item(overrides: Partial<RecommendedIngredient> = {}): RecommendedIngredient {
  return {
    ingredientId: ingredientA,
    ingredientCode: "LOLTQX-G-48",
    ingredientName: "Lá ô long Tứ Quý Xuân",
    unitId: unitG,
    unitSymbol: "g",
    retailPricePerUnit: 1630,
    availableQuantity: 410,
    behavioralScore: 0.85,
    pairScore: 0.4,
    priorScore: 0.5,
    finalScore: 0.72,
    reason: "Thường xuất hiện trong sản phẩm khách đã mua",
    evidenceSources: ["PRODUCT_BOM_PROXY"],
    ...overrides,
  };
}

afterEach(() => {
  vi.unstubAllGlobals();
  vi.clearAllMocks();
});

describe("unified CustomBundleBuilder & Ingredient Recommendation", () => {
  it("keeps all four size choices enabled even when the draft already contains them", () => {
    const html = renderToStaticMarkup(createElement(IngredientRecommendationPanel, {
      data: null, loading: true, error: "", selectedIngredientIds: [ingredientA, ingredientB],
      onAddAll: vi.fn(), requestedCombinationSize: 3, onSizeChange: vi.fn(),
    }));
    expect(html).not.toContain("Tự động");
    expect(html.match(/role="radio"/g)).toHaveLength(4);
    expect(html).toContain('role="radiogroup"');
    expect(html).not.toMatch(/<button[^>]*role="radio"[^>]*disabled/);
    expect(html).toMatch(/<button[^>]*aria-checked="true"[^>]*aria-label="3 nguyên liệu"[^>]*tabindex="0"/);
    expect(html).toContain("AI gợi ý thêm 1 nguyên liệu");
  });

  it.each([[2, 2], [3, 2], [3, 3], [5, 5], [6, 5], [10, 2]])(
    "shows the exact size state for %i selected ingredients and target %i, hiding stale suggestions",
    (count, size) => {
      const html = renderToStaticMarkup(createElement(IngredientRecommendationPanel, {
        data: combinationResponse(), loading: true, error: "old error",
        selectedIngredientIds: Array.from({ length: count }, (_, index) => String(index)),
        onAddAll: vi.fn(), requestedCombinationSize: size as 2 | 3 | 5, onSizeChange: vi.fn(),
      }));
      expect(html).toContain(count === size
        ? `Gói đã đủ ${size} nguyên liệu. Chọn số lớn hơn nếu muốn AI gợi ý thêm.`
        : `Gói đang có ${count} nguyên liệu. Hãy xóa ${count - size} nguyên liệu để chọn tổ hợp ${size}.`);
      expect(html).not.toContain("Chọn tổ hợp");
      expect(html).not.toContain("Đang cập nhật");
      expect(html).not.toContain("old error");
      expect(html).toMatch(new RegExp(`aria-checked="true" aria-label="${size} nguyên liệu"`));
    },
  );

  it("reports the requested size empty state separately from upstream and eligibility failures", () => {
    for (const [status, reason, expected] of [
      ["OK", "NO_COMBINATION_FOR_REQUESTED_SIZE", "Chưa tìm được tổ hợp 4 nguyên liệu phù hợp"],
      ["UPSTREAM_UNAVAILABLE", undefined, "Chưa lấy được dữ liệu danh mục hoặc tồn kho"],
      ["INSUFFICIENT_VALID_ORDERS", undefined, "đơn hợp lệ để bật AI"],
      ["OK", "SELECTION_UNAVAILABLE", "Có nguyên liệu đã chọn hết hàng"],
      ["OK", "REQUESTED_SIZE_NOT_EXPANDABLE", "Hãy chọn số nguyên liệu lớn hơn"],
    ] as const) {
      const html = renderToStaticMarkup(createElement(IngredientRecommendationPanel, {
        data: { ...combinationResponse(), status, combinations: [], combinationUnavailableReason: reason },
        loading: false, error: "", selectedIngredientIds: [], onAddAll: vi.fn(),
        requestedCombinationSize: 4, onSizeChange: vi.fn(),
      }));
      expect(html).toContain(expected);
    }
  });

  it("sends optional size to the backend and rejects responses for another size", async () => {
    const fetchMock = vi.fn(async () => Response.json(combinationResponse()));
    vi.stubGlobal("fetch", fetchMock);
    const api = createIngredientRecommendationApi(createApiClient({
      baseUrl: "http://gateway.test/api", retry: false,
      tokenProvider: { getAccessToken: async () => "token" },
    }));
    await api.list(customerId, { selectedIngredientIds: [ingredientA], requestedCombinationSize: 2 });
    expect(new URL(String(fetchMock.mock.calls[0][0])).searchParams.get("requestedCombinationSize")).toBe("2");
    await expect(api.list(customerId, { selectedIngredientIds: [ingredientA], requestedCombinationSize: 4 }))
      .rejects.toThrow("Phản hồi gợi ý nguyên liệu không hợp lệ.");
    await api.list(customerId, { selectedIngredientIds: [ingredientA] });
    expect(new URL(String(fetchMock.mock.calls[2][0])).searchParams.has("requestedCombinationSize")).toBe(false);
    const empty = { ...combinationResponse(), combinations: [], requestedCombinationSize: 4,
      combinationUnavailableReason: "NO_COMBINATION_FOR_REQUESTED_SIZE" };
    fetchMock.mockImplementation(async () => Response.json(empty));
    await expect(api.list(customerId, { requestedCombinationSize: 4 })).resolves.toMatchObject(empty);
    await expect(api.list(customerId, { requestedCombinationSize: 3 })).rejects.toThrow("Phản hồi gợi ý nguyên liệu không hợp lệ.");
  });

  it("uses safe default quantity by unit and never defaults to 10 kg", () => {
    expect(defaultBundleQuantity("g")).toBe(10);
    expect(defaultBundleQuantity("kg")).toBe(0.1);
    expect(defaultBundleQuantity("KG")).toBe(0.1);
  });

  it("renders the unified combinations panel with manual search and explicit staff confirmation", () => {
    const submit = vi.fn();
    const html = renderToStaticMarkup(
      createElement(CustomBundleBuilder, {
        branchId: null,
        customerId,
        mode: "AI_RECOMMENDATION",
        submitLoading: false,
        onSubmit: submit,
        onCancel: vi.fn(),
      }),
    );

    expect(html).toContain("Gợi ý nguyên liệu cá nhân hóa");
    expect(html).toContain("AI gợi ý");
    expect(html).toContain("Thêm nguyên liệu");
    expect(html).toContain('role="tablist"');
    expect(html).toContain("Gói trà đã chọn");
    expect(html).toContain("Xác nhận gói trà và thêm vào đơn");
    expect(html).toContain("Tìm nguyên liệu bán lẻ theo tên hoặc mã");
    expect(html).not.toContain("Tải lại");
    expect(html).toContain("0 / 10 nguyên liệu");
    expect(submit).not.toHaveBeenCalled();
  });

  it("keeps legacy single-ingredient API responses compatible without a second recommendation list", () => {
    const data: IngredientRecommendations = {
      customerId,
      status: "FALLBACK_SIMILAR_RETAIL",
      validOrderCount: 6,
      modelVersion: "hvtra-ingredient-baseline-v1",
      items: [item({ retailPricePerUnit: 1050, unitSymbol: "g" })],
    };
    const html = renderToStaticMarkup(
      createElement(IngredientRecommendationPanel, {
        data,
        loading: false,
        error: "",
        selectedIngredientIds: [],
        onAdd: vi.fn(),
        onAddAll: vi.fn(),
      }),
    );

    expect(html).not.toContain("Gợi ý các nguyên liệu bán lẻ tương đồng có thể thay thế tại kho.");
    expect(html).not.toContain("Tải lại");
    expect(html).not.toContain("Lá ô long Tứ Quý Xuân");
    expect(html).toContain("thêm nguyên liệu thủ công");
  });

  it("parses flexible weight inputs, computes kg-based lineTotal, converts to base unit, and validates bounds", () => {
    expect(formatKgPriceMeta(1050, "g")).toEqual({ price: 1_050_000, unitLabel: "kg", isKgNormalized: true });
    expect(formatKgPriceMeta(950_000, "kg")).toEqual({ price: 950_000, unitLabel: "kg", isKgNormalized: true });
    expect(formatKgPriceMeta(15_000, "túi")).toEqual({ price: 15_000, unitLabel: "túi", isKgNormalized: false });

    // Base unit g: 1050 đ/g -> 1.050.000 đ/kg
    expect(parseFlexibleWeightInput("10g", "g", 1050, 1000)).toMatchObject({
      ok: true,
      baseQuantity: 10,
      quantityKg: 0.01,
      lineTotal: 10_500,
    });
    expect(parseFlexibleWeightInput("20 g", "g", 1050, 1000)).toMatchObject({
      ok: true,
      baseQuantity: 20,
      quantityKg: 0.02,
      lineTotal: 21_000,
    });
    expect(parseFlexibleWeightInput("0.5kg", "g", 1050, 1000)).toMatchObject({
      ok: true,
      baseQuantity: 500,
      quantityKg: 0.5,
      lineTotal: 525_000,
    });
    expect(parseFlexibleWeightInput("0,5 kg", "g", 1050, 1000)).toMatchObject({
      ok: true,
      baseQuantity: 500,
      quantityKg: 0.5,
      lineTotal: 525_000,
    });
    expect(parseFlexibleWeightInput("1kg", "g", 1050, 1000)).toMatchObject({
      ok: true,
      baseQuantity: 1000,
      quantityKg: 1,
      lineTotal: 1_050_000,
    });

    // Base unit kg: 20g -> 0.02 kg
    expect(parseFlexibleWeightInput("20g", "kg", 1_050_000, 2)).toMatchObject({
      ok: true,
      baseQuantity: 0.02,
      quantityKg: 0.02,
      lineTotal: 21_000,
    });
    expect(parseFlexibleWeightInput("0.5kg", "kg", 1_050_000, 2)).toMatchObject({
      ok: true,
      baseQuantity: 0.5,
      quantityKg: 0.5,
      lineTotal: 525_000,
    });

    // Validation rejections
    expect(parseFlexibleWeightInput("-10g", "g", 1050, 100).ok).toBe(false);
    expect(parseFlexibleWeightInput("0g", "g", 1050, 100).ok).toBe(false);
    expect(parseFlexibleWeightInput("abc", "g", 1050, 100).ok).toBe(false);
    expect(parseFlexibleWeightInput("10ml", "g", 1050, 100).ok).toBe(false);
    expect(parseFlexibleWeightInput("10", "g", 1050, 100).ok).toBe(false);
    expect(parseFlexibleWeightInput("0.5g", "kg", 1_050_000, 2).ok).toBe(false);
    expect(parseFlexibleWeightInput("200g", "g", 1050, 100).ok).toBe(false);

    // Increment stepping preserves user unit
    expect(addFlexibleWeightStep("10g", "g")).toBe("20g");
    expect(addFlexibleWeightStep("0.5kg", "g")).toBe("0.6kg");
  });

  it("renders MANUAL mode with catalog search and without AI suggestion panel", () => {
    const html = renderToStaticMarkup(
      createElement(CustomBundleBuilder, {
        branchId: null,
        customerId,
        mode: "MANUAL",
        submitLoading: false,
        onSubmit: vi.fn(),
        onCancel: vi.fn(),
      }),
    );

    expect(html).toContain("Tìm nguyên liệu bán lẻ theo tên hoặc mã");
    expect(html).toContain("Thành phần trong gói");
    expect(html).not.toContain("AI gợi ý nguyên liệu");
  });

  it("renders combination members with stock, price and reason without probability %", () => {
    const data = combinationResponse();
    const html = renderToStaticMarkup(
      createElement(IngredientRecommendationPanel, {
        data,
        loading: false,
        error: "",
        selectedIngredientIds: [ingredientA],
        onRefresh: vi.fn(),
        onAdd: vi.fn(),
        onAddAll: vi.fn(),
      }),
    );

    expect(html).toContain("Lá ô long Tứ Quý Xuân");
    expect(html).toContain("Tồn: 410 g");
    expect(html).toContain("Có nguyên liệu trong BOM hiện hành");
    expect(html).toContain("Đã chọn");
    expect(html).not.toContain("72%");
    expect(html).not.toContain("0.72");
  });

  it("serializes repeated selectedIngredientIds and validates customer contract", async () => {
    const fetchMock = vi.fn(async () =>
      Response.json({
        customerId,
        status: "OK",
        validOrderCount: 6,
        modelVersion: "hvtra-ingredient-baseline-v1",
        items: [item()],
      }),
    );
    vi.stubGlobal("fetch", fetchMock);

    const api = createIngredientRecommendationApi(
      createApiClient({
        baseUrl: "http://gateway.test/api",
        retry: false,
        tokenProvider: { getAccessToken: async () => "token" },
      }),
    );

    const result = await api.list(customerId, {
      selectedIngredientIds: [ingredientA, ingredientB],
      limit: 5,
    });
    expect(result.items).toHaveLength(1);
    const [url] = fetchMock.mock.calls[0] as unknown as [string];
    const parsed = new URL(url);
    expect(parsed.pathname).toBe(`/api/recommendation/recommendations/${customerId}/ingredients`);
    expect(parsed.searchParams.getAll("selectedIngredientIds")).toEqual([ingredientA, ingredientB]);
  });

  it("renders the ranked combination and its selected member in place of the baseline list", () => {
    const html = renderToStaticMarkup(createElement(IngredientRecommendationPanel, {
      data: combinationResponse(),
      loading: false,
      error: "",
      selectedIngredientIds: [ingredientA],
      onAdd: vi.fn(),
      onAddAll: vi.fn(),
    }));

    expect(html).toContain("Tổ hợp 1 · 2 nguyên liệu");
    expect(html).toContain("Chọn tổ hợp");
    expect(html).toContain("Đã chọn");
    expect(html).toContain("Hoa nhài");
    expect(html).toContain("Có nguyên liệu trong BOM hiện hành");
    expect(html).not.toContain("Nguyên liệu từ danh sách cũ");
  });

  it("caps the panel at five combinations without changing the API response", () => {
    const data = combinationResponse();
    const first = data.combinations![0];
    data.combinations = Array.from({ length: 7 }, (_, index) => ({
      ...first, combinationId: String(index), rank: index + 1,
    }));
    const html = renderToStaticMarkup(createElement(IngredientRecommendationPanel, {
      data, loading: false, error: "", selectedIngredientIds: [], onAddAll: vi.fn(),
    }));
    expect(html.match(/Chọn tổ hợp/g)).toHaveLength(5);
    expect(html).not.toContain("Tổ hợp 6");
    expect(data.combinations).toHaveLength(7);
  });

  it("disables combination selection while loading or for an incompatible draft", () => {
    for (const [loading, selectedIngredientIds] of [[true, []], [false, ["other"]]] as const) {
      const html = renderToStaticMarkup(createElement(IngredientRecommendationPanel, {
        data: combinationResponse(), loading, error: "",
        selectedIngredientIds: [...selectedIngredientIds], onAddAll: vi.fn(),
      }));
      expect(html).toMatch(/<button[^>]*disabled=""[^>]*>Chọn tổ hợp/);
    }
  });

  it("accepts a combination for the current selection and rejects one for a previous selection", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => Response.json(combinationResponse())));
    const api = createIngredientRecommendationApi(createApiClient({
      baseUrl: "http://gateway.test/api",
      retry: false,
      tokenProvider: { getAccessToken: async () => "token" },
    }));

    await expect(api.list(customerId, { selectedIngredientIds: [ingredientA, ingredientA] }))
      .resolves.toMatchObject({ recommendedSizes: [2] });
    await expect(api.list(customerId, { selectedIngredientIds: [ingredientB] }))
      .rejects.toThrow("Phản hồi gợi ý nguyên liệu không hợp lệ.");
  });

  it("normalizes customer, branch and selected UUIDs before sending the request", async () => {
    const id = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    const branch = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
    const fetchMock = vi.fn(async () => Response.json({
      ...combinationResponse(), customerId: id, combinations: [],
    }));
    vi.stubGlobal("fetch", fetchMock);
    const api = createIngredientRecommendationApi(createApiClient({
      baseUrl: "http://gateway.test/api", retry: false,
      tokenProvider: { getAccessToken: async () => "token" },
    }));
    await api.list(id.toUpperCase(), {
      branchId: branch.toUpperCase(), selectedIngredientIds: [id, id.toUpperCase()],
    });
    const [url] = fetchMock.mock.calls[0] as unknown as [string];
    const parsed = new URL(url);
    expect(parsed.pathname).toContain(id);
    expect(parsed.searchParams.get("branchId")).toBe(branch);
    expect(parsed.searchParams.getAll("selectedIngredientIds")).toEqual([id]);
  });

  it("accepts 5-ingredient combinations when 4 are selected and handles size > 5 limit responses cleanly", async () => {
    const fiveIds = [
      ingredientA,
      ingredientB,
      "66666666-6666-4666-8666-666666666666",
      "77777777-7777-4777-8777-777777777777",
      "88888888-8888-4888-8888-888888888888",
    ];
    const fiveResponse: IngredientRecommendations = {
      customerId,
      status: "OK",
      validOrderCount: 6,
      modelVersion: "hvtra-ingredient-baseline-v1",
      combinationModelVersion: "hvtra-ingredient-combo-v1",
      items: [],
      recommendedSizes: [5],
      sizeInferenceSource: "DEFAULT_SIZES",
      combinations: [{
        combinationId: "99999999-9999-4999-8999-999999999999",
        rank: 1,
        ingredientIds: fiveIds,
        ingredients: fiveIds.map((id, index) => item({ ingredientId: id, ingredientName: `Nguyên liệu ${index + 1}` })),
        size: 5,
        behavioralScore: 0.8,
        pairScore: 0.2,
        priorScore: 0.3,
        finalScore: 0.6,
        evidenceSources: ["PRODUCT_BOM_PROXY"],
        reason: "Có nguyên liệu trong BOM hiện hành",
        selectedIngredientIds: fiveIds.slice(0, 4),
      }],
    };
    const overLimitResponse: IngredientRecommendations = {
      customerId,
      status: "OK",
      validOrderCount: 6,
      modelVersion: "hvtra-ingredient-baseline-v1",
      combinationModelVersion: "hvtra-ingredient-combo-v1",
      items: [],
      recommendedSizes: [],
      sizeInferenceSource: "NONE",
      combinations: [],
      combinationUnavailableReason: "SIZE_LIMIT_REACHED",
    };
    vi.stubGlobal("fetch", vi.fn()
      .mockResolvedValueOnce(Response.json(fiveResponse))
      .mockResolvedValueOnce(Response.json(overLimitResponse)));
    const api = createIngredientRecommendationApi(createApiClient({
      baseUrl: "http://gateway.test/api", retry: false,
      tokenProvider: { getAccessToken: async () => "token" },
    }));

    const accepted = await api.list(customerId, { selectedIngredientIds: fiveIds.slice(0, 4) });
    expect(accepted.combinations?.[0]?.size).toBe(5);
    const limited = await api.list(customerId, { selectedIngredientIds: [...fiveIds, "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"] });
    expect(limited.combinationUnavailableReason).toBe("SIZE_LIMIT_REACHED");
    expect(limited.combinations).toEqual([]);
  });

  it("renders accurate notices for AI size limit and single-ingredient fallback without masking other errors", () => {
    const sizeLimitHtml = renderToStaticMarkup(createElement(IngredientRecommendationPanel, {
      data: {
        ...combinationResponse(),
        combinations: [],
        recommendedSizes: [],
        sizeInferenceSource: "NONE",
        combinationUnavailableReason: "SIZE_LIMIT_REACHED",
      },
      loading: false,
      error: "",
      selectedIngredientIds: [ingredientA, ingredientB, "id3", "id4", "id5"],
      onAddAll: vi.fn(),
    }));
    expect(sizeLimitHtml).toContain("AI đã đạt giới hạn gợi ý tổ hợp.");
    expect(sizeLimitHtml).toContain("tối đa 10 nguyên liệu cho gói trà");
    expect(sizeLimitHtml).not.toContain("Đã đạt giới hạn tối đa 10 nguyên liệu");

    const singleFallbackHtml = renderToStaticMarkup(createElement(IngredientRecommendationPanel, {
      data: {
        ...combinationResponse(),
        combinations: [],
        recommendedSizes: [],
        sizeInferenceSource: "NONE",
        combinationUnavailableReason: "SINGLE_INGREDIENT_FALLBACK",
      },
      loading: false,
      error: "",
      selectedIngredientIds: [],
      onAddAll: vi.fn(),
    }));
    expect(singleFallbackHtml).toContain("1 nguyên liệu phù hợp khả dụng");
    expect(singleFallbackHtml).not.toContain("AI đã đạt giới hạn gợi ý tổ hợp");
  });
});
