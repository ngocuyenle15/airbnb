/**
 * Helpers for leaving the app to the VNPAY payment page.
 */

// Only VNPAY hosts may receive the guest's browser (sandbox and production). Defence in depth in
// case the gateway or a downstream service is compromised and returns an attacker's URL.
const ALLOWED_PAYMENT_HOST_SUFFIXES = [
  "vnpayment.vn",
  "vnpay.vn",
  "vnpaytest.vn",
];

export function isAllowedPaymentUrl(rawUrl: string | null | undefined) {
  if (!rawUrl) return false;
  try {
    const url = new URL(rawUrl);
    if (url.protocol !== "https:") return false;
    const host = url.hostname.toLowerCase();
    return ALLOWED_PAYMENT_HOST_SUFFIXES.some(
      (suffix) => host === suffix || host.endsWith(`.${suffix}`),
    );
  } catch {
    return false;
  }
}

/** Throws instead of navigating when the URL is not a VNPAY page. */
export function redirectToPayment(rawUrl: string | null | undefined) {
  if (!isAllowedPaymentUrl(rawUrl)) {
    throw new Error("Thiếu URL thanh toán VNPAY hoặc URL không hợp lệ.");
  }
  window.location.assign(rawUrl as string);
}

// A checkout idempotency key is reused for the same booking intent so that a reload or the
// browser Back button from VNPAY returns the existing booking instead of creating a second
// calendar hold. It is only reused while the VNPAY link can still be valid (link lifetime is the
// 15-minute hold minus a safety margin).
const CHECKOUT_KEY_PREFIX = "airbnb:checkout-key:";
export const CHECKOUT_KEY_TTL_MS = 10 * 60 * 1000;

type StoredCheckoutKey = { key: string; createdAt: number };

export type CheckoutIntentKeyParts = {
  roomId: string;
  checkin: string;
  checkout: string;
  numberOfAdults: number;
  numberOfChildren: number;
  numberOfInfants: number;
  numberOfPets: number;
};

function storageKey(parts: CheckoutIntentKeyParts) {
  return `${CHECKOUT_KEY_PREFIX}${[
    parts.roomId,
    parts.checkin,
    parts.checkout,
    parts.numberOfAdults,
    parts.numberOfChildren,
    parts.numberOfInfants,
    parts.numberOfPets,
  ].join("|")}`;
}

export function getCheckoutIdempotencyKey(
  parts: CheckoutIntentKeyParts,
  now = Date.now(),
): string {
  const name = storageKey(parts);
  try {
    const raw = window.sessionStorage.getItem(name);
    if (raw) {
      const stored = JSON.parse(raw) as Partial<StoredCheckoutKey>;
      if (
        typeof stored.key === "string" &&
        typeof stored.createdAt === "number" &&
        now - stored.createdAt < CHECKOUT_KEY_TTL_MS
      ) {
        return stored.key;
      }
    }
  } catch {
    // unreadable entry or storage unavailable: fall through and mint a new key
  }

  const key = crypto.randomUUID();
  try {
    window.sessionStorage.setItem(
      name,
      JSON.stringify({ key, createdAt: now } satisfies StoredCheckoutKey),
    );
  } catch {
    // storage unavailable (private mode): the key still protects this single attempt
  }
  return key;
}

export function forgetCheckoutIdempotencyKey(parts: CheckoutIntentKeyParts) {
  try {
    window.sessionStorage.removeItem(storageKey(parts));
  } catch {
    // nothing to forget
  }
}
