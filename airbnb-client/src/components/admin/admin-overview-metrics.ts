import type {
  AdminListingItemRecord,
  AdminPaymentOverviewSummary,
  AdminReservationSummary,
} from "@/api/endpoints/admin";

// Only these reservations are real bookings: unpaid, expired and cancelled ones earn nothing.
const BOOKED_STATUSES = new Set([
  "CONFIRMED",
  "CHECKED_IN",
  "CHECKED_OUT",
  "COMPLETED",
]);

/**
 * Splits the payment-service activity by type. Every number is an all-time total from the same
 * summary; reservation counts are left out because the dashboard only loads the latest 40.
 */
export function buildTransactionTypes(summary: AdminPaymentOverviewSummary) {
  const rows = [
    { name: "Thanh toán", count: summary.paymentCount },
    { name: "Hoàn tiền đã xong", count: summary.refundCompletedCount ?? 0 },
    { name: "Hoàn tiền cần xử lý", count: summary.refundQueueCount ?? 0 },
    { name: "Chi trả đang chờ", count: summary.pendingPayoutCount },
  ].filter((item) => item.count > 0);
  const total = Math.max(
    rows.reduce((sum, item) => sum + item.count, 0),
    1,
  );

  return rows.map((item) => ({
    ...item,
    value: Math.round((item.count / total) * 100),
  }));
}

export function buildTopBookedListings(
  reservations: AdminReservationSummary[],
  listingMap: Map<string, AdminListingItemRecord>,
) {
  const counts = new Map<
    string,
    {
      listingId: string;
      title: string;
      city?: string | null;
      country?: string | null;
      coverImageUrl?: string;
      status?: string;
      bookingCount: number;
      revenue: number;
      currency: string;
    }
  >();

  for (const reservation of reservations) {
    if (!BOOKED_STATUSES.has(reservation.status)) continue;
    const current = counts.get(reservation.listingId);
    const listing = listingMap.get(reservation.listingId);

    counts.set(reservation.listingId, {
      listingId: reservation.listingId,
      title: reservation.listingTitle ?? listing?.title ?? "Chưa có tên chỗ ở",
      city: listing?.city,
      country: listing?.country,
      coverImageUrl: listing?.thumbnailUrl ?? undefined,
      status: listing?.status ?? undefined,
      bookingCount: (current?.bookingCount ?? 0) + 1,
      revenue: (current?.revenue ?? 0) + reservation.totalAmount,
      currency: reservation.currency,
    });
  }

  return Array.from(counts.values())
    .sort((a, b) => b.bookingCount - a.bookingCount || b.revenue - a.revenue)
    .slice(0, 8);
}
