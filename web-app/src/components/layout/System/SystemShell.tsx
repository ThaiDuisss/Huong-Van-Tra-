import { Suspense } from "react";
import { Outlet } from "react-router-dom";

import { RouteLoading } from "../../ui/RouteLoading";

import { SystemSidebar } from "./SystemSidebar";
import { SystemTopbar } from "./SystemTopbar";
import { filterSystemNavigationByRoles, type SystemNavigationItem } from "./system-navigation";

/** Lọc menu của một phân hệ theo vai trò và permission của người dùng. */
export type NavigationResolver = (
    roles: readonly string[] | undefined,
    permissions?: readonly string[],
) => SystemNavigationItem[];

interface SystemShellProps {
    /** Menu của phân hệ; mặc định là menu nghiệp vụ /system. */
    resolveNavigation?: NavigationResolver;
    /** Tên phân hệ, dùng cho breadcrumb khi trang không có trong menu. */
    moduleLabel?: string;
}

export function SystemShell({
    resolveNavigation = filterSystemNavigationByRoles,
    moduleLabel = "Hệ thống",
}: SystemShellProps = {}) {
    return (
        <div className="flex h-dvh min-h-0 overflow-hidden bg-[#f7f8fb] text-gray-500">
            <SystemSidebar resolveNavigation={resolveNavigation} />
            <div className="flex min-w-0 flex-1 flex-col">
                <SystemTopbar resolveNavigation={resolveNavigation} moduleLabel={moduleLabel} />
                <main className="min-h-0 flex-1 overflow-y-auto px-3 py-3 sm:px-4 lg:px-4 lg:py-4">
                    <Suspense fallback={<RouteLoading />}>
                        <Outlet />
                    </Suspense>
                </main>
            </div>
        </div>
    );
}
