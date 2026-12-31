import { describe, expect, it } from "vitest";
import { formatDate, getNights, parseDateValue } from "./utils";

describe("date helpers", () => {
  it("parses a date-only string as a local calendar date", () => {
    const date = parseDateValue("2026-12-01");
    expect(date.getFullYear()).toBe(2026);
    expect(date.getMonth()).toBe(11);
    expect(date.getDate()).toBe(1);
    expect(date.getHours()).toBe(0);
  });

  it("formats the calendar day that was stored", () => {
    expect(formatDate("2026-12-01")).toBe("1 thg 12, 2026");
  });

  it("counts calendar nights, also across DST changes", () => {
    expect(getNights("2026-12-01", "2026-12-04")).toBe(3);
    expect(getNights("2026-03-07", "2026-03-09")).toBe(2);
  });
});
