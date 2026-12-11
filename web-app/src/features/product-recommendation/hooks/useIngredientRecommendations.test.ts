import { afterEach, beforeEach, expect, it, vi } from "vitest";
import type { ReactElement, ReactNode } from "react";
import { useIngredientRecommendations } from "./useIngredientRecommendations";
import { ingredientRecommendationApi } from "../services/ingredientRecommendation.api";
import { IngredientRecommendationPanel } from "../components/IngredientRecommendationPanel";
import { CustomBundleBuilder } from "../../sales/components/custom-bundle/CustomBundleBuilder";
import type { IngredientRecommendations, RecommendedIngredient } from "../types/ingredientRecommendation.types";

// Execute state updates and effect cleanup explicitly to test the hook without a browser or API server.
const runtime = vi.hoisted(() => ({
  cells: [] as unknown[], cursor: 0,
  effects: [] as Array<() => void>,
  cleanups: [] as Array<undefined | (() => void)>,
}));
vi.mock("react", async (original) => {
  const actual = await original<typeof import("react")>();
  return {
    ...actual,
    useState: (initial: unknown) => {
      const index = runtime.cursor++;
      if (!(index in runtime.cells)) runtime.cells[index] = initial;
      return [runtime.cells[index], (next: unknown) => {
        runtime.cells[index] = typeof next === "function" ? next(runtime.cells[index]) : next;
      }];
    },
    useRef: (initial: unknown) => {
      const index = runtime.cursor++;
      if (!(index in runtime.cells)) runtime.cells[index] = { current: initial };
      return runtime.cells[index];
    },
    useMemo: (factory: () => unknown) => factory(),
    useCallback: (callback: unknown) => callback,
    useEffect: (effect: () => undefined | (() => void), dependencies: unknown[]) => {
      const index = runtime.cursor++;
      const previous = runtime.cells[index] as unknown[] | undefined;
      if (!previous || dependencies.some((value, position) => value !== previous[position])) {
        runtime.cells[index] = dependencies;
        runtime.effects.push(() => {
          runtime.cleanups[index]?.();
          runtime.cleanups[index] = effect();
        });
      }
    },
  };
});
vi.mock("../services/ingredientRecommendation.api", () => ({
  ingredientRecommendationApi: { list: vi.fn() },
}));

const customer = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
const branch = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
const first = "cccccccc-cccc-4ccc-8ccc-cccccccccccc";
const second = "dddddddd-dddd-4ddd-8ddd-dddddddddddd";
const response: IngredientRecommendations = {
  customerId: customer, status: "OK", validOrderCount: 5,
  modelVersion: "hvtra-ingredient-baseline-v1", items: [],
};
const options = { enabled: true, customerId: customer, branchId: branch, selectedIngredientIds: [first] };

function render<T>(callback: () => T): T {
  runtime.cursor = 0;
  const result = callback();
  runtime.effects.splice(0).forEach((effect) => effect());
  return result;
}

beforeEach(() => {
  vi.useFakeTimers();
  vi.stubGlobal("window", globalThis);
  runtime.cells = [];
  runtime.cleanups = [];
  runtime.effects = [];
  vi.mocked(ingredientRecommendationApi.list).mockReset().mockResolvedValue(response);
});
afterEach(() => {
  runtime.cleanups.forEach((cleanup) => cleanup?.());
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

it("normalizes UUID keys, reuses cache, debounces selection changes and aborts stale requests", async () => {
  render(() => useIngredientRecommendations(options));
  await vi.advanceTimersByTimeAsync(0);
  const request = vi.mocked(ingredientRecommendationApi.list);
  const initialSignal = request.mock.calls[0][1]?.signal;
  render(() => useIngredientRecommendations({
    ...options, customerId: customer.toUpperCase(), branchId: branch.toUpperCase(),
    selectedIngredientIds: [first.toUpperCase(), first],
  }));
  await vi.advanceTimersByTimeAsync(0);
  expect(request).toHaveBeenCalledTimes(1);
  expect(request.mock.calls[0][0]).toBe(customer);
  render(() => useIngredientRecommendations({ ...options, selectedIngredientIds: [second] }));
  expect(initialSignal?.aborted).toBe(true);
  await vi.advanceTimersByTimeAsync(149);
  expect(request).toHaveBeenCalledTimes(1);
  await vi.advanceTimersByTimeAsync(1);
  expect(request).toHaveBeenCalledTimes(2);
  render(() => useIngredientRecommendations({ ...options, branchId: second }));
  await vi.advanceTimersByTimeAsync(0);
  expect(request).toHaveBeenCalledTimes(3);
  render(() => useIngredientRecommendations({ ...options, customerId: second }));
  await vi.advanceTimersByTimeAsync(0);
  expect(request).toHaveBeenCalledTimes(4);
});

it("hides an expired snapshot before refetch after disabling and re-enabling", async () => {
  render(() => useIngredientRecommendations(options));
  await vi.advanceTimersByTimeAsync(0);
  expect(render(() => useIngredientRecommendations(options)).data).toBe(response);
  expect(render(() => useIngredientRecommendations({ ...options, enabled: false })).data).toBeNull();
  await vi.advanceTimersByTimeAsync(15_001);
  expect(render(() => useIngredientRecommendations(options)).data).toBeNull();
  await vi.advanceTimersByTimeAsync(0);
  expect(ingredientRecommendationApi.list).toHaveBeenCalledTimes(2);
  expect(render(() => useIngredientRecommendations(options)).data).toBe(response);
});

it("ignores a late aborted response", async () => {
  let finish!: (value: IngredientRecommendations) => void;
  vi.mocked(ingredientRecommendationApi.list).mockReturnValueOnce(new Promise((resolve) => { finish = resolve; }));
  render(() => useIngredientRecommendations(options));
  await vi.advanceTimersByTimeAsync(0);
  render(() => useIngredientRecommendations({ ...options, selectedIngredientIds: [second] }));
  finish(response);
  await Promise.resolve();
  expect(render(() => useIngredientRecommendations({ ...options, selectedIngredientIds: [second] })).data).toBeNull();
});

it("expires visible data and refreshes it while enabled", async () => {
  render(() => useIngredientRecommendations(options));
  await vi.advanceTimersByTimeAsync(0);
  render(() => useIngredientRecommendations(options));
  await vi.advanceTimersByTimeAsync(15_000);
  expect(render(() => useIngredientRecommendations(options)).data).toBeNull();
  await vi.advanceTimersByTimeAsync(0);
  expect(ingredientRecommendationApi.list).toHaveBeenCalledTimes(2);
});

function elements(node: ReactNode): ReactElement<Record<string, unknown>>[] {
  if (!node || typeof node !== "object") return [];
  if (Array.isArray(node)) return node.flatMap(elements);
  const element = node as ReactElement<Record<string, unknown>>;
  return [element, ...elements(element.props?.children as ReactNode)];
}

it("choosing a combination preserves quantities, deduplicates additions and does not submit", () => {
  const submit = vi.fn();
  const props = { ...options, mode: "AI_RECOMMENDATION" as const, submitLoading: false,
    onSubmit: submit, onCancel: vi.fn() };
  render(() => CustomBundleBuilder(props));
  // Existing draft and availability correspond to the component's local state cells.
  runtime.cells[4] = [{ ingredient: { id: first, name: "A", unitSymbol: "g", retailPricePerUnit: 1 }, quantity: "20g" }];
  runtime.cells[8] = { enough: true, lines: [] };
  const tree = render(() => CustomBundleBuilder(props));
  const panel = elements(tree).find((element) => element.type === IngredientRecommendationPanel)!;
  const add = panel.props.onAddAll as (items: RecommendedIngredient[]) => void;
  const item = { ingredientId: second, ingredientName: "B", unitSymbol: "g", availableQuantity: 100,
    retailPricePerUnit: 1 } as RecommendedIngredient;
  add([{ ...item, ingredientId: first }, item, item]);
  const draft = runtime.cells[4] as Array<{ ingredient: { id: string }; quantity: string }>;
  expect(draft.map((line) => line.ingredient.id)).toEqual([first, second]);
  expect(draft[0].quantity).toBe("20g");
  expect(draft[1].quantity).toBe("10g");
  expect(runtime.cells[8]).toBeNull();
  expect(submit).not.toHaveBeenCalled();
  runtime.cells[4] = Array.from({ length: 10 }, (_, index) => ({
    ingredient: { id: String(index), unitSymbol: "g" }, quantity: "20g",
  }));
  const full = runtime.cells[4];
  add([item]);
  expect(runtime.cells[4]).toBe(full);
});

it("editing ingredient quantity does not refetch recommendations", async () => {
  const props = { ...options, mode: "AI_RECOMMENDATION" as const, submitLoading: false,
    onSubmit: vi.fn(), onCancel: vi.fn() };
  render(() => CustomBundleBuilder(props));
  runtime.cells[4] = [{ ingredient: { id: first, name: "A", unitSymbol: "g", retailPricePerUnit: 1 }, quantity: "20g" }];
  render(() => CustomBundleBuilder(props));
  await vi.advanceTimersByTimeAsync(0);
  const tree = render(() => CustomBundleBuilder(props));
  const input = elements(tree).find((element) => element.props["aria-label"] === "Khối lượng A")!;
  (input.props.onChange as (event: unknown) => void)({ currentTarget: { value: "25g" } });
  render(() => CustomBundleBuilder(props));
  await vi.advanceTimersByTimeAsync(200);
  expect(ingredientRecommendationApi.list).toHaveBeenCalledTimes(1);
});
