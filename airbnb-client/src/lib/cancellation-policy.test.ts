import { describe, expect, it } from "vitest";
import {
  findCancellationPolicyDetail,
  getCancellationPolicyDetail,
  UNCONFIRMED_CANCELLATION_POLICY_TEXT,
} from "./cancellation-policy";

describe("cancellation policy lookup", () => {
  it("resolves known codes case-insensitively", () => {
    expect(findCancellationPolicyDetail(" strict ")?.code).toBe("STRICT");
    expect(getCancellationPolicyDetail("MODERATE").code).toBe("MODERATE");
  });

  it.each([undefined, null, "", "SUPER_FLEX", "toString", "__proto__"])(
    "never falls back to FLEXIBLE for %s",
    (code) => {
      expect(findCancellationPolicyDetail(code)).toBeNull();
      const display = getCancellationPolicyDetail(code);
      expect(display.code).toBeNull();
      expect(display.summary).toBe(UNCONFIRMED_CANCELLATION_POLICY_TEXT);
      expect(display.rules).toEqual([]);
    },
  );
});
