import type {
  AdminPaymentOverviewSummary,
  AdminTransactionRecord,
  AdminTransactionsPage,
} from "@/api/endpoints/admin";
import { formatCurrency } from "@/lib/utils";

export type SummaryCard = { label: string; value: string | number };

function countStatuses(counts: Record<string, number>, statuses: string[]) {
  return statuses.reduce((sum, status) => sum + (counts[status] ?? 0), 0);
}

/**
 * Cards of the Payments and Refunds tabs. Every number covers all records matching the search, not
 * only the page on screen. The captured/refunded money comes from the overview, which knows no
 * search, so while searching it is replaced by the total of the matching records.
 */
export function buildServerSummaryCards(
  tab: "PAYMENTS" | "REFUNDS",
  result: AdminTransactionsPage,
  overview: AdminPaymentOverviewSummary | null,
  searching: boolean,
): SummaryCard[] {
  const counts = result.statusCounts ?? {};
  const currency = overview?.currency || result.items[0]?.currency || "VND";
  const money = searching
    ? {
        label: "Số tiền khớp tìm kiếm",
        value: formatCurrency(result.totalAmount ?? 0, currency),
      }
    : {
        label: tab === "PAYMENTS" ? "Đã thu" : "Đã hoàn hoặc đang xử lý",
        value: overview
          ? formatCurrency(
              tab === "PAYMENTS"
                ? overview.capturedAmount
                : overview.refundedAmount,
              currency,
            )
          : "N/A",
      };

  if (tab === "REFUNDS") {
    return [
      { label: "Tất cả", value: result.totalElements },
      money,
      {
        label: "Đang chờ",
        value: countStatuses(counts, ["PENDING", "PROCESSING"]),
      },
      { label: "Thất bại", value: countStatuses(counts, ["FAILED"]) },
    ];
  }

  return [
    { label: "Tất cả", value: result.totalElements },
    money,
    {
      label: "Đã hoàn tiền",
      value: countStatuses(counts, ["REFUNDED", "PARTIALLY_REFUNDED"]),
    },
    {
      label: "Thất bại",
      value: countStatuses(counts, [
        "PAYMENT_FAILED",
        "FAILED",
        "PAYMENT_CANCELLED",
      ]),
    },
  ];
}

/** Cards of the Payouts tab, whose rows are all loaded in the browser. */
export function buildPayoutSummaryCards(
  rows: AdminTransactionRecord[],
  currency: string,
): SummaryCard[] {
  const withStatus = (statuses: string[]) =>
    rows.filter((item) => statuses.includes(item.status.toUpperCase()));

  return [
    { label: "Tất cả", value: rows.length },
    {
      label: "Hoàn tất",
      value: formatCurrency(
        withStatus(["COMPLETED", "SETTLED_EXTERNALLY"]).reduce(
          (sum, item) => sum + (item.amount ?? 0),
          0,
        ),
        currency,
      ),
    },
    {
      label: "Đang chờ / Sẵn sàng",
      value: withStatus([
        "PENDING_CHECKIN",
        "SCHEDULED",
        "PROCESSING",
        "RETRY",
        "READY_FOR_SETTLEMENT",
        "ON_HOLD",
      ]).length,
    },
    {
      label: "Thất bại / Cần điều chỉnh",
      value: withStatus(["FAILED", "ADJUSTMENT_REQUIRED", "REVERSED"]).length,
    },
  ];
}
