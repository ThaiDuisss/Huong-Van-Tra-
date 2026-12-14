import { describe, expect, it } from "vitest";

import {
  APPLICATION_COLORS,
  APPLICATION_ICONS,
  filterPortalApplications,
  resolvePortalTarget,
} from "./application-appearance";

describe("resolvePortalTarget", () => {
  it("navigates internally for HVTra paths", () => {
    expect(resolvePortalTarget("/admin")).toEqual({ kind: "internal", path: "/admin" });
    expect(resolvePortalTarget(" /workspace ")).toEqual({ kind: "internal", path: "/workspace" });
  });

  it("leaves the app for http(s) module URLs", () => {
    expect(resolvePortalTarget("https://ketoan.example/home")).toEqual({
      kind: "external",
      url: "https://ketoan.example/home",
    });
  });

  it.each(["//evil.example", "/\\evil.example", "javascript:alert(1)", "data:text/html,x", "", null])(
    "refuses unsafe target %s",
    (url) => {
      expect(resolvePortalTarget(url)).toEqual({ kind: "invalid" });
    },
  );
});

describe("filterPortalApplications", () => {
  const apps = [
    { name: "Quản trị hệ thống", code: "quan-tri-he-thong" },
    { name: "Kế toán", code: "ke-toan" },
  ];

  it("matches names without Vietnamese accents and by code", () => {
    expect(filterPortalApplications(apps, "ke toan").map((app) => app.code)).toEqual(["ke-toan"]);
    expect(filterPortalApplications(apps, "QUAN-TRI").map((app) => app.code)).toEqual(["quan-tri-he-thong"]);
    expect(filterPortalApplications(apps, "  ")).toHaveLength(2);
  });
});

describe("appearance presets", () => {
  // Phải khớp PortalPresets của Identity-Service.
  it("matches the backend preset keys", () => {
    expect(Object.keys(APPLICATION_ICONS).sort()).toEqual([
      "boxes", "briefcase", "building", "calculator", "calendar-check", "chart-column", "clipboard-list", "cpu",
      "factory", "file-signature", "file-text", "gauge", "landmark", "layout-grid", "megaphone", "network",
      "package", "ruler", "settings", "shopping-cart", "store", "truck", "users", "wallet",
    ]);
    expect(Object.keys(APPLICATION_COLORS).sort()).toEqual([
      "amber", "blue", "cyan", "green", "indigo", "orange", "pink", "purple", "red", "slate", "teal",
    ]);
  });
});
