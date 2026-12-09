import { beforeEach, describe, expect, it, vi } from "vitest";

// Review finding F1: the access token used to live in localStorage, readable by any injected script.
describe("authStorage", () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
    vi.resetModules();
  });

  it("keeps the access token in memory only", async () => {
    const { authStorage } = await import("./auth-storage");
    authStorage.setAccessToken("secret-jwt");

    expect(authStorage.getAccessToken()).toBe("secret-jwt");
    expect(JSON.stringify({ ...localStorage })).not.toContain("secret-jwt");
    expect(localStorage.getItem("access_token")).toBeNull();
  });

  it("purges tokens written by older builds on load", async () => {
    localStorage.setItem("access_token", "legacy-access");
    localStorage.setItem("refresh_token", "legacy-refresh");
    await import("./auth-storage");

    expect(localStorage.getItem("access_token")).toBeNull();
    expect(localStorage.getItem("refresh_token")).toBeNull();
  });

  it("never stores or returns a refresh token from JavaScript", async () => {
    const { authStorage } = await import("./auth-storage");
    authStorage.setRefreshToken("refresh-jwt");

    expect(authStorage.getRefreshToken()).toBeNull();
    expect(JSON.stringify({ ...localStorage })).not.toContain("refresh-jwt");
  });

  it("clearAuth drops the in-memory token and the cached user", async () => {
    const { authStorage } = await import("./auth-storage");
    authStorage.saveAuth({ token: "t", user: { id: "u1" } });
    authStorage.clearAuth();

    expect(authStorage.getAccessToken()).toBeNull();
    expect(authStorage.getUser()).toBeNull();
  });

  // S3: user-scoped caches must not outlive the session on a shared computer.
  it("clearAuth purges notification caches and legacy keys but keeps trip notes", async () => {
    const { authStorage } = await import("./auth-storage");
    localStorage.setItem("airbnb:notifications:bell-cache:u1", "{}");
    sessionStorage.setItem("airbnb:notifications:bell-cache:u1", "{}");
    localStorage.setItem("temp_username", "alice");
    localStorage.setItem("airbnb:trip-notes:u1:b1", "door code 1234");
    localStorage.setItem("unrelated", "keep");

    authStorage.clearAuth();

    expect(
      localStorage.getItem("airbnb:notifications:bell-cache:u1"),
    ).toBeNull();
    expect(
      sessionStorage.getItem("airbnb:notifications:bell-cache:u1"),
    ).toBeNull();
    expect(localStorage.getItem("temp_username")).toBeNull();
    // A silently expired session must not destroy the user's own notes.
    expect(localStorage.getItem("airbnb:trip-notes:u1:b1")).toBe(
      "door code 1234",
    );
    expect(localStorage.getItem("unrelated")).toBe("keep");
  });

  it("an explicit logout purge also removes trip notes", async () => {
    const { purgeUserScopedStorage } = await import("./auth-storage");
    localStorage.setItem("airbnb:trip-notes:u1:b1", "door code 1234");
    localStorage.setItem("unrelated", "keep");

    purgeUserScopedStorage({ includeTripNotes: true });

    expect(localStorage.getItem("airbnb:trip-notes:u1:b1")).toBeNull();
    expect(localStorage.getItem("unrelated")).toBe("keep");
  });

  it("notifies the app when a refreshed token arrives", async () => {
    const { authStorage } = await import("./auth-storage");
    const listener = vi.fn();
    window.addEventListener("auth-token-refreshed", listener);
    authStorage.setAccessToken("new");
    window.removeEventListener("auth-token-refreshed", listener);

    expect(listener).toHaveBeenCalledTimes(1);
  });
});
