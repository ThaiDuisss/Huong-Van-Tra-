import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { beforeEach, expect, it, vi } from "vitest";

import type { CatalogResourceManagementProps } from "../components/CatalogResourceManagement";
import type { PageResult } from "../types/product.types";
import type { VariantTasteProfilesPageItem } from "../types/variantTaste.types";

// Preserve state between server renders so page event handlers can be exercised
// without adding a DOM runtime to the project's node-only test environment.
const harness = vi.hoisted(() => ({
  slots: [] as unknown[],
  cursor: 0,
  props: null as CatalogResourceManagementProps<VariantTasteProfilesPageItem> | null,
  load: null as (() => Promise<unknown>) | null,
  canApprove: true,
  staleStatus: "ALL" as "ALL" | "ACTIVE" | "INACTIVE",
  resource: {
    data: null as PageResult<VariantTasteProfilesPageItem> | null,
    loading: false,
    error: "",
    refresh: vi.fn()
  },
  list: vi.fn(),
  dialog: null as { selectedItems: VariantTasteProfilesPageItem[]; onCompleted(ids: string[]): void } | null
}));

vi.mock("react", async (original) => {
  const actual = await original<typeof import("react")>();
  return {
    ...actual,
    useState(initial: unknown) {
      const index = harness.cursor++;
      if (!(index in harness.slots)) {
        harness.slots[index] = typeof initial === "function" ? initial() : initial;
      }
      return [harness.slots[index], (next: unknown) => {
        harness.slots[index] = typeof next === "function" ? next(harness.slots[index]) : next;
      }];
    }
  };
});
vi.mock("@tanstack/react-query", () => ({
  useQuery: () => ({ data: { versionCode: "current", manifestSha256: "digest" } })
}));
vi.mock("react-router-dom", () => ({ useNavigate: () => vi.fn() }));
vi.mock("@/auth/useAuthorization", () => ({
  useAuthorization: () => ({
    isManager: () => harness.canApprove, isSuperAdmin: () => false, hasPermission: () => false
  })
}));
vi.mock("../hooks/useApiResource", () => ({
  usePagedApiResource: (load: () => Promise<unknown>) => {
    harness.load = load;
    return harness.resource;
  }
}));
vi.mock("../hooks/useCatalogPageState", async (original) => {
  const actual = await original<typeof import("../hooks/useCatalogPageState")>();
  return {
    useCatalogPageState: () => ({ ...actual.useCatalogPageState(), status: harness.staleStatus })
  };
});
vi.mock("../services/variantTaste.api", () => ({
  variantTasteApi: { listVariantProfiles: harness.list }
}));
vi.mock("../components/CatalogResourceManagement", () => ({
  CatalogResourceManagement: (props: CatalogResourceManagementProps<VariantTasteProfilesPageItem>) => {
    harness.props = props;
    return createElement("div", null, props.extraHeaderActions);
  },
  TableCell: () => null
}));
vi.mock("../components/BulkTasteApprovalDialog", () => ({
  BulkTasteApprovalDialog: (props: NonNullable<typeof harness.dialog>) => {
    harness.dialog = props;
    return null;
  }
}));
vi.mock("../components/TasteReviewDialog", () => ({ TasteReviewDialog: () => null }));

import { TasteProfileListPage } from "./TasteProfileListPage";

function item(id: string, status = "DRAFT"): VariantTasteProfilesPageItem {
  return {
    id,
    variant: { id, sku: id, variantName: id },
    profiles: status === "NONE" ? [] : [{
      id: `profile-${id}`, variantId: id, status, taxonomyVersion: "current",
      taxonomySha256: "digest", profileRevision: 1
    }]
  } as VariantTasteProfilesPageItem;
}

function renderPage() {
  harness.cursor = 0;
  const html = renderToStaticMarkup(createElement(TasteProfileListPage));
  return { html, props: harness.props! };
}

beforeEach(() => {
  harness.slots = [];
  harness.cursor = 0;
  harness.canApprove = true;
  harness.staleStatus = "ALL";
  harness.dialog = null;
  harness.list.mockReset();
  harness.resource.refresh.mockReset();
  harness.resource.loading = false;
  harness.resource.error = "";
  harness.resource.data = {
    content: [item("one"), item("two"), item("stale", "STALE"), item("none", "NONE")],
    page: 0, size: 10, totalElements: 24, totalPages: 3, first: true, last: false
  };
});

it("combines search and profile filters, resets page and preserves server totals", async () => {
  let { props } = renderPage();
  expect(props.status).toBeUndefined();
  expect(props.onStatusChange).toBeUndefined();
  expect(props.filterLayout).toBe("full-width");
  expect(props.secondaryFilter!.options.map((option) => option.label)).toEqual([
    "Chưa thiết lập", "Chờ phê duyệt", "Đã phê duyệt", "Cần đánh giá lại", "Ngừng sử dụng"
  ]);
  props.onPageChange(3);
  props = renderPage().props;
  props.onQueryChange("tea");
  props.secondaryFilter!.onChange("DRAFT");
  props = renderPage().props;
  await harness.load!();
  expect(harness.list).toHaveBeenCalledWith(expect.objectContaining({
    page: 0, keyword: "tea", profileStatus: "DRAFT"
  }));
  expect(props.totalItems).toBe(24);
  expect(props.pageCount).toBe(3);
  expect(props.items).toHaveLength(4);
  props.secondaryFilter!.onChange("ALL");
  renderPage();
  await harness.load!();
  expect(harness.list).toHaveBeenLastCalledWith(expect.objectContaining({ profileStatus: undefined }));
});

it.each(["ACTIVE", "INACTIVE"] as const)("omits a previous hidden %s item filter from every request", async (status) => {
  harness.staleStatus = status;
  let { props } = renderPage();
  expect(props.status).toBeUndefined();
  expect(props.onStatusChange).toBeUndefined();
  await harness.load!();
  expect(harness.list.mock.lastCall![0]).not.toHaveProperty("status");
  props.secondaryFilter!.onChange("DRAFT");
  props = renderPage().props;
  props.onQueryChange("tea");
  props.onPageChange(2);
  renderPage();
  await harness.load!();
  expect(harness.list.mock.lastCall![0]).toEqual(expect.objectContaining({
    page: 1, keyword: "tea", profileStatus: "DRAFT"
  }));
  expect(harness.list.mock.lastCall![0]).not.toHaveProperty("status");
});

it("selects only current-page draft candidates and clears selection on filters, pages and new data", () => {
  renderPage().props.secondaryFilter!.onChange("DRAFT");
  let { props } = renderPage();
  expect(props.isRowSelectable!(item("stale", "STALE"))).toBe(false);
  props.onToggleSelectAll!();
  const view = renderPage();
  expect([...view.props.selectedIds!]).toEqual(["one", "two"]);
  expect(view.html).toContain("Đã chọn 2 mặt hàng trên trang này");
  view.props.onToggleSelectAll!();
  expect(renderPage().props.selectedIds!.size).toBe(0);
  props = renderPage().props;
  props.onToggleSelect!("one");
  expect(renderPage().props.selectedIds!.size).toBe(1);
  renderPage().props.onPageChange(2);
  expect(renderPage().props.selectedIds!.size).toBe(0);
  renderPage().props.onToggleSelect!("one");
  renderPage().props.secondaryFilter!.onChange("STALE");
  expect(renderPage().props.selectedIds!.size).toBe(0);
  renderPage().props.onToggleSelect!("stale");
  harness.resource.data = { ...harness.resource.data! };
  expect(renderPage().props.selectedIds!.size).toBe(0);
});

it.each(["query", "size", "refresh"])("clears selected rows when changing %s", (change) => {
  renderPage().props.onToggleSelect!("one");
  const { props } = renderPage();
  expect(props.selectedIds!.size).toBe(1);
  if (change === "query") props.onQueryChange("tea");
  if (change === "size") props.onPageSizeChange(20);
  if (change === "refresh") props.onRefresh();
  expect(renderPage().props.selectedIds!.size).toBe(0);
});

it("keeps exact dialog targets while refreshing after partial approval and clears table selection", () => {
  renderPage().props.onToggleSelect!("one");
  const { props } = renderPage();
  const actions = props.extraHeaderActions as { props: { children: unknown[] } };
  const approveButton = actions.props.children[1] as { props: { onClick(): void } };
  approveButton.props.onClick();
  renderPage();
  expect(harness.dialog!.selectedItems.map((row) => row.id)).toEqual(["one"]);
  harness.dialog!.onCompleted(["one"]);
  harness.resource.data = { ...harness.resource.data!, content: [item("two")] };
  const next = renderPage();
  expect(next.props.selectedIds!.size).toBe(0);
  expect(harness.resource.refresh).toHaveBeenCalledOnce();
  expect(harness.dialog!.selectedItems.map((row) => row.id)).toEqual(["one"]);
});

it("prevents selection for approval without manager permission in the pending filter", () => {
  harness.canApprove = false;
  renderPage().props.secondaryFilter!.onChange("DRAFT");
  const { props, html } = renderPage();
  expect(props.selectable).toBe(false);
  props.onToggleSelectAll!();
  expect(renderPage().props.selectedIds!.size).toBe(0);
  expect(html).not.toContain("Phê duyệt hàng loạt");
});
