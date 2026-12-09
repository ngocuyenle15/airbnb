import { beforeEach, describe, expect, it, vi } from "vitest";

const mocks = vi.hoisted(() => ({
  getMe: vi.fn(),
  axiosPost: vi.fn(),
}));

vi.mock("@/api/endpoints/auth", () => ({
  default: { getMe: mocks.getMe, logout: vi.fn(() => Promise.resolve()) },
}));

vi.mock("axios", async (importOriginal) => {
  const actual = await importOriginal<typeof import("axios")>();
  return {
    ...actual,
    default: { ...actual.default, post: mocks.axiosPost },
  };
});

function fakeJwt(sub: string) {
  const encode = (value: object) =>
    btoa(JSON.stringify(value))
      .replace(/=+$/, "")
      .replace(/\+/g, "-")
      .replace(/\//g, "_");
  const exp = Math.floor(Date.now() / 1000) + 3600;
  return `${encode({ alg: "none" })}.${encode({ sub, exp })}.sig`;
}

function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((res) => {
    resolve = res;
  });
  return { promise, resolve };
}

async function freshModules() {
  vi.resetModules();
  const storeModule = await import("@/store");
  const slice = await import("./authSlice");
  const { authStorage } = await import("@/lib/auth-storage");
  const client = await import("@/api/client");
  return { store: storeModule.store, slice, authStorage, client };
}

describe("auth session", () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
    mocks.getMe.mockReset();
    mocks.axiosPost.mockReset();
  });

  // S1: a /me response that lands after logout must not be written back.
  it("drops a /me response that arrives after logout", async () => {
    const { store, slice, authStorage } = await freshModules();
    const token = fakeJwt("user-a");
    authStorage.setAccessToken(token);

    const me = deferred<unknown>();
    mocks.getMe.mockReturnValue(me.promise);
    const pending = store.dispatch(slice.fetchMeThunk(token));

    store.dispatch(slice.logout());
    me.resolve({ data: { data: { userId: "a", email: "a@example.com" } } });
    const result = await pending;

    expect(result.type).toBe(slice.fetchMeThunk.rejected.type);
    expect(result.payload).toBe(slice.STALE_PROFILE_RESPONSE);
    expect(store.getState().auth.user).toBeNull();
    expect(localStorage.getItem("auth_user")).toBeNull();
  });

  it("drops a /me response for a user who is no longer signed in", async () => {
    const { store, slice, authStorage } = await freshModules();
    const tokenA = fakeJwt("user-a");
    authStorage.setAccessToken(tokenA);
    const me = deferred<unknown>();
    mocks.getMe.mockReturnValue(me.promise);
    const pending = store.dispatch(slice.fetchMeThunk(tokenA));

    authStorage.setAccessToken(fakeJwt("user-b"));
    me.resolve({ data: { data: { userId: "a", email: "a@example.com" } } });

    expect((await pending).payload).toBe(slice.STALE_PROFILE_RESPONSE);
    expect(localStorage.getItem("auth_user")).toBeNull();
  });

  it("stores the profile when the session is unchanged", async () => {
    const { store, slice, authStorage } = await freshModules();
    const token = fakeJwt("user-a");
    authStorage.setAccessToken(token);
    mocks.getMe.mockResolvedValue({
      data: { data: { userId: "a", email: "a@example.com" } },
    });

    await store.dispatch(slice.fetchMeThunk(token));

    expect(store.getState().auth.user?.email).toBe("a@example.com");
  });

  // S5: session restore and the 401 interceptor share one /refresh call.
  it("runs a single /refresh for concurrent restore and interceptor refresh", async () => {
    const { store, slice, client } = await freshModules();
    const refreshed = deferred<unknown>();
    mocks.axiosPost.mockReturnValue(refreshed.promise);

    const restore = store.dispatch(slice.restoreSessionThunk());
    const fromInterceptor = client.refreshAccessTokenOnce();
    expect(mocks.axiosPost).toHaveBeenCalledTimes(1);

    const token = fakeJwt("user-a");
    refreshed.resolve({ data: { data: { access_token: token } } });
    await expect(fromInterceptor).resolves.toBe(token);
    await restore;
    expect(mocks.axiosPost).toHaveBeenCalledTimes(1);
  });

  // S6: guards wait while the session is being restored, then see "ready".
  it("is restoring until the page-load restore finishes", async () => {
    const { store, slice } = await freshModules();
    expect(store.getState().auth.status).toBe("restoring");

    mocks.axiosPost.mockRejectedValue(new Error("no refresh cookie"));
    await store.dispatch(slice.restoreSessionThunk());

    expect(store.getState().auth.status).toBe("ready");
    expect(store.getState().auth.isAuthenticated).toBe(false);
  });

  // StrictMode re-runs the mount effect: hydrating without a token must not cancel the restore.
  it("does not cancel an in-flight restore when hydrating without a token", async () => {
    const { store, slice, authStorage } = await freshModules();
    const refreshed = deferred<unknown>();
    mocks.axiosPost.mockReturnValue(refreshed.promise);

    const restore = store.dispatch(slice.restoreSessionThunk());
    store.dispatch(slice.hydrateAuthFromStorage());
    const token = fakeJwt("user-a");
    refreshed.resolve({ data: { data: { access_token: token } } });
    await restore;

    expect(authStorage.getAccessToken()).toBe(token);
  });
});
