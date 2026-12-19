import {
    CircleHelp,
    LayoutGrid,
    MapPin,
    Menu,
    ShieldCheck
} from "lucide-react";
import { useMemo } from "react";
import { Link, useLocation } from "react-router-dom";

import { useAuth } from "../../../auth/auth-context";
import { NotificationButton } from "../../../features/notification/components/NotificationButton";
import { routePaths } from "../../../routes/path";
import { Button, IconButton } from "../../ui/Button";
import type { NavigationResolver } from "./SystemShell";
import {
    filterSystemNavigationByRoles,
    findNavigationTrail,
    getFirstNavigationPath,
} from "./system-navigation";

interface BreadcrumbResult {
    section: string;
    sectionTo?: string;
    page: string;
    pageTo?: string;
    subPage?: string;
}

const subRouteLabels: Record<string, { parentTo: string; label: string }> = {
    "/system/price-config/import": { parentTo: "/system/price-config", label: "Nhập Excel" },
    "/system/products/import": { parentTo: "/system/products", label: "Nhập excel" },
    "/system/products/": { parentTo: "/system/products", label: "Chi tiết sản phẩm" },
    "/system/product-variants/new": { parentTo: "/system/product-variants", label: "Tạo mặt hàng" },
    "/system/product-variants/edit/": { parentTo: "/system/product-variants", label: "Chỉnh sửa mặt hàng" },
    "/system/product-variants/import": { parentTo: "/system/product-variants", label: "Nhập excel" },
    "/system/product-variants/": { parentTo: "/system/product-variants", label: "Chi tiết mặt hàng" },
    "/system/manufacturing/ingredients/import": { parentTo: "/system/manufacturing/ingredients", label: "Nhập excel" },
    "/system/orders/invoices/": { parentTo: "/system/orders/invoices", label: "Chi tiết hóa đơn" },
    "/system/manufacturing/boms/": { parentTo: "/system/manufacturing/boms", label: "Chi tiết công thức" },
    "/system/marketing/discount-programs/": {
        parentTo: "/system/marketing/discount-programs",
        label: "Chi tiết chương trình giảm giá"
    },
    "/system/inventory/warehouse/sync": {
        parentTo: "/system/inventory/warehouse",
        label: "Đồng bộ dữ liệu"
    },
    "/management/inventory/receipts/new": {
        parentTo: "/management/inventory/receipts",
        label: "Tạo phiếu nhập kho"
    },
    "/management/inventory/receipts/import": {
        parentTo: "/management/inventory/receipts",
        label: "Nhập excel"
    },
    "/management/inventory/receipts/": {
        parentTo: "/management/inventory/receipts",
        label: "Chi tiết phiếu nhập kho"
    },
    "/management/inventory/production-orders/new": {
        parentTo: "/management/inventory/production-orders",
        label: "Tạo lệnh sản xuất"
    },
    "/management/inventory/production-orders/": {
        parentTo: "/management/inventory/production-orders",
        label: "Chi tiết lệnh sản xuất"
    },
    "/management/inventory/custom-bundles/": {
        parentTo: "/management/inventory/custom-bundles",
        label: "Chi tiết đóng trà theo yêu cầu"
    },
    "/management/inventory/stocktakes/new": {
        parentTo: "/management/inventory/stocktakes",
        label: "Tạo kỳ kiểm kê"
    },
    "/management/inventory/stocktakes/": {
        parentTo: "/management/inventory/stocktakes",
        label: "Chi tiết kiểm kê"
    },
    "/management/inventory/customer-returns/": {
        parentTo: "/management/inventory/customer-returns",
        label: "Chi tiết khách trả hàng"
    },
    "/management/inventory/disposals/": {
        parentTo: "/management/inventory/disposals",
        label: "Chi tiết tiêu hủy"
    }
};

function resolveSubRouteLabel(pathname: string) {
    // Sắp xếp các prefix có độ dài lớn hơn trước để match chính xác nhất (ví dụ /system/product-variants/import trước /system/product-variants/)
    const sortedEntries = Object.entries(subRouteLabels).sort(
        (a, b) => b[0].length - a[0].length
    );

    for (const [prefix, config] of sortedEntries) {
        if (
            (pathname === prefix || pathname.startsWith(prefix.endsWith("/") ? prefix : `${prefix}/`)) &&
            pathname !== config.parentTo
        ) {
            return config.label;
        }
    }

    return undefined;
}

function resolveBreadcrumb(
    pathname: string,
    roles: readonly string[] | undefined,
    permissions: readonly string[] | undefined,
    resolveNavigation: NavigationResolver,
    moduleLabel: string,
): BreadcrumbResult {
    const visibleNavigationItems = resolveNavigation(roles, permissions);
    const trail = findNavigationTrail(visibleNavigationItems, pathname);

    if (!trail) {
        return { section: moduleLabel, page: "Tổng quan" };
    }

    const leaf = trail.subPage ?? trail.page ?? trail.section;
    const subPage = leaf.to && pathname !== leaf.to ? resolveSubRouteLabel(pathname) : undefined;

    return {
        section: trail.section.label,
        sectionTo: getFirstNavigationPath(trail.section),
        page: trail.subPage?.label ?? trail.page?.label ?? trail.section.label,
        pageTo: trail.subPage?.to ?? trail.page?.to ?? trail.section.to,
        subPage
    };
}

export function SystemTopbar({
    resolveNavigation = filterSystemNavigationByRoles,
    moduleLabel = "Hệ thống",
}: { resolveNavigation?: NavigationResolver; moduleLabel?: string } = {}) {
    const location = useLocation();
    const { permissions, roles } = useAuth();
    const { section, sectionTo, page, pageTo, subPage } = useMemo(
        () => resolveBreadcrumb(location.pathname, roles, permissions, resolveNavigation, moduleLabel),
        [location.pathname, moduleLabel, permissions, resolveNavigation, roles]
    );

    return (
        <header className="flex h-[58px] shrink-0 items-center gap-4 border-b border-[#e8eef0] bg-white px-4 text-[#172317] sm:px-5">
            <IconButton aria-label="Mở thu gọn menu" size="md">
                <Menu size={20} aria-hidden="true" />
            </IconButton>

            <nav className="flex min-w-0 items-center gap-2 text-[12px] font-semibold">
                {sectionTo ? (
                    <Link to={sectionTo} className="text-[#5f6b7a] transition-colors hover:text-[#159734] hover:underline">
                        {section}
                    </Link>
                ) : (
                    <span className="text-[#5f6b7a]">{section}</span>
                )}
                <span className="text-[#9aa7b5]">›</span>
                {subPage && pageTo ? (
                    <Link to={pageTo} className="text-[#5f6b7a] transition-colors hover:text-[#159734] hover:underline">
                        {page}
                    </Link>
                ) : pageTo ? (
                    <Link to={pageTo} className="truncate text-[#159734] hover:underline">
                        {page}
                    </Link>
                ) : (
                    <span className={subPage ? "text-[#5f6b7a]" : "truncate text-[#159734]"}>
                        {page}
                    </span>
                )}
                {subPage ? (
                    <>
                        <span className="text-[#9aa7b5]">›</span>
                        <span className="truncate text-[#159734]">
                            {subPage}
                        </span>
                    </>
                ) : null}
            </nav>

            <div className="ml-auto flex items-center gap-2">
                <Link
                    to={routePaths.portal}
                    aria-label="Về màn chọn phân hệ"
                    title="Chọn phân hệ"
                    className="inline-flex h-9 items-center gap-1.5 rounded-lg border border-[#e3e9ee] bg-white px-2.5 text-[12px] font-semibold text-[#315f3c] transition hover:border-[#159734] hover:text-[#159734]"
                >
                    <LayoutGrid size={16} aria-hidden="true" />
                    <span className="hidden md:inline">Phân hệ</span>
                </Link>
                <NotificationButton placement="topbar" />
                <IconButton aria-label="Trợ giúp" size="md" variant="secondary">
                    <CircleHelp size={17} aria-hidden="true" />
                </IconButton>
                <IconButton aria-label="Cửa hàng đang hoạt động" size="md" variant="secondary">
                    <MapPin className="text-[#159734]" size={17} aria-hidden="true" />
                </IconButton>
                <span className="hidden xl:block">
                <Button>
                    <ShieldCheck
                        className="text-[#159734]"
                        size={15}
                        aria-hidden="true"
                    />
                    Cửa hàng trung tâm
                </Button>
                </span>
            </div>
        </header>
    );
}
