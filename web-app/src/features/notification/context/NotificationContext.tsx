import {
    useCallback,
    useEffect,
    useMemo,
    useRef,
    useState,
    type ReactNode
} from "react";
import {
    EventStreamContentType,
    fetchEventSource
} from "@microsoft/fetch-event-source";

import { notificationApi } from "../services/notification.api";
import type { NotificationResponse } from "../types/notification.types";
import {
    NotificationContext,
    type NotificationContextValue
} from "./notification-context";

const apiBaseUrl =
    import.meta.env.VITE_API_BASE_URL ??
    "/api";

const RETRY_INTERVAL_MS = 1000;
const MAX_FAST_RETRIES = 5;
const RETRY_COOLDOWN_MS = 5 * 60 * 1000;

function mergeNewest(
    current: NotificationResponse[],
    incoming: NotificationResponse
) {
    const withoutDuplicate = current.filter(
        (item) => item.id !== incoming.id
    );

    return [incoming, ...withoutDuplicate]
        .sort((left, right) =>
            Date.parse(right.createdAt) - Date.parse(left.createdAt)
        )
        .slice(0, 30);
}

/** Luồng thông báo bị từ chối vì phiên đăng nhập: không thử lại. */
class StreamAuthError extends Error {
    readonly status: number;

    constructor(status: number) {
        super(`Luồng thông báo bị từ chối (${status})`);
        this.name = "StreamAuthError";
        this.status = status;
    }
}

async function fetchNotificationStream(
    input: RequestInfo | URL,
    init?: RequestInit
) {
    const headers = new Headers(init?.headers);

    headers.set("Accept", EventStreamContentType);
    headers.set("X-Client-Type", "POS_WEB");

    // Xác thực bằng cookie phiên (SID); gateway tự gắn access token.
    return fetch(input, {
        ...init,
        credentials: "include",
        headers
    });
}

export function NotificationProvider({
    children
}: {
    children: ReactNode;
}) {
    const [notifications, setNotifications] = useState<NotificationResponse[]>([]);
    const [unreadCount, setUnreadCount] = useState(0);
    const [connected, setConnected] = useState(false);
    const streamControllerRef = useRef<AbortController | null>(null);

    const refresh = useCallback(async () => {
        const [page, count] = await Promise.all([
            notificationApi.list({
                page: 0,
                size: 20
            }),
            notificationApi.unreadCount()
        ]);

        setNotifications(page.content ?? []);
        setUnreadCount(count.count ?? 0);
    }, []);

    const markRead = useCallback(async (id: string) => {
        const updated = await notificationApi.markRead(id);
        setNotifications((current) =>
            current.map((item) => item.id === id ? updated : item)
        );
        setUnreadCount((current) => Math.max(0, current - 1));
    }, []);

    const markAllRead = useCallback(async () => {
        await notificationApi.markAllRead();
        setNotifications((current) =>
            current.map((item) => ({
                ...item,
                status: "READ",
                readAt: item.readAt ?? new Date().toISOString()
            }))
        );
        setUnreadCount(0);
    }, []);

    useEffect(() => {
        const timeoutId = window.setTimeout(() => {
            void refresh().catch((error) => {
                console.error("Không tải được thông báo", error);
            });
        }, 0);

        return () => window.clearTimeout(timeoutId);
    }, [refresh]);

    useEffect(() => {
        const streamController = new AbortController();
        const url = `${apiBaseUrl}/notifications/stream`;
        let failedAttempts = 0;

        streamControllerRef.current = streamController;

        void fetchEventSource(url, {
            signal: streamController.signal,
            fetch: fetchNotificationStream,
            headers: {
                Accept: EventStreamContentType,
                "X-Client-Type": "POS_WEB"
            },
            onmessage(event) {
                if (event.event === "connected") {
                    setConnected(true);
                    return;
                }

                if (event.event !== "notification") {
                    return;
                }

                try {
                    const notification = JSON.parse(event.data) as NotificationResponse;
                    setNotifications((current) => mergeNewest(current, notification));
                    if (notification.status !== "READ") {
                        setUnreadCount((current) => current + 1);
                    }
                    window.dispatchEvent(new CustomEvent("hvt:notification", {
                        detail: notification
                    }));
                } catch (error) {
                    console.error("Không parse được notification SSE", error);
                }
            },
            async onopen(response) {
                const contentType = response.headers.get("content-type");

                if (response.status === 401 || response.status === 403) {
                    throw new StreamAuthError(response.status);
                }

                if (!response.ok || !contentType?.startsWith(EventStreamContentType)) {
                    throw new Error(`Luồng thông báo trả về ${response.status}`);
                }

                failedAttempts = 0;
            },
            onclose() {
                setConnected(false);
                // Ném lỗi để thư viện kết nối lại theo chính sách retry ở onerror.
                throw new Error("Luồng thông báo bị đóng");
            },
            onerror(error) {
                setConnected(false);

                if (error instanceof StreamAuthError) {
                    /*
                     * Phiên đã hết: thử lại chỉ lặp 401 mãi và chuông kẹt "Đang kết nối lại". Gọi API thường để
                     * api-client nhận SESSION_EXPIRED từ gateway và đưa người dùng đi đăng nhập lại; ném lỗi để
                     * thư viện dừng hẳn luồng này.
                     */
                    void refresh().catch(() => undefined);
                    throw error;
                }

                failedAttempts += 1;

                if (failedAttempts >= MAX_FAST_RETRIES) {
                    failedAttempts = 0;
                    console.warn(
                        `Không kết nối được luồng thông báo sau ${MAX_FAST_RETRIES} lần, thử lại sau 5 phút`,
                        error
                    );
                    return RETRY_COOLDOWN_MS;
                }

                return RETRY_INTERVAL_MS;
            }
        }).catch((error) => {
            if (!streamController.signal.aborted && !(error instanceof StreamAuthError)) {
                console.error("Không kết nối được luồng thông báo", error);
            }
        });

        return () => {
            streamController.abort();
            streamControllerRef.current = null;
            setConnected(false);
        };
    }, [refresh]);

    const value = useMemo<NotificationContextValue>(() => ({
        notifications,
        unreadCount,
        connected,
        refresh,
        markRead,
        markAllRead
    }), [
        connected,
        markAllRead,
        markRead,
        notifications,
        refresh,
        unreadCount
    ]);

    return (
        <NotificationContext.Provider value={value}>
            {children}
        </NotificationContext.Provider>
    );
}
