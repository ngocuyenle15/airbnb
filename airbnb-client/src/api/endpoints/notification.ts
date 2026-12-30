import type { AxiosResponse } from "axios";
import { authStorage } from "@/lib/auth-storage";
import apiClient, { refreshAccessTokenOnce } from "../client";

const prefix = process.env.NEXT_PUBLIC_PREFIX as string;

export interface NotificationItem {
  id: string;
  type: string;
  title: string;
  message: string;
  meta?: Record<string, unknown>;
  read: boolean;
  createdAt?: string;
}

type NotificationListResponse = {
  items?: NotificationItem[];
  totalUnread?: number;
};

type UnreadCountResponse = {
  count?: number;
};

type NotificationStreamOptions = {
  signal?: AbortSignal;
  onNotification: (notification: NotificationItem) => void;
  /** The server registered this stream: every later notification is pushed to it. */
  onConnected?: () => void;
  /** The server is dropping this stream because the user has too many open tabs. */
  onEvicted?: () => void;
};

type SseFrame = {
  event: string;
  data: string;
};

const getStreamUrl = () => {
  const baseUrl = (process.env.NEXT_PUBLIC_API_BASE_URL ?? "").replace(
    /\/+$/,
    "",
  );
  const normalizedPrefix = prefix?.startsWith("/")
    ? prefix
    : `/${prefix ?? ""}`;
  return `${baseUrl}${normalizedPrefix}/notifications/me/stream`;
};

const parseSseFrame = (frame: string): SseFrame | null => {
  let event = "message";
  const dataLines: string[] = [];

  frame.split("\n").forEach((line) => {
    if (line.startsWith("event:")) {
      event = line.slice("event:".length).trim() || "message";
    } else if (line.startsWith("data:")) {
      dataLines.push(line.slice("data:".length).trimStart());
    }
  });

  // "evicted" and "connected" are signals; they count even without a data line.
  return dataLines.length > 0 || event !== "message"
    ? { event, data: dataLines.join("\n") }
    : null;
};

const consumeNotificationStream = async (
  body: ReadableStream<Uint8Array>,
  options: NotificationStreamOptions,
) => {
  const reader = body.getReader();
  const decoder = new TextDecoder();
  let buffer = "";

  const handleFrame = (rawFrame: string) => {
    const frame = parseSseFrame(rawFrame);
    if (!frame) return;
    if (frame.event === "connected") {
      options.onConnected?.();
      return;
    }
    if (frame.event === "evicted") {
      options.onEvicted?.();
      return;
    }
    if (frame.event !== "notification") return;

    try {
      options.onNotification(JSON.parse(frame.data) as NotificationItem);
    } catch {
      // A malformed event must not terminate the long-lived stream.
    }
  };

  try {
    while (true) {
      if (options.signal?.aborted) {
        throw new DOMException(
          "The notification stream was aborted.",
          "AbortError",
        );
      }

      const { value, done } = await reader.read();
      if (done) break;

      buffer = `${buffer}${decoder.decode(value, { stream: true })}`.replace(
        /\r\n/g,
        "\n",
      );
      let frameEnd = buffer.indexOf("\n\n");
      while (frameEnd !== -1) {
        handleFrame(buffer.slice(0, frameEnd));
        buffer = buffer.slice(frameEnd + 2);
        frameEnd = buffer.indexOf("\n\n");
      }
    }

    const remaining = `${buffer}${decoder.decode()}`
      .replace(/\r\n/g, "\n")
      .trim();
    if (remaining) handleFrame(remaining);
  } finally {
    await reader.cancel().catch(() => {});
    reader.releaseLock();
  }
};

const requestNotificationStream = (token: string, signal?: AbortSignal) =>
  fetch(getStreamUrl(), {
    method: "GET",
    headers: {
      Accept: "text/event-stream",
      Authorization: `Bearer ${token}`,
    },
    credentials: "include",
    cache: "no-store",
    signal,
  });

export const notificationAPI = {
  getMyNotifications: (
    unreadOnly = false,
    limit = 20,
  ): Promise<AxiosResponse<NotificationListResponse>> => {
    return apiClient.get<NotificationListResponse>(
      `${prefix}/notifications/me`,
      {
        params: { unreadOnly, limit },
      },
    );
  },

  getUnreadCount: (): Promise<AxiosResponse<UnreadCountResponse>> => {
    return apiClient.get<UnreadCountResponse>(
      `${prefix}/notifications/me/unread-count`,
    );
  },

  markAllRead: (): Promise<AxiosResponse<{ ok: boolean }>> => {
    return apiClient.patch<{ ok: boolean }>(
      `${prefix}/notifications/me/read-all`,
    );
  },

  markRead: (id: string): Promise<AxiosResponse<{ ok: boolean }>> => {
    return apiClient.patch<{ ok: boolean }>(
      `${prefix}/notifications/${encodeURIComponent(id)}/read`,
    );
  },

  deleteNotification: (id: string): Promise<AxiosResponse<{ ok: boolean }>> => {
    return apiClient.delete<{ ok: boolean }>(
      `${prefix}/notifications/${encodeURIComponent(id)}`,
    );
  },

  stream: async (options: NotificationStreamOptions): Promise<void> => {
    let token = authStorage.getAccessToken();
    if (!token) throw new Error("Notification stream requires authentication.");

    let response = await requestNotificationStream(token, options.signal);

    if (response.status === 401) {
      if (options.signal?.aborted) {
        throw new DOMException(
          "The notification stream was aborted.",
          "AbortError",
        );
      }
      // Reuse the single-flight refresh pipeline, then reconnect with the rotated token.
      token = await refreshAccessTokenOnce();
      if (options.signal?.aborted) {
        throw new DOMException(
          "The notification stream was aborted.",
          "AbortError",
        );
      }
      if (!token)
        throw new Error("Notification stream authentication expired.");
      response = await requestNotificationStream(token, options.signal);
    }

    const contentType = response.headers.get("content-type") ?? "";
    if (
      !response.ok ||
      !response.body ||
      !contentType.includes("text/event-stream")
    ) {
      throw new Error(`Notification stream unavailable (${response.status}).`);
    }

    await consumeNotificationStream(response.body, options);
  },
};
