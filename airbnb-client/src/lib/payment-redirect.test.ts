import { beforeEach, describe, expect, it } from "vitest";
import {
  CHECKOUT_KEY_TTL_MS,
  forgetCheckoutIdempotencyKey,
  getCheckoutIdempotencyKey,
  isAllowedPaymentUrl,
} from "./payment-redirect";

describe("isAllowedPaymentUrl", () => {
  it("accepts https VNPAY hosts", () => {
    expect(
      isAllowedPaymentUrl(
        "https://sandbox.vnpayment.vn/paymentv2/vpcpay.html?a=1",
      ),
    ).toBe(true);
    expect(
      isAllowedPaymentUrl(
        "https://sandbox.vnpaytest.vn/paymentv2/vpcpay.html?a=1",
      ),
    ).toBe(true);
    expect(isAllowedPaymentUrl("https://pay.vnpay.vn/x")).toBe(true);
  });

  it("rejects other hosts, look-alikes, plain http and script URLs", () => {
    for (const url of [
      "https://evil.example/vnpayment.vn",
      "https://vnpayment.vn.evil.example/",
      "https://evilvnpayment.vn/",
      "http://sandbox.vnpayment.vn/",
      "javascript:alert(1)",
      "//sandbox.vnpayment.vn/",
      "",
      null,
      undefined,
    ]) {
      expect(isAllowedPaymentUrl(url), String(url)).toBe(false);
    }
  });
});

// B1: the same booking intent must reuse its idempotency key, so a reload or Back from VNPAY
// returns the existing booking instead of creating a second calendar hold.
describe("checkout idempotency key", () => {
  const intent = {
    roomId: "room-1",
    checkin: "2026-12-10",
    checkout: "2026-12-12",
    numberOfAdults: 2,
    numberOfChildren: 0,
    numberOfInfants: 0,
    numberOfPets: 0,
  };

  beforeEach(() => sessionStorage.clear());

  it("reuses the key for the same intent", () => {
    const first = getCheckoutIdempotencyKey(intent, 1_000);
    expect(getCheckoutIdempotencyKey(intent, 2_000)).toBe(first);
  });

  it("uses a different key when the intent changes", () => {
    const first = getCheckoutIdempotencyKey(intent, 1_000);
    expect(
      getCheckoutIdempotencyKey({ ...intent, numberOfAdults: 3 }, 1_000),
    ).not.toBe(first);
  });

  it("mints a new key once the payment link can no longer be valid", () => {
    const first = getCheckoutIdempotencyKey(intent, 1_000);
    expect(
      getCheckoutIdempotencyKey(intent, 1_000 + CHECKOUT_KEY_TTL_MS),
    ).not.toBe(first);
  });

  it("mints a new key after it is forgotten", () => {
    const first = getCheckoutIdempotencyKey(intent, 1_000);
    forgetCheckoutIdempotencyKey(intent);
    expect(getCheckoutIdempotencyKey(intent, 1_000)).not.toBe(first);
  });
});
