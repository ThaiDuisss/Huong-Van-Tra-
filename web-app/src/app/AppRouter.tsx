import { Navigate, Outlet, Route, Routes, useLocation, useParams } from "react-router-dom";

import { NotFoundPage } from "./NotFoundPage";
import { SystemShell } from "../components/layout/System/SystemShell";
import {
  ADMIN_MODULE_PERMISSIONS,
  filterAdminNavigationByRoles,
} from "../components/layout/System/admin-navigation";
import { getFirstNavigationPath } from "../components/layout/System/system-navigation";
import { PortalPage } from "../features/portal/pages/PortalPage";
import { ProductionOrderListPage } from "../features/manufacturing/pages/ProductionOrderListPage";
import { ProductionOrderCreatePage as ManufacturingProductionOrderCreatePage } from "../features/manufacturing/pages/ProductionOrderCreatePage";
import { ProductionOrderDetailPage as ManufacturingProductionOrderDetailPage } from "../features/manufacturing/pages/ProductionOrderDetailPage";
import { RawMaterialListPage } from "../features/manufacturing/pages/RawMaterialListPage";
import { SupplierListPage } from "../features/manufacturing/pages/SupplierListPage";
import { AccountListPage } from "../features/account/pages/AccountListPage";
import { ApplicationListPage } from "../features/application/pages/ApplicationListPage";
import { AuthorizationPage } from "../features/authorization/pages/AuthorizationPage";
import { ActionLogPage } from "../features/action-log/pages/ActionLogPage";
import {
  TopSalesStaffReportPage,
  TopSellingProductsReportPage,
} from "../features/report";
import { CustomerListPage } from "../features/customer/pages/CustomerListPage";
import { CustomerTasteSurveyPage } from "../features/customer/pages/CustomerTasteSurveyPage";
import { CustomerTierManagementPage } from "../features/customer/pages/CustomerTierManagementPage";
import { DashboardOverviewPage } from "../features/dashboard/pages/DashboardOverviewPage";
import { ProductFormulaAnalysisPage } from "../features/product-formula-analysis/pages/ProductFormulaAnalysisPage";
import { CreateReturnPage } from "../features/order/pages/CreateReturnPage";
import { InvoiceDetailPage } from "../features/order/pages/InvoiceDetailPage";
import { InvoiceListPage } from "../features/order/pages/InvoiceListPage";
import { OrderListPage } from "../features/order/pages/OrderListPage";
import { OrderRefundPage } from "../features/order/pages/OrderRefundPage";
import { OrderReturnDetailPage } from "../features/order/pages/OrderReturnDetailPage";
import { OrderReturnPage } from "../features/order/pages/OrderReturnPage";
import { ReturnRefundReportPage } from "../features/order/pages/ReturnRefundReportPage";
import { BackorderOrdersPage } from "../features/order/pages/BackorderOrdersPage";
import { CustomBundleHandoverPage } from "../features/order/pages/CustomBundleHandoverPage";
import { PosShelfReplenishmentPage } from "../features/sales/pages/PosShelfReplenishmentPage";
import { SalesHistoryPage } from "../features/order/pages/SalesHistoryPage";
import { GoodsReceiptCreatePage } from "../features/inventory/pages/GoodsReceiptCreatePage";
import { GoodsReceiptDetailPage } from "../features/inventory/pages/GoodsReceiptDetailPage";
import { GoodsReceiptListPage } from "../features/inventory/pages/GoodsReceiptListPage";
import { GoodsReceiptImportPage } from "../features/inventory/pages/GoodsReceiptImportPage";
import { GoodsReceiptImportReviewPage } from "../features/inventory/pages/GoodsReceiptImportReviewPage";
import { CustomerReturnDetailPage } from "../features/inventory/pages/CustomerReturnDetailPage";
import { CustomerReturnListPage } from "../features/inventory/pages/CustomerReturnListPage";
import { CustomBundleManagementDetailPage } from "../features/inventory/pages/CustomBundleManagementDetailPage";
import { CustomBundleManagementListPage } from "../features/inventory/pages/CustomBundleManagementListPage";
import { InventoryLocationPage } from "../features/inventory/pages/InventoryLocationPage";
import { InventoryTransactionPage } from "../features/inventory/pages/InventoryTransactionPage";
import { DisposalDetailPage } from "../features/inventory/pages/DisposalDetailPage";
import { DisposalListPage } from "../features/inventory/pages/DisposalListPage";
import { PosCustomerReturnCreatePage } from "../features/inventory/pages/PosCustomerReturnCreatePage";
import { PosCustomerReturnDetailPage } from "../features/inventory/pages/PosCustomerReturnDetailPage";
import { StocktakeCreatePage } from "../features/inventory/pages/StocktakeCreatePage";
import { StocktakeAdjustmentListPage } from "../features/inventory/pages/StocktakeAdjustmentListPage";
import { StocktakeDetailPage } from "../features/inventory/pages/StocktakeDetailPage";
import { StocktakeListPage } from "../features/inventory/pages/StocktakeListPage";
import { InventoryValueReportPage } from "../features/inventory/pages/InventoryValueReportPage";
import { StockCategoryAnalysisPage } from "../features/inventory/pages/StockCategoryAnalysisPage";
import { InventoryTurnoverReportPage } from "../features/inventory/pages/InventoryTurnoverReportPage";
import { ProductionWastageReportPage } from "../features/inventory/pages/ProductionWastageReportPage";
import { DisposalSummaryReportPage } from "../features/inventory/pages/DisposalSummaryReportPage";
import { ShelfReplenishmentListPage } from "../features/inventory/pages/ShelfReplenishmentListPage";
import { ShelfReplenishmentFormPage } from "../features/inventory/pages/ShelfReplenishmentFormPage";
import { ShelfReplenishmentDetailPage } from "../features/inventory/pages/ShelfReplenishmentDetailPage";
import { CouponListPage } from "../features/marketing/pages/CouponListPage";
import { CouponUsageListPage } from "../features/marketing/pages/CouponUsageListPage";
import { DiscountProgramListPage } from "../features/marketing/pages/DiscountProgramListPage";
import { PromotionDetailPage } from "../features/marketing/pages/PromotionDetailPage";
import { PromotionPage } from "../features/marketing/pages/PromotionPage";
import { CategoryListPage } from "../features/product/pages/CategoryListPage";
import { UnitListPage } from "../features/product/pages/UnitListPage";
import { PriceConfigImportPage } from "../features/product/pages/PriceConfigImportPage";
import { PriceConfigPage } from "../features/product/pages/PriceConfigPage";
import { ProductListPage } from "../features/product/pages/ProductListPage";
import { ProductImportPage } from "../features/product/pages/ProductImportPage";
import { ProductVariantImportPage } from "../features/product/pages/ProductVariantImportPage";
import { IngredientImportPage } from "../features/product/pages/IngredientImportPage";
import { UnitImportPage } from "../features/product/pages/UnitImportPage";
import { ProductImportReviewPage } from "../features/product/pages/ProductImportReviewPage";
import { ImportBatchListPage } from "../features/product/pages/ImportBatchListPage";
import { ProductVariantListPage } from "../features/product/pages/ProductVariantListPage";
import { TasteProfileListPage } from "../features/product/pages/TasteProfileListPage";
import { TasteProfileEditPage } from "../features/product/pages/TasteProfileEditPage";
import { ProductVariantFormPage } from "../features/product/pages/ProductVariantFormPage";
import { ProductVariantDetailPage } from "../features/product/pages/ProductVariantDetailPage";
import { routePaths } from "../routes/path";
import { PosSalePage } from "../features/sales/pages/PosSalePage";
import { PosShell } from "../components/layout/Pos/PosShell";
import { ShelfManagementPage } from "../features/inventory/pages/ShelfManagementPage";
import { WarehouseInventoryPage } from "../features/inventory/pages/WarehouseInventoryPage";
import { ReplenishmentPolicyPage } from "../features/inventory/pages/ReplenishmentPolicyPage";
import { ReplenishmentMonitoringPage } from "../features/inventory/pages/ReplenishmentMonitoringPage";
import { useAuth } from "../auth/auth-context";
import { ProtectedRoute } from "../auth/ProtectedRoute";
import { PERMISSIONS } from "../auth/permissions";
import {
  ACCOUNT_ROLES,
  ACTION_LOG_ROLES,
  AI_REPORT_ROLES,
  BACKOFFICE_ROLES,
  CUSTOMER_ROLES,
  INVENTORY_OPERATION_ROLES,
  INVENTORY_LOCATION_ROLES,
  INVENTORY_ROLES,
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
          <Route path="inventory/replenishment-policies" element={<ReplenishmentPolicyPage />} />
          <Route path="inventory/replenishment-monitoring" element={<ReplenishmentMonitoringPage />} />
          <Route path="inventory/balances" element={<Navigate to={routePaths.warehouseInventory} replace />} />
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
        <Route element={<RoleGate roles={INVENTORY_OPERATION_ROLES} />}>
          <Route path="inventory/shelf-replenishments" element={<ShelfReplenishmentListPage />} />
          <Route path="inventory/shelf-replenishments/new" element={<ShelfReplenishmentFormPage />} />
          <Route path="inventory/shelf-replenishments/:slipId" element={<ShelfReplenishmentDetailPage />} />
          <Route path="inventory/shelf-replenishments/:slipId/edit" element={<ShelfReplenishmentFormPage />} />
          <Route path="inventory/stocktakes" element={<StocktakeListPage />} />
          <Route path="inventory/stocktakes/new" element={<StocktakeCreatePage />} />
          <Route path="inventory/stocktakes/:stocktakeId" element={<StocktakeDetailPage />} />
          <Route path="inventory/stocktake-adjustments" element={<StocktakeAdjustmentListPage />} />
          <Route element={
            <ProtectedRoute roles={INVENTORY_OPERATION_ROLES} permissions={[PERMISSIONS.INVENTORY_VIEW]} requireRolesAndPermissions>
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
          <Route path="inventory/reports/inventory-value" element={<InventoryValueReportPage />} />
          <Route path="inventory/reports/turnover" element={<InventoryTurnoverReportPage />} />
          <Route path="inventory/reports/wastage" element={<ProductionWastageReportPage />} />
          <Route path="inventory/reports/disposal-summary" element={<DisposalSummaryReportPage />} />
        </Route>
      </Route>

      <Route path="*" element={<NotFoundPage />} />
    </Routes>
  );
}
