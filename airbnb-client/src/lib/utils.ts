import { clsx, type ClassValue } from "clsx";
import { differenceInCalendarDays, parseISO, startOfDay } from "date-fns";
import { twMerge } from "tailwind-merge";

export function cn(...inputs: ClassValue[]) {
  return twMerge(clsx(inputs));
}

/**
 * `new Date("2026-12-01")` is parsed as UTC midnight, which is the previous day for users west of
 * UTC. Date-only strings are parsed as LOCAL calendar dates; full timestamps keep their instant.
 */
export function parseDateValue(value: string): Date {
  return /^\d{4}-\d{2}-\d{2}$/.test(value) ? parseISO(value) : new Date(value);
}

export function formatDate(date: string): string {
  return parseDateValue(date).toLocaleDateString("en-US", {
    month: "short",
    day: "numeric",
    year: "numeric",
  });
}

export function formatDateRange(checkIn: string, checkOut: string): string {
  const inDate = parseDateValue(checkIn);
  const outDate = parseDateValue(checkOut);
  const inMonth = inDate.toLocaleDateString("en-US", {
    month: "short",
    day: "numeric",
  });
  const outMonth = outDate.toLocaleDateString("en-US", {
    month: "short",
    day: "numeric",
    year: "numeric",
  });
  return `${inMonth} – ${outMonth}`;
}

export function getNights(checkIn: string, checkOut: string): number {
  return differenceInCalendarDays(
    parseDateValue(checkOut),
    parseDateValue(checkIn),
  );
}

export function formatCurrency(amount: number, currency = "USD"): string {
  const normalizedCurrency = currency?.trim() || "USD";
  try {
    return new Intl.NumberFormat("en-US", {
      style: "currency",
      currency: normalizedCurrency,
    }).format(amount);
  } catch {
    return new Intl.NumberFormat("en-US", {
      style: "currency",
      currency: "USD",
    }).format(amount);
  }
}

export function getDaysUntilCheckIn(checkIn: string): number {
  return differenceInCalendarDays(
    parseDateValue(checkIn),
    startOfDay(new Date()),
  );
}
