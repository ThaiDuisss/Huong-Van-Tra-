import { useCallback, useEffect, useState } from "react";

import { replenishmentSuggestionApi } from "../services/replenishmentSuggestion.api";
import type {
    ReplenishmentSuggestion,
    ReplenishmentSuggestionType
} from "../types/replenishment-policy.types";

/** Tải gợi ý bổ sung hàng theo ngưỡng tồn; lỗi tải chỉ báo, không chặn form. */
export function useReplenishmentSuggestions(
    type: ReplenishmentSuggestionType,
    options: { branchId?: string | null; enabled?: boolean } = {}
) {
    const { branchId, enabled = true } = options;
    const [suggestions, setSuggestions] = useState<ReplenishmentSuggestion[]>([]);
    const [loading, setLoading] = useState(enabled);
    const [error, setError] = useState("");
    const [version, setVersion] = useState(0);

    useEffect(() => {
        if (!enabled) return undefined;
        let active = true;
        replenishmentSuggestionApi
            .list(type, branchId)
            .then((rows) => {
                if (!active) return;
                setSuggestions(rows ?? []);
                setError("");
            })
            .catch((loadError: unknown) => {
                if (!active) return;
                setSuggestions([]);
                setError(loadError instanceof Error ? loadError.message : "Không tải được gợi ý bổ sung hàng.");
            })
            .finally(() => {
                if (active) setLoading(false);
            });
        return () => {
            active = false;
        };
    }, [branchId, enabled, type, version]);

    const reload = useCallback(() => {
        setLoading(true);
        setVersion((current) => current + 1);
    }, []);

    return { suggestions, loading, error, reload };
}
