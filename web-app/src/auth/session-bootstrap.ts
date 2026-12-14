import { checkSession, restoreSessionState, type SessionState } from "./session-auth";

const LAST_SESSION_KEY = "hvt.auth.lastSession";

type StoredSession = SessionState & { savedAt: number };

function readLastSession(): SessionState | undefined {
    try {
        const raw = window.localStorage.getItem(LAST_SESSION_KEY);
        if (!raw) {
            return undefined;
        }
        const parsed = JSON.parse(raw) as Partial<StoredSession>;
        if (parsed.authenticated !== true || typeof parsed.expiresAt !== "string") {
            return undefined;
        }
        // Chỉ dùng lại khi phiên đã biết vẫn còn hạn (hạn refresh token phía máy chủ).
        return Date.parse(parsed.expiresAt) > Date.now()
            ? { authenticated: true, expiresAt: parsed.expiresAt }
            : undefined;
    } catch {
        return undefined;
    }
}

function writeLastSession(state: SessionState) {
    try {
        if (state.authenticated && state.expiresAt) {
            const entry: StoredSession = { ...state, savedAt: Date.now() };
            window.localStorage.setItem(LAST_SESSION_KEY, JSON.stringify(entry));
        } else {
            window.localStorage.removeItem(LAST_SESSION_KEY);
        }
    } catch {
        // localStorage có thể bị chặn.
    }
}

/**
 * Khởi động app: hỏi máy chủ còn phiên không (thay cho keycloak.init check-sso).
 * Mất mạng thì dùng trạng thái phiên gần nhất còn hạn để POS offline vẫn mở được;
 * khi có mạng lại, request đầu tiên trả 401 sẽ đưa về đăng nhập nếu phiên đã hết.
 */
export async function initSession(): Promise<SessionState> {
    try {
        const state = await checkSession();
        writeLastSession(state);
        return state;
    } catch (error) {
        const offline = typeof navigator !== "undefined" && navigator.onLine === false;
        const lastSession = readLastSession();

        if ((offline || error instanceof TypeError) && lastSession) {
            console.warn("Không kiểm tra được phiên (mất mạng), dùng trạng thái phiên gần nhất");
            restoreSessionState(lastSession);
            return lastSession;
        }

        throw error;
    }
}

export function forgetLastSession() {
    writeLastSession({ authenticated: false });
}
