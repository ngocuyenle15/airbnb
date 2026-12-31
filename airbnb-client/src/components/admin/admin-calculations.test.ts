import { describe, expect, it } from "vitest";
import type {
  AdminPaymentOverviewSummary,
  AdminRefundSummary,
  AdminReservationSummary,
  AdminTransactionsPage,
} from "@/api/endpoints/admin";
import { formatCurrency } from "@/lib/utils";
import {
  buildTopBookedListings,
  buildTransactionTypes,
} from "./admin-overview-metrics";
import { buildServerSummaryCards } from "./admin-transactions-summary";
import {
  parseForceCancelRefund,
  remainingRefundable,
} from "./force-cancel-refund";

const summary: AdminPaymentOverviewSummary = {
  paymentCount: 250,
  capturedAmount: 9_000_000,
  refundCount: 500,
  refundedAmount: 700_000,
  pendingPayoutCount: 4,
  pendingPayoutAmount: 1,
  currency: "VND",
  refundQueueCount: 1,
  refundFailedCount: 1,
  refundCompletedCount: 500,
};

describe("force cancel refund", () => {
  it("sends no amount for an empty or zero refund", () => {
    for (const raw of ["", "  ", "0"]) {
      expect(parseForceCancelRefund(raw, 100)).toEqual({
        valid: true,
        amount: undefined,
      });
    }
  });

  it("accepts whole amounts up to what is left and rejects the rest", () => {
    expect(parseForceCancelRefund("100", 100)).toEqual({
      valid: true,
      amount: 100,
    });
    for (const raw of ["101", "1.5", "-1", "abc"]) {
      expect(parseForceCancelRefund(raw, 100).valid).toBe(false);
    }
  });

  it("subtracts earlier refunds from the refundable amount", () => {
    const refund = (status: string, amount: number) =>
      ({ status, amount }) as AdminRefundSummary;
    expect(
      remainingRefundable({
        totalAmount: 1000,
        refunds: [
          refund("SENT", 300),
          refund("PENDING", 200),
          refund("FAILED", 400),
        ],
      }),
    ).toBe(500);
    expect(remainingRefundable(null)).toBeNull();
  });
});

describe("overview metrics", () => {
  it("counts transaction types from the all-time payment summary only", () => {
    expect(
      buildTransactionTypes(summary).map(({ name, count }) => [name, count]),
    ).toEqual([
      ["Thanh toán", 250],
      ["Hoàn tiền đã xong", 500],
      ["Hoàn tiền cần xử lý", 1],
      ["Chi trả đang chờ", 4],
    ]);
  });

  it("ignores cancelled, expired and unpaid reservations in the ranking", () => {
    const reservation = (status: string, totalAmount: number) =>
      ({
        listingId: "l1",
        listingTitle: "Home",
        status,
        totalAmount,
        currency: "VND",
      }) as AdminReservationSummary;
    const [top] = buildTopBookedListings(
      [
        reservation("COMPLETED", 100),
        reservation("CANCELLED_BY_GUEST", 900),
        reservation("EXPIRED", 900),
        reservation("PENDING_PAYMENT", 900),
      ],
      new Map(),
    );
    expect(top).toMatchObject({ bookingCount: 1, revenue: 100 });
  });
});

describe("transaction cards", () => {
  const page: AdminTransactionsPage = {
    items: [],
    page: 0,
    size: 10,
    totalElements: 250,
    totalPages: 25,
    totalAmount: 123,
    statusCounts: { PAID: 200, REFUNDED: 20, PARTIALLY_REFUNDED: 5, FAILED: 7 },
  };
  const valuesOf = (searching: boolean) =>
    Object.fromEntries(
      buildServerSummaryCards("PAYMENTS", page, summary, searching).map(
        (card) => [card.label, card.value],
      ),
    );

  it("shows server totals, not the rows on the page", () => {
    expect(valuesOf(false)).toEqual({
      "Tất cả": 250,
      "Đã thu": formatCurrency(9_000_000, "VND"),
      "Đã hoàn tiền": 25,
      "Thất bại": 7,
    });
  });

  it("does not mix the all-time captured total into search results", () => {
    expect(valuesOf(true)).toMatchObject({
      "Số tiền khớp tìm kiếm": formatCurrency(123, "VND"),
    });
    expect(valuesOf(true)).not.toHaveProperty("Đã thu");
  });
});
