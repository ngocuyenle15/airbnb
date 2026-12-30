import type { AdminReservationDetail } from "@/api/endpoints/admin";

export type ForceCancelRefund =
  | { valid: true; amount: number | undefined }
  | { valid: false; amount: undefined };

/**
 * Reads the optional force-cancel refund. Empty or 0 means "cancel without a refund", which the
 * API expects as a missing field: it rejects 0.
 */
export function parseForceCancelRefund(
  raw: string,
  maxAmount?: number | null,
): ForceCancelRefund {
  const trimmed = raw.trim();
  if (!trimmed) return { valid: true, amount: undefined };
  const amount = /^\d+$/.test(trimmed) ? Number(trimmed) : Number.NaN;
  if (
    !Number.isSafeInteger(amount) ||
    (maxAmount != null && amount > maxAmount)
  ) {
    return { valid: false, amount: undefined };
  }
  return { valid: true, amount: amount > 0 ? amount : undefined };
}

/**
 * What can still be refunded: the booking total minus the refunds already queued or sent. Mirrors
 * the limit in booking-service; null while the detail is not loaded.
 */
export function remainingRefundable(
  detail: Pick<AdminReservationDetail, "totalAmount" | "refunds"> | null,
): number | null {
  if (!detail) return null;
  const queued = (detail.refunds ?? [])
    .filter((refund) => refund.status !== "FAILED")
    .reduce((sum, refund) => sum + refund.amount, 0);
  return Math.max(0, detail.totalAmount - queued);
}
