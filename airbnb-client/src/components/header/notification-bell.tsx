"use client";

import Link from "next/link";
import { Bell, CheckCheck, ChevronRight, RefreshCw } from "lucide-react";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useSelector } from "react-redux";

import {
  notificationAPI,
  type NotificationItem,
} from "@/api/endpoints/notification";
import { selectIsAuthenticated } from "@/features/auth/authSelectors";
import { parseJwt } from "@/lib/jwt";
import { NOTIFICATION_CACHE_KEY_PREFIX } from "@/lib/auth-storage";
import { cn } from "@/lib/utils";
import type { RootState } from "@/store";
import { ScrollArea } from "../ui/scroll-area";
import { backendMessage } from "@/lib/backend-messages";

type CachedBellState = {
  items: NotificationItem[];
  unreadCount: number;
};

const SAFE_NOTIFICATION_PATH_PREFIXES = [
  "/admin",
  "/host",
  "/rooms",
  "/trips",
  "/users/profile",
  "/wishlists",
];

function formatRelativeTime(value?: string) {
  if (!value) return "";
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return "";

  const diffMinutes = Math.max(
    0,
    Math.floor((Date.now() - date.getTime()) / 60000),
  );
  if (diffMinutes < 1) return "vừa xong";
  if (diffMinutes < 60) return `${diffMinutes} phút trước`;
  const diffHours = Math.floor(diffMinutes / 60);
  if (diffHours < 24) return `${diffHours} giờ trước`;
  return `${Math.floor(diffHours / 24)} ngày trước`;
}

function normalizeStringValue(value: unknown) {
  if (value == null) return "";
  if (typeof value === "string") return value.trim();
  if (typeof value === "number" || typeof value === "boolean")
    return String(value);
  if (typeof value === "object") {
    const record = value as Record<string, unknown>;
    const direct = record._id ?? record.id ?? record.value;
    if (typeof direct === "string") return direct.trim();
    if (typeof direct === "number" || typeof direct === "boolean")
      return String(direct);
  }
  return String(value).trim();
}

function parseNotificationTimestamp(value: unknown): number {
  if (value == null) return 0;
  if (value instanceof Date) {
    const time = value.getTime();
    return Number.isNaN(time) ? 0 : time;
  }
  if (typeof value === "number") {
    return Number.isFinite(value) ? value : 0;
  }
  if (typeof value === "string") {
    const trimmed = value.trim();
    if (!trimmed) return 0;

    if (/^\d+$/.test(trimmed)) {
      const numeric = Number(trimmed);
      if (!Number.isFinite(numeric)) return 0;
      return numeric < 1e12 ? numeric * 1000 : numeric;
    }

    const parsed = Date.parse(trimmed);
    if (!Number.isNaN(parsed)) return parsed;
    return 0;
  }
  if (typeof value === "object") {
    const record = value as Record<string, unknown>;
    return (
      parseNotificationTimestamp(record.$date) ||
      parseNotificationTimestamp(record.value) ||
      parseNotificationTimestamp(record.timestamp)
    );
  }
  return 0;
}

function isMongoObjectId(value?: string | null) {
  return typeof value === "string" && /^[a-f\d]{24}$/i.test(value.trim());
}

function getObjectIdTimestamp(value?: string | null) {
  if (!isMongoObjectId(value)) return 0;

  try {
    return new Date(parseInt(String(value).slice(0, 8), 16) * 1000).getTime();
  } catch {
    return 0;
  }
}

function getNotificationTimestamp(notification: NotificationItem) {
  const candidates = [
    notification.createdAt,
    normalizeStringValue(notification.meta?.createdAt),
    normalizeStringValue(notification.meta?.savedAt),
    normalizeStringValue(notification.meta?.updatedAt),
    normalizeStringValue(notification.meta?.timestamp),
  ];

  for (const candidate of candidates) {
    const time = parseNotificationTimestamp(candidate);
    if (time) return time;
  }

  const objectIdTime = getObjectIdTimestamp(notification.id);
  if (objectIdTime) return objectIdTime;

  return 0;
}

function resolveNotificationHref(notification: NotificationItem) {
  const meta = notification.meta ?? {};
  const explicitHref = normalizeStringValue(meta.href) || null;

  if (explicitHref) {
    try {
      if (
        !explicitHref.startsWith("/") ||
        explicitHref.startsWith("//") ||
        explicitHref.includes("\\")
      ) {
        return null;
      }
      const base = "https://notification.local";
      const parsed = new URL(explicitHref, base);
      const allowed = SAFE_NOTIFICATION_PATH_PREFIXES.some(
        (prefix) =>
          parsed.pathname === prefix ||
          parsed.pathname.startsWith(`${prefix}/`),
      );
      if (parsed.origin !== base || !allowed) return null;
      return `${parsed.pathname}${parsed.search}${parsed.hash}`;
    } catch {
      return null;
    }
  }

  if (
    notification.type === "LISTING_SUSPENDED" ||
    notification.type === "LISTING_UNSUSPENDED"
  ) {
    return "/host/listings";
  }

  return null;
}

function buildPreviewTitle(notification: NotificationItem) {
  const title = notification.title?.trim() ?? "";
  return backendMessage(title) || "Thông báo";
}

const waitForReconnect = (delayMs: number, signal: AbortSignal) =>
  new Promise<void>((resolve) => {
    const timeoutId = window.setTimeout(resolve, delayMs);
    signal.addEventListener(
      "abort",
      () => {
        window.clearTimeout(timeoutId);
        resolve();
      },
      { once: true },
    );
  });

const isTabActive = () =>
  document.visibilityState === "visible" && document.hasFocus();

/** Resolves once the user is on this tab: shown again, focused, or active already. */
const waitForTabActivation = (signal: AbortSignal) =>
  new Promise<void>((resolve) => {
    if (signal.aborted || isTabActive()) {
      resolve();
      return;
    }
    const finish = () => {
      window.removeEventListener("focus", finish);
      document.removeEventListener("visibilitychange", handleVisibility);
      signal.removeEventListener("abort", finish);
      resolve();
    };
    const handleVisibility = () => {
      if (document.visibilityState === "visible") finish();
    };
    window.addEventListener("focus", finish);
    document.addEventListener("visibilitychange", handleVisibility);
    signal.addEventListener("abort", finish);
  });

export default function NotificationBell() {
  const isAuthenticated = useSelector(selectIsAuthenticated);
  const token = useSelector((state: RootState) => state.auth.token);
  const panelRef = useRef<HTMLDivElement>(null);

  const [open, setOpen] = useState(false);
  const [items, setItems] = useState<NotificationItem[]>([]);
  const [unreadCount, setUnreadCount] = useState(0);
  const [loading, setLoading] = useState(false);
  const [pageSize, setPageSize] = useState(20);
  const [hasMore, setHasMore] = useState(false);
  const loadedCacheKeyRef = useRef<string | null>(null);
  const notificationCacheKey = useMemo(() => {
    const subject = token ? parseJwt(token)?.sub : null;
    return subject ? `${NOTIFICATION_CACHE_KEY_PREFIX}:${subject}` : null;
  }, [token]);

  const sortedItems = useMemo(
    () =>
      [...items].sort((left, right) => {
        const leftTime = getNotificationTimestamp(left);
        const rightTime = getNotificationTimestamp(right);

        if (rightTime !== leftTime) return rightTime - leftTime;

        const leftIdTime = getObjectIdTimestamp(left.id);
        const rightIdTime = getObjectIdTimestamp(right.id);
        return rightIdTime - leftIdTime;
      }),
    [items],
  );

  const sortedVisibleItems = useMemo(
    () => sortedItems.slice(0, pageSize),
    [pageSize, sortedItems],
  );

  const readCache = useCallback((): CachedBellState | null => {
    if (typeof window === "undefined" || !notificationCacheKey) return null;
    // S3: sessionStorage only. The cache holds booking/refund/complaint texts and must not
    // survive the browser session; localStorage entries from older builds are purged on logout.
    const sources = [window.sessionStorage];
    for (const source of sources) {
      try {
        const raw = source.getItem(notificationCacheKey);
        if (!raw) continue;
        const parsed = JSON.parse(raw) as Partial<CachedBellState>;
        if (Array.isArray(parsed.items)) {
          const items = parsed.items.filter((item) => item.type !== "MESSAGE");
          return {
            items,
            unreadCount:
              typeof parsed.unreadCount === "number"
                ? parsed.unreadCount
                : items.filter((item) => !item.read).length,
          };
        }
      } catch {
        // ignore parse issues
      }
    }
    return null;
  }, [notificationCacheKey]);

  const writeCache = useCallback(
    (nextItems: NotificationItem[], nextUnreadCount: number) => {
      if (typeof window === "undefined" || !notificationCacheKey) return;
      const payload = JSON.stringify({
        items: nextItems,
        unreadCount: nextUnreadCount,
        savedAt: Date.now(),
      });
      try {
        window.sessionStorage.setItem(notificationCacheKey, payload);
      } catch {
        // ignore storage failures
      }
    },
    [notificationCacheKey],
  );

  // Latest values for callbacks that must not re-run effects: the SSE stream used to be closed
  // and reopened on every token refresh (minutes) and every "Load more".
  const pageSizeRef = useRef(pageSize);
  pageSizeRef.current = pageSize;
  const itemsRef = useRef(items);
  itemsRef.current = items;
  const unreadRef = useRef(unreadCount);
  unreadRef.current = unreadCount;
  // The signed-in identity (JWT sub), stable across token refreshes. The API client and the
  // stream read the current token themselves.
  const sessionKey = isAuthenticated ? notificationCacheKey : null;

  const refreshNotifications = useCallback(
    async (limit: number, signal?: AbortSignal) => {
      if (!sessionKey || signal?.aborted) return;

      setLoading(true);
      const knownIds = new Set(itemsRef.current.map((item) => item.id));
      try {
        // Ask for one extra item: the list endpoint returns at most `limit`, so this is the only
        // way to know whether "Load more" has anything to load.
        const listResponse = await notificationAPI.getMyNotifications(
          false,
          limit + 1,
        );

        if (signal?.aborted) return;

        const fetched = listResponse.data.items ?? [];
        // Pushed by the stream while this request was running and missing from its answer: the
        // answer is older than those items, so it must not remove them.
        const fetchedIds = new Set(fetched.map((item) => item.id));
        const pushedMeanwhile = itemsRef.current.filter(
          (item) => !knownIds.has(item.id) && !fetchedIds.has(item.id),
        );
        const rawItems = [...pushedMeanwhile, ...fetched.slice(0, limit)];
        const nextUnread =
          (listResponse.data.totalUnread ?? 0) +
          pushedMeanwhile.filter((item) => !item.read).length;

        itemsRef.current = rawItems;
        unreadRef.current = nextUnread;
        setItems(rawItems);
        setHasMore(fetched.length > limit);
        setUnreadCount(nextUnread);
        writeCache(rawItems, nextUnread);
      } catch {
        // keep current state
      } finally {
        if (!signal?.aborted) {
          setLoading(false);
        }
      }
    },
    [sessionKey, writeCache],
  );

  useEffect(() => {
    if (!sessionKey) {
      loadedCacheKeyRef.current = null;
      itemsRef.current = [];
      unreadRef.current = 0;
      setOpen(false);
      setItems([]);
      setUnreadCount(0);
      setHasMore(false);
      setPageSize(20);
      return;
    }

    if (loadedCacheKeyRef.current !== sessionKey) {
      const cached = readCache();
      loadedCacheKeyRef.current = sessionKey;
      if (cached) {
        // Keep the ref in step now: the refresh below must see these as already known items.
        itemsRef.current = cached.items;
        unreadRef.current = cached.unreadCount;
        setItems(cached.items);
        setUnreadCount(cached.unreadCount);
      }
    }

    void refreshNotifications(pageSize);
  }, [sessionKey, pageSize, readCache, refreshNotifications]);

  useEffect(() => {
    if (!sessionKey) return;

    const controller = new AbortController();

    const connect = async () => {
      let reconnectDelayMs = 1000;

      while (!controller.signal.aborted) {
        let connected = false;
        let evicted = false;
        try {
          await notificationAPI.stream({
            signal: controller.signal,
            onConnected: () => {
              connected = true;
              // Load the list only now that the server pushes to this stream. Loading it before
              // reconnecting missed everything created in between.
              void refreshNotifications(pageSizeRef.current, controller.signal);
            },
            onEvicted: () => {
              evicted = true;
            },
            onNotification: (notification) => {
              if (!notification.id || notification.type === "MESSAGE") return;

              // Compute next state outside the updaters: side effects inside a state updater
              // run twice in StrictMode (unread count +2, cache written twice).
              const currentItems = itemsRef.current;
              const alreadyPresent = currentItems.some(
                (item) => item.id === notification.id,
              );
              const nextItems = [
                notification,
                ...currentItems.filter((item) => item.id !== notification.id),
              ].slice(0, 100);
              const nextUnread =
                alreadyPresent || notification.read
                  ? unreadRef.current
                  : unreadRef.current + 1;

              itemsRef.current = nextItems;
              unreadRef.current = nextUnread;
              setItems(nextItems);
              setUnreadCount(nextUnread);
              writeCache(nextItems, nextUnread);
            },
          });
        } catch (error) {
          if (
            controller.signal.aborted ||
            (error instanceof DOMException && error.name === "AbortError")
          ) {
            return;
          }
        }

        if (controller.signal.aborted) return;
        if (evicted) {
          // Too many tabs. Reconnecting right away would push out another tab, which would push
          // out the next one, forever. Only the tab the user is on may take a slot again.
          await waitForTabActivation(controller.signal);
        } else if (connected) {
          reconnectDelayMs = 1000;
        } else {
          // The stream is unavailable: fall back to loading the list between attempts.
          await refreshNotifications(pageSizeRef.current, controller.signal);
        }
        await waitForReconnect(reconnectDelayMs, controller.signal);
        reconnectDelayMs = Math.min(reconnectDelayMs * 2, 30000);
      }
    };

    void connect();
    return () => controller.abort();
  }, [sessionKey, refreshNotifications, writeCache]);

  useEffect(() => {
    const handleOutsideClick = (event: MouseEvent) => {
      if (!panelRef.current?.contains(event.target as Node)) {
        setOpen(false);
      }
    };

    document.addEventListener("mousedown", handleOutsideClick);
    return () => document.removeEventListener("mousedown", handleOutsideClick);
  }, []);

  const handleMarkAllRead = async () => {
    if (unreadCount <= 0) return;
    const nextItems = itemsRef.current.map((item) => ({ ...item, read: true }));
    itemsRef.current = nextItems;
    unreadRef.current = 0;
    setUnreadCount(0);
    setItems(nextItems);
    writeCache(nextItems, 0);
    try {
      await notificationAPI.markAllRead();
    } catch {
      void refreshNotifications(pageSize);
    }
  };

  const handleNotificationClick = useCallback(
    async (notification: NotificationItem) => {
      if (!notification.read) {
        const nextUnread = Math.max(0, unreadRef.current - 1);
        const nextItems = itemsRef.current.map((item) =>
          item.id === notification.id ? { ...item, read: true } : item,
        );
        itemsRef.current = nextItems;
        unreadRef.current = nextUnread;
        setUnreadCount(nextUnread);
        setItems(nextItems);
        writeCache(nextItems, nextUnread);

        if (isMongoObjectId(notification.id)) {
          void notificationAPI.markRead(notification.id).catch(() => {
            void refreshNotifications(pageSize);
          });
        }
      }

      setOpen(false);
    },
    [pageSize, refreshNotifications, writeCache],
  );

  const handleDeleteNotification = useCallback(
    async (
      event: React.MouseEvent<HTMLButtonElement>,
      notification: NotificationItem,
    ) => {
      event.preventDefault();
      event.stopPropagation();

      const nextItems = itemsRef.current.filter(
        (item) => item.id !== notification.id,
      );
      const nextUnread = notification.read
        ? unreadRef.current
        : Math.max(0, unreadRef.current - 1);
      itemsRef.current = nextItems;
      unreadRef.current = nextUnread;
      setItems(nextItems);
      setUnreadCount(nextUnread);
      writeCache(nextItems, nextUnread);

      try {
        await notificationAPI.deleteNotification(notification.id);
      } catch {
        void refreshNotifications(pageSize);
      }
    },
    [pageSize, refreshNotifications, writeCache],
  );

  const renderNotificationItem = useCallback(
    (notification: NotificationItem) => {
      const containerClass = cn(
        "flex w-full gap-3 px-4 py-3 text-left transition hover:bg-zinc-50",
        notification.read
          ? "bg-white"
          : "border-l-4 border-l-rose-500 bg-rose-50/70",
      );

      const avatarNode = (
        <div className="mt-0.5 flex h-10 w-10 shrink-0 items-center justify-center overflow-hidden rounded-full bg-zinc-900 text-white">
          <Bell className="h-4 w-4" />
        </div>
      );

      const bodyNode = (
        <>
          {avatarNode}
          <div className="min-w-0 flex-1">
            <div className="flex items-start justify-between gap-3">
              <div className="flex min-w-0 items-start gap-2">
                {!notification.read ? (
                  <span className="mt-1.5 h-2.5 w-2.5 shrink-0 rounded-full bg-rose-500" />
                ) : null}
                <p
                  className={cn(
                    "truncate text-sm",
                    notification.read
                      ? "font-medium text-zinc-900"
                      : "font-semibold text-zinc-950",
                  )}
                >
                  {buildPreviewTitle(notification)}
                </p>
              </div>
              <span className="shrink-0 text-[11px] text-zinc-500">
                {formatRelativeTime(notification.createdAt)}
              </span>
            </div>
            <p
              className={cn(
                "mt-1 line-clamp-2 text-sm",
                notification.read
                  ? "text-zinc-600"
                  : "font-medium text-zinc-700",
              )}
            >
              {backendMessage(notification.message)}
            </p>
          </div>

          {notification.read ? (
            <ChevronRight className="mt-1 h-4 w-4 shrink-0 text-zinc-300" />
          ) : null}
        </>
      );

      const rowContent = resolveNotificationHref(notification) ? (
        <Link
          href={resolveNotificationHref(notification) as string}
          onClick={() => void handleNotificationClick(notification)}
          className={containerClass}
        >
          {bodyNode}
        </Link>
      ) : (
        <button
          type="button"
          onClick={() => void handleNotificationClick(notification)}
          className={containerClass}
        >
          {bodyNode}
        </button>
      );

      return (
        <div className="group relative flex items-stretch">
          <div className="min-w-0 flex-1">{rowContent}</div>
          <button
            type="button"
            onClick={(event) => void handleDeleteNotification(event, notification)}
            aria-label="Xóa thông báo"
            title="Xóa thông báo"
            className="flex shrink-0 items-center justify-center px-2.5 text-zinc-400 opacity-70 transition hover:bg-zinc-100 hover:text-rose-600 group-hover:opacity-100"
          >
            <span aria-hidden="true" className="text-sm font-semibold leading-none">
              ×
            </span>
          </button>
        </div>
      );
    },
    [handleDeleteNotification, handleNotificationClick],
  );

  const [mounted, setMounted] = useState(false);

  useEffect(() => {
    setMounted(true);
  }, []);

  const handleLoadMore = () => {
    setPageSize((current) => Math.min(current + 20, 100));
  };

  if (!mounted || !isAuthenticated) return null;

  return (
    <div ref={panelRef} className="relative">
      <button
        type="button"
        onClick={() => setOpen((current) => !current)}
        className={cn(
          "relative flex h-9 w-9 items-center justify-center rounded-full border border-zinc-200 bg-white text-zinc-700 transition hover:border-zinc-900 hover:text-zinc-900",
          open ? "border-zinc-900 text-zinc-900" : "",
        )}
        aria-label="Thông báo"
      >
        <Bell className="h-4 w-4" />
        {unreadCount > 0 ? (
          <span className="absolute -right-1 -top-1 min-w-5 rounded-full bg-rose-500 px-1.5 py-0.5 text-[10px] font-semibold leading-none text-white">
            {unreadCount > 99 ? "99+" : unreadCount}
          </span>
        ) : null}
      </button>

      {open ? (
        <div className="absolute right-0 top-full z-50 mt-3 w-[420px] max-w-[calc(100vw-2rem)] overflow-hidden rounded-[20px] border border-zinc-200 bg-white shadow-[0_18px_60px_rgba(15,23,42,0.16)]">
          <div className="border-b border-zinc-100 bg-zinc-50/80 px-4 py-3">
            <div className="flex items-start justify-between gap-3">
              <div>
                <p className="text-sm font-semibold text-zinc-900">
                  Thông báo
                </p>
                <p className="text-xs text-zinc-500">
                  {unreadCount > 0 ? `${unreadCount} thông báo chưa đọc` : "Bạn đã xem hết thông báo"}
                </p>
              </div>

              <div className="flex items-center gap-1.5">
                <button
                  type="button"
                  onClick={() => void refreshNotifications(pageSize)}
                  className="inline-flex h-8 w-8 items-center justify-center rounded-full text-zinc-500 transition hover:bg-zinc-100 hover:text-zinc-900"
                  aria-label="Làm mới thông báo"
                >
                  <RefreshCw
                    className={cn("h-4 w-4", loading ? "animate-spin" : "")}
                  />
                </button>
                <button
                  type="button"
                  onClick={() => void handleMarkAllRead()}
                  className={cn(
                    "inline-flex h-8 items-center gap-1.5 rounded-full px-3 text-xs font-semibold transition",
                    unreadCount > 0
                      ? "bg-rose-500 text-white hover:bg-rose-600"
                      : "bg-zinc-100 text-zinc-400",
                  )}
                  aria-label="Đánh dấu đã đọc tất cả thông báo"
                >
                  <CheckCheck className="h-3.5 w-3.5" />
                  Đánh dấu đã đọc tất cả
                </button>
                <button
                  type="button"
                  onClick={() => setOpen(false)}
                  className="inline-flex h-8 w-8 items-center justify-center rounded-full text-zinc-500 transition hover:bg-zinc-100 hover:text-zinc-900"
                  aria-label="Đóng thông báo"
                >
                  <ChevronRight className="h-4 w-4 rotate-90" />
                </button>
              </div>
            </div>
          </div>

          <ScrollArea className="h-[min(520px,calc(100vh-120px))]">
            <div className="divide-y divide-zinc-100 pr-1">
              {sortedVisibleItems.length > 0 ? (
                sortedVisibleItems.map((notification) => (
                  <div key={notification.id}>
                    {renderNotificationItem(notification)}
                  </div>
                ))
              ) : (
                <div className="px-4 py-10 text-center text-sm text-zinc-500">
                  Chưa có thông báo nào.
                </div>
              )}
            </div>

            {hasMore && pageSize < 100 ? (
              <div className="border-t border-zinc-100 px-4 py-3">
                <button
                  type="button"
                  onClick={handleLoadMore}
                  className="w-full rounded-full border border-zinc-200 px-3 py-2 text-xs font-semibold text-zinc-700 transition hover:border-zinc-900 hover:text-zinc-900"
                >
                  Xem thêm
                </button>
              </div>
            ) : null}
          </ScrollArea>
        </div>
      ) : null}
    </div>
  );
}
