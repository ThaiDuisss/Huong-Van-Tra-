import { ApiError } from "@/lib/api-client";

import { apiClient } from "../../../api/api-client";
import type {
  ApplicationPermissionsResponse,
  ApplicationResponse,
  ApplicationSecretResponse,
  CreateApplicationRequest,
  UpdateApplicationRequest,
} from "../types/application.types";

const BASE_PATH = "/identity/applications";

/** Quản lý phân hệ tích hợp qua Identity-Service; FE không gọi Keycloak trực tiếp. */
export const applicationApi = {
  list(keyword?: string) {
    return apiClient.get<ApplicationResponse[]>(BASE_PATH, {
      query: keyword?.trim() ? { keyword: keyword.trim() } : undefined,
    });
  },
  detail(id: string) {
    return apiClient.get<ApplicationResponse>(`${BASE_PATH}/${encodeURIComponent(id)}`);
  },
  create(input: CreateApplicationRequest) {
    return apiClient.post<ApplicationSecretResponse, CreateApplicationRequest>(BASE_PATH, input);
  },
  update(id: string, input: UpdateApplicationRequest) {
    return apiClient.put<ApplicationResponse, UpdateApplicationRequest>(
      `${BASE_PATH}/${encodeURIComponent(id)}`,
      input,
    );
  },
  changeStatus(id: string, enabled: boolean) {
    return apiClient.patch<ApplicationResponse, { enabled: boolean }>(
      `${BASE_PATH}/${encodeURIComponent(id)}/status`,
      { enabled },
    );
  },
  rotateSecret(id: string) {
    return apiClient.post<ApplicationSecretResponse, undefined>(
      `${BASE_PATH}/${encodeURIComponent(id)}/rotate-secret`,
      undefined,
    );
  },
  remove(id: string) {
    return apiClient.delete<void>(`${BASE_PATH}/${encodeURIComponent(id)}`);
  },
  permissions(id: string) {
    return apiClient.get<ApplicationPermissionsResponse>(`${BASE_PATH}/${encodeURIComponent(id)}/permissions`);
  },
  updatePermissions(id: string, permissions: string[]) {
    return apiClient.put<ApplicationPermissionsResponse, { permissions: string[] }>(
      `${BASE_PATH}/${encodeURIComponent(id)}/permissions`,
      { permissions },
    );
  },
};

export function describeApplicationError(error: unknown, fallback = "Không thể xử lý yêu cầu. Vui lòng thử lại.") {
  if (error instanceof ApiError) {
    if (error.status === 0) return "Không kết nối được máy chủ.";
    if (error.status === 408) return "Máy chủ phản hồi quá lâu.";
    // Backend trả AppException dưới dạng HTTP 400, mã thật nằm trong body (code = 403, message = "Forbidden").
    const forbidden = error.status === 403 || String(error.code) === "403" || /^forbidden$/i.test(error.message.trim());
    if (error.code === "KEYCLOAK_ADMIN_FORBIDDEN") {
      return "Identity-Service chưa được cấp đủ quyền quản lý client trên hệ thống đăng nhập.";
    }
    if (error.code === "PERMISSION_NOT_ALLOWED" && error.message.trim()) return error.message;
    if (error.status === 401 || forbidden) return "Chỉ quản trị hệ thống được quản lý phân hệ.";
    if (error.status === 404 && error.code !== "RESOURCE_NOT_FOUND") {
      return "API quản lý phân hệ chưa khả dụng trên môi trường này.";
    }
    if (error.status === 500) return "Máy chủ gặp lỗi, vui lòng thử lại.";
    if (error.message.trim()) return error.message;
  }
  return fallback;
}
