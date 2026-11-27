import { describe, expect, it } from "vitest";
import {
  isFlakyImageHost,
  resolveListingImageUrl,
  toSafeImageUrl,
} from "./safe-image-url";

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

describe("resolveListingImageUrl", () => {
  it("keeps configured https hosts, flaky hosts, and local paths", () => {
    expect(
      resolveListingImageUrl(
        "https://res.cloudinary.com/demo/image/upload/a.jpg",
      ),
    ).toBe("https://res.cloudinary.com/demo/image/upload/a.jpg");
    expect(
      resolveListingImageUrl("https://picsum.photos/seed/1/400/300"),
    ).toBe("https://picsum.photos/seed/1/400/300");
    expect(resolveListingImageUrl("/header/home.png")).toBe("/header/home.png");
  });

  it("falls back when the host is unconfigured or invalid", () => {
    for (const url of [
      "https://example.com/booking-test.jpg",
      "http://example.com/a.jpg",
      "//evil.example/a.jpg",
      "not a url",
      "",
      null,
      undefined,
    ]) {
      expect(resolveListingImageUrl(url), String(url)).toBe("/header/home.png");
    }
  });
});

describe("isFlakyImageHost", () => {
  it("matches flaky placeholder hosts", () => {
    expect(isFlakyImageHost("https://picsum.photos/200")).toBe(true);
    expect(isFlakyImageHost("https://www.loremflickr.com/200/200")).toBe(true);
    expect(isFlakyImageHost("https://res.cloudinary.com/demo/a.jpg")).toBe(
      false,
    );
  });
});
