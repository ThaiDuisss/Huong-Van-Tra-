import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { beforeEach, describe, expect, it, vi } from "vitest";

import type { TasteTaxonomy } from "../../customer/services/tasteSurvey.api";
import type {
  TasteReview,
  VariantTasteProfileResponse,
  VariantTasteProfilesPageItem
} from "../types/variantTaste.types";
import {
  buildSensoryDisplayRows,
  classifySelectedForBulkApproval,
  compareBomIngredients,
  evaluateReviewForApproval,
  formatAssessorName,
  formatSourceMethod,
  normalizeUnitLabel,
  runSequentialBulkApproval,
  summarizeVariantProfiles
} from "../utils/tasteProfileDisplay";

const mockNavigate = vi.fn();
const authState = {
  isQc: false,
  isManager: true,
  isSuperAdmin: false,
  canAssess: true
};

const v4Taxonomy: TasteTaxonomy = {
  versionCode: "hvtra-tea-v4",
  manifestSha256: "4".repeat(64),
  state: "PUBLISHED",
  current: true,
  manifest: {
    schemaVersion: 2,
    versionCode: "hvtra-tea-v4",
    attributes: [
      {
        attributeCode: "TEA_TYPE",
        label: "Nhóm trà",
        displayOrder: 1,
        selectionKind: "ENUM_SINGLE",
        maxSelections: 1,
        values: [
          { valueCode: "BLEND", label: "Trà phối trộn", displayOrder: 1 },
          { valueCode: "GREEN_TEA", label: "Trà xanh", displayOrder: 2 }
        ]
      },
      {
        attributeCode: "BITTERNESS",
        label: "Độ đắng",
        displayOrder: 2,
        selectionKind: "ORDINAL_SINGLE",
        maxSelections: 1,
        values: [
          { valueCode: "NONE", label: "Không đắng", displayOrder: 1 },
          { valueCode: "LOW", label: "Đắng nhẹ", displayOrder: 2 },
          { valueCode: "HIGH", label: "Đắng đậm", displayOrder: 3 }
        ]
      },
      {
        attributeCode: "AFTERTASTE",
        label: "Độ lưu hậu vị",
        displayOrder: 3,
        selectionKind: "ORDINAL_SINGLE",
        maxSelections: 1,
        values: [
          { valueCode: "NONE", label: "Không rõ hậu vị", displayOrder: 1 },
          { valueCode: "LOW", label: "Ngắn", displayOrder: 2 },
          { valueCode: "HIGH", label: "Lưu sâu", displayOrder: 3 }
        ]
      },
      {
        attributeCode: "FLAVOR",
        label: "Hương vị",
        displayOrder: 4,
        selectionKind: "ENUM_MULTI",
        maxSelections: 3,
        values: [
          { valueCode: "CITRUS", label: "Cam chanh", displayOrder: 1 },
          { valueCode: "HERBAL", label: "Thảo mộc", displayOrder: 2 },
          { valueCode: "FLORAL", label: "Hương hoa", displayOrder: 3 }
        ]
      },
      {
        attributeCode: "ADDED_SWEETNESS",
        label: "Độ ngọt bổ sung",
        displayOrder: 5,
        selectionKind: "ORDINAL_SINGLE",
        maxSelections: 1,
        allowsNotApplicable: true,
        values: [
          { valueCode: "NONE", label: "Không thêm chất tạo ngọt", displayOrder: 1 },
          { valueCode: "LOW", label: "Ngọt nhẹ", displayOrder: 2 }
        ]
      }
    ]
  }
};

const v3Taxonomy: TasteTaxonomy = {
  versionCode: "hvtra-tea-v3",
  manifestSha256: "3".repeat(64),
  state: "RETIRED",
  current: false,
  manifest: {
    schemaVersion: 1,
    versionCode: "hvtra-tea-v3",
    attributes: [
      {
        attributeCode: "FLAVOR",
        label: "Nốt hương (bộ cũ)",
        displayOrder: 1,
        selectionKind: "ENUM_MULTI",
        maxSelections: 3,
        values: [{ valueCode: "FRUITY", label: "Trái cây chín", displayOrder: 1 }]
      }
    ]
  }
};

function makeProfile(overrides: Partial<VariantTasteProfileResponse> = {}): VariantTasteProfileResponse {
  return {
    id: "prof-1",
    variantId: "var-1",
    taxonomyVersionId: "tax-v4",
    taxonomyVersion: v4Taxonomy.versionCode,
    taxonomySha256: v4Taxonomy.manifestSha256,
    profileRevision: 3,
    compositionRevision: 2,
    compositionSha256: "b".repeat(64),
    basisSnapshot: { quantity: "100", ingredients: [] },
    preparationCode: "HOT_BREW",
    preparationProtocol: {
      instructions: "Hãm nóng tiêu chuẩn",
      servingBasis: "200ml"
    } as unknown as VariantTasteProfileResponse["preparationProtocol"],
    preparationSha256: "c".repeat(64),
    sensoryValues: {
      TEA_TYPE: ["BLEND"],
      BITTERNESS: ["LOW"],
      AFTERTASTE: ["LOW"],
      FLAVOR: ["CITRUS", "HERBAL"]
    },
    sourceMethod: "PROTOTYPE_SIMULATED",
    assessedBy: "11111111-1111-4111-8111-111111111111",
    assessedAt: "2026-12-18T10:00:00Z",
    profileSha256: "d".repeat(64),
    status: "DRAFT",
    rankable: false,
    rowVersion: 0,
    createdAt: "2026-12-18T10:00:00Z",
    updatedAt: "2026-12-18T10:00:00Z",
    ...overrides
  };
}

function makeItem(
  id: string,
  sku: string,
  variantName: string,
  profiles: VariantTasteProfileResponse[]
): VariantTasteProfilesPageItem {
  return {
    id,
    variant: {
      id,
      sku,
      variantName,
      productName: variantName,
      sellingPrice: 120000,
      unitName: "Gói"
    } as VariantTasteProfilesPageItem["variant"],
    profiles
  };
}

const mockPageItems = {
  items: [
    makeItem("var-1", "TG-1GOI-00140", "Trà Gừng Vỏ Quýt Bụp Giấm 1 Gói", [
      makeProfile({ id: "prof-v4-draft", variantId: "var-1", profileRevision: 3, status: "DRAFT" }),
      makeProfile({
        id: "prof-v3-draft",
        variantId: "var-1",
        taxonomyVersion: "hvtra-tea-v3",
        taxonomySha256: "3".repeat(64),
        profileRevision: 2,
        status: "DRAFT"
      }),
      makeProfile({
        id: "prof-v3-stale",
        variantId: "var-1",
        taxonomyVersion: "hvtra-tea-v3",
        taxonomySha256: "3".repeat(64),
        profileRevision: 1,
        status: "STALE",
        approvedAt: "2026-11-20T10:00:00Z"
      })
    ]),
    makeItem("var-2", "SKU-APP-01", "Trà Sencha Đã Duyệt + Nháp Mới", [
      makeProfile({ id: "prof-2-draft", variantId: "var-2", profileRevision: 4, status: "DRAFT" }),
      makeProfile({
        id: "prof-2-approved",
        variantId: "var-2",
        profileRevision: 3,
        status: "APPROVED",
        approvedAt: "2026-12-10T10:00:00Z"
      })
    ]),
    makeItem("var-3", "SKU-EMPTY-01", "Trà Chưa Thiết Lập", [])
  ]
};

vi.mock("react-dom", async (original) => {
  const actual = await original<typeof import("react-dom")>();
  return {
    ...actual,
    createPortal: (node: unknown) => node
  };
});

vi.mock("react-router-dom", () => ({
  Link: ({ children, to, className }: { children: unknown; to: string; className?: string }) =>
    createElement("a", { href: to, className }, children as never),
  useLocation: () => ({ state: {} }),
  useNavigate: () => mockNavigate,
  useParams: () => ({})
}));

vi.mock("@/auth/useAuthorization", () => ({
  useAuthorization: () => ({
    isQc: () => authState.isQc,
    isManager: () => authState.isManager,
    isSuperAdmin: () => authState.isSuperAdmin,
    hasPermission: () => authState.canAssess
  })
}));

vi.mock("../hooks/useCatalogPageState", () => ({
  useCatalogPageState: () => ({
    page: 1,
    pageSize: 10,
    query: "",
    status: "ALL",
    secondaryValue: "ALL",
    setSecondaryValue: vi.fn(),
    setQuery: vi.fn(),
    setStatus: vi.fn(),
    setPage: vi.fn(),
    setPageSize: vi.fn()
  })
}));

vi.mock("../hooks/useApiResource", () => ({
  usePagedApiResource: () => ({
    data: {
      content: mockPageItems.items,
      page: 0,
      size: 10,
      totalElements: mockPageItems.items.length,
      totalPages: 1
    },
    loading: false,
    error: "",
    refresh: vi.fn()
  })
}));

import { TasteReviewDialog } from "../components/TasteReviewDialog";
import { TasteProfileListPage } from "./TasteProfileListPage";
import { buildBulkDraftPayload, buildSingleDraftAssessment } from "../services/variantTaste.api";

function renderListPage() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  client.setQueryData(["taste-current-taxonomy"], v4Taxonomy);
  return renderToStaticMarkup(
    createElement(QueryClientProvider, { client }, createElement(TasteProfileListPage))
  );
}

beforeEach(() => {
  authState.isQc = false;
  authState.isManager = true;
  authState.isSuperAdmin = false;
  authState.canAssess = true;
});

describe("Taste Profile List UI, RBAC and technical-code removal", () => {
  it("shows only full-width profile filters below search without item status controls", () => {
    const html = renderListPage();
    expect(html).toContain("Trạng thái hồ sơ");
    expect(html).not.toContain("Trạng thái mặt hàng");
    expect(html).not.toContain("Đang hoạt động");
    expect(html).not.toContain("Ngừng hoạt động");
    expect(html).not.toContain("lg:grid-cols-2");
    expect(html).toContain('class="contents"');
    expect(html).toContain("Ngừng sử dụng");
    expect(html).toContain("Cần đánh giá lại");
    expect(html.indexOf("Tìm theo tên sản phẩm")).toBeLessThan(html.indexOf("Trạng thái hồ sơ:"));
  });
  it("renders clean business badges without technical links, taxonomy codes, rowVersion, or preparation column", () => {
    const html = renderListPage();
    const visibleText = html.replace(/<[^>]+>/g, " ");

    // Không còn cột/cách pha hoặc chuỗi kỹ thuật trong nội dung hiển thị
    expect(visibleText).not.toContain("Cách thức / Mục đích");
    expect(visibleText).not.toContain("Ủ lạnh / Cold Brew");
    expect(visibleText).not.toContain("Pha nóng truyền thống");
    expect(visibleText).not.toContain("hvtra-tea-v4");
    expect(visibleText).not.toContain("hvtra-tea-v3");
    expect(visibleText).not.toContain("#3");
    expect(visibleText).not.toContain("#2");
    expect(visibleText).not.toContain("#1");
    expect(visibleText).not.toContain("(v0)");
    expect(visibleText).not.toContain("PROTOTYPE_SIMULATED");
    expect(visibleText).not.toContain("11111111-1111-4111-8111-111111111111");

    // Không có menu ba chấm trên màn Taste Profile; hiển thị nút hành động trực tiếp
    expect(visibleText).not.toContain("Mở thao tác cho");

    // Hiển thị đúng badge trạng thái nghiệp vụ & phân biệt Đã phê duyệt + Có nháp mới
    expect(visibleText).toContain("Chờ phê duyệt");
    expect(visibleText).toContain("Đã phê duyệt");
    expect(visibleText).toContain("Có nháp mới");
    expect(visibleText).toContain("Chưa thiết lập");

    // Hiển thị nút rõ ràng cho MANAGER và nút Phê duyệt hàng loạt bị disabled khi chưa tick chọn
    expect(visibleText).toContain("Xem và duyệt");
    expect(visibleText).toContain("Gán khẩu vị");
    expect(visibleText).toContain("Phê duyệt hàng loạt");
    expect(visibleText).toContain("Cập nhật khẩu vị hàng loạt");
    expect(html).toMatch(/<button[^>]*disabled=""[^>]*>[^<]*<svg[^>]*>[\s\S]*?<\/svg>Phê duyệt hàng loạt/);

    // Bảng không lệch cột: 6 th khớp 6 td mỗi dòng (3 dòng = 18 td)
    const thCount = (html.match(/<th\b/g) ?? []).length;
    const tdCount = (html.match(/<td\b/g) ?? []).length;
    expect(thCount).toBe(6);
    expect(tdCount).toBe(18);
  });

  it("hides bulk approval and direct approve action for QC accounts while preserving Gán khẩu vị", () => {
    authState.isQc = true;
    authState.isManager = false;
    authState.isSuperAdmin = false;
    authState.canAssess = true;

    const html = renderListPage();
    expect(html).not.toContain("Phê duyệt hàng loạt");
    expect(html).not.toContain("Xem và duyệt");
    expect(html).toContain("Cập nhật khẩu vị hàng loạt");
    expect(html).toContain("Xem chi tiết");
    expect(html).toContain("Gán khẩu vị");
  });

  it("hides batch checkboxes and bulk buttons for view-only users while keeping real status badges", () => {
    authState.isQc = false;
    authState.isManager = false;
    authState.isSuperAdmin = false;
    authState.canAssess = false;

    const html = renderListPage();
    const visibleText = html.replace(/<[^>]+>/g, " ");
    expect(html).not.toContain('type="checkbox"');
    expect(visibleText).not.toContain("Phê duyệt hàng loạt");
    expect(visibleText).not.toContain("Cập nhật khẩu vị hàng loạt");
    expect(visibleText).not.toContain("Xem và duyệt");
    expect(visibleText).not.toContain("Gán khẩu vị");
    // Trạng thái hồ sơ giữ nguyên theo dữ liệu
    expect(visibleText).toContain("Chờ phê duyệt");
    expect(visibleText).toContain("Đã phê duyệt");
    expect(visibleText).toContain("Chưa thiết lập");
    expect(visibleText).toContain("Xem chi tiết");
    // 4 cột nội dung + 1 cột Thao tác = 5 cột (không có cột checkbox)
    expect((html.match(/<th\b/g) ?? []).length).toBe(5);
    expect((html.match(/<td\b/g) ?? []).length).toBe(15);
  });

  it("renders unified TasteReviewDialog with Vietnamese sensory labels, BOM status, fixed footer and no technical enums", () => {
    const draft = makeProfile({
      id: "prof-v4-draft",
      variantId: "var-1",
      basisSnapshot: {
        quantity: "100",
        ingredients: [
          { ingredientId: "ing-1", quantity: "100", wasteRate: "0", unit: [{ unitId: "u-g" }] }
        ]
      },
      preparationProtocol: {
        waterCelsius: 95,
        waterMl: 200,
        dryMassGrams: 4,
        steepSeconds: 300,
        instructions: "Hãm nóng 5 phút",
        servingBasis: "200 ml",
        sensoryProvenance: "PROTOTYPE_SIMULATED"
      } as unknown as VariantTasteProfileResponse["preparationProtocol"]
    });
    const review: TasteReview = {
      profile: draft,
      currentRevision: draft.compositionRevision,
      currentDigest: draft.compositionSha256,
      currentBasis: draft.basisSnapshot,
      valid: true,
      hasReplacement: false
    };

    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    client.setQueryData(["taste-review", draft.id], review);
    client.setQueryData(["taste-review-bom", "var-1"], [
      {
        id: "bom-1",
        ingredient: { id: "ing-1", ingredientCode: "SENCHA", name: "Lá trà xanh Sencha" },
        quantity: 100,
        wasteRate: 0,
        unit: { id: "u-g", name: "g" }
      }
    ]);

    // Render trực tiếp TasteReviewDialog (createPortal đã mock trả thẳng node)
    vi.stubGlobal("document", { body: {} });
    let managerHtml: string;
    let qcHtml: string;
    try {
      managerHtml = renderToStaticMarkup(
        createElement(
          QueryClientProvider,
          { client },
          createElement(TasteReviewDialog, {
            item: makeItem("var-1", "TG-1GOI-00140", "Trà Gừng Vỏ Quýt Bụp Giấm 1 Gói", [draft]),
            currentTaxonomy: v4Taxonomy,
            onClose: vi.fn(),
            onEdit: vi.fn(),
            onSaved: vi.fn()
          })
        )
      );

      // Với tài khoản QC: vẫn xem chi tiết + BOM + cảm quan tiếng Việt nhưng không có nút Phê duyệt
      authState.isQc = true;
      authState.isManager = false;
      qcHtml = renderToStaticMarkup(
        createElement(
          QueryClientProvider,
          { client },
          createElement(TasteReviewDialog, {
            item: makeItem("var-1", "TG-1GOI-00140", "Trà Gừng Vỏ Quýt Bụp Giấm 1 Gói", [draft]),
            currentTaxonomy: v4Taxonomy,
            onClose: vi.fn(),
            onEdit: vi.fn(),
            onSaved: vi.fn()
          })
        )
      );
    } finally {
      vi.unstubAllGlobals();
    }

    const managerText = managerHtml.replace(/<[^>]+>/g, " ");

    // Tiếng Việt đầy đủ, BOM trùng khớp 1 danh sách (không hao hụt), nút Phê duyệt ngay trong popup
    expect(managerText).toContain("Trà Gừng Vỏ Quýt Bụp Giấm 1 Gói");
    expect(managerText).toContain("Thành phần sản phẩm không thay đổi.");
    expect(managerText).toContain("Lá trà xanh Sencha");
    expect(managerText).toContain("Hồ sơ mô phỏng");
    expect(managerText).toContain("Chưa xác định");
    expect(managerText).toContain("Trà phối trộn");
    expect(managerText).toContain("Đắng nhẹ");
    expect(managerText).toContain("Ngắn");
    expect(managerText).toContain("Cam chanh, Thảo mộc");
    expect(managerText).toContain("Phê duyệt");
    expect(managerText).toContain("Gán khẩu vị");

    // Đã bỏ hoàn toàn Thông tin bổ sung và tỷ lệ hao hụt
    expect(managerText).not.toContain("Thông tin bổ sung");
    expect(managerText).not.toContain("Hao hụt");
    expect(managerText).not.toContain("95 °C");

    // Kiểm tra lớp CSS cuộn độc lập trong DialogContent
    expect(managerHtml).toContain("max-h-[90dvh]");
    expect(managerHtml).toContain("min-h-0 flex-1 flex-col");
    expect(managerHtml).toContain("overflow-y-auto overscroll-contain");

    // Không rò rỉ enum, JSON key, UUID, mã taxonomy hay thông báo trùng lặp
    expect(managerText).not.toContain("PROTOTYPE_SIMULATED");
    expect(managerText).not.toContain("Đã ghi nhận nhân sự đánh giá");
    expect(managerText).not.toContain("CITRUS");
    expect(managerText).not.toContain("waterMl");
    expect(managerText).not.toContain("steepSeconds");
    expect(managerText).not.toContain("sensoryProvenance");
    expect(managerText).not.toContain("hvtra-tea-v4");
    expect(managerText).not.toContain("11111111-1111-4111-8111-111111111111");
    expect(managerText).not.toContain("Thành phần trước đây");

    const qcText = qcHtml.replace(/<[^>]+>/g, " ");
    expect(qcText).toContain("Trà phối trộn");
    expect(qcText).toContain("Gán khẩu vị");
    expect(qcText).not.toContain("Tôi đã kiểm tra thông tin mặt hàng");
  });
});

describe("Vietnamese sensory mapping, BOM diff and supplementary protocol formatting", () => {
  it("maps V4 and V3 taxonomy labels accurately, merges multi-select FLAVOR, and avoids generic LOW/HIGH or enum fallbacks", () => {
    const v4Rows = buildSensoryDisplayRows(
      {
        TEA_TYPE: ["BLEND"],
        BITTERNESS: ["LOW"],
        AFTERTASTE: ["LOW"],
        FLAVOR: ["CITRUS", "HERBAL", "CITRUS"],
        ADDED_SWEETNESS: ["NOT_APPLICABLE"]
      },
      v4Taxonomy,
      { includeUnrated: true }
    );

    const byCode = new Map(v4Rows.map((row) => [row.code, row]));
    expect(byCode.get("TEA_TYPE")?.displayValue).toBe("Trà phối trộn");
    // LOW có nhãn riêng theo từng thuộc tính
    expect(byCode.get("BITTERNESS")?.displayValue).toBe("Đắng nhẹ");
    expect(byCode.get("AFTERTASTE")?.displayValue).toBe("Ngắn");
    // Gộp nhiều giá trị FLAVOR vào 1 dòng, không lặp
    expect(v4Rows.filter((row) => row.code === "FLAVOR")).toHaveLength(1);
    expect(byCode.get("FLAVOR")?.displayValue).toBe("Cam chanh, Thảo mộc");
    expect(byCode.get("ADDED_SWEETNESS")?.displayValue).toBe("Không áp dụng");

    // V3 taxonomy sử dụng đúng nhãn V3
    const v3Rows = buildSensoryDisplayRows({ FLAVOR: ["FRUITY"] }, v3Taxonomy);
    expect(v3Rows).toEqual([
      { code: "FLAVOR", label: "Nốt hương (bộ cũ)", displayValue: "Trái cây chín", kind: "value" }
    ]);

    // Phân biệt Chưa đánh giá và Không có (NONE), không fallback raw enum
    const unratedRows = buildSensoryDisplayRows(
      { BITTERNESS: ["NONE"], TEA_TYPE: ["UNKNOWN_ENUM_CODE"] },
      v4Taxonomy,
      { includeUnrated: true }
    );
    const unratedMap = new Map(unratedRows.map((row) => [row.code, row]));
    expect(unratedMap.get("BITTERNESS")?.displayValue).toBe("Không đắng");
    expect(unratedMap.get("FLAVOR")?.displayValue).toBe("Chưa đánh giá");
    expect(unratedMap.get("TEA_TYPE")?.displayValue).toBe("Chưa xác định");
    expect(unratedMap.get("TEA_TYPE")?.displayValue).not.toContain("UNKNOWN_ENUM_CODE");
  });

  it("formats sourceMethod, assessor and unit labels cleanly", () => {
    expect(formatSourceMethod("PROTOTYPE_SIMULATED")).toBe("Hồ sơ mô phỏng");
    expect(formatSourceMethod("INTERNAL_PANEL")).toBe("Đánh giá nội bộ");
    expect(formatSourceMethod("EXPERT_TASTING")).toBe("Chuyên gia cảm quan (QC)");
    expect(formatAssessorName(makeProfile())).toBe("Chưa xác định");
    expect(normalizeUnitLabel("Gram")).toBe("g");
    expect(normalizeUnitLabel("gram")).toBe("g");
  });

  it("hides wasteRate from BOM display while still detecting added/removed/changed BOM ingredients", () => {
    const names = new Map([
      ["ing-1", "Trà xanh Sencha"],
      ["ing-2", "Hoa cúc vàng"],
      ["ing-3", "Gừng lát sấy"],
      ["u-g", "g"]
    ]);
    const diffs = compareBomIngredients(
      {
        ingredients: [
          { ingredientId: "ing-1", quantity: "80", wasteRate: "0", unit: [{ unitId: "u-g" }] },
          { ingredientId: "ing-2", quantity: "20", wasteRate: "2", unit: [{ unitId: "u-g" }] }
        ]
      },
      {
        ingredients: [
          { ingredientId: "ing-1", quantity: "90", wasteRate: "5", unit: [{ unitId: "u-g" }] },
          { ingredientId: "ing-3", quantity: "10", wasteRate: "0", unit: [{ unitId: "u-g" }] }
        ]
      },
      names
    );
    expect(diffs.find((d) => d.ingredientId === "ing-1")?.status).toBe("changed");
    expect("wasteRate" in (diffs.find((d) => d.ingredientId === "ing-1")?.after ?? {})).toBe(false);
    expect(diffs.find((d) => d.ingredientId === "ing-2")?.status).toBe("removed");
    expect(diffs.find((d) => d.ingredientId === "ing-3")?.status).toBe("added");
  });

  it("prioritizes current-taxonomy V4 draft over legacy V3 draft in variant summary", () => {
    const summary = summarizeVariantProfiles(mockPageItems.items[0].profiles, v4Taxonomy);
    expect(summary.primaryStatus).toBe("DRAFT");
    expect(summary.currentDrafts).toHaveLength(1);
    expect(summary.currentDrafts[0].id).toBe("prof-v4-draft");
    expect(summary.legacyProfiles).toHaveLength(2);
  });
});

describe("Bulk taste approval classification, review validation and sequential execution", () => {
  it("handles empty, single, multiple, mixed statuses (DRAFT/V3/STALE/APPROVED/RETIRED) and multi-draft variants", () => {
    expect(classifySelectedForBulkApproval([], v4Taxonomy)).toEqual({
      candidates: [],
      ineligible: []
    });

    const selected = [
      makeItem("v-ok-1", "SKU-1", "Trà 1", [makeProfile({ id: "p-ok-1", variantId: "v-ok-1" })]),
      makeItem("v-multi", "SKU-MULTI", "Trà 2 Nháp", [
        makeProfile({ id: "p-m1", variantId: "v-multi", profileRevision: 2 }),
        makeProfile({ id: "p-m2", variantId: "v-multi", profileRevision: 3 })
      ]),
      makeItem("v-v3", "SKU-V3", "Trà V3 cũ", [
        makeProfile({
          id: "p-v3",
          variantId: "v-v3",
          taxonomyVersion: "hvtra-tea-v3",
          taxonomySha256: "3".repeat(64)
        })
      ]),
      makeItem("v-app", "SKU-APP", "Trà Đã Duyệt", [
        makeProfile({ id: "p-app", variantId: "v-app", status: "APPROVED" })
      ]),
      makeItem("v-stale", "SKU-STALE", "Trà Cần Đánh Giá Lại", [
        makeProfile({ id: "p-stale", variantId: "v-stale", status: "STALE" })
      ]),
      makeItem("v-ret", "SKU-RET", "Trà Ngừng Dùng", [
        makeProfile({ id: "p-ret", variantId: "v-ret", status: "RETIRED" })
      ])
    ];

    const { candidates, ineligible } = classifySelectedForBulkApproval(selected, v4Taxonomy);
    expect(candidates.map((c) => c.sku)).toEqual(["SKU-1", "SKU-MULTI"]);
    // Biến thể có 2 nháp hợp lệ giữ cả 2 để người dùng chọn chính xác, không tự chọn tùy ý
    expect(candidates[1].currentDrafts.map((d) => d.id)).toEqual(["p-m2", "p-m1"]);
    expect(ineligible.map((i) => i.sku)).toEqual(["SKU-V3", "SKU-APP", "SKU-STALE", "SKU-RET"]);
    expect(ineligible[0].reason).toContain("bộ tiêu chí cũ");
  });

  it("blocks invalid BOM digest, non-DRAFT, or empty sensory values during /review evaluation", () => {
    const validProfile = makeProfile();
    const okReview: TasteReview = {
      profile: validProfile,
      currentRevision: validProfile.compositionRevision,
      currentDigest: validProfile.compositionSha256,
      currentBasis: {},
      valid: true,
      hasReplacement: false
    };
    expect(evaluateReviewForApproval(okReview, v4Taxonomy)).toEqual({ eligible: true });

    const digestMismatch = evaluateReviewForApproval(
      { ...okReview, currentDigest: "f".repeat(64) },
      v4Taxonomy
    );
    expect(digestMismatch.eligible).toBe(false);

    const emptySensory = evaluateReviewForApproval(
      { ...okReview, profile: makeProfile({ sensoryValues: {} }) },
      v4Taxonomy
    );
    expect(emptySensory.eligible).toBe(false);
  });

  it("approves sequentially with exact profileId/rowVersion, preserves successes on partial failure, and does not auto-retry version conflicts", async () => {
    const order: string[] = [];
    const progressLog: string[] = [];
    const targets = [
      {
        variantId: "v1",
        sku: "SKU-1",
        variantName: "Trà 1",
        productName: "Trà 1",
        profileId: "p1",
        rowVersion: 2,
        profile: makeProfile({ id: "p1", variantId: "v1", rowVersion: 2 })
      },
      {
        variantId: "v2",
        sku: "SKU-2",
        variantName: "Trà 2",
        productName: "Trà 2",
        profileId: "p2",
        rowVersion: 1,
        profile: makeProfile({ id: "p2", variantId: "v2", rowVersion: 1 })
      },
      {
        variantId: "v3",
        sku: "SKU-3",
        variantName: "Trà 3",
        productName: "Trà 3",
        profileId: "p3",
        rowVersion: 0,
        profile: makeProfile({ id: "p3", variantId: "v3", rowVersion: 0 })
      }
    ];

    const approveFn = vi.fn(async (profileId: string, rowVersion: number) => {
      order.push(`start:${profileId}@v${rowVersion}`);
      await new Promise((resolve) => setTimeout(resolve, 5));
      if (profileId === "p2") {
        order.push(`fail:${profileId}`);
        throw new Error("HTTP 412 Precondition Failed: rowVersion mismatch");
      }
      order.push(`end:${profileId}@v${rowVersion}`);
    });

    const result = await runSequentialBulkApproval(targets, approveFn, (current, total, target) => {
      progressLog.push(`${current}/${total}:${target.sku}`);
    });

    // Chạy tuần tự 1-by-1, không chạy song song ồ ạt, không retry p2
    expect(order).toEqual([
      "start:p1@v2",
      "end:p1@v2",
      "start:p2@v1",
      "fail:p2",
      "start:p3@v0",
      "end:p3@v0"
    ]);
    expect(approveFn).toHaveBeenCalledTimes(3);
    expect(approveFn).toHaveBeenNthCalledWith(1, "p1", 2);
    expect(approveFn).toHaveBeenNthCalledWith(2, "p2", 1);
    expect(approveFn).toHaveBeenNthCalledWith(3, "p3", 0);
    expect(progressLog).toEqual(["1/3:SKU-1", "2/3:SKU-2", "3/3:SKU-3"]);

    // p1 và p3 vẫn thành công dù p2 thất bại; p2 hiện rõ thông báo thay đổi phiên bản
    expect(result.succeeded.map((item) => item.sku)).toEqual(["SKU-1", "SKU-3"]);
    expect(result.failed).toHaveLength(1);
    expect(result.failed[0].sku).toBe("SKU-2");
    expect(result.failed[0].reason).toContain("Hồ sơ đã thay đổi sau khi mở hộp thoại");
  });
});

describe("Single and bulk draft payload preservation (regression)", () => {
  it("preserves existing preparationCode, preparationProtocol and sourceMethod when saving single draft", () => {
    const existing = makeProfile({
      preparationCode: "COLD_BREW",
      preparationProtocol: {
        waterCelsius: 6,
        steepSeconds: 28800,
        instructions: "Ủ lạnh 8 giờ",
        servingBasis: "500ml"
      } as unknown as VariantTasteProfileResponse["preparationProtocol"],
      sourceMethod: "PROTOTYPE_SIMULATED"
    });

    const payload = buildSingleDraftAssessment(
      existing,
      { TEA_TYPE: ["BLEND"], BITTERNESS: ["LOW"] },
      "INTERNAL_PANEL"
    );

    expect(payload.preparationCode).toBe("COLD_BREW");
    expect(payload.sourceMethod).toBe("PROTOTYPE_SIMULATED");
    expect(payload.preparationProtocol).toEqual(existing.preparationProtocol);
  });

  it("uses system defaults for brand-new profile and disables preparation updates on bulk draft", () => {
    expect(
      buildSingleDraftAssessment(null, { TEA_TYPE: ["GREEN_TEA"] }, "INTERNAL_PANEL")
    ).toEqual({
      preparationCode: "HOT_BREW",
      preparationProtocol: {
        instructions: "Pha theo tiêu chuẩn",
        servingBasis: "100ml"
      },
      sensoryValues: { TEA_TYPE: ["GREEN_TEA"] },
      sourceMethod: "INTERNAL_PANEL"
    });

    expect(
      buildBulkDraftPayload({
        variantIds: ["v-1", "v-2"],
        taxonomyVersion: "hvtra-tea-v4",
        sensoryValues: { BITTERNESS: ["LOW"] },
        enabledAttributes: ["BITTERNESS"],
        sourceMethod: "INTERNAL_PANEL"
      })
    ).toMatchObject({
      updatePreparationCode: false,
      updateWaterTemperatureCelsius: false,
      updateSteepTimeSeconds: false,
      updateDescription: false
    });
  });
});
