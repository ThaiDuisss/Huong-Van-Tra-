import { apiClient } from "../../../api/api-client";
import { stocktakeScopeLabels } from "../constants/stocktake.constants";
import type { PageResponse } from "../types/inventory.types";
import type {
  AdjustmentDocumentSummary,
  AdjustmentListItem,
  AdjustmentListQuery,
  StocktakeActionInput,
  StocktakeApproveInput,
  StocktakeCountsInput,
  StocktakeCreateInput,
  StocktakeDetail,
  StocktakeListQuery,
  StocktakeListResult,
  StocktakeOptions,
  StocktakeReturnInput,
  StocktakeCountType,
  StocktakeScopeType,
  StocktakeStatus,
  StocktakeSummary,
} from "../types/stocktake.types";
import { temporaryBranchesFromLocations } from "./branch.provider";
import { inventoryLocationApi } from "./inventoryLocation.api";

type AdjustmentSummaryResponse = {
  id: string;
  documentCode: string;
  documentType: "ADJUSTMENT_IN" | "ADJUSTMENT_OUT";
  status: "DRAFT" | "APPROVED" | "POSTED" | "REJECTED";
  approvedBy: string | null;
  approvedAt: string | null;
  postedAt: string | null;
};

type InventoryTakeApiResponse = {
  id: string;
  countCode: string;
  branchId: string;
  scopeType: StocktakeScopeType;
  countType: StocktakeCountType;
  blindCount: boolean;
  status: StocktakeStatus;
  startedAt: string | null;
  submittedAt: string | null;
  completedAt: string | null;
  completedBy: string | null;
  returnReason: string | null;
  cancelledAt: string | null;
  cancelledBy: string | null;
  cancelReason: string | null;
  note: string | null;
  createdAt: string;
  createdBy: string | null;
  locationIds?: string[];
  inventoryItemIds?: string[];
  adjustmentDocument?: AdjustmentSummaryResponse | null;
  assignments?: Array<{
    id: string;
    userId: string;
    role: "COUNTER" | "SUPERVISOR";
    status: "ASSIGNED" | "DONE";
    locationId: string | null;
  }>;
  lines: InventoryTakeLineApiResponse[];
  largeVariance?: boolean;
  largeVarianceThreshold?: number;
};

/** Dòng của GET /inventory/inventorytakes: không kèm lines, tiến độ đã được backend tổng hợp. */
type InventoryTakeSummaryApiResponse = Omit<
  InventoryTakeApiResponse,
  "lines" | "assignments" | "locationIds" | "inventoryItemIds" | "completedBy" | "cancelledBy"
> & {
  totalLines: number;
  countedLines: number;
  varianceLines: number;
  stale?: boolean;
};

type InventoryTakeLineApiResponse = {
  id: string;
  inventoryItemId: string;
  inventoryItemCode: string | null;
  inventoryItemName: string | null;
  locationId: string;
  locationName: string | null;
  unitSymbol: string | null;
  inventoryBatchId: string | null;
  batchCode: string | null;
  expiryDate: string | null;
  snapshotQuantity: number | null;
  movementQuantity: number;
  expectedQuantity: number | null;
  snapshotUnitCost: number | null;
  counted: boolean;
  countedQuantity: number | null;
  varianceQuantity: number | null;
  varianceValue: number;
  goodQuantity: number;
  damagedQuantity: number;
  expiredQuantity: number;
  quarantinedQuantity: number;
  reasonCode: string | null;
  note: string | null;
};



export const stocktakeApi = {
  async listAdjustments(query: AdjustmentListQuery): Promise<PageResponse<AdjustmentListItem>> {
    return apiClient.get<PageResponse<AdjustmentListItem>>("/inventory/adjustments", {
      query: {
        keyword: query.keyword,
        page: query.page,
        size: query.size,
        status: query.status,
        sort: "createdAt,desc",
      },
    });
  },
  /**
   * Form tạo phiên chỉ chọn phạm vi Toàn kho / Theo vị trí nên chỉ cần danh sách vị trí.
   * Không tải inventory-items và inventory-balances/store (500 dòng, kèm gọi sang Catalog) như trước.
   */
  async getStocktakeOptions(branchId?: string): Promise<StocktakeOptions> {
    const locationsPage = await inventoryLocationApi.list({ branchId, page: 0, size: 500, status: "ACTIVE" });
    return {
      branches: temporaryBranchesFromLocations(locationsPage.content),
      locations: locationsPage.content.map((location) => ({
        branchId: String(location.branchId),
        id: String(location.id),
        name: location.name,
      })),
    };
  },

  async listStocktakes(query: StocktakeListQuery): Promise<StocktakeListResult> {
    const statuses = query.status === "ALL" ? undefined : [query.status];
    const response = await apiClient.get<PageResponse<InventoryTakeSummaryApiResponse>>(
      "/inventory/inventorytakes",
      {
        query: {
          keyword: query.keyword || undefined,
          page: query.page,
          scopeType: query.scopeType === "ALL" ? undefined : query.scopeType,
          size: query.size,
          sort: query.sort,
          statuses,
        },
      },
    );
    const content = response.content.map((item) => toSummary(item));
    return {
      content,
      first: response.first,
      last: response.last,
      page: response.page,
      size: response.size,
      totalElements: response.totalElements,
      totalPages: response.totalPages,
      summary: {
        completed: content.filter((item) => item.status === "COMPLETED").length,
        counting: content.filter((item) => item.status === "COUNTING").length,
        draft: content.filter((item) => item.status === "DRAFT").length,
        pendingApproval: content.filter((item) => item.status === "PENDING_APPROVAL").length,
      },
    };
  },

  async getStocktake(stocktakeId: string): Promise<StocktakeDetail> {
    const response = await apiClient.get<InventoryTakeApiResponse>(
      `/inventory/inventorytakes/${stocktakeId}`,
    );
    return toDetail(response);
  },

  async createStocktake(input: StocktakeCreateInput): Promise<StocktakeDetail> {
    const response = await apiClient.post<InventoryTakeApiResponse, StocktakeCreateInput>(
      "/inventory/inventorytakes",
      input,
    );
    return toDetail(response);
  },

  /** DRAFT → COUNTING: khoá phạm vi, ghi nhận tồn và sinh dòng đếm. */
  async startStocktake(input: StocktakeActionInput) {
    return toDetail(
      await apiClient.post<InventoryTakeApiResponse>(`/inventory/inventorytakes/${input.stocktakeId}/start`),
    );
  },
  async saveStocktakeCount(input: StocktakeCountsInput) {
    return toDetail(
      await apiClient.put<InventoryTakeApiResponse>(`/inventory/inventorytakes/${input.stocktakeId}/counts`, {
        lines: input.lines,
      }),
    );
  },
  /** COUNTING → COMPLETED (không chênh lệch) hoặc PENDING_APPROVAL (có chênh lệch). */
  async finishStocktake(input: StocktakeActionInput) {
    return toDetail(
      await apiClient.post<InventoryTakeApiResponse>(`/inventory/inventorytakes/${input.stocktakeId}/finish`),
    );
  },
  /** PENDING_APPROVAL → COMPLETED: tạo và ghi sổ phiếu điều chỉnh trong cùng một thao tác. */
  async approveStocktake(input: StocktakeApproveInput) {
    return toDetail(
      await apiClient.post<InventoryTakeApiResponse, { note?: string }>(
        `/inventory/inventorytakes/${input.stocktakeId}/approve`,
        { note: input.note },
      ),
    );
  },
  /** PENDING_APPROVAL → COUNTING: các dòng được chọn quay về chưa đếm. */
  async returnStocktake(input: StocktakeReturnInput) {
    return toDetail(
      await apiClient.post<InventoryTakeApiResponse>(`/inventory/inventorytakes/${input.stocktakeId}/return`, {
        assignedUserId: input.assignedUserId,
        lineIds: input.lineIds,
        reason: input.reason,
      }),
    );
  },
  /** Hủy hoặc từ chối kỳ đang mở (DRAFT, COUNTING, PENDING_APPROVAL). */
  async cancelStocktake(input: StocktakeActionInput & { reason: string }) {
    return toDetail(
      await apiClient.post<InventoryTakeApiResponse>(`/inventory/inventorytakes/${input.stocktakeId}/cancel`, {
        reason: input.reason,
      }),
    );
  },
};

function toSummary(response: InventoryTakeSummaryApiResponse): StocktakeSummary {
  const adjustmentDocument = toAdjustmentSummary(response.adjustmentDocument ?? null, response.id);
  return {
    adjustmentDocument,
    approvedAt: response.adjustmentDocument?.approvedAt ?? null,
    approvedBy: response.adjustmentDocument?.approvedBy
      ? {
          id: response.adjustmentDocument.approvedBy,
          name: response.adjustmentDocument.approvedBy,
          role: "INVENTORY_STAFF",
        }
      : null,
    countCode: response.countCode,
    cancelReason: response.cancelReason,
    cancelledAt: response.cancelledAt,
    completedAt: response.completedAt,
    countedLines: response.countedLines,
    createdBy: {
      id: response.createdBy ?? "",
      name: response.createdBy ?? "-",
      role: "INVENTORY_STAFF",
    },
    id: response.id,
    note: response.note,
    blindCount: response.blindCount,
    countType: response.countType,
    scopeLabel: stocktakeScopeLabels[response.scopeType],
    returnReason: response.returnReason,
    scopeType: response.scopeType,
    startedAt: response.startedAt,
    status: response.status,
    submittedAt: response.submittedAt,
    totalLines: response.totalLines,
    varianceLines: response.varianceLines,
    stale: response.stale,
  };
}

/** Tên mặt hàng / vị trí / đơn vị đã có sẵn trong response (backend tự tra), không cần gọi thêm API. */
function toDetail(response: InventoryTakeApiResponse): StocktakeDetail {
  return {
    ...toSummary({
      ...response,
      countedLines: response.lines.filter((line) => line.counted).length,
      totalLines: response.lines.length,
      varianceLines: response.lines.filter((line) => (line.varianceQuantity ?? 0) !== 0).length,
    }),
    assignments: response.assignments ?? [],
    largeVariance: response.largeVariance ?? false,
    largeVarianceThreshold: response.largeVarianceThreshold ?? 0,
    auditEvents: [],
    inventoryItemIds: response.inventoryItemIds ?? [],
    locationIds: response.locationIds ?? [],
    lines: response.lines.map((line) => ({
        batchCode: line.batchCode,
        counted: line.counted,
        countedQuantity: line.countedQuantity,
        expiryDate: line.expiryDate,
        id: line.id,
        inventoryBatchId: line.inventoryBatchId,
        inventoryItemCode: line.inventoryItemCode ?? "",
        inventoryItemId: line.inventoryItemId,
        inventoryItemName: line.inventoryItemName ?? "Mặt hàng tồn kho",
        locationId: line.locationId,
        locationName: line.locationName ?? "Vị trí không xác định",
        note: line.note,
        reasonCode: line.reasonCode,
        expectedQuantity: line.expectedQuantity ?? 0,
        movementQuantity: line.movementQuantity,
        snapshotUnitCost: line.snapshotUnitCost ?? 0,
        varianceValue: line.varianceValue,
        goodQuantity: line.goodQuantity,
        damagedQuantity: line.damagedQuantity,
        expiredQuantity: line.expiredQuantity,
        quarantinedQuantity: line.quarantinedQuantity,
        snapshotQuantity: line.snapshotQuantity ?? 0,
        unit: line.unitSymbol ?? "",
        varianceQuantity: line.varianceQuantity,
      })),
  };
}

function toAdjustmentSummary(
  response: AdjustmentSummaryResponse | null,
  stocktakeId: string,
): AdjustmentDocumentSummary | null {
  if (!response) return null;
  return {
    approvedAt: response.approvedAt,
    approvedBy: response.approvedBy
      ? { id: response.approvedBy, name: response.approvedBy, role: "INVENTORY_STAFF" }
      : null,
    documentCode: response.documentCode,
    documentType: response.documentType,
    id: response.id,
    postedAt: response.postedAt,
    referenceId: stocktakeId,
    referenceType: "STOCK_COUNT",
    status: response.status,
  };
}
