import type { Unit } from "../types/product.types";

/**
 * Resolves the root unit id for every unit in the list by walking baseUnitId.
 */
export function buildUnitRootMap(units: Unit[]): Map<string, string> {
    const byId = new Map<string, Unit>();
    for (const unit of units) {
        if (unit.id) {
            byId.set(String(unit.id), unit);
        }
    }
    const roots = new Map<string, string>();
    for (const id of byId.keys()) {
        let current = byId.get(id);
        const visited = new Set<string>();
        while (current && current.baseUnitId && !visited.has(String(current.id))) {
            visited.add(String(current.id));
            const parent = byId.get(String(current.baseUnitId));
            if (!parent) break;
            current = parent;
        }
        if (current?.id) {
            roots.set(id, String(current.id));
        }
    }
    return roots;
}

/**
 * Returns only units that share the same root unit as targetUnitId.
 */
export function getCompatibleUnits(targetUnitId: string | null | undefined, units: Unit[]): Unit[] {
    const activeUnits = units.filter((u) => u.status === "ACTIVE");
    if (!targetUnitId) {
        return [];
    }
    const roots = buildUnitRootMap(units);
    const targetRoot = roots.get(String(targetUnitId));
    if (!targetRoot) {
        return [];
    }
    return activeUnits.filter((u) => roots.get(String(u.id)) === targetRoot);
}

export function defaultBomUnit(baseUnitId: string | undefined, units: Unit[]): string {
    return baseUnitId && units.some((unit) => String(unit.id) === baseUnitId && unit.status === "ACTIVE")
        ? baseUnitId
        : "";
}
