import { afterEach, describe, expect, it, vi } from "vitest";
import { apiClient } from "@/api/api-client";
import { posOrderApi, type CheckoutPosOrderInput } from "./posOrder.api";

vi.mock("@/api/api-client", () => ({ apiClient: { post: vi.fn() } }));

afterEach(() => vi.clearAllMocks());

const baseInput: CheckoutPosOrderInput = {
    orderId: "11111111-1111-4111-8111-111111111111",
    customerId: null,
    orderType: "QUICK_SALE",
    discountAmount: 0,
    items: [],
    originalAmount: 150000,
    finalAmount: 150000,
    orderDiscounts: [],
    paymentMethod: "CASH",
    paidAmount: 150000
};

function sentBody() {
    return vi.mocked(apiClient.post).mock.calls[0][1] as { paidAmount?: number };
}

describe("posOrderApi.checkout", () => {
    it("sends the cash the customer handed over so Payment can record the change (PAY-01)", async () => {
        vi.mocked(apiClient.post).mockResolvedValue({});

        await posOrderApi.checkout({ ...baseInput, receivedAmount: 200000, changeAmount: 50000 });

        expect(sentBody().paidAmount).toBe(200000);
    });

    it("falls back to the amount due when there is no cash received (bank transfer)", async () => {
        vi.mocked(apiClient.post).mockResolvedValue({});

        await posOrderApi.checkout({
            ...baseInput,
            paymentMethod: "BANK_TRANSFER"
        });

        expect(sentBody().paidAmount).toBe(150000);
    });
});
