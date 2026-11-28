import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import {
    buildLoginUrl,
    checkSession,
    getSessionState,
    logout,
    redirectToLogin,
    refreshSession,
    sessionTokenProvider
} from "./session-auth";

function memoryStorage() {
    const data = new Map<string, string>();
    return {
        getItem: (key: string) => data.get(key) ?? null,
        setItem: (key: string, value: string) => void data.set(key, value),
        removeItem: (key: string) => void data.delete(key)
    };
}

const json = (body: unknown, status = 200) =>
    Promise.resolve(new Response(JSON.stringify(body), {
        status,
        headers: { "Content-Type": "application/json" }
    }));

describe("session-auth (phiên cookie SID)", () => {
    let assign: ReturnType<typeof vi.fn>;

    beforeEach(() => {
        assign = vi.fn();
        vi.stubEnv("VITE_API_BASE_URL", "/api");
        vi.stubGlobal("window", {
            location: { pathname: "/pos/sale", search: "?tab=1", hash: "", assign },
            sessionStorage: memoryStorage()
        });
        vi.stubGlobal("document", { cookie: "XSRF-TOKEN=t1" });
    });

    afterEach(() => {
        vi.unstubAllGlobals();
        vi.unstubAllEnvs();
    });

    it("checkSession đọc trạng thái, không bao giờ cần token", async () => {
        const fetchMock = vi.fn(() => json({ authenticated: true, expiresAt: "2026-11-26T04:00:00Z" }));
        vi.stubGlobal("fetch", fetchMock);

        const state = await checkSession();

        expect(state).toEqual({ authenticated: true, expiresAt: "2026-11-26T04:00:00Z" });
        expect(getSessionState().authenticated).toBe(true);
        const [url, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
        expect(url).toBe("/api/auth/session");
        expect(init.credentials).toBe("include");
    });

    it("checkSession ném lỗi khi máy chủ lỗi (không coi là chưa đăng nhập)", async () => {
        vi.stubGlobal("fetch", vi.fn(() => json({ code: "AUTH_UNAVAILABLE" }, 503)));

        await expect(checkSession()).rejects.toThrow("503");
    });

    it("buildLoginUrl mã hoá đường dẫn quay về", () => {
        expect(buildLoginUrl("/pos/sale?tab=1")).toBe("/api/auth/login?returnUrl=%2Fpos%2Fsale%3Ftab%3D1");
    });

    it("redirectToLogin chặn vòng lặp tự động, nhưng người dùng bấm thì luôn đi", () => {
        expect(redirectToLogin()).toBe(true);
        expect(redirectToLogin()).toBe(false);
        expect(redirectToLogin(undefined, true)).toBe(true);
        expect(assign).toHaveBeenCalledTimes(2);
        expect(assign).toHaveBeenLastCalledWith("/api/auth/login?returnUrl=%2Fpos%2Fsale%3Ftab%3D1");
    });

    it("logout gửi XSRF rồi chuyển tới trang đăng nhập máy chủ trả về", async () => {
        const fetchMock = vi.fn(() => json({ redirectUrl: "/api/auth/login?returnUrl=/" }));
        vi.stubGlobal("fetch", fetchMock);

        await logout();

        const init = (fetchMock.mock.calls[0] as unknown as [string, RequestInit])[1];
        expect(init.method).toBe("POST");
        expect(new Headers(init.headers).get("X-CSRF-Token")).toBe("t1");
        expect(assign).toHaveBeenCalledWith("/api/auth/login?returnUrl=/");
        expect(getSessionState().authenticated).toBe(false);
    });

    it("logout vẫn về trang đăng nhập khi máy chủ lỗi", async () => {
        vi.stubGlobal("fetch", vi.fn(() => Promise.reject(new TypeError("Failed to fetch"))));

        await logout();

        expect(assign).toHaveBeenCalledWith("/api/auth/login?returnUrl=%2F");
    });

    it("refreshSession trả false và đánh dấu hết phiên khi 401", async () => {
        vi.stubGlobal("fetch", vi.fn(() => json({ authenticated: false }, 401)));

        expect(await refreshSession()).toBe(false);
        expect(getSessionState().authenticated).toBe(false);
    });

    it("tokenProvider không cấp token phía trình duyệt", async () => {
        expect(sessionTokenProvider.getAccessToken()).toBeNull();
        expect(await sessionTokenProvider.refreshAccessToken?.()).toBeNull();
    });
});
