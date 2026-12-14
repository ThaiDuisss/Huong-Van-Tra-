import { apiClient } from "../../../api/api-client";

/** Một ô trên màn chọn phân hệ; khớp `PortalApplicationItem` của Identity-Service. */
export interface PortalApplication {
  id: string;
  code: string;
  name: string;
  description: string | null;
  homeUrl: string;
  icon: string;
  color: string;
  displayOrder: number;
  internal: boolean;
}

export const portalApi = {
  /** Phân hệ người dùng hiện tại được thấy (theo vai trò), đã sắp thứ tự. */
  myApplications() {
    return apiClient.get<PortalApplication[]>("/identity/me/applications");
  },
};
