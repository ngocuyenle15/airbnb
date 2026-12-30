"use client";

import { Ban, CalendarDays, ExternalLink, TicketCheck } from "lucide-react";
import Link from "next/link";
import { useEffect, useMemo, useRef, useState } from "react";
import {
  type AdminReservationDetail,
  type AdminReservationSummary,
  forceCancelAdminBooking,
  getAdminReservationDetail,
  listAdminReservations,
} from "@/api/endpoints/admin";
import { useAdminToken } from "@/components/admin/admin-shell";
import {
  parseForceCancelRefund,
  remainingRefundable,
} from "@/components/admin/force-cancel-refund";
import {
  AdminCard,
  AdminEmptyState,
  AdminErrorState,
  AdminLoadingRows,
  AdminMetricCard,
  AdminPageHeader,
  AdminSectionHeader,
  BookingStatusPill,
  canForceCancelStatus,
  FieldLabel,
  formatAdminDate,
  getAdminErrorMessage,
  TextStatusPill,
} from "@/components/admin/admin-ui";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetHeader,
  SheetTitle,
} from "@/components/ui/sheet";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/components/ui/table";
import { Textarea } from "@/components/ui/textarea";
import { useSingleFlight } from "@/hooks/useSingleFlight";
import { formatCurrency } from "@/lib/utils";
import type { BookingStatus } from "@/types/booking.type";

const statusOptions: Array<BookingStatus | "ALL"> = [
  "ALL",
  "PENDING_PAYMENT",
  "EXPIRED",
  "CONFIRMED",
  "CHECKED_IN",
  "CHECKED_OUT",
  "COMPLETED",
  "CANCELLED_BY_GUEST",
  "CANCELLED_BY_HOST",
  "CANCELLED_BY_ADMIN",
];

type ReservationFilters = {
  status: BookingStatus | "ALL";
  checkInFrom: string;
  checkInTo: string;
  guest: string;
  host: string;
  listing: string;
  bookingCode: string;
};

const RESERVATIONS_PAGE_SIZE = 25;

const initialFilters: ReservationFilters = {
  status: "ALL",
  checkInFrom: "",
  checkInTo: "",
  guest: "",
  host: "",
  listing: "",
  bookingCode: "",
};

function getSummaryCode(item: AdminReservationSummary) {
  return item.reservationCode ?? item.bookingId.slice(0, 8);
}

function getGuestLabel(item: AdminReservationSummary) {
  return item.guestName?.trim() || "Guest name unavailable";
}

function getHostLabel(item: AdminReservationSummary) {
  return item.hostName?.trim() || "Host name unavailable";
}

function getListingLabel(item: AdminReservationSummary) {
  return item.listingTitle?.trim() || "Listing title unavailable";
}

function getDetailTimeline(
  detail: AdminReservationDetail | null,
  summary: AdminReservationSummary | null,
) {
  if (detail?.timeline?.length) return detail.timeline;
  if (!summary) return [];

  return [
    {
      key: "created",
      label: "Booking created",
      description: "Reservation request entered the booking lifecycle.",
      occurredAt: summary.createdAt,
    },
    {
      key: "check-in",
      label: "Check-in date",
      description: "Expected start of stay.",
      occurredAt: summary.checkInDate,
    },
    {
      key: "check-out",
      label: "Check-out date",
      description: "Expected end of stay.",
      occurredAt: summary.checkOutDate,
    },
  ];
}

function DetailLine({
  label,
  value,
}: {
  label: string;
  value?: string | number | null;
}) {
  return (
    <div className="rounded-[14px] border border-[#ebebeb] bg-white p-4">
      <p className="text-xs font-semibold uppercase tracking-[0.08em] text-[#6a6a6a]">
        {label}
      </p>
      <p className="mt-2 break-words text-sm font-medium text-[#222222]">
        {value || "Not available"}
      </p>
    </div>
  );
}

export function ReservationsManagementModule() {
  const { token } = useAdminToken();
  const [items, setItems] = useState<AdminReservationSummary[]>([]);
  const [filters, setFilters] = useState<ReservationFilters>(initialFilters);
  // Text filters are debounced so typing a name doesn't fire one request per keystroke.
  const [queryFilters, setQueryFilters] =
    useState<ReservationFilters>(initialFilters);
  const [page, setPage] = useState(0);
  useEffect(() => {
    const timer = window.setTimeout(() => {
      setQueryFilters(filters);
      setPage(0);
    }, 300);
    return () => window.clearTimeout(timer);
  }, [filters]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [selected, setSelected] = useState<AdminReservationSummary | null>(
    null,
  );
  const [detail, setDetail] = useState<AdminReservationDetail | null>(null);
  const detailRequestRef = useRef(0);
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailError, setDetailError] = useState<string | null>(null);
  const [forceCancelOpen, setForceCancelOpen] = useState(false);
  const [forceCancelReason, setForceCancelReason] = useState("");
  const [forceCancelAdminNote, setForceCancelAdminNote] = useState("");
  const [forceCancelRefundAmount, setForceCancelRefundAmount] = useState("");
  const [forceCancelError, setForceCancelError] = useState<string | null>(null);
  const [forceCancelSuccess, setForceCancelSuccess] = useState<string | null>(
    null,
  );
  const { run: runForceCancel, pending: forceCancelling } = useSingleFlight();

  useEffect(() => {
    let active = true;
    setLoading(true);
    setError(null);

    listAdminReservations(token, {
      statuses:
        queryFilters.status === "ALL" ? undefined : [queryFilters.status],
      checkInFrom: queryFilters.checkInFrom || undefined,
      checkInTo: queryFilters.checkInTo || undefined,
      guest: queryFilters.guest || undefined,
      host: queryFilters.host || undefined,
      listing: queryFilters.listing || undefined,
      bookingCode: queryFilters.bookingCode || undefined,
      page,
      size: RESERVATIONS_PAGE_SIZE,
    })
      .then((response) => {
        if (!active) return;
        setItems(response.data ?? []);
      })
      .catch((err) => {
        if (!active) return;
        setItems([]);
        setError(
          getAdminErrorMessage(
            err,
            "GET /bookings/admin/reservations is not available yet. Detail placeholders remain visible.",
          ),
        );
      })
      .finally(() => {
        if (active) setLoading(false);
      });

    return () => {
      active = false;
    };
  }, [token, queryFilters, page]);

  const metrics = useMemo(() => {
    return {
      total: items.length,
      adminCancelled: items.filter(
        (item) => item.status === "CANCELLED_BY_ADMIN",
      ).length,
    };
  }, [items]);

  const timeline = getDetailTimeline(detail, selected);

  function updateFilter<K extends keyof ReservationFilters>(
    key: K,
    value: ReservationFilters[K],
  ) {
    setFilters((current) => ({ ...current, [key]: value }));
  }

  function resetFilters() {
    setFilters(initialFilters);
  }

  function openDetail(item: AdminReservationSummary) {
    // S7: each open gets a sequence number. A slower response for a booking opened earlier must
    // not overwrite the drawer of the booking the admin is looking at now.
    const requestId = ++detailRequestRef.current;
    const isCurrent = () => detailRequestRef.current === requestId;

    setSelected(item);
    setDetail(null);
    setDetailError(null);
    setForceCancelSuccess(null);
    setForceCancelError(null);
    setDrawerOpen(true);
    setDetailLoading(true);

    getAdminReservationDetail(token, item.bookingId)
      .then((response) => {
        if (!isCurrent()) return;
        const data = response.data ?? null;
        // Defence in depth: never show a detail payload for another booking.
        setDetail(data && data.bookingId === item.bookingId ? data : null);
      })
      .catch((err) => {
        if (!isCurrent()) return;
        setDetailError(
          getAdminErrorMessage(
            err,
            "GET /bookings/admin/reservations/{bookingId} is not available yet. Showing data from the reservation list row.",
          ),
        );
      })
      .finally(() => {
        if (isCurrent()) setDetailLoading(false);
      });
  }

  const forceCancelRemaining = remainingRefundable(detail);
  const forceCancelRefund = parseForceCancelRefund(
    forceCancelRefundAmount,
    forceCancelRemaining ?? selected?.totalAmount,
  );
  const forceCancelRefundInvalid = !forceCancelRefund.valid;

  async function handleForceCancel() {
    if (
      !selected ||
      !forceCancelReason.trim() ||
      !forceCancelAdminNote.trim() ||
      forceCancelRefundInvalid
    ) {
      return;
    }

    const bookingId = selected.bookingId;
    setForceCancelError(null);
    setForceCancelSuccess(null);
    try {
      await runForceCancel(async () => {
        await forceCancelAdminBooking(token, bookingId, {
          reason: forceCancelReason.trim(),
          adminNote: forceCancelAdminNote.trim(),
          refundAmount: forceCancelRefund.amount,
        });

        setItems((current) =>
          current.map((item) =>
            item.bookingId === bookingId
              ? { ...item, status: "CANCELLED_BY_ADMIN" }
              : item,
          ),
        );
        setSelected((current) =>
          current && current.bookingId === bookingId
            ? { ...current, status: "CANCELLED_BY_ADMIN" }
            : current,
        );
        setDetail((current) =>
          current && current.bookingId === bookingId
            ? { ...current, status: "CANCELLED_BY_ADMIN" }
            : current,
        );
        setForceCancelOpen(false);
        setForceCancelReason("");
        setForceCancelAdminNote("");
        setForceCancelRefundAmount("");
        setForceCancelSuccess("Reservation has been force cancelled.");

        try {
          const refreshed = await getAdminReservationDetail(token, bookingId);
          if (refreshed.data?.bookingId === bookingId) {
            setDetail(refreshed.data);
          }
        } catch {
          // Status is already synced optimistically.
        }
      });
    } catch (err) {
      setForceCancelError(
        getAdminErrorMessage(err, "Unable to force cancel this reservation."),
      );
    }
  }

  return (
    <>
      <AdminPageHeader
        eyebrow="Reservations"
        title="Bookings and reservations management"
        description="Review reservations, filter operational queues and inspect booking detail before admin action."
      />
      <div className="mx-auto max-w-[1280px] space-y-6 p-5 sm:p-8">
        <div className="grid gap-4 md:grid-cols-2">
          <AdminMetricCard
            label="Loaded"
            value={metrics.total}
            note="Admin list response rows."
            accent="brand"
            icon={TicketCheck}
          />
          <AdminMetricCard
            label="Admin cancelled"
            value={metrics.adminCancelled}
            note="CANCELLED_BY_ADMIN bookings."
            accent="danger"
            icon={Ban}
          />
        </div>

        <AdminCard className="p-0">
          <AdminSectionHeader
            title="Reservation filters"
            description="Use precise filters for status, stay dates and identities. Search never creates holds or bookings."
            action={
              <Button
                type="button"
                variant="outline"
                className="h-10 rounded-[8px]"
                onClick={resetFilters}
              >
                Reset
              </Button>
            }
          />
          <div className="grid gap-3 p-5 md:grid-cols-2 xl:grid-cols-4">
            <FieldLabel label="Status">
              <Select
                value={filters.status}
                onValueChange={(value) =>
                  updateFilter("status", value as BookingStatus | "ALL")
                }
              >
                <SelectTrigger className="h-14 w-full rounded-full bg-white px-5">
                  <SelectValue placeholder="Status" />
                </SelectTrigger>
                <SelectContent>
                  {statusOptions.map((option) => (
                    <SelectItem key={option} value={option}>
                      {option === "ALL" ? "All statuses" : option}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </FieldLabel>
            <FieldLabel label="Check-in from">
              <Input
                type="date"
                value={filters.checkInFrom}
                onChange={(event) =>
                  updateFilter("checkInFrom", event.target.value)
                }
                className="h-14 rounded-[8px]"
              />
            </FieldLabel>
            <FieldLabel label="Check-in to">
              <Input
                type="date"
                value={filters.checkInTo}
                onChange={(event) =>
                  updateFilter("checkInTo", event.target.value)
                }
                className="h-14 rounded-[8px]"
              />
            </FieldLabel>
            <FieldLabel label="Booking code">
              <Input
                value={filters.bookingCode}
                onChange={(event) =>
                  updateFilter("bookingCode", event.target.value)
                }
                placeholder="Reservation code"
                className="h-14 rounded-[8px]"
              />
            </FieldLabel>
            <FieldLabel label="Guest">
              <Input
                value={filters.guest}
                onChange={(event) => updateFilter("guest", event.target.value)}
                placeholder="Guest name"
                className="h-14 rounded-[8px]"
              />
            </FieldLabel>
            <FieldLabel label="Host">
              <Input
                value={filters.host}
                onChange={(event) => updateFilter("host", event.target.value)}
                placeholder="Host name"
                className="h-14 rounded-[8px]"
              />
            </FieldLabel>
            <FieldLabel label="Listing">
              <Input
                value={filters.listing}
                onChange={(event) =>
                  updateFilter("listing", event.target.value)
                }
                placeholder="Listing title"
                className="h-14 rounded-[8px]"
              />
            </FieldLabel>
            <div className="flex items-end">
              <div className="flex h-14 w-full items-center gap-3 rounded-full border border-[#dddddd] bg-[#f7f7f7] px-5 text-sm text-[#6a6a6a]">
                <CalendarDays className="size-4 text-[#222222]" />
                Reservation lifecycle
              </div>
            </div>
          </div>
        </AdminCard>

        <AdminCard className="p-0">
          <AdminSectionHeader
            title="Reservation queue"
            description="Open detail to review booking info, parties, payment, refunds and timeline."
          />
          <div className="p-5">
            {loading ? <AdminLoadingRows /> : null}
            {!loading && error ? <AdminErrorState description={error} /> : null}
            {!loading && !error && items.length === 0 ? (
              <AdminEmptyState
                title="No reservations returned"
                description="No rows matched the current filters, or the backend returned an empty admin reservation list."
              />
            ) : null}
            {!loading && !error && items.length > 0 ? (
              <Table className="min-w-[980px]">
                <TableHeader>
                  <TableRow className="hover:bg-transparent">
                    <TableHead>Booking</TableHead>
                    <TableHead>Status</TableHead>
                    <TableHead>Stay</TableHead>
                    <TableHead>Guest</TableHead>
                    <TableHead>Host</TableHead>
                    <TableHead>Total</TableHead>
                    <TableHead className="text-right">Action</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {items.map((item) => (
                    <TableRow key={item.bookingId} className="border-[#eeeeee]">
                      <TableCell>
                        <p className="font-semibold text-[#222222]">
                          {getSummaryCode(item)}
                        </p>
                        <p className="text-xs text-[#6a6a6a]">
                          {getListingLabel(item)}
                        </p>
                      </TableCell>
                      <TableCell>
                        <BookingStatusPill status={item.status} />
                      </TableCell>
                      <TableCell className="max-w-[220px] whitespace-normal text-[#6a6a6a]">
                        {formatAdminDate(item.checkInDate)} -{" "}
                        {formatAdminDate(item.checkOutDate)}
                      </TableCell>
                      <TableCell>{getGuestLabel(item)}</TableCell>
                      <TableCell>{getHostLabel(item)}</TableCell>
                      <TableCell>
                        {formatCurrency(item.totalAmount, item.currency)}
                      </TableCell>
                      <TableCell className="text-right">
                        <Button
                          variant="outline"
                          className="h-9 rounded-[8px]"
                          onClick={() => openDetail(item)}
                        >
                          Detail
                        </Button>
                      </TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            ) : null}
            {/* The endpoint returns a plain page (no total), so a full page means "maybe more". */}
            {!loading && !error && (page > 0 || items.length > 0) ? (
              <div className="flex items-center justify-end gap-3 border-t border-[#ebebeb] px-4 py-3 text-sm text-[#6a6a6a]">
                <span>Page {page + 1}</span>
                <Button
                  variant="outline"
                  size="sm"
                  disabled={page === 0}
                  onClick={() => setPage((current) => Math.max(0, current - 1))}
                >
                  Previous
                </Button>
                <Button
                  variant="outline"
                  size="sm"
                  disabled={items.length < RESERVATIONS_PAGE_SIZE}
                  onClick={() => setPage((current) => current + 1)}
                >
                  Next
                </Button>
              </div>
            ) : null}
          </div>
        </AdminCard>
      </div>

      <Sheet open={drawerOpen} onOpenChange={setDrawerOpen}>
        <SheetContent
          side="right"
          className="w-full overflow-y-auto bg-white sm:max-w-3xl"
        >
          <SheetHeader className="border-b border-[#ebebeb]">
            <SheetTitle className="text-[22px] font-medium tracking-[-0.02em] text-[#222222]">
              {selected
                ? `Reservation ${getSummaryCode(selected)}`
                : "Reservation detail"}
            </SheetTitle>
            <SheetDescription>
              Reservation detail view for operational review.
            </SheetDescription>
          </SheetHeader>

          <div className="space-y-6 p-6">
            {selected ? (
              <>
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <BookingStatusPill
                    status={detail?.status ?? selected.status}
                  />
                  <div className="flex flex-wrap gap-2">
                    {canForceCancelStatus(detail?.status ?? selected.status) ? (
                      <Button
                        type="button"
                        variant="destructive"
                        className="h-10 rounded-[8px]"
                        onClick={() => {
                          setForceCancelReason("");
                          setForceCancelAdminNote("");
                          setForceCancelRefundAmount("");
                          setForceCancelError(null);
                          setForceCancelOpen(true);
                        }}
                      >
                        Force cancel
                      </Button>
                    ) : null}
                    <Button
                      asChild
                      variant="outline"
                      className="h-10 rounded-[8px]"
                    >
                      <Link href="/admin/refunds">
                        View refund records
                        <ExternalLink className="ml-2 size-3.5" />
                      </Link>
                    </Button>
                  </div>
                </div>

                {forceCancelSuccess ? (
                  <div className="rounded-[12px] border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-800">
                    {forceCancelSuccess}
                  </div>
                ) : null}

                {detailLoading ? <AdminLoadingRows rows={3} /> : null}
                {!detailLoading && detailError ? (
                  <AdminErrorState
                    title="Detail endpoint placeholder"
                    description={detailError}
                  />
                ) : null}

                <section>
                  <h3 className="text-base font-semibold text-[#222222]">
                    Booking info
                  </h3>
                  <div className="mt-3 grid gap-3 sm:grid-cols-2">
                    <DetailLine
                      label="Reservation code"
                      value={
                        detail?.reservationCode ?? selected.reservationCode
                      }
                    />
                    <DetailLine
                      label="Check-in"
                      value={formatAdminDate(
                        detail?.checkInDate ?? selected.checkInDate,
                      )}
                    />
                    <DetailLine
                      label="Check-out"
                      value={formatAdminDate(
                        detail?.checkOutDate ?? selected.checkOutDate,
                      )}
                    />
                  </div>
                </section>

                <section className="grid gap-4 lg:grid-cols-3">
                  <div>
                    <h3 className="text-base font-semibold text-[#222222]">
                      Guest
                    </h3>
                    <div className="mt-3 space-y-3">
                      <DetailLine
                        label="Name"
                        value={detail?.guest?.name ?? getGuestLabel(selected)}
                      />
                    </div>
                  </div>
                  <div>
                    <h3 className="text-base font-semibold text-[#222222]">
                      Host
                    </h3>
                    <div className="mt-3 space-y-3">
                      <DetailLine
                        label="Name"
                        value={detail?.host?.name ?? getHostLabel(selected)}
                      />
                    </div>
                  </div>
                  <div>
                    <h3 className="text-base font-semibold text-[#222222]">
                      Listing
                    </h3>
                    <div className="mt-3 space-y-3">
                      <DetailLine
                        label="Title"
                        value={
                          detail?.listing?.title ?? getListingLabel(selected)
                        }
                      />
                    </div>
                  </div>
                </section>

                <section className="grid gap-4 lg:grid-cols-2">
                  <div>
                    <h3 className="text-base font-semibold text-[#222222]">
                      Payment summary
                    </h3>
                    <div className="mt-3 grid gap-3">
                      <DetailLine
                        label="Payment status"
                        value={
                          detail?.payment?.status ?? selected.paymentStatus
                        }
                      />
                      <DetailLine
                        label="Amount"
                        value={formatCurrency(
                          detail?.payment?.amount ?? selected.totalAmount,
                          detail?.payment?.currency ?? selected.currency,
                        )}
                      />
                    </div>
                  </div>
                  <div>
                    <h3 className="text-base font-semibold text-[#222222]">
                      Refund summary
                    </h3>
                    <div className="mt-3 space-y-3">
                      {detail?.refunds?.length ? (
                        detail.refunds.map((refund) => (
                          <div
                            key={refund.refundId}
                            className="rounded-[14px] border border-[#ebebeb] bg-white p-4"
                          >
                            <div className="flex items-center justify-between gap-3">
                              <p className="text-sm font-semibold text-[#222222]">
                                {formatCurrency(refund.amount, refund.currency)}
                              </p>
                              <TextStatusPill
                                tone={
                                  refund.status === "COMPLETED" ||
                                  refund.status === "SENT"
                                    ? "success"
                                    : refund.status === "FAILED"
                                      ? "danger"
                                      : "warning"
                                }
                              >
                                {refund.status}
                              </TextStatusPill>
                            </div>
                            <p className="mt-2 text-xs text-[#6a6a6a]">
                              {refund.businessCause?.replaceAll("_", " ") ??
                                "Unknown"}{" "}
                              / {formatAdminDate(refund.createdAt)}
                            </p>
                          </div>
                        ))
                      ) : (
                        <DetailLine
                          label="Refund records"
                          value="No refund summary returned yet"
                        />
                      )}
                    </div>
                  </div>
                </section>

                <section>
                  <h3 className="text-base font-semibold text-[#222222]">
                    Timeline
                  </h3>
                  <div className="mt-4 space-y-4">
                    {timeline.map((item) => (
                      <div key={item.key} className="flex gap-3">
                        <span className="mt-1 size-2.5 rounded-full bg-[#ff385c]" />
                        <div className="min-w-0">
                          <p className="text-sm font-semibold text-[#222222]">
                            {item.label}
                          </p>
                          <p className="mt-1 text-sm leading-6 text-[#6a6a6a]">
                            {item.description ?? "No description"}
                          </p>
                          <p className="mt-1 text-xs text-[#929292]">
                            {formatAdminDate(item.occurredAt)}
                          </p>
                        </div>
                      </div>
                    ))}
                  </div>
                </section>
              </>
            ) : null}
          </div>
        </SheetContent>
      </Sheet>

      <Dialog
        open={forceCancelOpen}
        onOpenChange={(open) => {
          if (!open && !forceCancelling) {
            setForceCancelOpen(false);
            setForceCancelError(null);
          }
        }}
      >
        <DialogContent>
          <DialogHeader>
            <DialogTitle>Force cancel reservation</DialogTitle>
            <DialogDescription>
              {selected
                ? `Force cancel reservation ${getSummaryCode(selected)}? This sets the booking status to CANCELLED_BY_ADMIN.`
                : ""}
            </DialogDescription>
          </DialogHeader>
          <div className="space-y-4 py-2">
            <FieldLabel label="Reason *">
              <Input
                value={forceCancelReason}
                onChange={(event) => {
                  setForceCancelReason(event.target.value);
                  if (forceCancelError) setForceCancelError(null);
                }}
                placeholder="Required cancellation reason"
                disabled={forceCancelling}
              />
            </FieldLabel>
            <FieldLabel label="Admin note *">
              <Textarea
                value={forceCancelAdminNote}
                onChange={(event) => {
                  setForceCancelAdminNote(event.target.value);
                  if (forceCancelError) setForceCancelError(null);
                }}
                placeholder="Required internal audit note"
                className="min-h-20"
                disabled={forceCancelling}
              />
            </FieldLabel>
            <FieldLabel label="Refund amount (optional)">
              <Input
                value={forceCancelRefundAmount}
                onChange={(event) => {
                  setForceCancelRefundAmount(event.target.value);
                  if (forceCancelError) setForceCancelError(null);
                }}
                inputMode="numeric"
                placeholder="Leave empty for no refund"
                aria-invalid={forceCancelRefundInvalid || undefined}
                disabled={forceCancelling}
              />
              {forceCancelRefundAmount.trim() && forceCancelRefundInvalid ? (
                <p className="text-xs text-red-600">
                  Enter a whole number that is not above the refundable amount.
                </p>
              ) : null}
              {selected && !forceCancelRefundInvalid ? (
                <p className="text-xs text-[#6a6a6a]">
                  {forceCancelRefund.amount
                    ? `The guest will be refunded ${formatCurrency(forceCancelRefund.amount, selected.currency)}.`
                    : "The booking will be cancelled without a refund."}
                  {forceCancelRemaining !== null
                    ? ` Still refundable: ${formatCurrency(forceCancelRemaining, selected.currency)}.`
                    : ""}
                </p>
              ) : null}
            </FieldLabel>
            {forceCancelError ? (
              <div
                role="alert"
                className="rounded-[8px] border border-red-200 bg-red-50 px-3 py-2 text-sm text-red-700"
              >
                {forceCancelError}
              </div>
            ) : null}
          </div>
          <DialogFooter>
            <Button
              type="button"
              variant="outline"
              disabled={forceCancelling}
              onClick={() => {
                setForceCancelOpen(false);
                setForceCancelError(null);
              }}
            >
              Cancel
            </Button>
            <Button
              type="button"
              variant="destructive"
              disabled={
                !forceCancelReason.trim() ||
                !forceCancelAdminNote.trim() ||
                forceCancelRefundInvalid ||
                forceCancelling
              }
              onClick={() => void handleForceCancel()}
            >
              {forceCancelling
                ? "Cancelling..."
                : forceCancelRefund.amount
                  ? "Confirm force cancel"
                  : "Force cancel without refund"}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </>
  );
}
