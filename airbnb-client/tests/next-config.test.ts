import { afterEach, describe, expect, it, vi } from "vitest";

// Review finding F3: remotePatterns hostname "**" made /_next/image an open image proxy.
describe("next.config images", () => {
  afterEach(() => {
    vi.unstubAllEnvs();
    vi.resetModules();
  });

  it("only allows known https image hosts", async () => {
    const { default: config } = await import("../next.config");
    const patterns = config.images?.remotePatterns ?? [];
    const hosts = patterns.map((p) =>
      typeof p === "object" && "hostname" in p ? p.hostname : String(p),
    );

    expect(hosts).toContain("res.cloudinary.com");
    expect(hosts.some((h) => h.includes("*"))).toBe(false);
    for (const p of patterns) {
      expect(typeof p === "object" && "protocol" in p ? p.protocol : "").toBe(
        "https",
      );
    }
  });

  it("accepts extra hosts from IMAGE_REMOTE_HOSTS without wildcards sneaking in as empty entries", async () => {
    vi.stubEnv("IMAGE_REMOTE_HOSTS", " cdn.example.com , ,");
    const { default: config } = await import("../next.config");
    const hosts = (config.images?.remotePatterns ?? []).map((p) =>
      typeof p === "object" && "hostname" in p ? p.hostname : "",
    );

    expect(hosts).toContain("cdn.example.com");
    expect(hosts).not.toContain("");
  });

  it("sends anti-framing and nosniff headers on every route", async () => {
    const { default: config } = await import("../next.config");
    const rules = (await config.headers?.()) ?? [];
    const all = rules.find((r) => r.source === "/:path*");
    const byKey = Object.fromEntries(
      (all?.headers ?? []).map((h) => [h.key, h.value]),
    );

    expect(byKey["Content-Security-Policy"]).toContain(
      "frame-ancestors 'none'",
    );
    expect(byKey["Content-Security-Policy"]).toContain("object-src 'none'");
    expect(byKey["X-Content-Type-Options"]).toBe("nosniff");
  });
});
