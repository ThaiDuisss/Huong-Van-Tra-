import {
    useEffect,
    useMemo,
    useState,
    type ReactNode,
} from "react";
import { AuthContext, type AuthContextValue } from "./auth-context";
import { readCookie } from "@/lib/api-client";

import { normalizeRole } from "./auth.utils";
import { findPrimaryRole } from "./role-utils";
import { ROLE_LABELS, type RoleKey } from "./roles";
import { identityApi, type CurrentUser } from "./identity-api";
import { permissionApi } from "./permissions";
import { forgetLastSession } from "./session-bootstrap";
import {
    getSessionState,
    logout as logoutSession,
    onSessionChange,
    redirectToLogin,
    refreshSession,
    XSRF_COOKIE_NAME
} from "./session-auth";

const USER_CACHE_KEY = "hvt.pos.currentUser";
const USER_CACHE_TTL_MS = 5 * 60 * 1000;

type UserCacheEntry = {
    cachedAt: number;
    /**
     * Khoá phiên đã tải user này (cookie XSRF-TOKEN, cấp mới mỗi lần đăng nhập). Khác phiên hiện tại
     * thì cache không dùng được.
     */
    subject?: string;
    user: CurrentUser;
};

let memoryUserCache: UserCacheEntry | undefined;
let pendingUserRequest: Promise<CurrentUser> | undefined;

function isRecord(value: unknown): value is Record<string, unknown> {
    return typeof value === "object" && value !== null;
}

function currentSessionKey() {
    return readCookie(XSRF_COOKIE_NAME);
}

function isFreshCache(entry: UserCacheEntry) {
    // Cache gắn với đúng tài khoản đang đăng nhập: đăng xuất bằng redirect không kịp xoá cache,
    // nên tài khoản đăng nhập sau không được dùng vai trò của tài khoản trước.
    return Date.now() - entry.cachedAt < USER_CACHE_TTL_MS
        && Boolean(entry.subject)
        && entry.subject === currentSessionKey();
}

function sanitizeUserForCache(user: CurrentUser): CurrentUser {
    return {
        id: user.id,
        keycloakSubject: user.keycloakSubject,
        username: user.username,
        usernameSnapshot: user.usernameSnapshot,
        fullName: user.fullName,
        fullNameSnapshot: user.fullNameSnapshot,
        name: user.name,
        displayName: user.displayName,
        firstName: user.firstName,
        lastName: user.lastName,
        avatarUrl: user.avatarUrl,
        status: user.status,
        roles: user.roles,
        shiftName: user.shiftName,
        currentShiftName: user.currentShiftName,
        currentShift: user.currentShift
    };
}

function readStoredUserCache() {
    try {
        const rawValue = window.sessionStorage.getItem(USER_CACHE_KEY);

        if (!rawValue) {
            return undefined;
        }

        const parsedValue: unknown = JSON.parse(rawValue);

        if (!isRecord(parsedValue) || !isRecord(parsedValue.user)) {
            return undefined;
        }

        const cachedAt = parsedValue.cachedAt;

        if (typeof cachedAt !== "number") {
            return undefined;
        }

        const entry: UserCacheEntry = {
            cachedAt,
            subject: typeof parsedValue.subject === "string" ? parsedValue.subject : undefined,
            user: parsedValue.user as CurrentUser
        };

        return isFreshCache(entry) ? entry : undefined;
    } catch {
        return undefined;
    }
}

function readUserCache() {
    if (memoryUserCache && isFreshCache(memoryUserCache)) {
        return memoryUserCache.user;
    }

    const storedEntry = readStoredUserCache();

    if (storedEntry) {
        memoryUserCache = storedEntry;
        return storedEntry.user;
    }

    return undefined;
}

function writeUserCache(user: CurrentUser) {
    const entry: UserCacheEntry = {
        cachedAt: Date.now(),
        subject: currentSessionKey(),
        user: sanitizeUserForCache(user)
    };

    memoryUserCache = entry;

    try {
        window.sessionStorage.setItem(USER_CACHE_KEY, JSON.stringify(entry));
    } catch {
        // Session storage can be unavailable in private or restricted contexts.
    }
}

function clearUserCache() {
    memoryUserCache = undefined;
    pendingUserRequest = undefined;

    try {
        window.sessionStorage.removeItem(USER_CACHE_KEY);
    } catch {
        // Session storage can be unavailable in private or restricted contexts.
    }
}

function loadCurrentUser() {
    const cachedUser = readUserCache();

    if (cachedUser) {
        return Promise.resolve(cachedUser);
    }

    if (!pendingUserRequest) {
        pendingUserRequest = identityApi
            .me()
            .then((currentUser) => {
                writeUserCache(currentUser);
                return currentUser;
            })
            .finally(() => {
                pendingUserRequest = undefined;
            });
    }

    return pendingUserRequest;
}

function getUserDisplayName(user: CurrentUser | undefined) {
    if (!user) {
        return undefined;
    }

    const fullName =
        user.fullNameSnapshot ??
        user.fullName ??
        user.name ??
        user.displayName;

    if (fullName) {
        return fullName;
    }

    const composedName = [user.firstName, user.lastName]
        .filter(Boolean)
        .join(" ");

    return (
        composedName ||
        user.usernameSnapshot ||
        user.username
    );
}

function getUserShiftName(user: CurrentUser | undefined) {
    return (
        user?.shiftName ??
        user?.currentShiftName ??
        user?.currentShift?.name ??
        user?.currentShift?.code
    );
}

function formatRoleLabel(role: string) {
    return role
        .replace(/^ROLE_/i, "")
        .replace(/[_-]+/g, " ")
        .trim()
        .toLowerCase()
        .replace(/(^|\s)\S/g, (letter) => letter.toUpperCase());
}

function getUserRoleLabel(user: CurrentUser | undefined) {
    const roles = user?.roles?.filter((role) => role.trim());
    const primaryRole = findPrimaryRole(roles);

    if (primaryRole) {
        return ROLE_LABELS[primaryRole.replace(/^ROLE_/, "") as RoleKey];
    }

    if (!roles || roles.length === 0) {
        return "Nhân viên POS";
    }

    return formatRoleLabel(roles[0]);
}

export function AuthProvider({ children }: { children: ReactNode }) {
    const initialized = true;
    const [authenticated, setAuthenticated] = useState(() => getSessionState().authenticated);
    const [user, setUser] = useState<CurrentUser | undefined>(() =>
        getSessionState().authenticated ? readUserCache() : undefined
    );
    const [userLoaded, setUserLoaded] = useState(() => user !== undefined);
    const [permissions, setPermissions] = useState<string[] | undefined>(undefined);
    const [permissionsLoaded, setPermissionsLoaded] = useState(false);
    const [permissionsVersion, setPermissionsVersion] = useState(0);
    // Keycloak subject (JWT sub) do /identity/me trả về — đúng giá trị backend lưu vào createdBy/updatedBy.
    // Trình duyệt không còn giữ token nên không tự đọc được sub.
    const keycloakSubject = authenticated ? user?.keycloakSubject : undefined;
    const roles = user?.roles;

    useEffect(() => onSessionChange((state) => {
        setAuthenticated(state.authenticated);

        if (!state.authenticated) {
            setUser(undefined);
            setUserLoaded(false);
            setPermissions(undefined);
            setPermissionsLoaded(false);
            clearUserCache();
        }
    }), []);

    useEffect(() => {
        if (!authenticated) {
            clearUserCache();
            return undefined;
        }

        let active = true;

        loadCurrentUser()
            .then((currentUser) => {
                if (active) {
                    setUser(currentUser);
                    setUserLoaded(true);
                }
            })
            .catch((error) => {
                console.error("Không tải được thông tin người dùng", error);

                if (active) {
                    setUser(undefined);
                    setUserLoaded(true);
                }
            });

        return () => {
            active = false;
        };
        // permissionsVersion: đổi quyền xong cũng tải lại user (roles) sau khi phiên đã refresh.
    }, [authenticated, permissionsVersion]);

    useEffect(() => {
        if (!authenticated) {
            return undefined;
        }

        let active = true;

        permissionApi
            .myPermissions()
            .then((response) => {
                if (active) {
                    setPermissions(response.permissions ?? []);
                    setPermissionsLoaded(true);
                }
            })
            .catch((error) => {
                console.warn("Không tải được danh sách quyền", error);
                if (active) {
                    setPermissionsLoaded(true);
                }
            });

        return () => {
            active = false;
        };
    }, [authenticated, permissionsVersion]);

    const value = useMemo<AuthContextValue>(
        () => ({
            initialized,
            authenticated,
            user,
            userId: user?.id ?? user?.keycloakSubject,
            keycloakSubject,
            username:
                user?.usernameSnapshot ??
                user?.username,
            email: user?.emailSnapshot ?? user?.email,
            fullName: getUserDisplayName(user),
            displayName: getUserDisplayName(user),
            avatarUrl: user?.avatarUrl,
            shiftName: getUserShiftName(user),
            roles,
            userLoaded: authenticated && userLoaded,
            roleLabel: getUserRoleLabel(user),
            permissions: authenticated ? permissions : undefined,
            permissionsLoaded: authenticated && permissionsLoaded,

            // Người dùng tự bấm: luôn chuyển trang (không áp chặn vòng lặp).
            login: () => {
                redirectToLogin(undefined, true);
            },

            // Trang đăng nhập Keycloak có link đăng ký nếu realm bật đăng ký.
            register: () => {
                redirectToLogin(undefined, true);
            },

            async logout() {
                // logout chuyển trang ngay: tự xoá cache user và trạng thái phiên offline.
                clearUserCache();
                forgetLastSession();
                await logoutSession();
            },

            hasRealmRole: (role: string) => {
                const target = normalizeRole(role);
                return authenticated && (roles ?? []).some((item) => normalizeRole(item) === target);
            },

            // Client role của client API (hvtra-pos) chính là permission do /identity/me/permissions trả về.
            hasResourceRole: (role: string) => {
                return authenticated && Array.isArray(permissions) && permissions.includes(role);
            },

            hasPermission: (permission: string) => {
                return authenticated && Array.isArray(permissions) && permissions.includes(permission);
            },

            async refreshPermissions() {
                // Token trong phiên vẫn mang client role cũ: ép Identity lấy token mới rồi tải lại quyền.
                try {
                    await refreshSession();
                } catch (error) {
                    console.warn("Không làm mới được phiên sau khi đổi quyền", error);
                }
                clearUserCache();
                setPermissionsVersion((version) => version + 1);
            },
        }),
        [initialized, authenticated, roles, user, userLoaded, keycloakSubject, permissions, permissionsLoaded]
    );

    return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}
