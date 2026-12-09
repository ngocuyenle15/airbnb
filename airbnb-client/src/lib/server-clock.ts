import { BACKEND_TIME_ZONE } from "@/lib/backend-local-datetime";
import { zonedDateTimeToInstant } from "@/lib/zoned-time";

/**
 * Payment-hold expiry must not depend on the visitor's clock: a clock 15 minutes fast hid "Pay
 * now", a slow one showed it after expiry. The offset to server time is measured once via the
 * same-origin /api/time route (the gateway's Date header is not readable cross-origin).
 */
let offsetMs = 0;
let syncPromise: Promise<void> | null = null;

export function serverNow() {
  return Date.now() + offsetMs;
}

export function syncServerClock(): Promise<void> {
  if (typeof window === "undefined") return Promise.resolve();
  if (!syncPromise) {
    syncPromise = (async () => {
      try {
        const sentAt = Date.now();
        const response = await fetch("/api/time", { cache: "no-store" });
        const receivedAt = Date.now();
        if (!response.ok) {
          syncPromise = null;
          return;
        }
        const { now } = (await response.json()) as { now?: number };
        if (typeof now === "number" && Number.isFinite(now)) {
          // Assume the server read its clock halfway through the round trip.
          offsetMs = now - (sentAt + receivedAt) / 2;
        } else {
          syncPromise = null;
        }
      } catch {
        // Fail safe: keep the client clock and allow a later retry.
        syncPromise = null;
      }
    })();
  }
  return syncPromise;
}

/** Test hook. */
export function setServerClockOffsetForTests(value: number) {
  offsetMs = value;
}

const ZONELESS_DATETIME =
  /^(\d{4}-\d{2}-\d{2})T(\d{2}:\d{2})(?::(\d{2})(?:\.(\d{1,9}))?)?$/;

/**
 * booking-service returns expiresAt as a zone-less LocalDateTime computed with the JVM clock, so
 * it is read in the backend zone (NEXT_PUBLIC_BACKEND_TIME_ZONE). Browsers would read it as
 * their own local time, which is off by hours when the backend runs in UTC. Strings that carry
 * an offset or "Z" keep their instant.
 */
export function parseBackendInstant(value: string | null | undefined) {
  if (!value) return Number.NaN;
  const match = ZONELESS_DATETIME.exec(value.trim());
  if (!match) return new Date(value).getTime();
  const [, date, hourMinute, seconds = "0", fraction = "0"] = match;
  const base = zonedDateTimeToInstant(date, hourMinute, BACKEND_TIME_ZONE);
  const millis = Number(fraction.slice(0, 3).padEnd(3, "0"));
  return base.getTime() + Number(seconds) * 1000 + millis;
}
