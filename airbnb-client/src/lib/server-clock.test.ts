import { afterEach, describe, expect, it } from "vitest";
import {
  parseBackendInstant,
  serverNow,
  setServerClockOffsetForTests,
} from "./server-clock";

describe("server clock", () => {
  afterEach(() => setServerClockOffsetForTests(0));

  it("applies the measured offset", () => {
    setServerClockOffsetForTests(15 * 60 * 1000);
    expect(serverNow() - Date.now()).toBeGreaterThanOrEqual(15 * 60 * 1000 - 5);
  });

  // Backend zone defaults to Asia/Ho_Chi_Minh (UTC+7) when NEXT_PUBLIC_BACKEND_TIME_ZONE is unset.
  it("reads zone-less backend timestamps in the backend zone", () => {
    expect(parseBackendInstant("2026-11-23T10:15:30")).toBe(
      Date.UTC(2026, 10, 23, 3, 15, 30),
    );
    expect(parseBackendInstant("2026-11-23T10:15:30.250")).toBe(
      Date.UTC(2026, 10, 23, 3, 15, 30, 250),
    );
  });

  it("keeps timestamps that carry an offset", () => {
    expect(parseBackendInstant("2026-11-23T10:15:30+07:00")).toBe(
      Date.UTC(2026, 10, 23, 3, 15, 30),
    );
    expect(Number.isNaN(parseBackendInstant(undefined))).toBe(true);
  });
});
