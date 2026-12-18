import { afterEach, beforeEach, expect, it, vi } from "vitest";
import type { ReactElement, ReactNode } from "react";
import { useIngredientRecommendations } from "./useIngredientRecommendations";
import { ingredientRecommendationApi } from "../services/ingredientRecommendation.api";
import { IngredientRecommendationPanel } from "../components/IngredientRecommendationPanel";
import { CustomBundleBuilder } from "../../sales/components/custom-bundle/CustomBundleBuilder";
import type { IngredientRecommendations, RecommendedIngredient } from "../types/ingredientRecommendation.types";
import { posCustomBundleApi } from "../../sales/services/posCustomBundle.api";
import type { BundleAvailability } from "../../sales/services/posCustomBundle.api";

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
    useMemo: (factory: () => unknown, dependencies: unknown[]) => {
      const index = runtime.cursor++;
      const previous = runtime.cells[index] as { dependencies: unknown[]; value: unknown } | undefined;
      if (!previous || dependencies.some((value, position) => value !== previous.dependencies[position])) {
        runtime.cells[index] = { dependencies, value: factory() };
      }
      return (runtime.cells[index] as { value: unknown }).value;
    },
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
vi.mock("../services/ingredientRecommendation.api", async (original) => {
  const actual = await original<typeof import("../services/ingredientRecommendation.api")>();
  return { ...actual, ingredientRecommendationApi: { list: vi.fn() } };
});
vi.mock("../../sales/services/posCustomBundle.api", async (original) => {
  const actual = await original<typeof import("../../sales/services/posCustomBundle.api")>();
  return { ...actual, posCustomBundleApi: { ...actual.posCustomBundleApi, searchIngredients: vi.fn() } };
});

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
  vi.mocked(posCustomBundleApi.searchIngredients).mockReset().mockResolvedValue([]);
});
afterEach(() => {
  runtime.cleanups.forEach((cleanup) => cleanup?.());
  vi.restoreAllMocks();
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

it("searches through the owning API, preserves edited weights on duplicate clicks, removes and confirms the draft", async () => {
  const ingredient = { id: first, ingredientCode: "DEMO-A", name: "Manual tea", unitSymbol: "g", retailPricePerUnit: 2 };
  vi.mocked(posCustomBundleApi.searchIngredients).mockResolvedValue([ingredient]);
  const submit = vi.fn();
  const props = { ...options, mode: "AI_RECOMMENDATION" as const, submitLoading: false,
    onSubmit: submit, onCancel: vi.fn() };
  render(() => CustomBundleBuilder(props));
  await vi.advanceTimersByTimeAsync(250);
  expect(posCustomBundleApi.searchIngredients).toHaveBeenCalledWith("");
  const nodes = () => elements(render(() => CustomBundleBuilder(props)));
  const manualButton = () => nodes().find((element) => element.type === "button" && element.key === first)!;
  (manualButton().props.onClick as () => void)();
  const input = nodes().find((element) => element.props["aria-label"] === "Khối lượng Manual tea")!;
  (input.props.onChange as (event: unknown) => void)({ currentTarget: { value: "25g" } });
  (manualButton().props.onClick as () => void)();
  const weights = nodes().filter((element) => element.props["aria-label"] === "Khối lượng Manual tea");
  expect(weights).toHaveLength(1);
  expect(weights[0].props.value).toBe("25g");
  expect(submit).not.toHaveBeenCalled();
  const confirm = nodes().find((element) => {
    const child = element.props.children;
    return Array.isArray(child) && child.includes("Xác nhận gói trà và thêm vào đơn");
  })!;
  vi.spyOn(posCustomBundleApi, "checkAvailability").mockResolvedValue({ enough: true, lines: [
    { ingredientId: first, requiredQuantity: 25, availableQuantity: 100, missingQuantity: 0 },
  ] });
  (confirm.props.onClick as () => void)();
  await vi.advanceTimersByTimeAsync(0);
  expect(submit).toHaveBeenCalledExactlyOnceWith({ bundleName: "", note: "",
    lines: [{ ingredientId: first, ingredientName: "Manual tea", quantity: 25 }] });
  const remove = nodes().find((element) => element.props["aria-label"] === "Bỏ Manual tea")!;
  (remove.props.onClick as () => void)();
  expect(nodes().some((element) => element.props["aria-label"] === "Khối lượng Manual tea")).toBe(false);
});

it("tracks AI source vs adjusted composition independently of weight changes and resets on clear", async () => {
  const manualOption = { id: "33333333-3333-4333-8333-333333333333", ingredientCode: "M-3", name: "Manual Leaf", unitSymbol: "g", retailPricePerUnit: 2 };
  const extraOptions = Array.from({ length: 10 }, (_, idx) => ({
    id: `99999999-9999-4999-8999-00000000000${idx}`,
    ingredientCode: `OPT-${idx}`,
    name: `Opt ${idx}`,
    unitSymbol: "g",
    retailPricePerUnit: 2,
  }));
  vi.mocked(posCustomBundleApi.searchIngredients).mockResolvedValue([manualOption, ...extraOptions]);
  const props = { ...options, mode: "AI_RECOMMENDATION" as const, submitLoading: false,
    onSubmit: vi.fn(), onCancel: vi.fn() };
  render(() => CustomBundleBuilder(props));
  await vi.advanceTimersByTimeAsync(250);
  const nodes = () => elements(render(() => CustomBundleBuilder(props)));
  const badgeTexts = () => nodes()
    .map((el) => el.props.children)
    .flat()
    .filter((child): child is string => typeof child === "string");

  // 1. Apply an AI combination -> "Gói từ gợi ý AI", 2 / 10 counter
  const panel = nodes().find((element) => element.type === IngredientRecommendationPanel)!;
  const addCombo = panel.props.onAddAll as (items: RecommendedIngredient[]) => void;
  addCombo([
    { ingredientId: first, ingredientCode: "A", ingredientName: "Tea A", unitId: "u1", unitSymbol: "g", retailPricePerUnit: 1, availableQuantity: 100 } as RecommendedIngredient,
    { ingredientId: second, ingredientCode: "B", ingredientName: "Tea B", unitId: "u1", unitSymbol: "g", retailPricePerUnit: 1, availableQuantity: 100 } as RecommendedIngredient,
  ]);
  expect(badgeTexts()).toContain("Gói từ gợi ý AI");
  expect(badgeTexts()).not.toContain("Gói từ gợi ý AI · Đã điều chỉnh");

  // 2. Weight-only edit preserves "Gói từ gợi ý AI" without marking adjusted
  const weightInput = nodes().find((element) => element.props["aria-label"] === "Khối lượng Tea A")!;
  (weightInput.props.onChange as (event: unknown) => void)({ currentTarget: { value: "30g" } });
  expect(badgeTexts()).toContain("Gói từ gợi ý AI");
  expect(badgeTexts()).not.toContain("Gói từ gợi ý AI · Đã điều chỉnh");

  // 3. Adding a manual ingredient marks "Gói từ gợi ý AI · Đã điều chỉnh"
  const manualBtn = nodes().find((element) => element.type === "button" && element.key === manualOption.id)!;
  (manualBtn.props.onClick as () => void)();
  expect(badgeTexts()).toContain("Gói từ gợi ý AI · Đã điều chỉnh");

  // Duplicate manual click sets feedback instead of silent ignore
  (manualBtn.props.onClick as () => void)();
  expect(badgeTexts()).toContain('Nguyên liệu "Manual Leaf" đã có trong gói trà.');

  // 4. Add manually through 10 ingredients (exceeding AI size 5 cleanly)
  for (let i = 0; i < 7; i += 1) {
    const btn = nodes().find((element) => element.type === "button" && element.key === extraOptions[i].id)!;
    (btn.props.onClick as () => void)();
    await vi.advanceTimersByTimeAsync(200);
  }
  expect(badgeTexts()).not.toContain("Bundle tối đa 10 nguyên liệu.");
  const eleventhBtn = nodes().find((element) => element.type === "button" && element.key === extraOptions[7].id)!;
  (eleventhBtn.props.onClick as () => void)();
  expect(badgeTexts()).toContain("Bundle tối đa 10 nguyên liệu.");

  // 5. Removing all ingredients clears AI source baseline cleanly
  for (const name of ["Tea A", "Tea B", "Manual Leaf", ...extraOptions.slice(0, 7).map((o) => o.name)]) {
    const removeBtn = nodes().find((element) => element.props["aria-label"] === `Bỏ ${name}`)!;
    (removeBtn.props.onClick as () => void)();
  }
  expect(badgeTexts()).not.toContain("Gói từ gợi ý AI");
  expect(badgeTexts()).not.toContain("Gói từ gợi ý AI · Đã điều chỉnh");
});

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (error: Error) => void;
  const promise = new Promise<T>((yes, no) => { resolve = yes; reject = no; });
  return { promise, resolve: (value: T) => resolve(value), reject: (error: Error) => reject(error) };
}

it("isolates requested-size caches and rejects late responses after rapid size changes", async () => {
  const old = deferred<IngredientRecommendations>();
  const request = vi.mocked(ingredientRecommendationApi.list);
  request.mockReturnValueOnce(old.promise);
  const size2 = { ...options, requestedCombinationSize: 2 as const };
  const size4 = { ...options, requestedCombinationSize: 4 as const };
  render(() => useIngredientRecommendations(size2));
  await vi.advanceTimersByTimeAsync(0);
  const oldSignal = request.mock.calls[0][1]?.signal;
  expect(render(() => useIngredientRecommendations(size4)).data).toBeNull();
  expect(oldSignal?.aborted).toBe(true);
  await vi.advanceTimersByTimeAsync(150);
  expect(request.mock.calls[1][1]?.requestedCombinationSize).toBe(4);
  old.resolve({ ...response, status: "NO_AVAILABLE_INGREDIENTS" });
  await vi.advanceTimersByTimeAsync(0);
  expect(render(() => useIngredientRecommendations(size4)).data).toBe(response);
  expect(render(() => useIngredientRecommendations(size2)).data).toBeNull();
  await vi.advanceTimersByTimeAsync(150);
  expect(request).toHaveBeenCalledTimes(3);
  render(() => useIngredientRecommendations(size4));
  await vi.advanceTimersByTimeAsync(0);
  expect(request).toHaveBeenCalledTimes(3);
});

it("keeps the chosen size across underfilled, complete and overfilled drafts and aborts pending requests", async () => {
  const props = { ...options, mode: "AI_RECOMMENDATION" as const, submitLoading: false,
    onSubmit: vi.fn(), onCancel: vi.fn() };
  const panel = () => elements(render(() => CustomBundleBuilder(props)))
    .find((el) => el.type === IngredientRecommendationPanel)!;
  const setDraft = (count: number) => {
    runtime.cells[4] = selectionIds.slice(0, count).map((id) => ({
      ingredient: { id, name: id, unitSymbol: "g", retailPricePerUnit: 1 }, quantity: "27g",
    }));
  };
  expect(panel().props.requestedCombinationSize).toBe(2);
  await vi.advanceTimersByTimeAsync(0);
  expect(ingredientRecommendationApi.list).toHaveBeenLastCalledWith(customer,
    expect.objectContaining({ requestedCombinationSize: 2, selectedIngredientIds: [] }));
  const previousSignal = vi.mocked(ingredientRecommendationApi.list).mock.calls.at(-1)![1]?.signal;
  runtime.cells[5] = "My tea";
  runtime.cells[6] = "Keep note";
  for (const count of [2, 3, 5, 6, 4, 2]) {
    setDraft(count);
    expect(panel().props.requestedCombinationSize).toBe(2);
    expect(panel().props.data).toBeNull();
    expect(panel().props.loading).toBe(false);
    await vi.advanceTimersByTimeAsync(200);
  }
  expect(previousSignal?.aborted).toBe(true);
  expect(ingredientRecommendationApi.list).toHaveBeenCalledTimes(1);
  setDraft(1);
  panel();
  await vi.advanceTimersByTimeAsync(0);
  expect(ingredientRecommendationApi.list).toHaveBeenLastCalledWith(customer,
    expect.objectContaining({ requestedCombinationSize: 2, selectedIngredientIds: selectionIds.slice(0, 1) }));
  expect(runtime.cells[5]).toBe("My tea");
  expect(runtime.cells[6]).toBe("Keep note");
  expect((runtime.cells[4] as Array<{ quantity: string }>)[0].quantity).toBe("27g");
});

it("preserves a chosen larger size when adding fewer ingredients and changes size without refetching draft metadata", async () => {
  const props = { ...options, mode: "AI_RECOMMENDATION" as const, submitLoading: false,
    onSubmit: vi.fn(), onCancel: vi.fn() };
  const nodes = () => elements(render(() => CustomBundleBuilder(props)));
  const panel = () => nodes().find((el) => el.type === IngredientRecommendationPanel)!;
  const chooseSize = panel().props.onSizeChange as (size: number) => void;
  chooseSize(4);
  panel();
  await vi.advanceTimersByTimeAsync(0);
  expect(ingredientRecommendationApi.list).toHaveBeenLastCalledWith(customer,
    expect.objectContaining({ requestedCombinationSize: 4 }));
  runtime.cells[4] = [{ ingredient: { id: first, name: "A", unitSymbol: "g", retailPricePerUnit: 1 }, quantity: "31g" }];
  expect(panel().props.requestedCombinationSize).toBe(4);
  await vi.advanceTimersByTimeAsync(150);
  const count = vi.mocked(ingredientRecommendationApi.list).mock.calls.length;
  runtime.cells[5] = "New name";
  runtime.cells[6] = "New note";
  panel();
  await vi.advanceTimersByTimeAsync(200);
  expect(ingredientRecommendationApi.list).toHaveBeenCalledTimes(count);
});

it("keeps size through manual edits, size changes, AI completion and a fresh screen", async () => {
  const ingredients = [first, second, selectionIds[2]].map((id, index) => ({
    id, name: `Tea ${index}`, ingredientCode: `T${index}`, unitSymbol: "g", retailPricePerUnit: 1,
  }));
  vi.mocked(posCustomBundleApi.searchIngredients).mockResolvedValue(ingredients);
  const props = { ...options, mode: "AI_RECOMMENDATION" as const, submitLoading: false,
    onSubmit: vi.fn(), onCancel: vi.fn() };
  const nodes = () => elements(render(() => CustomBundleBuilder(props)));
  const panel = () => nodes().find((el) => el.type === IngredientRecommendationPanel)!;
  const choose = (size: number) => (panel().props.onSizeChange as (size: number) => void)(size);
  const click = (predicate: (el: ReactElement<Record<string, unknown>>) => boolean) => {
    (nodes().find(predicate)!.props.onClick as () => void)();
  };
  panel();
  await vi.advanceTimersByTimeAsync(250);
  choose(3);
  panel();
  await vi.advanceTimersByTimeAsync(150);
  click((el) => el.props.id === "custom-bundle-tab-manual");
  for (const ingredient of ingredients) {
    click((el) => el.type === "button" && el.key === ingredient.id);
    expect(panel().props.requestedCombinationSize).toBe(3);
    await vi.advanceTimersByTimeAsync(200);
  }
  const request = vi.mocked(ingredientRecommendationApi.list);
  const completedCalls = request.mock.calls.length;
  expect(panel().props.loading).toBe(false);
  choose(2);
  panel();
  await vi.advanceTimersByTimeAsync(200);
  expect(request).toHaveBeenCalledTimes(completedCalls);
  click((el) => el.props["aria-label"] === "Bỏ Tea 2");
  expect(panel().props.requestedCombinationSize).toBe(2);
  await vi.advanceTimersByTimeAsync(200);
  expect(request).toHaveBeenCalledTimes(completedCalls);
  click((el) => el.props["aria-label"] === "Bỏ Tea 1");
  panel();
  await vi.advanceTimersByTimeAsync(200);
  expect(request).toHaveBeenLastCalledWith(customer,
    expect.objectContaining({ requestedCombinationSize: 2, selectedIngredientIds: [first] }));
  click((el) => el.props.id === "custom-bundle-tab-ai");
  expect(panel().props.requestedCombinationSize).toBe(2);
  const additions = ingredients.slice(0, 2).map((item) => ({
    ingredientId: item.id, ingredientName: item.name, unitSymbol: "g",
    retailPricePerUnit: 1, availableQuantity: 100,
  })) as RecommendedIngredient[];
  (panel().props.onAddAll as (items: RecommendedIngredient[]) => void)(additions);
  expect(panel().props.requestedCombinationSize).toBe(2);
  expect(panel().props.data).toBeNull();
  const afterCompletion = request.mock.calls.length;
  await vi.advanceTimersByTimeAsync(200);
  expect(request).toHaveBeenCalledTimes(afterCompletion);
  expect(runtime.cells[4]).toHaveLength(2);
  choose(4);
  panel();
  await vi.advanceTimersByTimeAsync(200);
  expect(request).toHaveBeenLastCalledWith(customer,
    expect.objectContaining({ requestedCombinationSize: 4, selectedIngredientIds: [first, second] }));
  // Closing/discarding unmounts the builder; opening it again creates an empty draft at size 2.
  runtime.cleanups.forEach((cleanup) => cleanup?.());
  runtime.cells = [];
  runtime.cleanups = [];
  runtime.effects = [];
  expect(panel().props.requestedCombinationSize).toBe(2);
  await vi.advanceTimersByTimeAsync(0);
  expect(request).toHaveBeenLastCalledWith(customer,
    expect.objectContaining({ requestedCombinationSize: 2, selectedIngredientIds: [] }));
});

it("blocks explicit completed sizes inside the hook, including refresh, while retaining legacy inference", async () => {
  for (const count of [2, 3, 5, 6, 10]) {
    const state = render(() => useIngredientRecommendations({ ...options,
      selectedIngredientIds: selectionIds.slice(0, count), requestedCombinationSize: 2 }));
    expect(state.loading).toBe(false);
    expect(state.data).toBeNull();
    state.refresh();
    render(() => useIngredientRecommendations({ ...options,
      selectedIngredientIds: selectionIds.slice(0, count), requestedCombinationSize: 2 }));
    await vi.advanceTimersByTimeAsync(200);
  }
  expect(ingredientRecommendationApi.list).not.toHaveBeenCalled();
  render(() => useIngredientRecommendations({ ...options, selectedIngredientIds: [first, second] }));
  await vi.advanceTimersByTimeAsync(0);
  expect(ingredientRecommendationApi.list).toHaveBeenCalledTimes(1);
});

const selectionIds = Array.from({ length: 11 }, (_, index) =>
  `11111111-1111-4111-8111-${String(index).padStart(12, "0")}`);

it("keeps selection snapshots separate across 4/5/6/5/4, 10/9 and equal-sized replacements", async () => {
  const request = vi.mocked(ingredientRecommendationApi.list);
  request.mockImplementation(async (id, query) => ({
    ...response, customerId: id,
    status: query?.selectedIngredientIds?.length === 6 ? "NO_AVAILABLE_INGREDIENTS" : "OK",
    combinationUnavailableReason: query?.selectedIngredientIds?.length === 5 ? "SIZE_LIMIT_REACHED" : undefined,
  }));
  async function select(ids: string[]) {
    render(() => useIngredientRecommendations({ ...options, selectedIngredientIds: ids }));
    await vi.advanceTimersByTimeAsync(150);
    return render(() => useIngredientRecommendations({ ...options, selectedIngredientIds: ids }));
  }
  for (const size of [4, 5, 6, 5, 4]) {
    const result = await select(selectionIds.slice(0, size));
    expect(result.data?.status).toBe(size === 6 ? "NO_AVAILABLE_INGREDIENTS" : "OK");
    expect(result.data?.combinationUnavailableReason).toBe(size === 5 ? "SIZE_LIMIT_REACHED" : undefined);
  }
  expect(request).toHaveBeenCalledTimes(3);
  await select(selectionIds.slice(0, 10));
  await select(selectionIds.slice(0, 9));
  await select([...selectionIds.slice(0, 4), selectionIds[10]]);
  expect(request).toHaveBeenCalledTimes(6);
  expect(request.mock.calls.map(([, query]) => query?.selectedIngredientIds)).toEqual([
    selectionIds.slice(0, 4), selectionIds.slice(0, 5), selectionIds.slice(0, 6),
    selectionIds.slice(0, 10), selectionIds.slice(0, 9),
    [...selectionIds.slice(0, 4), selectionIds[10]],
  ]);
});

it("does not let an old snapshot TTL abort a newer pending selection request", async () => {
  const pending = deferred<IngredientRecommendations>();
  const request = vi.mocked(ingredientRecommendationApi.list);
  request.mockResolvedValueOnce(response).mockReturnValueOnce(pending.promise);
  render(() => useIngredientRecommendations(options));
  await vi.advanceTimersByTimeAsync(0);
  render(() => useIngredientRecommendations(options));
  await vi.advanceTimersByTimeAsync(14_900);
  const next = { ...options, selectedIngredientIds: [second] };
  render(() => useIngredientRecommendations(next));
  await vi.advanceTimersByTimeAsync(200);
  expect(request).toHaveBeenCalledTimes(2);
  expect(request.mock.calls[1][1]?.signal?.aborted).toBe(false);
  const fresh = { ...response, status: "NO_AVAILABLE_INGREDIENTS" as const };
  pending.resolve(fresh);
  await vi.advanceTimersByTimeAsync(0);
  expect(render(() => useIngredientRecommendations(next)).data).toBe(fresh);
});

it("rejects late success and error after rapid selection and customer changes", async () => {
  const old = deferred<IngredientRecommendations>();
  const middle = deferred<IngredientRecommendations>();
  const newest = deferred<IngredientRecommendations>();
  const request = vi.mocked(ingredientRecommendationApi.list);
  request.mockReturnValueOnce(old.promise).mockReturnValueOnce(middle.promise).mockReturnValueOnce(newest.promise);
  render(() => useIngredientRecommendations(options));
  await vi.advanceTimersByTimeAsync(0);
  render(() => useIngredientRecommendations({ ...options, selectedIngredientIds: [second] }));
  await vi.advanceTimersByTimeAsync(150);
  const nextCustomer = { ...options, customerId: second, selectedIngredientIds: selectionIds.slice(0, 5) };
  render(() => useIngredientRecommendations(nextCustomer));
  await vi.advanceTimersByTimeAsync(0);
  const fresh = { ...response, customerId: second };
  newest.resolve(fresh);
  await vi.advanceTimersByTimeAsync(0);
  middle.reject(new Error("obsolete error"));
  old.resolve({ ...response, status: "NO_AVAILABLE_INGREDIENTS" });
  await vi.advanceTimersByTimeAsync(0);
  const current = render(() => useIngredientRecommendations(nextCustomer));
  expect(current.data).toBe(fresh);
  expect(current.error).toBe("");
  expect(request).toHaveBeenCalledTimes(3);
});

async function availabilityBuilder(mode: "MANUAL" | "AI_RECOMMENDATION") {
  vi.mocked(posCustomBundleApi.searchIngredients).mockResolvedValue([
    { id: first, name: "Tea A", ingredientCode: "A", unitSymbol: "g", retailPricePerUnit: 1 },
    { id: second, name: "Tea B", ingredientCode: "B", unitSymbol: "g", retailPricePerUnit: 1 },
  ]);
  const props = { mode, branchId: branch as string | null, customerId: customer as string | null,
    submitLoading: false, onSubmit: vi.fn(), onCancel: vi.fn() };
  const nodes = () => elements(render(() => CustomBundleBuilder(props)));
  const texts = () => nodes().flatMap((node) => [node.props.children].flat(Infinity))
    .filter((text): text is string | number => typeof text === "string" || typeof text === "number").join(" ");
  const add = (id: string) => (nodes().find((node) => node.type === "button" && node.key === id)!
    .props.onClick as () => void)();
  const check = () => (nodes().find((node) => {
    const labels = [node.props.children].flat();
    return mode === "AI_RECOMMENDATION"
      ? labels.some((label) => typeof label === "string" &&
          ["Xác nhận gói trà và thêm vào đơn", "Đang kiểm tra tồn...", "Đang thêm..."].includes(label))
      : labels.includes("Kiểm tra tồn") || labels.includes("Đang kiểm tra...");
  })!.props.onClick as () => void)();
  const quantity = (value: string) => (nodes().find((node) => node.props["aria-label"] === "Khối lượng Tea A")!
    .props.onChange as (event: unknown) => void)({ currentTarget: { value } });
  const remove = () => (nodes().find((node) => node.props["aria-label"] === "Bỏ Tea A")!
    .props.onClick as () => void)();
  nodes();
  await vi.advanceTimersByTimeAsync(250);
  add(first);
  return { props, nodes, texts, add, check, quantity, remove };
}

const enoughStock: BundleAvailability = { enough: true, lines: [
  { ingredientId: first, requiredQuantity: 10, availableQuantity: 20, missingQuantity: 0 },
] };

it("AI confirmation checks the exact current amounts once, then waits for adding to finish", async () => {
  const stock = deferred<BundleAvailability>();
  const adding = deferred<void>();
  const request = vi.spyOn(posCustomBundleApi, "checkAvailability").mockReturnValue(stock.promise);
  const builder = await availabilityBuilder("AI_RECOMMENDATION");
  builder.props.onSubmit.mockReturnValue(adding.promise);
  const confirm = builder.nodes().find((node) => [node.props.children].flat().includes("Xác nhận gói trà và thêm vào đơn"))!;
  (confirm.props.onClick as () => void)();
  (confirm.props.onClick as () => void)(); // Same handler, before React can rerender.
  builder.check();
  expect(request).toHaveBeenCalledTimes(1);
  expect(builder.props.onSubmit).not.toHaveBeenCalled();
  expect(builder.texts()).toContain("Đang kiểm tra tồn...");
  expect(builder.nodes().find((node) => [node.props.children].flat().includes("Đang kiểm tra tồn..."))!.props.disabled).toBe(true);
  stock.resolve(enoughStock);
  await vi.advanceTimersByTimeAsync(0);
  expect(builder.props.onSubmit).toHaveBeenCalledExactlyOnceWith({ bundleName: "", note: "", lines: [
    { ingredientId: first, ingredientName: "Tea A", quantity: 10 },
  ] });
  expect(builder.texts()).toContain("Đang thêm...");
  builder.check();
  (confirm.props.onClick as () => void)();
  expect(request).toHaveBeenCalledTimes(1);
  expect(builder.props.onSubmit).toHaveBeenCalledTimes(1);
  adding.resolve();
  await vi.advanceTimersByTimeAsync(0);
  expect(builder.texts()).not.toContain("Đang thêm...");
});

it("AI shortage keeps the draft, displays required/available/missing stock and rechecks after edits", async () => {
  const request = vi.spyOn(posCustomBundleApi, "checkAvailability").mockResolvedValueOnce({ enough: false, lines: [
    { ingredientId: first, ingredientName: "Tea A", requiredQuantity: 10, availableQuantity: 6, missingQuantity: 4 },
  ] }).mockResolvedValueOnce({ enough: true, lines: [
    { ingredientId: first, requiredQuantity: 5, availableQuantity: 6, missingQuantity: 0 },
  ] });
  const builder = await availabilityBuilder("AI_RECOMMENDATION");
  builder.check();
  await vi.advanceTimersByTimeAsync(0);
  expect(builder.props.onSubmit).not.toHaveBeenCalled();
  expect(builder.texts()).toContain("Tea A: cần 10 g, khả dụng 6 g.");
  expect(builder.texts()).toContain("Thiếu  4");
  expect(builder.texts()).toContain("Chưa thêm gói vào đơn");
  expect(builder.nodes().find((node) => node.props["aria-label"] === "Khối lượng Tea A")!.props.value).toBe("10g");
  builder.quantity("5g");
  expect(builder.texts()).not.toContain("Chưa thêm gói vào đơn");
  builder.check();
  await vi.advanceTimersByTimeAsync(0);
  expect(request).toHaveBeenCalledTimes(2);
  expect(builder.props.onSubmit).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
    lines: [{ ingredientId: first, ingredientName: "Tea A", quantity: 5 }],
  }));
});

it.each(["API unavailable", "Request exceeded 15000ms"])("AI confirmation blocks on %s and allows retry", async (message) => {
  const request = vi.spyOn(posCustomBundleApi, "checkAvailability").mockRejectedValueOnce(new Error(message))
    .mockResolvedValueOnce(enoughStock);
  const builder = await availabilityBuilder("AI_RECOMMENDATION");
  builder.check();
  await vi.advanceTimersByTimeAsync(0);
  expect(builder.props.onSubmit).not.toHaveBeenCalled();
  expect(builder.texts()).toContain("Không kiểm tra được tồn nguyên liệu");
  expect(builder.nodes().find((node) => node.props["aria-label"] === "Khối lượng Tea A")!.props.value).toBe("10g");
  builder.check();
  await vi.advanceTimersByTimeAsync(0);
  expect(request).toHaveBeenCalledTimes(2);
  expect(builder.props.onSubmit).toHaveBeenCalledTimes(1);
});

it.each([
  null, {}, { enough: true, lines: [] },
  { enough: "true", lines: enoughStock.lines },
  { enough: true, lines: [{ ...enoughStock.lines[0], ingredientId: second }] },
  { enough: true, lines: [{ ...enoughStock.lines[0], requiredQuantity: 9 }] },
  { enough: true, lines: [{ ...enoughStock.lines[0], availableQuantity: 1 }] },
  { enough: true, lines: [{ ...enoughStock.lines[0], missingQuantity: 1 }] },
])("AI confirmation rejects unknown or inconsistent stock response %j", async (result) => {
  vi.spyOn(posCustomBundleApi, "checkAvailability").mockResolvedValue(result as BundleAvailability);
  const builder = await availabilityBuilder("AI_RECOMMENDATION");
  builder.check();
  await vi.advanceTimersByTimeAsync(0);
  expect(builder.props.onSubmit).not.toHaveBeenCalled();
  expect(builder.texts()).toContain("Chưa xác định được tồn nguyên liệu");
});

it("AI confirmation ignores old recommendation stock and checks current stock with base quantities", async () => {
  const request = vi.spyOn(posCustomBundleApi, "checkAvailability").mockResolvedValue({ enough: true, lines: [
    { ingredientId: first, requiredQuantity: 30, availableQuantity: 40, missingQuantity: 0 },
  ] });
  const builder = await availabilityBuilder("AI_RECOMMENDATION");
  const panel = builder.nodes().find((node) => node.type === IngredientRecommendationPanel)!;
  builder.remove();
  (panel.props.onAddAll as (items: RecommendedIngredient[]) => void)([
    { ingredientId: first, ingredientName: "Tea A", unitSymbol: "g", retailPricePerUnit: 1, availableQuantity: 1 } as RecommendedIngredient,
  ]);
  builder.quantity("0.03kg");
  builder.check();
  await vi.advanceTimersByTimeAsync(0);
  expect(request).toHaveBeenLastCalledWith(expect.objectContaining({ lines: [
    { ingredientId: first, ingredientName: "Tea A", quantity: 30 },
  ] }));
  expect(builder.props.onSubmit).toHaveBeenCalledTimes(1);
});

it("AI confirmation checks afresh each time and has no manual stock button or instruction", async () => {
  const request = vi.spyOn(posCustomBundleApi, "checkAvailability").mockResolvedValue(enoughStock);
  const builder = await availabilityBuilder("AI_RECOMMENDATION");
  expect(builder.texts()).not.toContain("Kiểm tra tồn");
  expect(builder.texts()).not.toContain("Chưa kiểm tra tồn kho thực tế");
  expect(builder.texts()).toContain("Giá dự kiến của Bundle");
  builder.check(); await vi.advanceTimersByTimeAsync(0);
  request.mockRejectedValueOnce(new Error("stock changed upstream"));
  builder.check(); await vi.advanceTimersByTimeAsync(0);
  expect(request).toHaveBeenCalledTimes(2);
  expect(builder.props.onSubmit).toHaveBeenCalledTimes(1);
  expect(builder.texts()).toContain("stock changed upstream");
});

it("cancels automatic confirmation even when the parent keeps the draft mounted for a discard prompt", async () => {
  const pending = deferred<BundleAvailability>();
  const request = vi.spyOn(posCustomBundleApi, "checkAvailability").mockReturnValue(pending.promise);
  const builder = await availabilityBuilder("AI_RECOMMENDATION");
  builder.check();
  const cancel = builder.nodes().find((node) => node.props.children === "Hủy")!;
  (cancel.props.onClick as () => void)();
  expect(builder.props.onCancel).toHaveBeenCalledTimes(1);
  expect(request.mock.calls[0][0].signal?.aborted).toBe(true);
  pending.resolve(enoughStock);
  await vi.advanceTimersByTimeAsync(0);
  expect(builder.props.onSubmit).not.toHaveBeenCalled();
});

for (const mode of ["MANUAL", "AI_RECOMMENDATION"] as const) {
  it(`${mode}: does not resurrect a completed result or error after context A/B/A`, async () => {
    const request = vi.spyOn(posCustomBundleApi, "checkAvailability").mockResolvedValue(enoughStock);
    const builder = await availabilityBuilder(mode);
    builder.check();
    await vi.advanceTimersByTimeAsync(0);
    expect(builder.texts()).toContain("Tạm đủ nguyên liệu");
    builder.props.branchId = second;
    expect(builder.texts()).not.toContain("Tạm đủ nguyên liệu");
    builder.props.branchId = branch;
    expect(builder.texts()).not.toContain("Tạm đủ nguyên liệu");
    request.mockRejectedValueOnce(new Error("context A failure"));
    builder.check();
    await vi.advanceTimersByTimeAsync(0);
    expect(builder.texts()).toContain("context A failure");
    builder.props.branchId = second;
    builder.nodes();
    builder.props.branchId = branch;
    expect(builder.texts()).not.toContain("context A failure");
  });

  for (const edit of ["quantity", "add", "remove", "context"] as const) {
    it(`${mode}: discards pending availability after ${edit}`, async () => {
      const pending = deferred<BundleAvailability>();
      const request = vi.spyOn(posCustomBundleApi, "checkAvailability").mockReturnValue(pending.promise);
      const builder = await availabilityBuilder(mode);
      builder.check();
      expect(request.mock.calls[0][0].lines[0].quantity).toBe(10);
      if (edit === "quantity") builder.quantity(mode === "MANUAL" ? "100" : "100g");
      if (edit === "add") builder.add(second);
      if (edit === "remove") builder.remove();
      if (edit === "context") builder.props.branchId = second;
      builder.nodes();
      expect(request.mock.calls[0][0].signal?.aborted).toBe(true);
      pending.resolve(enoughStock);
      await vi.advanceTimersByTimeAsync(0);
      expect(builder.texts()).not.toContain("Tạm đủ nguyên liệu");
      expect(builder.texts()).not.toContain("Đang kiểm tra...");
      expect(builder.props.onSubmit).not.toHaveBeenCalled();
    });
  }

  it(`${mode}: old success, failure and finally cannot replace the newer request`, async () => {
    const old = deferred<BundleAvailability>(), newer = deferred<BundleAvailability>();
    const request = vi.spyOn(posCustomBundleApi, "checkAvailability")
      .mockReturnValueOnce(old.promise).mockReturnValueOnce(newer.promise);
    const builder = await availabilityBuilder(mode);
    builder.check();
    if (mode === "AI_RECOMMENDATION") {
      builder.quantity("20g"); builder.nodes(); builder.quantity("10g"); builder.nodes();
    }
    builder.check(); // A new draft may start a new check after cancelling its predecessor.
    expect(request.mock.calls[0][0].signal?.aborted).toBe(true);
    old.reject(new Error("obsolete stock error"));
    await vi.advanceTimersByTimeAsync(0);
    expect(builder.texts()).toContain("Đang kiểm tra");
    expect(builder.texts()).not.toContain("obsolete stock error");
    newer.resolve(enoughStock);
    await vi.advanceTimersByTimeAsync(0);
    expect(builder.texts()).toContain("Tạm đủ nguyên liệu");
  });

  it(`${mode}: unmount/reset isolates a new builder from the old request`, async () => {
    const old = deferred<BundleAvailability>();
    const request = vi.spyOn(posCustomBundleApi, "checkAvailability").mockReturnValue(old.promise);
    const builder = await availabilityBuilder(mode);
    builder.check();
    runtime.cleanups.forEach((cleanup) => cleanup?.());
    expect(request.mock.calls[0][0].signal?.aborted).toBe(true);
    runtime.cells = []; runtime.cleanups = []; runtime.effects = [];
    const fresh = await availabilityBuilder(mode);
    old.resolve(enoughStock);
    await vi.advanceTimersByTimeAsync(0);
    expect(fresh.texts()).not.toContain("Tạm đủ nguyên liệu");
    expect(builder.props.onSubmit).not.toHaveBeenCalled();
  });

  for (const oldOutcome of ["success", "error"] as const) {
    it(`${mode}: late old ${oldOutcome} cannot overwrite a newer result or error`, async () => {
      const old = deferred<BundleAvailability>(), newer = deferred<BundleAvailability>();
      vi.spyOn(posCustomBundleApi, "checkAvailability")
        .mockReturnValueOnce(old.promise).mockReturnValueOnce(newer.promise);
      const builder = await availabilityBuilder(mode);
      builder.check();
      if (mode === "AI_RECOMMENDATION") {
        builder.quantity("20g"); builder.nodes(); builder.quantity("10g"); builder.nodes();
      }
      builder.check();
      if (oldOutcome === "success") {
        newer.reject(new Error("current stock error"));
      } else {
        newer.resolve(enoughStock);
      }
      await vi.advanceTimersByTimeAsync(0);
      if (oldOutcome === "success") old.resolve(enoughStock);
      else old.reject(new Error("obsolete stock error"));
      await vi.advanceTimersByTimeAsync(0);
      expect(builder.texts()).not.toContain("obsolete stock error");
      expect(builder.texts()).not.toContain("Đang kiểm tra...");
      if (oldOutcome === "success") {
        expect(builder.texts()).toContain("current stock error");
        expect(builder.texts()).not.toContain("Tạm đủ nguyên liệu");
      } else {
        expect(builder.texts()).toContain("Tạm đủ nguyên liệu");
      }
    });
  }

  it(`${mode}: name, note and an unchanged quantity preserve a valid stock result`, async () => {
    vi.spyOn(posCustomBundleApi, "checkAvailability").mockResolvedValue(enoughStock);
    const builder = await availabilityBuilder(mode);
    builder.check(); await vi.advanceTimersByTimeAsync(0);
    const input = builder.nodes().find((node) => node.props["aria-label"] === "Khối lượng Tea A")!;
    builder.quantity(input.props.value as string);
    for (const placeholder of ["Tên gói trà (tuỳ chọn)", "Ghi chú đóng gói (tuỳ chọn)"]) {
      (builder.nodes().find((node) => node.props.placeholder === placeholder)!.props.onChange as
        (event: unknown) => void)({ currentTarget: { value: "Changed text" } });
    }
    if (mode === "AI_RECOMMENDATION") builder.add(first);
    builder.quantity(mode === "AI_RECOMMENDATION" ? "0.01kg" : "10.0");
    expect(builder.texts()).toContain("Tạm đủ nguyên liệu");
    expect(posCustomBundleApi.checkAvailability).toHaveBeenCalledTimes(1);
  });
}

it("switches between AI gợi ý and Thêm nguyên liệu tabs while preserving bundle lines, weights, name, note and search", async () => {
  const manualItem = { id: first, ingredientCode: "DEMO-A", name: "Lá bạc hà", unitSymbol: "g", retailPricePerUnit: 100 };
  vi.mocked(posCustomBundleApi.searchIngredients).mockResolvedValue([manualItem]);
  const props = {
    ...options,
    mode: "AI_RECOMMENDATION" as const,
    submitLoading: false,
    onSubmit: vi.fn(),
    onCancel: vi.fn(),
  };
  render(() => CustomBundleBuilder(props));
  await vi.advanceTimersByTimeAsync(250);
  const nodes = () => elements(render(() => CustomBundleBuilder(props)));
  const tabById = (id: string) => nodes().find((el) => el.props.id === id)!;
  const panelById = (id: string) => nodes().find((el) => el.props.id === id)!;

  // Initial state: AI tab active, manual panel hidden
  expect(tabById("custom-bundle-tab-ai").props["aria-selected"]).toBe(true);
  expect(tabById("custom-bundle-tab-manual").props["aria-selected"]).toBe(false);
  expect(panelById("custom-bundle-panel-ai").props.hidden).toBe(false);
  expect(panelById("custom-bundle-panel-manual").props.hidden).toBe(true);

  // Switch to "Thêm nguyên liệu" tab
  (tabById("custom-bundle-tab-manual").props.onClick as () => void)();
  expect(tabById("custom-bundle-tab-manual").props["aria-selected"]).toBe(true);
  expect(panelById("custom-bundle-panel-manual").props.hidden).toBe(false);
  expect(panelById("custom-bundle-panel-ai").props.hidden).toBe(true);

  // Type search query, add manual ingredient, edit weight, bundle name & note
  const searchInput = nodes().find((el) => el.props["aria-label"] === "Tìm nguyên liệu bán lẻ theo tên hoặc mã")!;
  (searchInput.props.onChange as (event: unknown) => void)({ currentTarget: { value: "bạc hà" } });
  const addBtn = nodes().find((el) => el.type === "button" && el.key === first)!;
  (addBtn.props.onClick as () => void)();
  const weightInput = nodes().find((el) => el.props["aria-label"] === "Khối lượng Lá bạc hà")!;
  (weightInput.props.onChange as (event: unknown) => void)({ currentTarget: { value: "35g" } });
  (nodes().find((el) => el.props.placeholder === "Tên gói trà (tuỳ chọn)")!.props.onChange as (event: unknown) => void)(
    { currentTarget: { value: "Gói trà bạc hà" } }
  );
  (nodes().find((el) => el.props.placeholder === "Ghi chú đóng gói (tuỳ chọn)")!.props.onChange as (event: unknown) => void)(
    { currentTarget: { value: "Đóng túi zip" } }
  );

  // Switch back to "AI gợi ý" tab -> AI panel visible, all draft data preserved & AI updated with selected ingredient
  (tabById("custom-bundle-tab-ai").props.onClick as () => void)();
  await vi.advanceTimersByTimeAsync(200);
  expect(tabById("custom-bundle-tab-ai").props["aria-selected"]).toBe(true);
  expect(panelById("custom-bundle-panel-ai").props.hidden).toBe(false);
  expect(nodes().find((el) => el.props["aria-label"] === "Khối lượng Lá bạc hà")!.props.value).toBe("35g");
  expect(nodes().find((el) => el.props.placeholder === "Tên gói trà (tuỳ chọn)")!.props.value).toBe("Gói trà bạc hà");
  expect(nodes().find((el) => el.props.placeholder === "Ghi chú đóng gói (tuỳ chọn)")!.props.value).toBe("Đóng túi zip");
  expect(nodes().find((el) => el.props["aria-label"] === "Tìm nguyên liệu bán lẻ theo tên hoặc mã")!.props.value).toBe("bạc hà");
  expect(ingredientRecommendationApi.list).toHaveBeenLastCalledWith(
    customer,
    expect.objectContaining({ selectedIngredientIds: [first] })
  );
});
