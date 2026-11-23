import { differenceInCalendarDays, format, isValid, parseISO } from "date-fns";

export const BOOKING_TIME_ZONE = "Asia/Ho_Chi_Minh";

export interface CheckoutIntent {
  checkin: string;
  checkout: string;
  numberOfAdults: number;
  numberOfChildren: number;
  numberOfInfants: number;
  numberOfPets: number;
  guestCurrency: string;
}

export interface CheckoutIntentQuery {
  checkin?: string;
  checkout?: string;
  numberOfAdults?: string;
  numberOfChildren?: string;
  numberOfInfants?: string;
  numberOfPets?: string;
  guestCurrency?: string;
}

export interface CheckoutRoomLimits {
  maxGuests?: number | null;
  petsAllowed: boolean;
  currency: string;
}

const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/;

/** Today's calendar date (yyyy-MM-dd) in the booking time zone, independent of the server TZ. */
export function todayInBookingTimeZone(now: Date = new Date()): string {
  // en-CA formats as yyyy-MM-dd.
  return new Intl.DateTimeFormat("en-CA", {
    timeZone: BOOKING_TIME_ZONE,
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).format(now);
}

/** True only for a real calendar date written as yyyy-MM-dd (rejects e.g. 2026-02-30). */
export function isIsoDate(value: unknown): value is string {
  if (typeof value !== "string" || !ISO_DATE.test(value)) return false;
  const parsed = parseISO(value);
  return isValid(parsed) && format(parsed, "yyyy-MM-dd") === value;
}

/** Nights between two yyyy-MM-dd dates, or NaN when either date is invalid. */
export function countNights(checkin: string, checkout: string): number {
  if (!isIsoDate(checkin) || !isIsoDate(checkout)) return Number.NaN;
  return differenceInCalendarDays(parseISO(checkout), parseISO(checkin));
}

function parseCount(raw: string | undefined, fallback: number): number {
  if (raw === undefined || raw === "") return fallback;
  return /^\d+$/.test(raw.trim()) ? Number(raw.trim()) : Number.NaN;
}

/** Turns raw URL params into an intent; malformed numbers become NaN so validation rejects them. */
export function parseCheckoutIntent(
  query: CheckoutIntentQuery,
  room: CheckoutRoomLimits,
): CheckoutIntent {
  const currency = query.guestCurrency?.trim().toUpperCase();
  const pets = parseCount(query.numberOfPets, 0);
  return {
    checkin: query.checkin ?? "",
    checkout: query.checkout ?? "",
    numberOfAdults: parseCount(query.numberOfAdults, 1),
    numberOfChildren: parseCount(query.numberOfChildren, 0),
    numberOfInfants: parseCount(query.numberOfInfants, 0),
    numberOfPets: room.petsAllowed ? pets : 0,
    guestCurrency:
      currency && /^[A-Z]{3}$/.test(currency) ? currency : room.currency,
  };
}

function isCount(value: number, min: number) {
  return Number.isInteger(value) && value >= min;
}

/** Returns human-readable problems with the intent; empty array means it can be submitted. */
export function validateCheckoutIntent(
  intent: CheckoutIntent,
  room: CheckoutRoomLimits,
  today: string = todayInBookingTimeZone(),
): string[] {
  const errors: string[] = [];

  if (!isIsoDate(intent.checkin) || !isIsoDate(intent.checkout)) {
    errors.push("Ngày nhận phòng hoặc trả phòng không hợp lệ.");
  } else {
    if (intent.checkin < today) {
      errors.push("Ngày nhận phòng đã qua.");
    }
    if (countNights(intent.checkin, intent.checkout) < 1) {
      errors.push("Ngày trả phòng phải sau ngày nhận phòng ít nhất 1 đêm.");
    }
  }

  if (!isCount(intent.numberOfAdults, 1)) {
    errors.push("Cần ít nhất 1 người lớn.");
  }
  if (
    !isCount(intent.numberOfChildren, 0) ||
    !isCount(intent.numberOfInfants, 0) ||
    !isCount(intent.numberOfPets, 0)
  ) {
    errors.push("Số lượng khách không hợp lệ.");
  }
  if (intent.numberOfPets > 0 && !room.petsAllowed) {
    errors.push("Chỗ ở này không cho phép thú cưng.");
  }

  const maxGuests = room.maxGuests;
  if (
    typeof maxGuests === "number" &&
    maxGuests > 0 &&
    intent.numberOfAdults + intent.numberOfChildren > maxGuests
  ) {
    errors.push(`Chỗ ở này cho phép tối đa ${maxGuests} khách.`);
  }

  return errors;
}
