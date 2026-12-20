import { describe, expect, it } from "vitest";
import { formatStockQuantity } from "./inventory-format";

describe("formatStockQuantity", () => {
    it.each([
        [13200000, "13.200.000,0"],
        [600, "600,0"],
        [0, "0,0"],
        [0.000001, "0,000001"],
        [-1234.56, "-1.234,56"],
        [0.1 + 0.2, "0,3"]
    ])("formats %s as %s", (value, expected) => {
        expect(formatStockQuantity(value)).toBe(expected);
    });
});
