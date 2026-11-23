/**
 * Helpers for `<input type="datetime-local">` values that the backend stores as a zone-less
 * java.time.LocalDateTime.
 *
 * listing-service compares `suspendedUntil` against `LocalDateTime.now()` (ListingSuspensionExpiryJob),
 * i.e. the JVM default zone. The Docker images (eclipse-temurin alpine, no TZ set) run in UTC, so a
 * raw browser value like "2026-11-30T10:00" typed in Vietnam (UTC+7) would expire 7h late. We
 * therefore re-express the admin's browser-local instant as wall-clock time in the backend zone.
 */
export const BACKEND_TIME_ZONE =
  process.env.NEXT_PUBLIC_BACKEND_TIME_ZONE?.trim() || "UTC";

const DATETIME_LOCAL_PATTERN = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2})?$/;

/** Parses a datetime-local value as a wall-clock time in the browser's zone. */
export function parseDatetimeLocal(value: string): Date | null {
  if (!DATETIME_LOCAL_PATTERN.test(value)) return null;
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? null : date;
}

/** Formats an instant as a datetime-local value ("YYYY-MM-DDTHH:mm") in the browser's zone. */
export function toDatetimeLocalValue(date: Date): string {
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(
    date.getHours(),
  )}:${pad(date.getMinutes())}`;
}

/** Formats an instant as an ISO LocalDateTime ("YYYY-MM-DDTHH:mm:ss") in `timeZone`. */
export function formatLocalDateTimeInZone(
  date: Date,
  timeZone: string,
): string {
  const parts = new Intl.DateTimeFormat("en-CA", {
    timeZone,
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
    hourCycle: "h23",
  }).formatToParts(date);
  const get = (type: Intl.DateTimeFormatPartTypes) =>
    parts.find((part) => part.type === type)?.value ?? "00";
  return `${get("year")}-${get("month")}-${get("day")}T${get("hour")}:${get("minute")}:${get("second")}`;
}

/**
 * Converts a browser-local datetime-local value to the backend's LocalDateTime wire format.
 * Returns null for empty/invalid input.
 */
export function datetimeLocalToBackend(
  value: string,
  timeZone: string = BACKEND_TIME_ZONE,
): string | null {
  const date = parseDatetimeLocal(value);
  return date ? formatLocalDateTimeInZone(date, timeZone) : null;
}

/** True when the datetime-local value is a valid instant strictly after `now`. */
export function isFutureDatetimeLocal(
  value: string,
  now: Date = new Date(),
): boolean {
  const date = parseDatetimeLocal(value);
  return !!date && date.getTime() > now.getTime();
}
