import { describe, expect, it } from "vitest";
import { toSafeImageUrl } from "./safe-image-url";

describe("toSafeImageUrl", () => {
  it("accepts https URLs on the configured image hosts", () => {
    expect(
      toSafeImageUrl("https://res.cloudinary.com/demo/image/upload/a.jpg"),
    ).toBe("https://res.cloudinary.com/demo/image/upload/a.jpg");
  });

  it("rejects other hosts, look-alikes, http and script URLs", () => {
    for (const url of [
      "https://evil.example/a.jpg",
      "https://res.cloudinary.com.evil.example/a.jpg",
      "http://res.cloudinary.com/a.jpg",
      "javascript:alert(1)",
      "not a url",
      "",
      null,
      undefined,
    ]) {
      expect(toSafeImageUrl(url), String(url)).toBeNull();
    }
  });
});
