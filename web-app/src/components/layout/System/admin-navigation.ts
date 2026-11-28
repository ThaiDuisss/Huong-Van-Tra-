import { Blocks, ScrollText, Settings, ShieldCheck, SlidersHorizontal, UserCog } from "lucide-react";

import {
  ACCOUNT_ROLES,
  ACTION_LOG_ROLES,
  SELLABLE_CONFIG_ROLES,
  SETTINGS_ROLES,
} from "../../../auth/role-utils";
import { routePaths } from "../../../routes/path";
import { filterNavigationByRoles, type SystemNavigationItem } from "./system-navigation";

/** Quyền vào phân hệ Quản trị hệ thống ngoài SUPER_ADMIN: người được giao quản lý phân quyền. */
export const ADMIN_MODULE_PERMISSIONS = ["permission:manage", "role:manage", "user:manage"];

/** Menu của phân hệ "Quản trị hệ thống" (/admin), tách khỏi menu nghiệp vụ /system. */
export const adminNavigationItems: SystemNavigationItem[] = [
  {
    key: "accounts",
    label: "Tài khoản",
    icon: UserCog,
    to: routePaths.adminAccounts,
    roles: ACCOUNT_ROLES,
  },
  {
    key: "applications",
    label: "Phân hệ tích hợp",
    icon: Blocks,
    to: routePaths.adminApplications,
    roles: ACCOUNT_ROLES,
  },
  {
    key: "action-logs",
    label: "Nhật ký hoạt động",
    icon: ScrollText,
    to: routePaths.adminActionLogs,
    roles: ACTION_LOG_ROLES,
  },
  {
    key: "sellable-config",
    label: "Cấu hình bán hàng",
    icon: SlidersHorizontal,
    to: routePaths.adminSellableConfig,
    roles: SELLABLE_CONFIG_ROLES,
  },
  {
    key: "settings",
    label: "Cài đặt",
    icon: Settings,
    roles: SETTINGS_ROLES,
    // Cùng permission với mục con và route Phân quyền, để nhóm không chặn người được cấp quyền.
    permissions: ADMIN_MODULE_PERMISSIONS,
    children: [
      {
        key: "authorization",
        label: "Phân quyền",
        icon: ShieldCheck,
        to: routePaths.adminAuthorization,
        roles: SETTINGS_ROLES,
        permissions: ADMIN_MODULE_PERMISSIONS,
      },
    ],
  },
];

export function filterAdminNavigationByRoles(
  userRoles: readonly string[] | undefined,
  userPermissions?: readonly string[],
): SystemNavigationItem[] {
  return filterNavigationByRoles(adminNavigationItems, userRoles, userPermissions);
}
