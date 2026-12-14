import { describe, expect, it } from "vitest";

import type { ApplicationResponse } from "../types/application.types";
import {
  buildConnectionText,
  filterApplications,
  parseRedirectUris,
  validateApplicationCode,
  validateApplicationForm,
  validateHomeUrl,
  validateRedirectUris,
} from "./application.utils";

function app(overrides: Partial<ApplicationResponse> = {}): ApplicationResponse {
  return {
    id: "1",
    code: "ke-toan",
    name: "Kế toán",
    description: null,
    type: "SERVICE",
    serviceAccount: true,
    redirectUris: [],
    status: "ACTIVE",
    secretRotatedAt: null,
    createdAt: null,
    connection: {
      clientId: "ke-toan",
      audience: "ke-toan",
      issuer: "https://auth.example/realms/hvt",
      discoveryUrl: "https://auth.example/realms/hvt/.well-known/openid-configuration",
      jwksUrl: "https://auth.example/realms/hvt/protocol/openid-connect/certs",
      tokenUrl: "https://auth.example/realms/hvt/protocol/openid-connect/token",
      authorizationUrl: null,
      apiAudience: "hvtra-pos",
    },
    portal: {
      homeUrl: null,
      icon: "layout-grid",
      color: "red",
      displayOrder: 0,
      showInPortal: false,
      roles: [],
      rolesEditable: true,
    },
    ...overrides,
  };
}

describe("validateApplicationCode", () => {
  it("accepts lowercase codes and normalizes case/whitespace", () => {
    expect(validateApplicationCode("ke-toan")).toBeNull();
    expect(validateApplicationCode("  Tai-Chinh ")).toBeNull();
  });

  it.each(["ab", "1abc", "ke_toan", "ke-toan-", "hvtra-finance", "order-service", "admin-cli"])(
    "rejects %s",
    (code) => {
      expect(validateApplicationCode(code)).not.toBeNull();
    },
  );
});

describe("redirect URIs", () => {
  it("parses one URI per line, dropping blanks and duplicates", () => {
    expect(parseRedirectUris(" https://a.vn/cb \n\nhttps://a.vn/cb\r\nhttp://localhost:4200/cb")).toEqual([
      "https://a.vn/cb",
      "http://localhost:4200/cb",
    ]);
  });

  it("accepts https and http only for localhost", () => {
    expect(validateRedirectUris(["https://a.vn/cb", "http://localhost:4200/cb", "http://127.0.0.1/cb"])).toBeNull();
  });

  it.each(["http://a.vn/cb", "https://*.a.vn/cb", "https://a.vn/cb#x", "not a url", "https://u:p@a.vn/cb"])(
    "rejects %s",
    (uri) => {
      expect(validateRedirectUris([uri])).not.toBeNull();
    },
  );

  it("requires at least one URI for web applications only", () => {
    expect(validateApplicationForm({ code: "ke-toan", name: "Kế toán", type: "WEB", redirectUris: [] })).not.toBeNull();
    expect(validateApplicationForm({ code: "ke-toan", name: "Kế toán", type: "SERVICE", redirectUris: [] })).toBeNull();
  });
});

describe("filterApplications / buildConnectionText", () => {
  it("filters by code or name", () => {
    const rows = [app(), app({ id: "2", code: "tai-chinh", name: "Tài chính" })];
    expect(filterApplications(rows, "TÀI").map((row) => row.code)).toEqual(["tai-chinh"]);
    expect(filterApplications(rows, "ke-").map((row) => row.code)).toEqual(["ke-toan"]);
  });

  it("never includes a secret and states the audience to verify", () => {
    const text = buildConnectionText(app());
    expect(text).toContain("client_id: ke-toan");
    expect(text).toContain('aud chứa "ke-toan"');
    expect(text).toContain('aud "hvtra-pos"');
    expect(text.toLowerCase()).not.toContain("secret");
  });
});

describe("validateHomeUrl", () => {
  it("accepts HVTra paths and https module URLs", () => {
    expect(validateHomeUrl("/admin", true)).toBeNull();
    expect(validateHomeUrl("https://ketoan.example", false)).toBeNull();
    expect(validateHomeUrl("http://localhost:4200", false)).toBeNull();
    expect(validateHomeUrl("", false)).toBeNull();
  });

  it.each(["//evil.example", "/a\\b", "javascript:alert(1)", "http://evil.example", "https://u:p@x.example"])(
    "rejects %s",
    (url) => {
      expect(validateHomeUrl(url, false)).not.toBeNull();
    },
  );

  it("requires a relative path for internal modules", () => {
    expect(validateHomeUrl("", true)).not.toBeNull();
    expect(validateHomeUrl("https://ketoan.example", true)).not.toBeNull();
  });
});
