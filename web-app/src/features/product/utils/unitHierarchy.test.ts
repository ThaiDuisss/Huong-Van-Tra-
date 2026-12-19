import { describe, expect, it } from "vitest";
import type { Unit } from "../types/product.types";
import { defaultBomUnit, getCompatibleUnits } from "./unitHierarchy";

const gram: Unit = {
    id: "g", name: "Gram", symbol: "g", type: "WEIGHT", precisionScale: 0,
    conversionRate: 1, baseUnitId: null, status: "INACTIVE"
};
const kilo: Unit = {
    ...gram, id: "kg", name: "Kilogram", symbol: "kg", baseUnitId: "g", conversionRate: 1000, status: "ACTIVE"
};

describe("Đơn vị định mức", () => {
    it("không tự đổi số lượng Gram thành Kilogram khi Gram ngừng hoạt động", () => {
        const units = [gram, kilo, { ...kilo, id: "other", baseUnitId: null }];
        expect(defaultBomUnit("g", units)).toBe("");
        expect(getCompatibleUnits("g", units)).toEqual([kilo]);
    });

    it("chỉ tự chọn đơn vị gốc còn hoạt động", () => {
        expect(defaultBomUnit("g", [{ ...gram, status: "ACTIVE" }])).toBe("g");
        expect(defaultBomUnit("g", [kilo])).toBe("");
        expect(getCompatibleUnits(undefined, [kilo])).toEqual([]);
    });
});
