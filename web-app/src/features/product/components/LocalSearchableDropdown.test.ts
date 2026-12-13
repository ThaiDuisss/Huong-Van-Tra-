import { beforeEach, expect, it, vi } from "vitest";
import { LocalSearchableDropdown } from "./LocalSearchableDropdown";

// Node-only callback harness, matching the existing frontend test environment.
const state = vi.hoisted(() => ({ search: "" }));
vi.mock("react", async (original) => ({
    ...await original<typeof import("react")>(),
    useState: () => [state.search, (value: string) => { state.search = value; }],
    useMemo: (factory: () => unknown) => factory(),
}));
beforeEach(() => { state.search = ""; });

it("searches only the supplied complete options and preserves the selected value/change contract", () => {
    const onChange = vi.fn();
    const props = { value: "g", onChange, options: [{ id: "g", name: "Gram (g)" }, { id: "kg", name: "Kilogram (kg)" }] };
    const first = LocalSearchableDropdown(props);
    expect(first.props.hasMore).toBe(false);
    expect(first.props.loading).toBe(false);
    first.props.onSearch("  KILOGRAM ");
    const filtered = LocalSearchableDropdown(props);
    expect(filtered.props.options).toEqual([props.options[1]]);
    expect(filtered.props.value).toBe("g");
    expect(onChange).not.toHaveBeenCalled();
    filtered.props.onChange("kg");
    expect(onChange).toHaveBeenCalledExactlyOnceWith("kg");
    filtered.props.onSearch("");
    expect(LocalSearchableDropdown(props).props.options).toEqual(props.options);
});

it("does not widen ingredient-compatible options and forwards disabled/loading states", () => {
    const props = { value: "g", onChange: vi.fn(), options: [{ id: "g", name: "Gram (g)" }], disabled: true, loading: true };
    const tree = LocalSearchableDropdown(props);
    tree.props.onSearch("litre");
    const result = LocalSearchableDropdown(props);
    expect(result.props.options).toEqual([]);
    expect(result.props.disabled).toBe(true);
    expect(result.props.loading).toBe(true);
    expect(result.props.hasMore).toBe(false);
});
