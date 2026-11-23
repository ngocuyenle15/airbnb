import { describe, expect, it } from "vitest";
import { buildPricingPayload } from "./listing-pricing";

const base = {
  basePrice: 100,
  currency: "usd",
  cleaningFee: 0,
  weekendPrice: 120,
  weeklyDiscount: 10,
  monthlyDiscount: 20,
};

describe("buildPricingPayload", () => {
  it("builds the payload with only host-editable fields", () => {
    const result = buildPricingPayload({
      ...base,
      serviceFeePercentage: 14,
    } as typeof base);
    expect(result).toEqual({
      ok: true,
      payload: {
        basePrice: 100,
        currency: "USD",
        cleaningFee: 0,
        weekendPrice: 120,
        weeklyDiscount: 10,
        monthlyDiscount: 20,
      },
    });
  });

  it("sends an empty or zero weekend price as 0 so a stored one is cleared", () => {
    for (const weekendPrice of [undefined, 0, Number.NaN]) {
      const result = buildPricingPayload({ ...base, weekendPrice });
      expect(result.ok).toBe(true);
      if (result.ok) expect(result.payload.weekendPrice).toBe(0);
    }
  });

  it("rejects values the backend would reject", () => {
    expect(buildPricingPayload({ ...base, basePrice: 0 }).ok).toBe(false);
    expect(buildPricingPayload({ ...base, currency: "US" }).ok).toBe(false);
    expect(buildPricingPayload({ ...base, cleaningFee: -1 }).ok).toBe(false);
    expect(buildPricingPayload({ ...base, weekendPrice: -5 }).ok).toBe(false);
    expect(buildPricingPayload({ ...base, weeklyDiscount: 101 }).ok).toBe(
      false,
    );
    expect(buildPricingPayload({ ...base, monthlyDiscount: -1 }).ok).toBe(
      false,
    );
  });
});
