import { act } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  type NotificationItem,
  notificationAPI,
} from "@/api/endpoints/notification";
import { authStorage } from "@/lib/auth-storage";

vi.mock("react-redux", () => ({
  useSelector: (selector: (state: unknown) => unknown) =>
    selector({ auth: { token, isAuthenticated: true, status: "ready" } }),
}));

import NotificationBell from "./notification-bell";

(
  globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

const token = `x.${btoa(JSON.stringify({ sub: "u1", exp: 9999999999 }))}.y`;

type StreamOptions = Parameters<typeof notificationAPI.stream>[0];
type ListResponse = Awaited<
  ReturnType<typeof notificationAPI.getMyNotifications>
>;

const item = (id: string): NotificationItem => ({
  id,
  type: "BOOKING",
  title: `Title ${id}`,
  message: "",
  read: false,
  createdAt: "2026-12-30T00:00:00Z",
});
const list = (items: NotificationItem[]) =>
  ({ data: { items, totalUnread: items.length } }) as ListResponse;

let streams: Array<{ options: StreamOptions; end: () => void }>;
let getList: ReturnType<typeof vi.fn>;
let container: HTMLElement;
let unmount: () => void;

const flush = (ms = 0) =>
  act(async () => {
    await vi.advanceTimersByTimeAsync(ms);
  });

async function render() {
  container = document.createElement("div");
  document.body.append(container);
  const root = createRoot(container);
  act(() => root.render(<NotificationBell />));
  unmount = () => {
    act(() => root.unmount());
    container.remove();
  };
  await flush();
}

describe("NotificationBell stream", () => {
  beforeEach(() => {
    vi.useFakeTimers();
    sessionStorage.clear();
    streams = [];
    getList = vi.fn(async () => list([]));
    vi.spyOn(notificationAPI, "getMyNotifications").mockImplementation(
      getList as unknown as typeof notificationAPI.getMyNotifications,
    );
    vi.spyOn(notificationAPI, "stream").mockImplementation(
      (options) =>
        new Promise<void>((resolve) => {
          streams.push({ options, end: resolve });
        }),
    );
  });
  afterEach(() => {
    unmount();
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  // NOTI-05
  it("reloads the list once the new stream is connected, not before", async () => {
    await render();
    act(() => streams[0].options.onConnected?.());
    await flush();
    const before = getList.mock.calls.length;

    streams[0].end();
    await flush(1000);
    expect(streams).toHaveLength(2);
    expect(getList).toHaveBeenCalledTimes(before);

    getList.mockResolvedValue(list([item("missed")]));
    act(() => streams[1].options.onConnected?.());
    await flush();
    expect(getList).toHaveBeenCalledTimes(before + 1);
    expect(
      sessionStorage.getItem("airbnb:notifications:bell-cache:u1"),
    ).toMatch(/missed/);
  });

  it("keeps an item pushed while the list request was running", async () => {
    await render();
    let answer!: (value: ListResponse) => void;
    getList.mockReturnValue(
      new Promise<ListResponse>((resolve) => {
        answer = resolve;
      }),
    );
    act(() => streams[0].options.onConnected?.());
    act(() => streams[0].options.onNotification(item("pushed")));
    answer(list([item("older")]));
    await flush();

    const cache = JSON.parse(
      sessionStorage.getItem("airbnb:notifications:bell-cache:u1") ?? "{}",
    );
    expect(cache.items.map((entry: NotificationItem) => entry.id)).toEqual([
      "pushed",
      "older",
    ]);
    expect(cache.unreadCount).toBe(2);
  });

  // NOTI-03
  it("stays disconnected after an eviction until the tab is focused", async () => {
    vi.spyOn(document, "hasFocus").mockReturnValue(false);
    await render();
    act(() => streams[0].options.onConnected?.());
    act(() => streams[0].options.onEvicted?.());
    streams[0].end();
    await flush(10 * 60 * 1000);
    expect(streams).toHaveLength(1);

    window.dispatchEvent(new Event("focus"));
    await flush(1000);
    expect(streams).toHaveLength(2);
  });

  it("still reloads the list between attempts when the stream is unavailable", async () => {
    vi.mocked(notificationAPI.stream).mockRejectedValue(new Error("down"));
    await render();
    const before = getList.mock.calls.length;
    await flush(1000);
    expect(getList.mock.calls.length).toBeGreaterThan(before);
  });
});

describe("notificationAPI.stream", () => {
  it("reports connected and evicted events, with or without data", async () => {
    authStorage.setAccessToken(token);
    vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response("event:connected\ndata:{}\n\nevent:evicted\n\n", {
        headers: { "content-type": "text/event-stream" },
      }),
    );
    const onConnected = vi.fn();
    const onEvicted = vi.fn();
    await notificationAPI.stream({
      onNotification: vi.fn(),
      onConnected,
      onEvicted,
    });
    expect(onConnected).toHaveBeenCalledTimes(1);
    expect(onEvicted).toHaveBeenCalledTimes(1);
    vi.restoreAllMocks();
  });
});
