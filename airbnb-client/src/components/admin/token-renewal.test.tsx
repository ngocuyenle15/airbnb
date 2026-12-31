import { configureStore } from "@reduxjs/toolkit";
import { act, type ReactNode } from "react";
import { createRoot } from "react-dom/client";
import { Provider } from "react-redux";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const refreshOnce = vi.hoisted(() => vi.fn());
const api = vi.hoisted(() => ({
  get: vi.fn(),
  post: vi.fn(),
}));
vi.mock("@/api/client", () => ({
  default: api,
  refreshAccessTokenOnce: refreshOnce,
}));
vi.mock("next/navigation", () => ({
  usePathname: () => "/host/reservations",
  useRouter: () => ({ push: vi.fn() }),
}));

import AdminRefundsPage from "@/app/(admin)/admin/refunds/page";
import { ComplaintsManagementModule } from "@/components/admin/modules/complaints-management";
import { TransactionsManagementModule } from "@/components/admin/modules/transactions-management";
import { HostRouteGuard } from "@/components/auth/host-route-guard";
import authReducer from "@/features/auth/authSlice";

(
  globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

function jwt(expiresInSeconds: number, roles: string[]) {
  const encode = (value: object) =>
    btoa(JSON.stringify(value)).replace(/=+$/, "");
  const now = Math.floor(Date.now() / 1000);
  return `${encode({ alg: "none" })}.${encode({
    sub: "user-1",
    iat: now,
    exp: now + expiresInSeconds,
    jti: String(expiresInSeconds),
    realm_access: { roles },
  })}.sig`;
}

function createStore(token: string) {
  const initial = authReducer(undefined, { type: "init" });
  return configureStore({
    reducer: { auth: authReducer },
    preloadedState: {
      auth: {
        ...initial,
        token,
        isAuthenticated: true,
        status: "ready" as const,
      },
    },
  });
}

const cleanups: Array<() => void> = [];
async function render(store: ReturnType<typeof createStore>, ui: ReactNode) {
  const container = document.createElement("div");
  document.body.append(container);
  const root = createRoot(container);
  await act(async () => root.render(<Provider store={store}>{ui}</Provider>));
  cleanups.push(() => {
    act(() => root.unmount());
    container.remove();
  });
  return container;
}

function buttonWith(container: HTMLElement, text: string) {
  const button = Array.from(container.querySelectorAll("button")).find((item) =>
    item.textContent?.includes(text),
  );
  if (!button) throw new Error(`No button "${text}"`);
  return button;
}

beforeEach(() => {
  api.get.mockReset();
  api.post.mockReset().mockResolvedValue({ data: { data: null } });
  refreshOnce.mockReset();
});
afterEach(() => {
  while (cleanups.length) cleanups.pop()?.();
  vi.useRealTimers();
});

describe("HostRouteGuard with an expired access token", () => {
  it("renews the token instead of asking the host to sign in", async () => {
    let finish!: (token: string) => void;
    refreshOnce.mockReturnValue(
      new Promise<string>((resolve) => {
        finish = resolve;
      }),
    );
    const page = await render(
      createStore(jwt(-60, ["HOST"])),
      <HostRouteGuard>Reservations</HostRouteGuard>,
    );
    expect(page.textContent).not.toContain("Cần đăng nhập");
    expect(page.querySelector("[aria-busy]")).not.toBeNull();

    await act(async () => finish(jwt(900, ["HOST"])));
    expect(page.textContent).toBe("Reservations");
  });

  it("asks to sign in once the refresh failed", async () => {
    refreshOnce.mockRejectedValue(new Error("401"));
    const page = await render(
      createStore(jwt(-60, ["HOST"])),
      <HostRouteGuard>Reservations</HostRouteGuard>,
    );
    expect(page.textContent).toContain("Cần đăng nhập tài khoản chủ nhà");
    expect(refreshOnce).toHaveBeenCalledTimes(1);
  });

  it("does not loop when the device clock makes new tokens look expired", async () => {
    let lifetime = -30;
    refreshOnce.mockImplementation(async () => jwt(lifetime--, ["HOST"]));
    await render(
      createStore(jwt(-60, ["HOST"])),
      <HostRouteGuard>Reservations</HostRouteGuard>,
    );
    expect(refreshOnce).toHaveBeenCalledTimes(1);
  });
});

describe("admin complaint form", () => {
  it("survives an access token renewal", async () => {
    api.get.mockResolvedValue({
      data: {
        data: {
          content: [
            {
              complaintId: "c1",
              bookingId: "booking-1",
              type: "UNCLEAN",
              status: "ESCALATED_TO_ADMIN",
              description: "Dirty kitchen",
              createdAt: "2026-01-01T00:00:00",
            },
          ],
          totalPages: 1,
          totalElements: 1,
        },
      },
    });
    const store = createStore(jwt(900, ["ADMIN"]));
    const page = await render(store, <ComplaintsManagementModule />);
    await act(async () => buttonWith(page, "Dirty kitchen").click());
    const note = page.querySelector("textarea") as HTMLTextAreaElement;
    await act(async () => {
      Object.getOwnPropertyDescriptor(
        HTMLTextAreaElement.prototype,
        "value",
      )?.set?.call(note, "Refund half");
      note.dispatchEvent(new Event("input", { bubbles: true }));
    });

    await act(async () => {
      store.dispatch({
        type: "auth/refresh/fulfilled",
        payload: { access_token: jwt(901, ["ADMIN"]) },
      });
    });

    expect(page.querySelector("textarea")?.value).toBe("Refund half");
    expect(api.get).toHaveBeenCalledTimes(1);
  });
});

describe("admin refunds page", () => {
  it("retries failed refunds and refunds that were never sent", async () => {
    api.get.mockImplementation(async (url: string) => ({
      data: {
        data: url.includes("refund-outbox")
          ? [
              {
                id: "outbox-1",
                bookingId: "aaaaaaaa-1",
                amount: 100,
                reason: "x",
                businessCause: "CANCELLATION_QUOTE",
                status: "FAILED",
                attempts: 10,
                lastError: "HTTP 422",
                createdAt: "2026-01-01T00:00:00",
              },
            ]
          : [
              {
                refundId: "refund-1",
                bookingId: "bbbbbbbb-1",
                guestId: "g",
                amount: 200,
                currency: "VND",
                status: "FAILED",
                businessCause: "COMPLAINT_DECISION",
                createdAt: "2026-01-01T00:00:00",
              },
            ],
      },
    }));
    const page = await render(
      createStore(jwt(900, ["ADMIN"])),
      <AdminRefundsPage />,
    );
    expect(page.textContent).toContain("HTTP 422");
    expect(buttonWith(page, "Đánh dấu hoàn tất")).toBeTruthy();

    await act(async () => buttonWith(page, "Gửi lại").click());
    await act(async () => buttonWith(page, "Thử lại VNPAY").click());
    expect(api.post.mock.calls.map(([url]) => url)).toEqual([
      expect.stringContaining("/bookings/admin/refund-outbox/outbox-1/retry"),
      expect.stringContaining("/payments/admin/refunds/refund-1/retry"),
    ]);
  });
});

describe("admin transactions", () => {
  it("pages and searches on the server and shows the full total", async () => {
    vi.useFakeTimers();
    api.get.mockImplementation(async (url: string) => {
      if (url.includes("/transactions/page")) {
        return {
          data: {
            data: {
              items: [
                {
                  id: "p1",
                  type: "PAYMENT",
                  status: "PAID",
                  amount: 1,
                  currency: "VND",
                },
              ],
              page: 0,
              size: 10,
              totalElements: 250,
              totalPages: 25,
              totalAmount: 1,
              statusCounts: { PAID: 250 },
            },
          },
        };
      }
      return { data: { data: null } };
    });
    const page = await render(
      createStore(jwt(900, ["ADMIN"])),
      <TransactionsManagementModule />,
    );
    expect(page.textContent).toContain("trên 250 bản ghi");
    expect(page.textContent).toContain("Trang 1 trên 25");

    await act(async () => buttonWith(page, "Tiếp").click());
    const input = page.querySelector("input") as HTMLInputElement;
    await act(async () => {
      Object.getOwnPropertyDescriptor(
        HTMLInputElement.prototype,
        "value",
      )?.set?.call(input, "booking-9");
      input.dispatchEvent(new Event("input", { bubbles: true }));
    });
    await act(async () => vi.advanceTimersByTimeAsync(300));

    const queries = api.get.mock.calls
      .filter(([url]) => url.includes("/transactions/page"))
      .map(([, config]) => config.params);
    expect(queries).toContainEqual({ type: "PAYMENT", page: 1, size: 10 });
    expect(queries.at(-1)).toEqual({
      type: "PAYMENT",
      search: "booking-9",
      page: 0,
      size: 10,
    });
  });
});
