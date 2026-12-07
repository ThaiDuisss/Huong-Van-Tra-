import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { ApiError } from "@/lib/api-client";
import { ingredientRecommendationApi } from "../services/ingredientRecommendation.api";
import type { IngredientRecommendations } from "../types/ingredientRecommendation.types";

interface UseIngredientRecommendationsOptions {
  enabled: boolean;
  customerId?: string | null;
  branchId: string | null;
  selectedIngredientIds: string[];
  limit?: number;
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
}: UseIngredientRecommendationsOptions): IngredientRecommendationsState {
  const customerId = rawCustomerId?.toLowerCase();
  const branchId = rawBranchId?.toLowerCase() ?? null;
  const uniqueSortedIds = useMemo(
    () => Array.from(new Set(selectedIngredientIds.map((id) => id.toLowerCase()))).sort(),
    [selectedIngredientIds],
  );
  const selectedIdsKey = uniqueSortedIds.join(",");

  const [snapshot, setSnapshot] = useState<RecommendationSnapshot | null>(null);
  const [refreshTick, setRefreshTick] = useState(0);

  const requestedContextRef = useRef<string | null>(null);
  const cacheRef = useRef<Map<string, { expiresAt: number; data: IngredientRecommendations }>>(new Map());

  const refresh = useCallback(() => {
    cacheRef.current.clear();
    setRefreshTick((tick) => tick + 1);
  }, []);

  const baseContext = enabled && customerId ? `${customerId}:${branchId ?? ""}:${limit}:${refreshTick}` : null;
  const cacheKey = baseContext ? `${baseContext}:${selectedIdsKey}` : null;

  useEffect(() => {
    if (!cacheKey || !customerId) {
      requestedContextRef.current = null;
      return;
    }

    const controller = new AbortController();
    const idsToSend = selectedIdsKey ? selectedIdsKey.split(",") : [];
    const cached = cacheRef.current.get(cacheKey);
    const cachedData = cached && cached.expiresAt > Date.now() ? cached.data : null;
    const delayMs = cachedData || requestedContextRef.current !== baseContext ? 0 : 150;

    const timer = window.setTimeout(() => {
      requestedContextRef.current = baseContext;
      if (cachedData) {
        setSnapshot({ key: cacheKey, data: cachedData, error: "", expiresAt: cached!.expiresAt });
        return;
      }
      ingredientRecommendationApi
        .list(customerId, {
          branchId,
          selectedIngredientIds: idsToSend,
          limit,
          signal: controller.signal,
        })
        .then((result) => {
          if (controller.signal.aborted) {
            return;
          }
          if (result.status !== "UPSTREAM_UNAVAILABLE") {
            if (cacheRef.current.size >= 16) {
              const oldestKey = cacheRef.current.keys().next().value;
              if (oldestKey) cacheRef.current.delete(oldestKey);
            }
            cacheRef.current.set(cacheKey, { expiresAt: Date.now() + 15_000, data: result });
          }
          setSnapshot({ key: cacheKey, data: result, error: "", expiresAt: Date.now() + 15_000 });
        })
        .catch((err: unknown) => {
          if (!controller.signal.aborted) {
            setSnapshot({ key: cacheKey, data: null, error: errorMessage(err), expiresAt: Date.now() + 15_000 });
          }
        });
    }, delayMs);

    return () => {
      controller.abort();
      window.clearTimeout(timer);
    };
  }, [baseContext, cacheKey, customerId, branchId, limit, selectedIdsKey]);

  useEffect(() => {
    if (!snapshot) return;
    const timer = window.setTimeout(() => {
      setSnapshot(null);
      if (enabled) setRefreshTick((tick) => tick + 1);
    }, Math.max(0, snapshot.expiresAt - Date.now()));
    return () => window.clearTimeout(timer);
  }, [snapshot, enabled]);

  const current = snapshot?.key === cacheKey ? snapshot : null;
  return {
    data: current?.data ?? null,
    loading: cacheKey !== null && current === null,
    error: current?.error ?? "",
    refresh,
  };
}
