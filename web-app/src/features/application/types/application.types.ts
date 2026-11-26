/** WEB: có giao diện, người dùng đăng nhập SSO. SERVICE: chỉ backend, gọi API bằng client_credentials. */
export type ApplicationType = "WEB" | "SERVICE";

export type ApplicationStatus = "ACTIVE" | "DISABLED";

/** Khớp `ConnectionInfo` của Identity-Service: thông tin giao cho đội phát triển phân hệ. */
export interface ApplicationConnectionInfo {
  clientId: string;
  /** Giá trị `aud` phân hệ phải kiểm tra khi xác thực token của chính nó. */
  audience: string;
  issuer: string;
  discoveryUrl: string;
  jwksUrl: string;
  tokenUrl: string;
  /** Chỉ có với phân hệ WEB. */
  authorizationUrl: string | null;
  /** Audience của API HVTra trong token service account; null nếu không có service account. */
  apiAudience: string | null;
}

export interface ApplicationResponse {
  id: string;
  code: string;
  name: string;
  description: string | null;
  type: ApplicationType;
  serviceAccount: boolean;
  redirectUris: string[];
  status: ApplicationStatus;
  /** ISO-8601 (UTC). */
  secretRotatedAt: string | null;
  createdAt: string | null;
  connection: ApplicationConnectionInfo;
}

/** Chỉ có khi tạo mới hoặc đổi secret; FE không lưu lại ở đâu cả. */
export interface ApplicationSecretResponse {
  application: ApplicationResponse;
  clientSecret: string;
}

export interface ApplicationPermissionsResponse {
  id: string;
  code: string;
  permissions: string[];
}

export interface CreateApplicationRequest {
  code: string;
  name: string;
  description: string | null;
  type: ApplicationType;
  serviceAccount: boolean;
  redirectUris: string[];
}

export interface UpdateApplicationRequest {
  name: string;
  description: string | null;
  redirectUris: string[];
}
