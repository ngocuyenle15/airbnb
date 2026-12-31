import { describe, expect, it } from "vitest";
import type {
  BookingDetailResponse,
  BookingPaymentSummary,
  GuestCancellationQuoteResponse,
} from "@/types/booking.type";
import {
  applyCancellationQuote,
  getPaymentHeadline,
  mapPaymentStatus,
} from "./trip-payment";

const payment = (extra: Partial<BookingPaymentSummary>) =>
  ({ totalAmount: 5_000_000, ...extra }) as BookingPaymentSummary;
const headline = (extra: Partial<BookingPaymentSummary>) => {
  const summary = payment(extra);
  return getPaymentHeadline(
    summary,
    mapPaymentStatus({
      status: "CANCELLED_BY_GUEST",
      payment: summary,
    } as BookingDetailResponse),
  );
};

// WEB-02: every cancelled booking showed its full total as "Tổng đã hoàn".
describe("cancelled booking payment", () => {
  it("shows the real refund amount and state", () => {
    expect(
      headline({
        paymentStatus: "REFUND_PENDING",
        refundRequestedAmount: 2_000_000,
        refundedAmount: 0,
      }),
    ).toEqual({ amount: 2_000_000, label: "Đang chờ hoàn tiền" });
    expect(
      headline({
        paymentStatus: "PARTIALLY_REFUNDED",
        refundedAmount: 2_000_000,
      }),
    ).toEqual({ amount: 2_000_000, label: "Đã hoàn tiền một phần" });
    expect(
      headline({ paymentStatus: "REFUNDED", refundedAmount: 5_000_000 }),
    ).toEqual({ amount: 5_000_000, label: "Tổng đã hoàn" });
    expect(
      headline({
        paymentStatus: "REFUND_FAILED",
        refundRequestedAmount: 1_000,
      }),
    ).toEqual({ amount: 1_000, label: "Hoàn tiền chưa hoàn tất" });
  });

  it("never calls the total refunded when there is no refund or no amount", () => {
    const paid = { amount: 5_000_000, label: "Tổng đã thanh toán" };
    expect(headline({ paymentStatus: "NOT_REFUNDED" })).toEqual(paid);
    // Older booking-service: status only, no refund fields.
    expect(headline({ paymentStatus: "REFUND_PENDING" })).toEqual(paid);
  });

  it("reflects the confirmed quote before any refetch", () => {
    const paid = payment({ paymentStatus: "PAID" });
    const quote = (refundAmount: number) =>
      ({ refundAmount }) as GuestCancellationQuoteResponse;
    expect(applyCancellationQuote(paid, quote(0))?.paymentStatus).toBe(
      "NOT_REFUNDED",
    );
    expect(applyCancellationQuote(paid, quote(300))).toMatchObject({
      paymentStatus: "REFUND_PENDING",
      refundRequestedAmount: 300,
    });
  });
});
