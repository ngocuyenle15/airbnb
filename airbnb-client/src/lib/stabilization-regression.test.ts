import { afterEach, describe, expect, it, vi } from "vitest";
import apiClient from "@/api/client";
import listingAPI from "@/api/endpoints/listing";
import { BACKEND_TIME_ZONE } from "@/lib/backend-local-datetime";

describe("stabilization regressions", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("defaults BACKEND_TIME_ZONE to Asia/Ho_Chi_Minh", () => {
    expect(BACKEND_TIME_ZONE).toBe("Asia/Ho_Chi_Minh");
  });

  it("chunks getListingsByIds into batches of at most 100 IDs and merges results", async () => {
    const postSpy = vi
      .spyOn(apiClient, "post")
      .mockImplementation(async (_url, body) => {
        const ids = (body as { listingIds: string[] }).listingIds;
        return {
          status: 200,
          statusText: "OK",
          headers: {},
          config: {} as never,
          data: {
            code: 1000,
            message: "ok",
            data: ids.map((id) => ({ listingId: id, title: `Room ${id}` })),
          },
        };
      });

    const ids = Array.from({ length: 210 }, (_, idx) => `listing-${idx + 1}`);
    const response = await listingAPI.getListingsByIds(ids);

    expect(postSpy).toHaveBeenCalledTimes(3);
    expect(
      (postSpy.mock.calls[0][1] as { listingIds: string[] }).listingIds,
    ).toHaveLength(100);
    expect(
      (postSpy.mock.calls[1][1] as { listingIds: string[] }).listingIds,
    ).toHaveLength(100);
    expect(
      (postSpy.mock.calls[2][1] as { listingIds: string[] }).listingIds,
    ).toHaveLength(10);
    expect(response.data.data).toHaveLength(210);
  });
});
