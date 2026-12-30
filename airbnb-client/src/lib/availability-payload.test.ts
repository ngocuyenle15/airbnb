import { describe, expect, it } from "vitest";
import { buildAvailabilityPayload } from "./availability-payload";

const day = { date: "2026-03-10", isAvailable: false, minNights: 1 };

describe("buildAvailabilityPayload", () => {
  it("clears the limit instead of storing a default when the field is empty", () => {
    expect(buildAvailabilityPayload(day, true)).toEqual({
      ...day,
      clearMaxNights: true,
    });
  });

  it("sends the limit the host typed", () => {
    expect(buildAvailabilityPayload({ ...day, maxNights: 14 }, true)).toEqual({
      ...day,
      maxNights: 14,
    });
  });

  it("leaves the stored limit alone when the day never loaded", () => {
    expect(buildAvailabilityPayload(day, false)).toEqual(day);
  });
});
