import { afterEach, beforeEach, expect, it, vi } from "vitest";
import type { ProductRecommendations, RecommendedProductView } from "../types/productRecommendation.types";
import { useProductRecommendations } from "./useProductRecommendations";
import { loadRecommendedProduct, loadRecommendedProducts, productRecommendationApi } from "../services/productRecommendation.api";

const runtime = vi.hoisted(() => ({
  cells: [] as unknown[], cursor: 0,
  effects: [] as Array<() => void>, cleanups: [] as Array<undefined | (() => void)>,
  query: { data: null as ProductRecommendations | null, isFetching: false, isPending: false, isError: false, error: null },
  options: {} as Record<string, unknown>,
}));
vi.mock("react", () => ({
  useState: (initial: unknown) => {
    const index = runtime.cursor++;
    if (!(index in runtime.cells)) runtime.cells[index] = typeof initial === "function" ? initial() : initial;
    return [runtime.cells[index], (next: unknown) => {
      runtime.cells[index] = typeof next === "function" ? next(runtime.cells[index]) : next;
    }];
  },
  useEffect: (effect: () => undefined | (() => void), dependencies: unknown[]) => {
    const index = runtime.cursor++;
    const previous = runtime.cells[index] as unknown[] | undefined;
    if (!previous || dependencies.some((value, position) => value !== previous[position])) {
      runtime.cells[index] = dependencies;
      runtime.effects.push(() => { runtime.cleanups[index]?.(); runtime.cleanups[index] = effect(); });
    }
  },
}));
vi.mock("@tanstack/react-query", () => ({ useQuery: (options: Record<string, unknown>) => {
  runtime.options = options;
  return runtime.query;
} }));
vi.mock("../services/productRecommendation.api", async (original) => {
  const actual = await original<typeof import("../services/productRecommendation.api")>();
  return {
    ...actual,
    loadRecommendedProduct: vi.fn(),
    productRecommendationApi: { get: vi.fn(), getPersonalized: vi.fn() },
  };
});
// The old aggregate helper calls the real POS API; use the same deterministic delay fixture.
vi.mock("../../sales/services/posProduct.api", () => ({ posProductApi: { listProductVariants: vi.fn() } }));
import { posProductApi } from "../../sales/services/posProduct.api";

const customer = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
const response: ProductRecommendations = {
  customerId: customer, source: "MODEL",
  items: [1, 2, 3].map((rank) => ({ rank, productId: String(rank), productCode: `TEA-${rank}`, name: `Tea ${rank}`, score: 1 / rank })),
};
function HookProbe(customerId: string | null = customer, mode: "EXPLORE" | "FAMILIAR" | "DISCOVERY" | "REPEAT" = "EXPLORE", scope = "invoice-A") {
  runtime.cursor = 0;
  const state = useProductRecommendations(customerId, mode, scope);
  runtime.effects.splice(0).forEach((effect) => effect());
  return state;
}
const render = HookProbe;
beforeEach(() => {
  vi.useFakeTimers();
  runtime.cells = []; runtime.cleanups = []; runtime.effects = [];
  runtime.query = { data: response, isFetching: false, isPending: false, isError: false, error: null };
  vi.mocked(loadRecommendedProduct).mockReset();
  vi.mocked(productRecommendationApi.get).mockReset().mockResolvedValue(response);
  vi.mocked(productRecommendationApi.getPersonalized).mockReset().mockResolvedValue(response);
  vi.mocked(posProductApi.listProductVariants).mockReset();
});
afterEach(() => {
  runtime.cleanups.forEach((cleanup) => cleanup?.());
  vi.useRealTimers();
});
it("publishes independent metadata at 100/250/1000 ms while the former aggregate waits for 1000 ms", async () => {
  const delays: Record<string, number> = { "1": 100, "2": 250, "3": 1000 };
  vi.mocked(posProductApi.listProductVariants).mockImplementation((id) => new Promise((resolve) => {
    setTimeout(() => resolve([]), delays[id]);
  }));
  vi.mocked(loadRecommendedProduct).mockImplementation((recommendation) => new Promise((resolve) => {
    setTimeout(() => resolve({ recommendation, variants: [] }), delays[recommendation.productId]);
  }));
  let aggregateReady = false;
  const old = loadRecommendedProducts(response, new AbortController().signal).then(() => { aggregateReady = true; });
  expect(render().products.every((product) => product.loading)).toBe(true);
  await vi.advanceTimersByTimeAsync(100);
  let state = render();
  expect(state.products.map((product) => Boolean(product.loading))).toEqual([false, true, true]);
  expect(aggregateReady).toBe(false);
  await vi.advanceTimersByTimeAsync(150);
  state = render();
  expect(state.products.map((product) => Boolean(product.loading))).toEqual([false, false, true]);
  expect(aggregateReady).toBe(false);
  await vi.advanceTimersByTimeAsync(750);
  await old;
  expect(render().products.every((product) => !product.loading)).toBe(true);
  expect(aggregateReady).toBe(true);
  expect(loadRecommendedProduct).toHaveBeenCalledTimes(3);
  expect(posProductApi.listProductVariants).toHaveBeenCalledTimes(3);
  expect(render().products.map((product) => product.recommendation)).toEqual(response.items);
});
it("keeps one failed metadata branch local and ignores late metadata after a context change", async () => {
  const pending: Array<{ resolve(value: RecommendedProductView): void; signal: AbortSignal }> = [];
  vi.mocked(loadRecommendedProduct).mockImplementation((_, signal) => new Promise((resolve) => { pending.push({ resolve, signal }); }));
  render();
  pending[0].resolve({ recommendation: response.items[0], variants: [], error: "metadata unavailable" });
  await Promise.resolve();
  expect(render().products[0].error).toBe("metadata unavailable");
  expect(render().error).toBe("");
  runtime.query.data = { ...response, customerId: "other", items: [{ ...response.items[0], productId: "new" }] };
  expect(render("other", "FAMILIAR", "invoice-B").products[0].loading).toBe(true);
  expect(pending[1].signal.aborted).toBe(true);
  pending[1].resolve({ recommendation: response.items[1], variants: [] });
  await Promise.resolve();
  expect(render("other", "FAMILIAR", "invoice-B").products.map((product) => product.recommendation.productId)).toEqual(["new"]);
});
it("hides cached data during fresh verification and aborts metadata when closed", () => {
  let signal: AbortSignal | undefined;
  vi.mocked(loadRecommendedProduct).mockImplementation((_, current) => { signal = current; return new Promise(() => {}); });
  render();
  runtime.query.isFetching = true;
  const state = render();
  expect(state.loading).toBe(true); expect(state.result).toBeNull(); expect(state.products).toEqual([]);
  expect(signal?.aborted).toBe(true);
  expect(runtime.options.staleTime).toBe(0);
  expect(runtime.options.refetchOnWindowFocus).toBe(false);
});
it("isolates invoice/customer/mode keys and uses a fresh V1 idempotency key for each inference", async () => {
  runtime.query.data = null;
  render(customer, "DISCOVERY", "invoice-A");
  const firstKey = runtime.options.queryKey;
  const query = runtime.options.queryFn as (context: { signal: AbortSignal }) => Promise<ProductRecommendations>;
  const signal = new AbortController().signal;
  await query({ signal }); await query({ signal });
  const calls = vi.mocked(productRecommendationApi.get).mock.calls;
  expect(calls[0][2]).not.toBe(calls[1][2]);
  expect(calls[0][3]).toBe(signal);
  render(customer, "REPEAT", "invoice-A"); expect(runtime.options.queryKey).not.toEqual(firstKey);
  render(customer, "DISCOVERY", "invoice-B"); expect(runtime.options.queryKey).not.toEqual(firstKey);
  render("other", "DISCOVERY", "invoice-A"); expect(runtime.options.queryKey).not.toEqual(firstKey);
});
