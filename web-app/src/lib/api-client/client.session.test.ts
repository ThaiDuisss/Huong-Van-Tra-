import { afterEach, describe, expect, it, vi } from "vitest";

import { ApiError } from "./api-error";
import { createApiClient, readCookie } from "./client";

const okJson = () =>
    Promise.resolve(
        new Response(JSON.stringify({ data: { ok: true } }), {
            status: 200,
            headers: { "Content-Type": "application/json" }
        })
    );

function sessionClient(fetchMock: ReturnType<typeof vi.fn>, onUnauthorized = vi.fn()) {
    vi.stubGlobal("fetch", fetchMock);
    vi.stubGlobal("document", { cookie: "theme=dark; XSRF-TOKEN=csrf%2Dvalue" });

    return createApiClient({
        baseUrl: "/api",
        retry: false,
        credentials: "include",
        csrf: { cookieName: "XSRF-TOKEN", headerName: "X-CSRF-Token" },
        tokenProvider: {
            getAccessToken: () => null,
            refreshAccessToken: () => Promise.resolve(null)
        },
        onUnauthorized
    });
}

describe("api client với phiên cookie (SID)", () => {
    afterEach(() => {
        vi.unstubAllGlobals();
    });

    it("gửi cookie, không gắn Bearer, không gửi XSRF cho GET", async () => {
        const fetchMock = vi.fn(okJson);
        await sessionClient(fetchMock).get("/orders");

        const init = fetchMock.mock.calls[0][1] as RequestInit;
        const headers = new Headers(init.headers);
        expect(init.credentials).toBe("include");
        expect(headers.has("Authorization")).toBe(false);
        expect(headers.has("X-CSRF-Token")).toBe(false);
    });

    it("gửi lại cookie XSRF trong header cho request ghi", async () => {
        const fetchMock = vi.fn(okJson);
        await sessionClient(fetchMock).post("/orders", { a: 1 });

        const headers = new Headers((fetchMock.mock.calls[0][1] as RequestInit).headers);
        expect(headers.get("X-CSRF-Token")).toBe("csrf-value");
    });

    it("request tự chọn credentials vẫn được tôn trọng (vd. demo dùng omit)", async () => {
        const fetchMock = vi.fn(okJson);
        await sessionClient(fetchMock).get("/demo", { credentials: "omit" });

        expect((fetchMock.mock.calls[0][1] as RequestInit).credentials).toBe("omit");
    });

    it("401: không thử lại, gọi onUnauthorized (chuyển sang đăng nhập)", async () => {
        const fetchMock = vi.fn(() => Promise.resolve(new Response("", { status: 401 })));
        const onUnauthorized = vi.fn();

        await expect(sessionClient(fetchMock, onUnauthorized).get("/orders"))
            .rejects.toBeInstanceOf(ApiError);
        expect(fetchMock).toHaveBeenCalledTimes(1);
        expect(onUnauthorized).toHaveBeenCalledTimes(1);
    });

    it("readCookie giải mã giá trị và trả undefined khi thiếu", () => {
        vi.stubGlobal("document", { cookie: "a=1; XSRF-TOKEN=x%20y" });
        expect(readCookie("XSRF-TOKEN")).toBe("x y");
        expect(readCookie("missing")).toBeUndefined();
    });
});
