import type { PaymentStatus } from "@/components/trips/BookingStatusBadge";
import type {
  BookingDetailResponse,
  BookingPaymentSummary,
  GuestCancellationQuoteResponse,
} from "@/types/booking.type";

/** What the trip pages show for a booking's payment, including the real refund outcome. */
export function mapPaymentStatus(
  booking: Pick<BookingDetailResponse, "payment" | "status">,
): PaymentStatus {
  switch (booking.payment?.paymentStatus) {
    case "PAID":
      return "paid";
    case "PAYMENT_FAILED":
      return "failed";
    case "PAYMENT_CANCELLED":
      return "cancelled";
    case "REFUND_PENDING":
      return "refund_pending";
    case "PARTIALLY_REFUNDED":
      return "partially_refunded";
    case "REFUNDED":
      return "refunded";
    case "REFUND_FAILED":
      return "refund_failed";
    case "NOT_REFUNDED":
      return "not_refunded";
  }
  if (booking.status === "PENDING_PAYMENT") return "pending";
  if (
    booking.status === "CANCELLED_BY_GUEST" ||
    booking.status === "CANCELLED_BY_HOST" ||
    booking.status === "CANCELLED_BY_ADMIN" ||
    booking.status === "EXPIRED"
  ) {
    return "cancelled";
  }
  return "paid";
}

function knownAmount(value: number | null | undefined) {
  if (value === null || value === undefined) return null;
  const amount = Number(value);
  return Number.isFinite(amount) ? amount : null;
}

/** Refund amount to show for this status; null when there is none or the server did not send it. */
export function getRefundAmount(
  payment: BookingPaymentSummary | null | undefined,
  status: PaymentStatus,
): number | null {
  if (status === "refunded" || status === "partially_refunded") {
    return knownAmount(payment?.refundedAmount);
  }
  if (status === "refund_pending" || status === "refund_failed") {
    return knownAmount(payment?.refundRequestedAmount);
  }
  return null;
}

const REFUND_AMOUNT_LABELS: Partial<Record<PaymentStatus, string>> = {
  refund_pending: "Đang chờ hoàn tiền",
  refunded: "Tổng đã hoàn",
  partially_refunded: "Đã hoàn tiền một phần",
  refund_failed: "Hoàn tiền chưa hoàn tất",
};

/**
 * Headline amount of the manage page. The full booking total is never labelled as refunded: when
 * the refund amount is unknown the total is shown as what it is, the amount paid.
 */
export function getPaymentHeadline(
  payment: BookingPaymentSummary | null | undefined,
  status: PaymentStatus,
): { amount: number; label: string } {
  const refundAmount = getRefundAmount(payment, status);
  const refundLabel = REFUND_AMOUNT_LABELS[status];
  if (refundAmount !== null && refundLabel) {
    return { amount: refundAmount, label: refundLabel };
  }
  const amount = knownAmount(payment?.totalAmount) ?? 0;
  if (status === "pending") return { amount, label: "Tổng cần thanh toán" };
  if (status === "failed" || status === "cancelled") {
    return { amount, label: "Tổng cộng" };
  }
  return { amount, label: "Tổng đã thanh toán" };
}

/** Payment summary right after the guest confirmed a cancellation quote, before any refetch. */
export function applyCancellationQuote(
  payment: BookingPaymentSummary | null,
  quote: GuestCancellationQuoteResponse | null,
): BookingPaymentSummary | null {
  if (!payment || !quote) return payment;
  const refundAmount = Number(quote.refundAmount);
  const hasRefund = refundAmount > 0;
  return {
    ...payment,
    paymentStatus: hasRefund ? "REFUND_PENDING" : "NOT_REFUNDED",
    refundStatus: hasRefund ? "PENDING" : "NONE",
    refundRequestedAmount: hasRefund ? refundAmount : 0,
    refundedAmount: 0,
  };
}
