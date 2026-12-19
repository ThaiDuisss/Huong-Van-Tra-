import { Suspense, lazy, type ComponentType } from "react";
import { Navigate, Outlet, Route, Routes, useLocation, useParams } from "react-router-dom";

import { NotFoundPage } from "./NotFoundPage";
import { RouteLoading } from "../components/ui/RouteLoading";
import { SystemShell } from "../components/layout/System/SystemShell";
import {
  ADMIN_MODULE_PERMISSIONS,
  filterAdminNavigationByRoles,
} from "../components/layout/System/admin-navigation";
import { getFirstNavigationPath } from "../components/layout/System/system-navigation";
import { PortalPage } from "../features/portal/pages/PortalPage";
import { routePaths } from "../routes/path";
import { PosSalePage } from "../features/sales/pages/PosSalePage";
import { PosShell } from "../components/layout/Pos/PosShell";
import { useAuth } from "../auth/auth-context";
import { ProtectedRoute } from "../auth/ProtectedRoute";
import { PERMISSIONS } from "../auth/permissions";
import {
  ACCOUNT_ROLES,
  ACTION_LOG_ROLES,
  AI_REPORT_ROLES,
  BACKOFFICE_ROLES,
  CUSTOMER_ROLES,
  CUSTOMER_RETURN_QC_ROLES,
  INVENTORY_OPERATION_ROLES,
  SHELF_REPLENISHMENT_ROLES,
  INVENTORY_LOCATION_ROLES,
  INVENTORY_ROLES,
  INVENTORY_SYNC_ROLES,
  MANUFACTURING_ROLES,
  MARKETING_ROLES,
  ORDER_ROLES,
  POS_WORKSPACE_ROLES,
  PRICE_CONFIG_ROLES,
  PRODUCT_ROLES,
  TASTE_PROFILE_ROLES,
  REPORT_ROLES,
  SETTINGS_ROLES,
  STATISTIC_REPORT_ROLES,
  VOUCHER_ROLES,
  getDefaultRouteForRoles,
  type AppRole,
} from "../auth/role-utils";

/*
 * Màn hình tải theo route (NFR-P01): mỗi trang là một chunk riêng, bundle chính chỉ còn khung app,
 * màn POS bán hàng và trang chọn phân hệ. Service worker vẫn precache mọi chunk nên POS offline không đổi.
 */
function lazyPage<K extends string>(
  // any: React.lazy cần ComponentType<any> để giữ nguyên props riêng của từng trang
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  loader: () => Promise<Record<K, ComponentType<any>>>,
  name: K,
) {
  return lazy(() => loader().then((module) => ({ default: module[name] })));
}

const TopSalesStaffReportPage = lazyPage(() => import("../features/report"), "TopSalesStaffReportPage");
const TopSellingProductsReportPage = lazyPage(() => import("../features/report"), "TopSellingProductsReportPage");
const ProductionOrderListPage = lazyPage(() => import("../features/manufacturing/pages/ProductionOrderListPage"), "ProductionOrderListPage");
const ManufacturingProductionOrderCreatePage = lazyPage(() => import("../features/manufacturing/pages/ProductionOrderCreatePage"), "ProductionOrderCreatePage");
const ManufacturingProductionOrderDetailPage = lazyPage(() => import("../features/manufacturing/pages/ProductionOrderDetailPage"), "ProductionOrderDetailPage");
const RawMaterialListPage = lazyPage(() => import("../features/manufacturing/pages/RawMaterialListPage"), "RawMaterialListPage");
const SupplierListPage = lazyPage(() => import("../features/manufacturing/pages/SupplierListPage"), "SupplierListPage");
const AccountListPage = lazyPage(() => import("../features/account/pages/AccountListPage"), "AccountListPage");
const ApplicationListPage = lazyPage(() => import("../features/application/pages/ApplicationListPage"), "ApplicationListPage");
const AuthorizationPage = lazyPage(() => import("../features/authorization/pages/AuthorizationPage"), "AuthorizationPage");
const ActionLogPage = lazyPage(() => import("../features/action-log/pages/ActionLogPage"), "ActionLogPage");
const CustomerListPage = lazyPage(() => import("../features/customer/pages/CustomerListPage"), "CustomerListPage");
const CustomerTasteSurveyPage = lazyPage(() => import("../features/customer/pages/CustomerTasteSurveyPage"), "CustomerTasteSurveyPage");
const CustomerTierManagementPage = lazyPage(() => import("../features/customer/pages/CustomerTierManagementPage"), "CustomerTierManagementPage");
const DashboardOverviewPage = lazyPage(() => import("../features/dashboard/pages/DashboardOverviewPage"), "DashboardOverviewPage");
const ProductFormulaAnalysisPage = lazyPage(() => import("../features/product-formula-analysis/pages/ProductFormulaAnalysisPage"), "ProductFormulaAnalysisPage");
const CreateReturnPage = lazyPage(() => import("../features/order/pages/CreateReturnPage"), "CreateReturnPage");
const InvoiceDetailPage = lazyPage(() => import("../features/order/pages/InvoiceDetailPage"), "InvoiceDetailPage");
const InvoiceListPage = lazyPage(() => import("../features/order/pages/InvoiceListPage"), "InvoiceListPage");
const OrderListPage = lazyPage(() => import("../features/order/pages/OrderListPage"), "OrderListPage");
const OrderRefundPage = lazyPage(() => import("../features/order/pages/OrderRefundPage"), "OrderRefundPage");
const OrderReturnDetailPage = lazyPage(() => import("../features/order/pages/OrderReturnDetailPage"), "OrderReturnDetailPage");
const OrderReturnPage = lazyPage(() => import("../features/order/pages/OrderReturnPage"), "OrderReturnPage");
const ReturnRefundReportPage = lazyPage(() => import("../features/order/pages/ReturnRefundReportPage"), "ReturnRefundReportPage");
const BackorderOrdersPage = lazyPage(() => import("../features/order/pages/BackorderOrdersPage"), "BackorderOrdersPage");
const CustomBundleHandoverPage = lazyPage(() => import("../features/order/pages/CustomBundleHandoverPage"), "CustomBundleHandoverPage");
const PosShelfReplenishmentPage = lazyPage(() => import("../features/sales/pages/PosShelfReplenishmentPage"), "PosShelfReplenishmentPage");
const QuotationDetailPage = lazyPage(() => import("../features/remote-order/pages/QuotationDetailPage"), "QuotationDetailPage");
const QuotationFormPage = lazyPage(() => import("../features/remote-order/pages/QuotationFormPage"), "QuotationFormPage");
const QuotationListPage = lazyPage(() => import("../features/remote-order/pages/QuotationListPage"), "QuotationListPage");
const QuotationPrintPage = lazyPage(() => import("../features/remote-order/pages/QuotationPrintPage"), "QuotationPrintPage");
const SalesHistoryPage = lazyPage(() => import("../features/order/pages/SalesHistoryPage"), "SalesHistoryPage");
const GoodsReceiptCreatePage = lazyPage(() => import("../features/inventory/pages/GoodsReceiptCreatePage"), "GoodsReceiptCreatePage");
const GoodsReceiptDetailPage = lazyPage(() => import("../features/inventory/pages/GoodsReceiptDetailPage"), "GoodsReceiptDetailPage");
const GoodsReceiptListPage = lazyPage(() => import("../features/inventory/pages/GoodsReceiptListPage"), "GoodsReceiptListPage");
const GoodsReceiptImportPage = lazyPage(() => import("../features/inventory/pages/GoodsReceiptImportPage"), "GoodsReceiptImportPage");
const GoodsReceiptImportReviewPage = lazyPage(() => import("../features/inventory/pages/GoodsReceiptImportReviewPage"), "GoodsReceiptImportReviewPage");
const CustomerReturnDetailPage = lazyPage(() => import("../features/inventory/pages/CustomerReturnDetailPage"), "CustomerReturnDetailPage");
const CustomerReturnListPage = lazyPage(() => import("../features/inventory/pages/CustomerReturnListPage"), "CustomerReturnListPage");
const CustomBundleManagementDetailPage = lazyPage(() => import("../features/inventory/pages/CustomBundleManagementDetailPage"), "CustomBundleManagementDetailPage");
const CustomBundleManagementListPage = lazyPage(() => import("../features/inventory/pages/CustomBundleManagementListPage"), "CustomBundleManagementListPage");
const InventoryLocationPage = lazyPage(() => import("../features/inventory/pages/InventoryLocationPage"), "InventoryLocationPage");
const InventoryTransactionPage = lazyPage(() => import("../features/inventory/pages/InventoryTransactionPage"), "InventoryTransactionPage");
const DisposalDetailPage = lazyPage(() => import("../features/inventory/pages/DisposalDetailPage"), "DisposalDetailPage");
const DisposalListPage = lazyPage(() => import("../features/inventory/pages/DisposalListPage"), "DisposalListPage");
const PosCustomerReturnCreatePage = lazyPage(() => import("../features/inventory/pages/PosCustomerReturnCreatePage"), "PosCustomerReturnCreatePage");
const PosCustomerReturnDetailPage = lazyPage(() => import("../features/inventory/pages/PosCustomerReturnDetailPage"), "PosCustomerReturnDetailPage");
const StocktakeCreatePage = lazyPage(() => import("../features/inventory/pages/StocktakeCreatePage"), "StocktakeCreatePage");
const StocktakeAdjustmentListPage = lazyPage(() => import("../features/inventory/pages/StocktakeAdjustmentListPage"), "StocktakeAdjustmentListPage");
const StocktakeDetailPage = lazyPage(() => import("../features/inventory/pages/StocktakeDetailPage"), "StocktakeDetailPage");
const StocktakeListPage = lazyPage(() => import("../features/inventory/pages/StocktakeListPage"), "StocktakeListPage");
const InventoryValueReportPage = lazyPage(() => import("../features/inventory/pages/InventoryValueReportPage"), "InventoryValueReportPage");
const StockCategoryAnalysisPage = lazyPage(() => import("../features/inventory/pages/StockCategoryAnalysisPage"), "StockCategoryAnalysisPage");
const InventoryTurnoverReportPage = lazyPage(() => import("../features/inventory/pages/InventoryTurnoverReportPage"), "InventoryTurnoverReportPage");
const ProductionWastageReportPage = lazyPage(() => import("../features/inventory/pages/ProductionWastageReportPage"), "ProductionWastageReportPage");
const DisposalSummaryReportPage = lazyPage(() => import("../features/inventory/pages/DisposalSummaryReportPage"), "DisposalSummaryReportPage");
const ShelfReplenishmentListPage = lazyPage(() => import("../features/inventory/pages/ShelfReplenishmentListPage"), "ShelfReplenishmentListPage");
const ShelfReplenishmentFormPage = lazyPage(() => import("../features/inventory/pages/ShelfReplenishmentFormPage"), "ShelfReplenishmentFormPage");
const ShelfReplenishmentDetailPage = lazyPage(() => import("../features/inventory/pages/ShelfReplenishmentDetailPage"), "ShelfReplenishmentDetailPage");
const CouponListPage = lazyPage(() => import("../features/marketing/pages/CouponListPage"), "CouponListPage");
const CouponUsageListPage = lazyPage(() => import("../features/marketing/pages/CouponUsageListPage"), "CouponUsageListPage");
const DiscountProgramListPage = lazyPage(() => import("../features/marketing/pages/DiscountProgramListPage"), "DiscountProgramListPage");
const PromotionDetailPage = lazyPage(() => import("../features/marketing/pages/PromotionDetailPage"), "PromotionDetailPage");
const PromotionPage = lazyPage(() => import("../features/marketing/pages/PromotionPage"), "PromotionPage");
const CategoryListPage = lazyPage(() => import("../features/product/pages/CategoryListPage"), "CategoryListPage");
const UnitListPage = lazyPage(() => import("../features/product/pages/UnitListPage"), "UnitListPage");
const PriceConfigImportPage = lazyPage(() => import("../features/product/pages/PriceConfigImportPage"), "PriceConfigImportPage");
const PriceConfigPage = lazyPage(() => import("../features/product/pages/PriceConfigPage"), "PriceConfigPage");
const ProductListPage = lazyPage(() => import("../features/product/pages/ProductListPage"), "ProductListPage");
const ProductImportPage = lazyPage(() => import("../features/product/pages/ProductImportPage"), "ProductImportPage");
const ProductVariantImportPage = lazyPage(() => import("../features/product/pages/ProductVariantImportPage"), "ProductVariantImportPage");
const IngredientImportPage = lazyPage(() => import("../features/product/pages/IngredientImportPage"), "IngredientImportPage");
const UnitImportPage = lazyPage(() => import("../features/product/pages/UnitImportPage"), "UnitImportPage");
const ProductImportReviewPage = lazyPage(() => import("../features/product/pages/ProductImportReviewPage"), "ProductImportReviewPage");
const ImportBatchListPage = lazyPage(() => import("../features/product/pages/ImportBatchListPage"), "ImportBatchListPage");
const ProductVariantListPage = lazyPage(() => import("../features/product/pages/ProductVariantListPage"), "ProductVariantListPage");
const TasteProfileListPage = lazyPage(() => import("../features/product/pages/TasteProfileListPage"), "TasteProfileListPage");
const TasteProfileEditPage = lazyPage(() => import("../features/product/pages/TasteProfileEditPage"), "TasteProfileEditPage");
const ProductVariantFormPage = lazyPage(() => import("../features/product/pages/ProductVariantFormPage"), "ProductVariantFormPage");
const ProductVariantDetailPage = lazyPage(() => import("../features/product/pages/ProductVariantDetailPage"), "ProductVariantDetailPage");
const ShelfManagementPage = lazyPage(() => import("../features/inventory/pages/ShelfManagementPage"), "ShelfManagementPage");
const InventoryItemsSyncPage = lazyPage(() => import("../features/inventory/pages/InventoryItemsSyncPage"), "InventoryItemsSyncPage");
const WarehouseInventoryPage = lazyPage(() => import("../features/inventory/pages/WarehouseInventoryPage"), "WarehouseInventoryPage");
const ReplenishmentPolicyImportPage = lazyPage(() => import("../features/inventory/pages/ReplenishmentPolicyImportPage"), "ReplenishmentPolicyImportPage");
const ReplenishmentPolicyPage = lazyPage(() => import("../features/inventory/pages/ReplenishmentPolicyPage"), "ReplenishmentPolicyPage");
const ReplenishmentMonitoringPage = lazyPage(() => import("../features/inventory/pages/ReplenishmentMonitoringPage"), "ReplenishmentMonitoringPage");

function RoleGate({ roles }: { roles: AppRole[] }) {
  return (
    <ProtectedRoute roles={roles}>
      <Outlet />
    </ProtectedRoute>
  );
}

function RedirectToManufacturingProductionOrderCreate() {
  const { search, hash } = useLocation();
  return (
    <Navigate
      to={`${routePaths.productionOrderCreate}${search}${hash}`}
      replace
    />
  );
}

function RedirectToManufacturingProductionOrderDetail() {
  const { productionOrderId } = useParams();
  return (
    <Navigate
      to={routePaths.productionOrderDetail.replace(":id", productionOrderId ?? "")}
      replace
    />
  );
}

/** Preserve parameters and query strings from bookmarked backoffice return/refund links. */
function LegacyOrderReturnRedirect({ target }: { target: string }) {
  const { orderId, returnId } = useParams();
  const { search, hash } = useLocation();
  const path = target.replace(":orderId", encodeURIComponent(orderId ?? ""))
    .replace(":returnId", encodeURIComponent(returnId ?? ""));
  return <Navigate replace to={`${path}${search}${hash}`} />;
}

/** Đường dẫn cũ của các màn quản trị (/system/...) chuyển sang phân hệ Quản trị hệ thống (/admin/...). */
function LegacyAdminRedirect({ target }: { target: string }) {
  const { search, hash } = useLocation();
  return <Navigate replace to={`${target}${search}${hash}`} />;
}

const LEGACY_ADMIN_PATHS: ReadonlyArray<readonly [string, string]> = [
  ["/system/accounts", routePaths.adminAccounts],
  ["/system/applications", routePaths.adminApplications],
  ["/system/authorization", routePaths.adminAuthorization],
  ["/system/action-logs", routePaths.adminActionLogs],
  ["/system/sellable-config", routePaths.inventoryReplenishmentPolicies],
];

/** Trang đầu của phân hệ Quản trị hệ thống: mục menu đầu tiên người dùng được thấy. */
function AdminIndexRedirect() {
  const { roles, permissions } = useAuth();
  const first = filterAdminNavigationByRoles(roles, permissions)[0];
  return <Navigate replace to={(first && getFirstNavigationPath(first)) ?? routePaths.portal} />;
}

function RoleBasedRedirect() {
  const { roles, user } = useAuth();

  if (!user && !roles) {
    return (
      <main className="grid min-h-dvh place-items-center bg-[#f7f8fb] text-sm font-bold text-[#315f3c]">
        Đang tải quyền truy cập...
      </main>
    );
  }

  return <Navigate to={getDefaultRouteForRoles(roles)} replace />;
}

export function AppRouter() {
  return (
    <Suspense fallback={<RouteLoading />}>
    <Routes>
      <Route
        path={routePaths.portal}
        element={
          <ProtectedRoute>
            <PortalPage />
          </ProtectedRoute>
        }
      />
      <Route path={routePaths.login} element={<Navigate to={routePaths.portal} replace />} />
      <Route
        path={routePaths.workspace}
        element={
          <ProtectedRoute>
            <RoleBasedRedirect />
          </ProtectedRoute>
        }
      />

      {/* Bookmark cũ: đứng ngoài nhánh /system để không bị chặn bởi vai trò nghiệp vụ trước khi chuyển hướng. */}
      {LEGACY_ADMIN_PATHS.map(([legacy, target]) => (
        <Route key={legacy} path={legacy} element={<LegacyAdminRedirect target={target} />} />
      ))}

      <Route
        path={routePaths.admin}
        element={
          <ProtectedRoute roles={ACCOUNT_ROLES} permissions={ADMIN_MODULE_PERMISSIONS}>
            <SystemShell resolveNavigation={filterAdminNavigationByRoles} moduleLabel="Quản trị hệ thống" />
          </ProtectedRoute>
        }
      >
        <Route index element={<AdminIndexRedirect />} />
        <Route element={<RoleGate roles={ACTION_LOG_ROLES} />}>
          <Route path="action-logs" element={<ActionLogPage />} />
        </Route>
        <Route element={<RoleGate roles={ACCOUNT_ROLES} />}>
          <Route path="accounts" element={<AccountListPage />} />
          <Route path="applications" element={<ApplicationListPage />} />
        </Route>
        <Route
          path="authorization"
          element={
            <ProtectedRoute roles={SETTINGS_ROLES} permissions={ADMIN_MODULE_PERMISSIONS}>
              <AuthorizationPage />
            </ProtectedRoute>
          }
        />
        <Route
          path="sellable-config"
          element={<Navigate to={routePaths.inventoryReplenishmentPolicies} replace />}
        />
      </Route>

      <Route
        path={routePaths.posSales}
        element={
          <ProtectedRoute roles={POS_WORKSPACE_ROLES}>
            <PosSalePage />
          </ProtectedRoute>
        }
      />
      <Route
        path={routePaths.posCustomBundles}
        element={
          <ProtectedRoute roles={POS_WORKSPACE_ROLES}>
            <PosShell>
              <CustomBundleHandoverPage />
            </PosShell>
          </ProtectedRoute>
        }
      />
      <Route
        path={routePaths.posShelfReplenishments}
        element={
          <ProtectedRoute roles={POS_WORKSPACE_ROLES}>
            <PosShell>
              <PosShelfReplenishmentPage />
            </PosShell>
          </ProtectedRoute>
        }
      />
      <Route
        path={routePaths.posCustomers}
        element={
          <ProtectedRoute roles={POS_WORKSPACE_ROLES}>
            <PosShell>
              <div className="h-full min-h-0 overflow-hidden p-4">
                <CustomerListPage variant="pos" />
              </div>
            </PosShell>
          </ProtectedRoute>
        }
      />
      <Route
        path={routePaths.posCustomerReturnCreate}
        element={
          <ProtectedRoute roles={POS_WORKSPACE_ROLES}>
            <PosCustomerReturnCreatePage />
          </ProtectedRoute>
        }
      />
      <Route
        path={routePaths.posCustomerReturnDetail}
        element={
          <ProtectedRoute roles={POS_WORKSPACE_ROLES}>
            <PosCustomerReturnDetailPage />
          </ProtectedRoute>
        }
      />

      <Route element={
        <ProtectedRoute roles={POS_WORKSPACE_ROLES} permissions={[PERMISSIONS.ORDER_VIEW]} requireRolesAndPermissions>
          <PosShell><Outlet /></PosShell>
        </ProtectedRoute>
      }>
        <Route path={routePaths.returns} element={<OrderReturnPage />} />
        <Route path={routePaths.returnDetail} element={<OrderReturnDetailPage />} />
        <Route path={routePaths.refunds} element={<OrderRefundPage />} />
        <Route element={
          <ProtectedRoute roles={POS_WORKSPACE_ROLES} permissions={[PERMISSIONS.ORDER_RETURN]} requireRolesAndPermissions>
            <Outlet />
          </ProtectedRoute>
        }>
          <Route path={routePaths.returnCreate} element={<CreateReturnPage />} />
          <Route path={routePaths.orderReturnCreate} element={<CreateReturnPage />} />
        </Route>
      </Route>

      <Route path="/system/orders/returns" element={<LegacyOrderReturnRedirect target={routePaths.returns} />} />
      <Route path="/system/orders/returns/create" element={<LegacyOrderReturnRedirect target={routePaths.returnCreate} />} />
      <Route path="/system/orders/returns/:returnId" element={<LegacyOrderReturnRedirect target={routePaths.returnDetail} />} />
      <Route path="/system/orders/:orderId/returns/create" element={<LegacyOrderReturnRedirect target={routePaths.orderReturnCreate} />} />
      <Route path="/system/orders/refunds" element={<LegacyOrderReturnRedirect target={routePaths.refunds} />} />

      <Route
        path={routePaths.posBackorders}
        element={
          <ProtectedRoute roles={POS_WORKSPACE_ROLES}>
            <PosShell>
              <BackorderOrdersPage />
            </PosShell>
          </ProtectedRoute>
        }
      />

      <Route
        path={routePaths.remoteOrders}
        element={
          <ProtectedRoute roles={POS_WORKSPACE_ROLES}>
            <PosShell>
              <QuotationListPage />
            </PosShell>
          </ProtectedRoute>
        }
      />

      <Route
        path={routePaths.remoteOrderCreate}
        element={
          <ProtectedRoute roles={POS_WORKSPACE_ROLES}>
            <PosShell>
              <QuotationFormPage />
            </PosShell>
          </ProtectedRoute>
        }
      />

      <Route
        path={routePaths.remoteOrderEdit}
        element={
          <ProtectedRoute roles={POS_WORKSPACE_ROLES}>
            <PosShell>
              <QuotationFormPage />
            </PosShell>
          </ProtectedRoute>
        }
      />

      <Route
        path={routePaths.remoteOrderDetail}
        element={
          <ProtectedRoute roles={POS_WORKSPACE_ROLES}>
            <PosShell>
              <QuotationDetailPage />
            </PosShell>
          </ProtectedRoute>
        }
      />

      {/* Bản in báo giá gửi khách: không có khung POS để in / lưu PDF gọn. */}
      <Route
        path={routePaths.remoteOrderPrint}
        element={
          <ProtectedRoute roles={POS_WORKSPACE_ROLES}>
            <QuotationPrintPage />
          </ProtectedRoute>
        }
      />

      <Route
        path={routePaths.salesHistory}
        element={
          <ProtectedRoute roles={POS_WORKSPACE_ROLES}>
            <PosShell>
              <SalesHistoryPage />
            </PosShell>
          </ProtectedRoute>
        }
      />

      {/* Separate shell branch keeps the existing backoffice gate intact. */}
      <Route
        element={
          <ProtectedRoute roles={AI_REPORT_ROLES}>
            <SystemShell />
          </ProtectedRoute>
        }
      >
        <Route path={routePaths.productFormulaAnalysis} element={<ProductFormulaAnalysisPage />} />
        <Route path={routePaths.ingredientDemo} element={<Navigate to={routePaths.productFormulaAnalysis} replace />} />
      </Route>

      <Route
        path={routePaths.system}
        element={
          <ProtectedRoute roles={BACKOFFICE_ROLES}>
            <SystemShell />
          </ProtectedRoute>
        }
      >
        <Route index element={<Navigate to={routePaths.systemDashboardOverview} replace />} />
        <Route path="dashboard/*" element={<DashboardOverviewPage />} />
        <Route element={<RoleGate roles={ORDER_ROLES} />}>
          <Route path="orders" element={<OrderListPage />} />
          <Route path="orders/invoices" element={<InvoiceListPage />} />
          <Route path="orders/invoices/:invoiceId" element={<InvoiceDetailPage />} />
        </Route>
        <Route element={<RoleGate roles={REPORT_ROLES} />}>
          <Route path="reports/returns" element={<ReturnRefundReportPage />} />
        </Route>
        <Route element={<RoleGate roles={STATISTIC_REPORT_ROLES} />}>
          <Route path="reports/top-sales-staff" element={<TopSalesStaffReportPage />} />
          <Route path="reports/top-selling-products" element={<TopSellingProductsReportPage />} />
        </Route>
        <Route element={<RoleGate roles={PRODUCT_ROLES} />}>
          <Route path="categories" element={<CategoryListPage />} />
          <Route path="units" element={<UnitListPage />} />
          <Route path="units/import" element={<UnitImportPage />} />
          <Route path="products" element={<ProductListPage />} />
          <Route path="products/import" element={<ProductImportPage />} />

          <Route path="products/:productId/variants" element={<ProductVariantListPage />} />
          <Route path="product-variants" element={<ProductVariantListPage />} />
          <Route path="product-variants/import" element={<ProductVariantImportPage />} />
          <Route path="product-variants/new" element={<ProductVariantFormPage />} />
          <Route path="product-variants/edit/:id" element={<ProductVariantFormPage />} />
          <Route path="product-variants/:id" element={<ProductVariantDetailPage />} />
        </Route>
        <Route element={<RoleGate roles={TASTE_PROFILE_ROLES} />}>
          <Route path="taste-profiles" element={<TasteProfileListPage />} />
          <Route path="taste-profiles/edit" element={<TasteProfileEditPage />} />
          <Route path="taste-profiles/edit/:variantId" element={<TasteProfileEditPage />} />
        </Route>
        <Route element={<RoleGate roles={PRICE_CONFIG_ROLES} />}>
          <Route path="price-config" element={<PriceConfigPage />} />
          <Route path="price-config/import" element={<PriceConfigImportPage />} />
        </Route>

        <Route element={<RoleGate roles={PRODUCT_ROLES} />}>
          <Route path="import-excel" element={<ImportBatchListPage />} />
          <Route path="import-excel/new" element={<ProductImportPage />} />
          <Route path="import-excel/variants/new" element={<ProductVariantImportPage />} />
          <Route path="import-excel/ingredients/new" element={<IngredientImportPage />} />
          <Route path="import-excel/:batchId" element={<ProductImportReviewPage />} />
        </Route>

        <Route element={<RoleGate roles={INVENTORY_LOCATION_ROLES} />}>
          <Route path="inventory/locations" element={<InventoryLocationPage />} />
        </Route>

        <Route element={<RoleGate roles={INVENTORY_ROLES} />}>
          <Route
            path="inventory"
            element={<Navigate to={routePaths.systemDashboardOverview} replace />}
          />
          <Route path="inventory/transactions" element={<InventoryTransactionPage />} />
          <Route path="inventory/shelves" element={<ShelfManagementPage />} />
          <Route path="inventory/replenishment-policies/import" element={<ReplenishmentPolicyImportPage />} />
          <Route path="inventory/replenishment-policies" element={<ReplenishmentPolicyPage />} />
          <Route path="inventory/replenishment-monitoring" element={<ReplenishmentMonitoringPage />} />
          <Route path="inventory/balances" element={<Navigate to={routePaths.warehouseInventory} replace />} />
          <Route element={<RoleGate roles={INVENTORY_SYNC_ROLES} />}>
            <Route path="inventory/inventory-items/sync" element={<InventoryItemsSyncPage />} />
          </Route>
          <Route path="inventory/warehouse" element={<WarehouseInventoryPage />} />
          <Route
            path="inventory/raw-material-receipts"
            element={<Navigate to={routePaths.goodsReceipts} replace />}
          />
          <Route
            path="inventory/production-orders"
            element={<Navigate to={routePaths.inventoryProductionOrderList} replace />}
          />
          <Route
            path="inventory/tea-bundles"
            element={<Navigate to={routePaths.customBundles} replace />}
          />
          <Route
            path="inventory/stock-counts"
            element={<Navigate to={routePaths.inventoryStocktakes} replace />}
          />
          <Route
            path="inventory/customer-returns"
            element={<Navigate to={routePaths.inventoryCustomerReturnList} replace />}
          />
          <Route
            path="inventory/reports/stock-category-analysis"
            element={<Navigate to={routePaths.stockCategoryAnalysis} replace />}
          />
        </Route>
        <Route element={<RoleGate roles={CUSTOMER_ROLES} />}>
          <Route path="customers" element={<CustomerListPage />} />
          <Route path="ai/customer-taste-surveys" element={<CustomerTasteSurveyPage />} />
          <Route path="customers/tiers" element={<CustomerTierManagementPage />} />
        </Route>
        <Route element={<RoleGate roles={MARKETING_ROLES} />}>
          <Route path="marketing/events" element={<DiscountProgramListPage />} />
          <Route path="marketing/discount-programs" element={<PromotionPage />} />
          <Route path="marketing/discount-programs/:programId" element={<PromotionDetailPage />} />
        </Route>
        <Route element={<RoleGate roles={VOUCHER_ROLES} />}>
          <Route path="marketing/discount-codes" element={<CouponListPage />} />
          <Route path="marketing/discount-history" element={<CouponUsageListPage />} />
        </Route>
        <Route element={<RoleGate roles={MANUFACTURING_ROLES} />}>
          <Route path="manufacturing/production-orders" element={<ProductionOrderListPage />} />
          <Route path="manufacturing/production-orders/new" element={<ManufacturingProductionOrderCreatePage />} />
          <Route path="manufacturing/production-orders/:id" element={<ManufacturingProductionOrderDetailPage />} />
          <Route path="manufacturing/ingredients" element={<RawMaterialListPage />} />
          <Route path="manufacturing/ingredients/import" element={<IngredientImportPage />} />
          <Route path="manufacturing/suppliers" element={<SupplierListPage />} />
        </Route>
      </Route>

      <Route
        path={routePaths.management}
        element={
          <ProtectedRoute roles={BACKOFFICE_ROLES}>
            <SystemShell />
          </ProtectedRoute>
        }
      >
        <Route index element={<Navigate to={routePaths.systemDashboardOverview} replace />} />
        <Route
          path="inventory"
          element={<Navigate to={routePaths.systemDashboardOverview} replace />}
        />
        <Route element={<RoleGate roles={INVENTORY_OPERATION_ROLES} />}>
          <Route path="inventory/receipts" element={<GoodsReceiptListPage />} />
          <Route path="inventory/receipts/new" element={<GoodsReceiptCreatePage />} />
          <Route path="inventory/receipts/import" element={<GoodsReceiptImportPage />} />
          <Route path="inventory/receipts/import/:batchId" element={<GoodsReceiptImportReviewPage />} />
          <Route path="inventory/receipts/:receiptId" element={<GoodsReceiptDetailPage />} />
          <Route path="inventory/receipts/:receiptId/edit" element={<GoodsReceiptCreatePage />} />
          <Route path="inventory/import-excel/new" element={<GoodsReceiptImportPage />} />
          <Route path="inventory/import-excel/:batchId" element={<GoodsReceiptImportReviewPage />} />
        </Route>
        <Route element={<RoleGate roles={MANUFACTURING_ROLES} />}>
          <Route
            path="inventory/production-orders"
            element={<Navigate to={routePaths.productionOrders} replace />}
          />
          <Route
            path="inventory/production-orders/new"
            element={<RedirectToManufacturingProductionOrderCreate />}
          />
          <Route
            path="inventory/production-orders/:productionOrderId"
            element={<RedirectToManufacturingProductionOrderDetail />}
          />
          <Route path="inventory/custom-bundles" element={<CustomBundleManagementListPage />} />
          <Route
            path="inventory/custom-bundles/:bundleId"
            element={<CustomBundleManagementDetailPage />}
          />
        </Route>
        <Route element={<RoleGate roles={SHELF_REPLENISHMENT_ROLES} />}>
          <Route path="inventory/shelf-replenishments" element={<ShelfReplenishmentListPage />} />
          <Route path="inventory/shelf-replenishments/new" element={<ShelfReplenishmentFormPage />} />
          <Route path="inventory/shelf-replenishments/:slipId" element={<ShelfReplenishmentDetailPage />} />
          <Route path="inventory/shelf-replenishments/:slipId/edit" element={<ShelfReplenishmentFormPage />} />
        </Route>
        <Route element={<RoleGate roles={INVENTORY_OPERATION_ROLES} />}>
          <Route path="inventory/stocktakes" element={<StocktakeListPage />} />
          <Route path="inventory/stocktakes/new" element={<StocktakeCreatePage />} />
          <Route path="inventory/stocktakes/:stocktakeId" element={<StocktakeDetailPage />} />
          <Route path="inventory/stocktake-adjustments" element={<StocktakeAdjustmentListPage />} />
          <Route element={
            <ProtectedRoute roles={CUSTOMER_RETURN_QC_ROLES} permissions={[PERMISSIONS.INVENTORY_VIEW]} requireRolesAndPermissions>
              <Outlet />
            </ProtectedRoute>
          }>
            <Route path="inventory/customer-returns" element={<CustomerReturnListPage />} />
            <Route
              path="inventory/customer-returns/:returnId"
              element={<CustomerReturnDetailPage />}
            />
          </Route>
          <Route path="inventory/disposals" element={<DisposalListPage />} />
          <Route path="inventory/disposals/:disposalId" element={<DisposalDetailPage />} />
          <Route path="inventory/reports/stock-category-analysis" element={<StockCategoryAnalysisPage />} />
          <Route element={<RoleGate roles={REPORT_ROLES} />}>
            <Route path="inventory/reports/inventory-value" element={<InventoryValueReportPage />} />
          </Route>
          <Route path="inventory/reports/turnover" element={<InventoryTurnoverReportPage />} />
          <Route path="inventory/reports/wastage" element={<ProductionWastageReportPage />} />
          <Route path="inventory/reports/disposal-summary" element={<DisposalSummaryReportPage />} />
        </Route>
      </Route>

      <Route path="*" element={<NotFoundPage />} />
    </Routes>
    </Suspense>
  );
}
