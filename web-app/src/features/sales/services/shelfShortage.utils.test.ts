import { describe, expect, it } from "vitest";

import { shelfTopUpQuantity } from "./shelfShortage.utils";

describe("shelfTopUpQuantity", () => {
    it("moves the shortage plus the shelf maximum so the shelf is full after the sale", () => {
        expect(shelfTopUpQuantity({ missingQuantity: 4, warehouseQuantity: 100, shelfTargetStock: 20 })).toBe(24);
    });

    it("never moves more than the warehouse holds", () => {
        expect(shelfTopUpQuantity({ missingQuantity: 4, warehouseQuantity: 10, shelfTargetStock: 20 })).toBe(10);
    });

    it("returns 0 without a target", () => {
        expect(shelfTopUpQuantity({ missingQuantity: 4, warehouseQuantity: 10, shelfTargetStock: null })).toBe(0);
        expect(shelfTopUpQuantity({ missingQuantity: 4, warehouseQuantity: 10 })).toBe(0);
    });
});
