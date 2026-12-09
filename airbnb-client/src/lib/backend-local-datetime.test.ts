import { describe, expect, it } from "vitest";
import {
  datetimeLocalToBackend,
  formatLocalDateTimeInZone,
  isFutureDatetimeLocal,
  parseDatetimeLocal,
  toDatetimeLocalValue,
} from "./backend-local-datetime";

describe("formatLocalDateTimeInZone", () => {
  it("formats an instant as wall-clock time in the given zone", () => {
    const instant = new Date(Date.UTC(2026, 10, 30, 3, 0, 0));
    expect(formatLocalDateTimeInZone(instant, "UTC")).toBe(
      "2026-11-30T03:00:00",
    );
    expect(formatLocalDateTimeInZone(instant, "Asia/Ho_Chi_Minh")).toBe(
      "2026-11-30T10:00:00",
    );
  });

  it("handles midnight with a 24h clock", () => {
    const instant = new Date(Date.UTC(2026, 11, 31, 17, 0, 0));
    expect(formatLocalDateTimeInZone(instant, "Asia/Ho_Chi_Minh")).toBe(
      "2027-01-01T00:00:00",
    );
  });
});

describe("datetimeLocalToBackend", () => {
  it("converts the browser-local value to the backend zone", () => {
    const value = "2026-11-30T10:00";
    // Independent of the test runner's TZ: compare against the same instant in UTC.
    expect(datetimeLocalToBackend(value, "UTC")).toBe(
      new Date(value).toISOString().slice(0, 19),
    );
  });

  it("returns null for empty or malformed input", () => {
    expect(datetimeLocalToBackend("", "UTC")).toBeNull();
    expect(datetimeLocalToBackend("2026-11-30", "UTC")).toBeNull();
    expect(parseDatetimeLocal("not a date")).toBeNull();
  });
});

describe("isFutureDatetimeLocal / toDatetimeLocalValue", () => {
  it("round-trips and rejects past values", () => {
    const now = new Date(2026, 10, 23, 12, 30);
    expect(toDatetimeLocalValue(now)).toBe("2026-11-23T12:30");
    expect(isFutureDatetimeLocal("2026-11-23T12:31", now)).toBe(true);
    expect(isFutureDatetimeLocal("2026-11-23T12:30", now)).toBe(false);
    expect(isFutureDatetimeLocal("2025-01-01T00:00", now)).toBe(false);
    expect(isFutureDatetimeLocal("", now)).toBe(false);
  });
});
