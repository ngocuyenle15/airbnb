import type { AxiosError, AxiosInstance, AxiosResponse } from "axios";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

// WEB-08: a transient /refresh failure used to log the user out.
async function setup(refreshStatuses: Array<number | "network">) {
  vi.resetModules();
  const { default: axios, AxiosError: ErrorClass } = await import("axios");
  const { authStorage } = await import("@/lib/auth-storage");
  const { AUTH_SESSION_EXPIRED_EVENT } = await import("@/lib/auth-session");
  const client = await import("./client");

  let refreshCalls = 0;
  vi.spyOn(axios, "post").mockImplementation(async () => {
    const status =
      refreshStatuses[Math.min(refreshCalls, refreshStatuses.length - 1)];
    refreshCalls += 1;
    if (status === 200) return { data: { data: { access_token: "new" } } };
    if (status === 204) return { data: "" };
    throw new ErrorClass(
      "refresh failed",
      status === "network" ? "ERR_NETWORK" : undefined,
      undefined,
      undefined,
      status === "network" ? undefined : ({ status } as AxiosResponse),
    );
  });

  const api: AxiosInstance = client.default;
  api.defaults.adapter = async (config) => {
    const response = {
      status: config.headers.Authorization === "Bearer new" ? 200 : 401,
      statusText: "",
      headers: {},
      config,
      data: {},
    };
    if (response.status === 200) return response;
    throw new ErrorClass("401", undefined, config, undefined, response);
  };

  const expired = vi.fn();
  window.addEventListener(AUTH_SESSION_EXPIRED_EVENT, expired);
  cleanups.push(() =>
    window.removeEventListener(AUTH_SESSION_EXPIRED_EVENT, expired),
  );
  authStorage.setAccessToken("old");
  return {
    api,
    authStorage,
    client,
    expired,
    refreshCalls: () => refreshCalls,
  };
}

const cleanups: Array<() => void> = [];

describe("401 interceptor and /refresh failures", () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });
  afterEach(() => {
    while (cleanups.length) cleanups.pop()?.();
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  it.each([503, 429, "network"] as const)(
    "retries %s and then keeps the session",
    async (failure) => {
      const ctx = await setup([failure]);
      const request = ctx.api.get("/x").catch((error: AxiosError) => error);
      await vi.runAllTimersAsync();

      expect(((await request) as AxiosError).response?.status).toBe(401);
      expect(ctx.refreshCalls()).toBe(3);
      expect(ctx.expired).not.toHaveBeenCalled();
      expect(ctx.authStorage.getAccessToken()).toBe("old");
    },
  );

  it("shares one retried refresh between concurrent requests", async () => {
    const ctx = await setup([503, 200]);
    const requests = Promise.all([ctx.api.get("/a"), ctx.api.get("/b")]);
    await vi.runAllTimersAsync();

    expect((await requests).map((response) => response.status)).toEqual([
      200, 200,
    ]);
    expect(ctx.refreshCalls()).toBe(2);
    expect(ctx.expired).not.toHaveBeenCalled();
  });

  it.each([400, 401, 403, 204])(
    "ends the session at once when /refresh answers %s",
    async (status) => {
      const ctx = await setup([status]);
      const request = ctx.api.get("/x").catch((error) => error);
      await vi.runAllTimersAsync();
      await request;

      expect(ctx.refreshCalls()).toBe(1);
      expect(ctx.expired).toHaveBeenCalledTimes(1);
    },
  );

  it("does not retry the refresh after a logout", async () => {
    const ctx = await setup([503, 200]);
    const refresh = ctx.client
      .refreshAccessTokenOnce()
      .catch((error: unknown) => error);
    await vi.advanceTimersByTimeAsync(100);
    ctx.authStorage.clearAuth();
    await vi.runAllTimersAsync();

    expect(await refresh).toBeInstanceOf(ctx.client.AuthRefreshCancelledError);
    expect(ctx.refreshCalls()).toBe(1);
    expect(ctx.authStorage.getAccessToken()).toBeNull();
  });
});
