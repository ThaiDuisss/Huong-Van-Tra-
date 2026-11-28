import { readCookie, type TokenProvider } from "@/lib/api-client";

/*
 * Phiên web kiểu IAM: trình duyệt KHÔNG giữ token. Đăng nhập xong Identity-Service đặt cookie SID
 * (HttpOnly); Api-Gateway đổi SID → access token rồi mới chuyển xuống service.
 * FE chỉ cần: hỏi còn phiên không, chuyển sang /api/auth/login, đăng xuất, gửi cookie + XSRF.
 */

export const XSRF_COOKIE_NAME = "XSRF-TOKEN";
/** Cùng tên header với iam-be; giá trị là CSRF token gắn với phiên (HMAC của SID) do máy chủ cấp qua cookie. */
export const XSRF_HEADER_NAME = "X-CSRF-Token";

const LOGIN_REDIRECT_GUARD_KEY = "hvt.auth.loginRedirectAt";
/** Không tự chuyển sang trang đăng nhập lần nữa trong khoảng này (chống vòng lặp redirect). */
const LOGIN_REDIRECT_GUARD_MS = 15_000;

export type SessionState = {
    authenticated: boolean;
    expiresAt?: string;
};

let currentSession: SessionState = { authenticated: false };
const listeners = new Set<(state: SessionState) => void>();

export function authBaseUrl(): string {
    const apiBase = (import.meta.env.VITE_API_BASE_URL ?? "/api").replace(/\/+$/, "");
    return `${apiBase}/auth`;
}

export function getSessionState(): SessionState {
    return currentSession;
}

export function onSessionChange(listener: (state: SessionState) => void): () => void {
    listeners.add(listener);
    return () => listeners.delete(listener);
}

function setSessionState(next: SessionState) {
    currentSession = next;
    listeners.forEach((listener) => listener(next));
}

/** Dùng lại trạng thái phiên đã biết khi khởi động lúc mất mạng (không gọi máy chủ). */
export function restoreSessionState(state: SessionState) {
    setSessionState(state);
}

function isRecord(value: unknown): value is Record<string, unknown> {
    return typeof value === "object" && value !== null;
}

/** Hỏi Identity còn phiên không. Lỗi mạng/503 → ném lỗi (không coi là "chưa đăng nhập"). */
export async function checkSession(): Promise<SessionState> {
    const response = await fetch(`${authBaseUrl()}/session`, {
        method: "GET",
        credentials: "include",
        cache: "no-store",
        headers: { Accept: "application/json" }
    });

    if (!response.ok) {
        throw new Error(`Không kiểm tra được phiên đăng nhập (HTTP ${response.status})`);
    }

    const body: unknown = await response.json();
    const state: SessionState = {
        authenticated: isRecord(body) && body.authenticated === true,
        expiresAt: isRecord(body) && typeof body.expiresAt === "string" ? body.expiresAt : undefined
    };

    // Không xoá chốt chống lặp ở đây: phiên còn sống nhưng API vẫn 401 (vd. token sai audience) thì xoá chốt sẽ
    // làm trình duyệt đăng nhập lại liên tục. Chốt tự hết hạn sau LOGIN_REDIRECT_GUARD_MS.

    setSessionState(state);
    return state;
}

function currentPath(): string {
    return `${window.location.pathname}${window.location.search}${window.location.hash}`;
}

export function buildLoginUrl(returnPath: string = currentPath()): string {
    return `${authBaseUrl()}/login?returnUrl=${encodeURIComponent(returnPath)}`;
}

function readGuard(): number {
    try {
        return Number(window.sessionStorage.getItem(LOGIN_REDIRECT_GUARD_KEY) ?? 0);
    } catch {
        return 0;
    }
}

function clearLoginRedirectGuard() {
    try {
        window.sessionStorage.removeItem(LOGIN_REDIRECT_GUARD_KEY);
    } catch {
        // Session storage có thể bị chặn (private mode).
    }
}

/**
 * Chuyển sang trang đăng nhập. Trả false nếu vừa chuyển cách đây chưa lâu (tránh vòng lặp khi cookie
 * không được lưu, vd. sai domain/HTTPS); khi đó UI nên hiện thông báo thay vì chuyển tiếp.
 */
export function redirectToLogin(returnPath: string = currentPath(), force = false): boolean {
    const lastRedirect = readGuard();

    if (!force && lastRedirect && Date.now() - lastRedirect < LOGIN_REDIRECT_GUARD_MS) {
        console.warn("Bỏ qua chuyển hướng đăng nhập lặp lại");
        return false;
    }

    try {
        window.sessionStorage.setItem(LOGIN_REDIRECT_GUARD_KEY, String(Date.now()));
    } catch {
        // ignore
    }

    window.location.assign(buildLoginUrl(returnPath));
    return true;
}

function xsrfHeaders(): Record<string, string> {
    const token = readCookie(XSRF_COOKIE_NAME);
    return token ? { [XSRF_HEADER_NAME]: token } : {};
}

/** Đăng xuất: Identity xoá phiên + kết thúc SSO Keycloak, rồi đưa về trang đăng nhập. */
export async function logout(): Promise<void> {
    let redirectUrl = buildLoginUrl("/");

    try {
        const response = await fetch(`${authBaseUrl()}/logout`, {
            method: "POST",
            credentials: "include",
            cache: "no-store",
            headers: { Accept: "application/json", ...xsrfHeaders() }
        });
        const body: unknown = response.ok ? await response.json() : undefined;

        if (isRecord(body) && typeof body.redirectUrl === "string" && body.redirectUrl.startsWith("/")) {
            redirectUrl = `${authBaseUrl()}${body.redirectUrl.replace(/^\/api\/auth/, "")}`;
        }
    } catch (error) {
        console.warn("Đăng xuất phía máy chủ thất bại", error);
    }

    setSessionState({ authenticated: false });
    clearLoginRedirectGuard();
    window.location.assign(redirectUrl);
}

/** Ép gateway/Identity lấy token mới (vd. sau khi đổi quyền). Trả false nếu phiên đã hết. */
export async function refreshSession(): Promise<boolean> {
    const response = await fetch(`${authBaseUrl()}/refresh`, {
        method: "POST",
        credentials: "include",
        cache: "no-store",
        headers: { Accept: "application/json", ...xsrfHeaders() }
    });

    if (response.status === 401) {
        setSessionState({ authenticated: false });
        return false;
    }

    return response.ok;
}

/**
 * TokenProvider cho api-client: không có token phía trình duyệt. 401 nghĩa là phiên đã hết
 * (gateway đã tự refresh trước đó), nên không thử refresh mà chuyển sang đăng nhập.
 */
export const sessionTokenProvider: TokenProvider = {
    getAccessToken() {
        return null;
    },

    refreshAccessToken() {
        return Promise.resolve(null);
    },

    clearTokens() {
        /* Không có token cục bộ để xoá. */
    },

    login() {
        redirectToLogin();
    },

    logout() {
        return logout();
    }
};
