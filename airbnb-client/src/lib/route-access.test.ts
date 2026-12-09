import { describe, expect, it } from "vitest";
import { buildContentSecurityPolicy } from "./csp";
import { decideRouteAccess, safeNextPath } from "./route-access";
import { signSession, verifySession } from "./session-cookie";

const SECRET = "x".repeat(40);
const session = (roles: string[]) => ({ sub: "u1", roles, exp: 9_999_999_999 });

describe("decideRouteAccess", () => {
  it("leaves public pages alone", () => {
    expect(decideRouteAccess("/", null).action).toBe("allow");
    expect(decideRouteAccess("/hosting-tips", null).action).toBe("allow");
    expect(decideRouteAccess("/administrator", null).action).toBe("allow");
  });

  it("sends signed-out visitors of protected areas to login", () => {
    expect(decideRouteAccess("/admin", null).action).toBe("login");
    expect(decideRouteAccess("/host/listings", null).action).toBe("login");
    expect(decideRouteAccess("/host/become", null).action).toBe("login");
  });

  it("requires the matching realm role", () => {
    expect(decideRouteAccess("/admin/users", session(["ADMIN"])).action).toBe(
      "allow",
    );
    expect(decideRouteAccess("/admin", session(["HOST"])).action).toBe(
      "forbidden",
    );
    expect(decideRouteAccess("/host", session(["ROLE_HOST"])).action).toBe(
      "allow",
    );
    expect(decideRouteAccess("/host/listings", session([])).action).toBe(
      "forbidden",
    );
    expect(decideRouteAccess("/host/become", session([])).action).toBe("allow");
    expect(decideRouteAccess("/host/become/", session([])).action).toBe(
      "allow",
    );
  });
});

describe("safeNextPath", () => {
  it("only accepts same-site relative paths", () => {
    expect(safeNextPath("/admin/users?x=1")).toBe("/admin/users?x=1");
    for (const value of [
      "https://evil.example",
      "//evil.example",
      "/\\evil.example",
      "/\t/evil.example",
      "admin",
      null,
    ]) {
      expect(safeNextPath(value), String(value)).toBeNull();
    }
  });

  it("rejects auth routes to prevent redirect loops", () => {
    for (const value of [
      "/login",
      "/login/",
      "/login?next=/admin",
      "/login#top",
      "/register",
      "/register/",
      "/register?next=/host",
    ]) {
      expect(safeNextPath(value), value).toBeNull();
    }
    expect(safeNextPath("/login-help")).toBe("/login-help");
  });
});

describe("session cookie", () => {
  it("round-trips signed claims", async () => {
    const value = await signSession(session(["ADMIN"]), SECRET);
    expect(await verifySession(value, SECRET)).toEqual(session(["ADMIN"]));
  });

  it("rejects tampering, another secret and expiry", async () => {
    const value = await signSession(session(["HOST"]), SECRET);
    const [, signature] = value.split(".");
    const forgedPayload = btoa(JSON.stringify(session(["ADMIN"])))
      .replace(/\+/g, "-")
      .replace(/\//g, "_")
      .replace(/=+$/, "");
    expect(await verifySession(`${forgedPayload}.${signature}`, SECRET)).toBe(
      null,
    );
    expect(await verifySession(value, "y".repeat(40))).toBeNull();
    const expired = await signSession(
      { sub: "u1", roles: [], exp: 100 },
      SECRET,
    );
    expect(await verifySession(expired, SECRET, 200)).toBeNull();
    expect(await verifySession(undefined, SECRET)).toBeNull();
  });
});

describe("buildContentSecurityPolicy", () => {
  it("allows only nonced scripts in production", () => {
    const csp = buildContentSecurityPolicy({
      nonce: "abc",
      isDev: false,
      apiOrigins: ["https://api.example.com"],
    });
    expect(csp).toContain("script-src 'self' 'nonce-abc' 'strict-dynamic'");
    expect(csp).not.toContain("unsafe-eval");
    expect(csp).toContain("connect-src 'self' https://api.example.com");
    expect(csp).toContain("frame-ancestors 'none'");
    expect(csp).toContain("object-src 'none'");
  });
});
