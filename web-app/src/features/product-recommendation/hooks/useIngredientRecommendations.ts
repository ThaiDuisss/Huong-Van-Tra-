import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { ApiError } from "@/lib/api-client";
import { ingredientRecommendationApi } from "../services/ingredientRecommendation.api";
import type { IngredientRecommendations, RequestedCombinationSize } from "../types/ingredientRecommendation.types";

interface UseIngredientRecommendationsOptions {
  enabled: boolean;
  customerId?: string | null;
  branchId: string | null;
  selectedIngredientIds: string[];
  limit?: number;
  requestedCombinationSize?: RequestedCombinationSize | null;
}

export interface IngredientRecommendationsState {
  data: IngredientRecommendations | null;
  loading: boolean;
  error: string;
  refresh(): void;
}

interface RecommendationSnapshot {
  key: string;
  data: IngredientRecommendations | null;
  error: string;
  expiresAt: number;
}

function errorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    if (error.status === 404 || error.status === 502 || error.status === 503) {
      return "Dịch vụ AI gợi ý nguyên liệu tạm thời chưa sẵn sàng.";
    }
    if (error.status === 401 || error.status === 403) {
      return "Bạn không có quyền truy cập gợi ý nguyên liệu.";
    }
  }
  return error instanceof Error
    ? error.message
    : "Không thể tải gợi ý nguyên liệu. Vui lòng thử lại.";
}

/** Gọi lại gợi ý nguyên liệu mỗi khi danh sách nguyên liệu đã chọn thay đổi (debounce + chống response trễ). */
export function useIngredientRecommendations({
  enabled,
  customerId: rawCustomerId,
  branchId: rawBranchId,
  selectedIngredientIds,
  limit = 5,
  requestedCombinationSize = null,
}: UseIngredientRecommendationsOptions): IngredientRecommendationsState {
  const customerId = rawCustomerId?.trim().toLowerCase() || undefined;
  const branchId = rawBranchId?.trim().toLowerCase() || null;
  const normalizedLimit = Math.min(Math.max(Math.trunc(limit), 1), 10);
  const uniqueSortedIds = useMemo(
    () =>
      Array.from(
        new Set(selectedIngredientIds.map((id) => id.trim().toLowerCase()).filter(Boolean)),
      ).sort(),
    [selectedIngredientIds],
  );
  const selectedIdsKey = uniqueSortedIds.join(",");

  const [snapshot, setSnapshot] = useState<RecommendationSnapshot | null>(null);
  const [refreshTick, setRefreshTick] = useState(0);

  const requestedContextRef = useRef<string | null>(null);
  const requestSeqRef = useRef(0);
  const cacheRef = useRef<Map<string, { expiresAt: number; data: IngredientRecommendations }>>(new Map());

  const refresh = useCallback(() => {
    cacheRef.current.clear();
    setRefreshTick((tick) => tick + 1);
  }, []);

  const canExpandSelection = requestedCombinationSize == null || uniqueSortedIds.length < requestedCombinationSize;
  const baseContext =
    enabled && customerId && canExpandSelection ? `${customerId}:${branchId ?? ""}:${normalizedLimit}:${refreshTick}` : null;
  const cacheKey = baseContext ? `${baseContext}:${requestedCombinationSize ?? "auto"}:${selectedIdsKey}` : null;

  useEffect(() => {
    if (!cacheKey || !customerId) {
      requestedContextRef.current = null;
      requestSeqRef.current += 1;
      return;
    }

    let active = true;
    const requestId = ++requestSeqRef.current;
    const controller = new AbortController();
    const idsToSend = selectedIdsKey ? selectedIdsKey.split(",") : [];
    const cached = cacheRef.current.get(cacheKey);
    const hasFreshCache = Boolean(cached && cached.expiresAt > Date.now());
    if (cached && !hasFreshCache) {
      cacheRef.current.delete(cacheKey);
    }
    const delayMs = hasFreshCache || requestedContextRef.current !== baseContext ? 0 : 150;

    const timer = window.setTimeout(() => {
      if (!active || controller.signal.aborted || requestSeqRef.current !== requestId) {
        return;
      }
      requestedContextRef.current = baseContext;
      const freshCached = cacheRef.current.get(cacheKey);
      if (freshCached && freshCached.expiresAt > Date.now()) {
        setSnapshot({ key: cacheKey, data: freshCached.data, error: "", expiresAt: freshCached.expiresAt });
        return;
      }
      if (freshCached) {
        cacheRef.current.delete(cacheKey);
      }
      ingredientRecommendationApi
        .list(customerId, {
          branchId,
          selectedIngredientIds: idsToSend,
          limit: normalizedLimit,
          requestedCombinationSize,
          signal: controller.signal,
        })
        .then((result) => {
          if (!active || controller.signal.aborted || requestSeqRef.current !== requestId) {
            return;
          }
          const expiresAt = Date.now() + 15_000;
          if (result.status !== "UPSTREAM_UNAVAILABLE") {
            if (!cacheRef.current.has(cacheKey) && cacheRef.current.size >= 16) {
              const oldestKey = cacheRef.current.keys().next().value;
              if (oldestKey) cacheRef.current.delete(oldestKey);
            }
            cacheRef.current.delete(cacheKey);
            cacheRef.current.set(cacheKey, { expiresAt, data: result });
          }
          setSnapshot({ key: cacheKey, data: result, error: "", expiresAt });
        })
        .catch((err: unknown) => {
          if (!active || controller.signal.aborted || requestSeqRef.current !== requestId) {
            return;
          }
          setSnapshot({ key: cacheKey, data: null, error: errorMessage(err), expiresAt: Date.now() + 15_000 });
        });
    }, delayMs);

    return () => {
      active = false;
      controller.abort();
      window.clearTimeout(timer);
    };
  }, [baseContext, cacheKey, customerId, branchId, normalizedLimit, selectedIdsKey, requestedCombinationSize]);

  useEffect(() => {
    if (!snapshot) return;
    const isCurrentKey = snapshot.key === cacheKey;
    const timer = window.setTimeout(() => {
      setSnapshot((previous) => (previous === snapshot ? null : previous));
      if (enabled && isCurrentKey) {
        setRefreshTick((tick) => tick + 1);
      }
    }, Math.max(0, snapshot.expiresAt - Date.now()));
    return () => window.clearTimeout(timer);
  }, [snapshot, enabled, cacheKey]);

  const current = snapshot?.key === cacheKey ? snapshot : null;
  return {
    data: current?.data ?? null,
    loading: cacheKey !== null && current === null,
    error: current?.error ?? "",
    refresh,
  };
}
