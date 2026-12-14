import type { ApplicationResponse, ApplicationType } from "../types/application.types";

/** Quyền quản trị không bao giờ cấp cho phân hệ (backend cũng chặn). */
export const BLOCKED_APPLICATION_PERMISSIONS: readonly string[] = ["permission:manage", "role:manage", "user:manage"];

export const APPLICATION_TYPE_OPTIONS: ReadonlyArray<{ value: ApplicationType; label: string; description: string }> = [
  {
    value: "SERVICE",
    label: "Chỉ backend (máy với máy)",
    description: "Hệ thống tự gọi API HVTra bằng client_credentials, không có người dùng đăng nhập.",
  },
  {
    value: "WEB",
    label: "Có giao diện người dùng",
    description: "Người dùng HVTra đăng nhập một lần (SSO) vào phân hệ qua redirect URI.",
  },
];

const CODE_PATTERN = /^[a-z][a-z0-9-]{1,48}[a-z0-9]$/;
const RESERVED_CODES = new Set(["account", "account-console", "admin-cli", "broker", "realm-management", "security-admin-console"]);

export function getApplicationTypeLabel(type: ApplicationType) {
  if (type === "INTERNAL") return "Nội bộ";
  return type === "WEB" ? "Có giao diện" : "Chỉ backend";
}

/**
 * Cùng quy tắc với ApplicationService.validateHomeUrl: đường dẫn trong HVTra bắt đầu bằng "/" (không "//"), hoặc https
 * tuyệt đối (http chỉ cho localhost). Phân hệ nội bộ chỉ dùng đường dẫn tương đối.
 */
export function validateHomeUrl(raw: string, internal: boolean): string | null {
  const value = raw.trim();
  if (!value) return internal ? "Phân hệ nội bộ phải có đường dẫn mở phân hệ." : null;
  const hasControlChar = [...value].some((ch) => ch.charCodeAt(0) < 0x20 || ch.charCodeAt(0) === 0x7f);
  if (value.includes("\\") || hasControlChar) return "Đường dẫn mở phân hệ không hợp lệ.";
  if (value.startsWith("/")) {
    return value.startsWith("//") ? "Đường dẫn mở phân hệ không hợp lệ." : null;
  }
  if (internal) return "Phân hệ nội bộ chỉ dùng đường dẫn bắt đầu bằng /, vd. /admin.";
  let url: URL;
  try {
    url = new URL(value);
  } catch {
    return "Đường dẫn mở phân hệ phải là https://... hoặc bắt đầu bằng /.";
  }
  const local = url.hostname === "localhost" || url.hostname === "127.0.0.1";
  if (!(url.protocol === "https:" || (url.protocol === "http:" && local)) || url.username || url.password) {
    return "Đường dẫn mở phân hệ phải là https (http chỉ cho localhost).";
  }
  return null;
}

/** Chuẩn hóa mã như backend (trim, chữ thường) để kiểm tra trước khi gửi. */
export function normalizeApplicationCode(raw: string) {
  return raw.trim().toLowerCase();
}

/** Cùng quy tắc với ApplicationService.validateCode; trả về thông báo lỗi hoặc null. */
export function validateApplicationCode(raw: string): string | null {
  const code = normalizeApplicationCode(raw);
  if (!CODE_PATTERN.test(code)) {
    return "Mã dài 3–50 ký tự, chỉ gồm chữ thường, số và dấu gạch ngang, bắt đầu bằng chữ (vd. ke-toan).";
  }
  if (RESERVED_CODES.has(code) || code.startsWith("hvtra-") || code.endsWith("-service")) {
    return "Mã này dành cho hệ thống: không dùng tiền tố hvtra- hoặc hậu tố -service.";
  }
  return null;
}

/** Mỗi dòng một URI; bỏ dòng trống và trùng. */
export function parseRedirectUris(text: string): string[] {
  const seen = new Set<string>();
  for (const line of text.split(/\r?\n/)) {
    const value = line.trim();
    if (value) seen.add(value);
  }
  return [...seen];
}

/** Cùng quy tắc với backend: https (http chỉ cho localhost), không *, không #fragment, không user:pass. */
export function validateRedirectUris(uris: readonly string[]): string | null {
  if (uris.length === 0) return "Phân hệ có giao diện phải khai báo ít nhất một redirect URI.";
  if (uris.length > 20) return "Tối đa 20 redirect URI.";
  for (const value of uris) {
    if (value.includes("*")) return `Redirect URI không được chứa ký tự *: ${value}`;
    let url: URL;
    try {
      url = new URL(value);
    } catch {
      return `Redirect URI không hợp lệ: ${value}`;
    }
    const local = url.hostname === "localhost" || url.hostname === "127.0.0.1";
    const schemeOk = url.protocol === "https:" || (url.protocol === "http:" && local);
    if (!schemeOk || !url.hostname || value.includes("#") || url.username || url.password) {
      return `Redirect URI phải là https (http chỉ cho localhost), không có #fragment: ${value}`;
    }
  }
  return null;
}

export function validateApplicationForm(input: {
  code?: string;
  name: string;
  type: ApplicationType;
  redirectUris: readonly string[];
}): string | null {
  if (input.code !== undefined) {
    const codeError = validateApplicationCode(input.code);
    if (codeError) return codeError;
  }
  if (!input.name.trim()) return "Vui lòng nhập tên phân hệ.";
  if (input.name.trim().length > 255) return "Tên phân hệ tối đa 255 ký tự.";
  if (input.type === "WEB") return validateRedirectUris(input.redirectUris);
  return null;
}

export function filterApplications(rows: readonly ApplicationResponse[], keyword: string) {
  const needle = keyword.trim().toLowerCase();
  if (!needle) return [...rows];
  return rows.filter((row) => row.code.includes(needle) || row.name.toLowerCase().includes(needle));
}

/** Nội dung gửi cho đội phát triển phân hệ (không kèm secret: secret gửi riêng qua kênh an toàn). */
export function buildConnectionText(app: ApplicationResponse) {
  const c = app.connection;
  if (!c) return "";
  const lines = [
    `Phân hệ: ${app.name}`,
    `client_id: ${c.clientId}`,
    `issuer: ${c.issuer}`,
    `discovery: ${c.discoveryUrl}`,
    `jwks_uri: ${c.jwksUrl}`,
    `token_endpoint: ${c.tokenUrl}`,
  ];
  if (c.authorizationUrl) lines.push(`authorization_endpoint: ${c.authorizationUrl}`);
  lines.push(`Kiểm tra token của phân hệ: iss = issuer, aud chứa "${c.audience}"`);
  if (c.apiAudience) lines.push(`Gọi API HVTra: token client_credentials có aud "${c.apiAudience}"`);
  return lines.join("\n");
}
