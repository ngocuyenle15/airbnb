import { afterEach, describe, expect, it, vi } from "vitest";
import apiClient from "@/api/client";
import { UPLOAD_TIMEOUT_MS, uploadAPI } from "@/api/endpoints/upload";
import { settleWithConcurrency } from "./settle-with-concurrency";

afterEach(() => vi.restoreAllMocks());

describe("settleWithConcurrency", () => {
  it("never runs more than the limit and keeps the input order", async () => {
    let running = 0;
    let peak = 0;
    const results = await settleWithConcurrency(
      [5, 1, 4, 2, 3, 0, 6],
      3,
      async (item) => {
        running += 1;
        peak = Math.max(peak, running);
        await new Promise((resolve) => setTimeout(resolve, item));
        running -= 1;
        if (item === 4) throw new Error("boom");
        return item;
      },
    );

    expect(peak).toBe(3);
    expect(
      results.map((r) => (r.status === "fulfilled" ? r.value : "failed")),
    ).toEqual([5, 1, "failed", 2, 3, 0, 6]);
  });

  it("handles an empty list", async () => {
    await expect(settleWithConcurrency([], 3, async () => 1)).resolves.toEqual(
      [],
    );
  });
});

describe("uploadImage", () => {
  it("does not use the 20 s timeout of JSON calls", async () => {
    const post = vi.spyOn(apiClient, "post").mockResolvedValue({ data: {} });
    await uploadAPI.uploadImage(null, new File(["x"], "a.png"));
    expect(UPLOAD_TIMEOUT_MS).toBeGreaterThanOrEqual(120_000);
    expect(post.mock.calls[0][2]?.timeout).toBe(UPLOAD_TIMEOUT_MS);
  });
});
