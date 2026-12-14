import { afterEach, describe, expect, it, vi } from "vitest";

import { ApiError } from "./api-error";
import { createApiClient } from "./client";

function clientReturning(response: Response, onRequestError = vi.fn()) {
    vi.stubGlobal("fetch", vi.fn(() => Promise.resolve(response)));
    return createApiClient({ baseUrl: "/api", retry: false, onRequestError });
}

describe("api client khi bị giới hạn tần suất (429)", () => {
    afterEach(() => {
        vi.unstubAllGlobals();
    });

    it("body rỗng: tự dựng thông báo kèm số giây chờ từ header", async () => {
        const onRequestError = vi.fn();
        const client = clientReturning(
            new Response(null, { status: 429, headers: { "X-RateLimit-Reset-Seconds": "54" } }),
            onRequestError
        );

        const error = await client.get("/customer/tiers").catch((e: unknown) => e);

        expect(error).toBeInstanceOf(ApiError);
        expect((error as ApiError).status).toBe(429);
        expect((error as ApiError).code).toBe("RATE_LIMITED");
        expect((error as ApiError).message).toContain("sau 54 giây");
        expect(onRequestError).toHaveBeenCalledWith(expect.objectContaining({ status: 429 }), expect.anything());
    });

    it("dùng thông báo của gateway khi body có message", async () => {
        const client = clientReturning(
            new Response(JSON.stringify({ code: "RATE_LIMITED", message: "Thử lại sau 10 giây" }), {
                status: 429,
                headers: { "Content-Type": "application/json" }
            })
        );

        const error = await client.get("/orders").catch((e: unknown) => e);

        expect((error as ApiError).message).toBe("Thử lại sau 10 giây");
    });
});
