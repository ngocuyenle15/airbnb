import { describe, expect, it } from "vitest";
import { zonedDateTimeToInstant } from "./zoned-time";

describe("zonedDateTimeToInstant", () => {
  it("interprets the time in Vietnam regardless of the browser zone", () => {
    expect(zonedDateTimeToInstant("2026-12-10", "15:00").toISOString()).toBe(
      "2026-12-10T08:00:00.000Z",
    );
  });

  it("handles zones with DST", () => {
    expect(
      zonedDateTimeToInstant(
        "2026-07-01",
        "15:00",
        "America/New_York",
      ).toISOString(),
    ).toBe("2026-07-01T19:00:00.000Z");
    expect(
      zonedDateTimeToInstant(
        "2026-12-01",
        "15:00",
        "America/New_York",
      ).toISOString(),
    ).toBe("2026-12-01T20:00:00.000Z");
  });
});
