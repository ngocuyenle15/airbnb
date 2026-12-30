"use client";

import { isAxiosError } from "axios";
import {
  AlarmClock,
  AlertTriangle,
  ArrowLeft,
  Calendar,
  CreditCard,
  FileText,
  HelpCircle,
  Users,
} from "lucide-react";
import Image from "next/image";
import Link from "next/link";
import { useParams } from "next/navigation";
import { useEffect, useRef, useState } from "react";
import { useSelector } from "react-redux";
import {
  acceptComplaintHostResponse,
  cancelBooking,
  confirmCancellationQuote,
  createComplaint,
  escalateComplaint,
  getBookingDetail,
  getMyComplaints,
  requestCancellationQuote,
} from "@/api/endpoints/booking";
import { BookingStatusBadge } from "@/components/trips/BookingStatusBadge";
import { CancelReservationModal } from "@/components/trips/CancelReservationModal";
import { ExpiredReservationState } from "@/components/trips/ExpiredReservationState";
import { PaymentCountdownTimer } from "@/components/trips/PaymentCountdownTimer";
import { ReservationStatusBadge } from "@/components/trips/ReservationStatusBadge";
import { TripDetailSkeleton } from "@/components/trips/SkeletonLoader";
import { usePaymentCountdown } from "@/components/trips/usePaymentCountdown";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { useAuthSubject } from "@/hooks/useAuthSubject";
import { useResumePayment } from "@/hooks/useResumePayment";
import { useSingleFlight } from "@/hooks/useSingleFlight";
import {
  isFlakyImageHost,
  resolveListingImageUrl,
} from "@/lib/safe-image-url";
import { formatCurrency, formatDate } from "@/lib/utils";
import { authStorage, TRIP_NOTES_KEY_PREFIX } from "@/lib/auth-storage";
import {
  applyCancellationQuote,
  getPaymentHeadline,
  getRefundAmount,
  mapPaymentStatus,
} from "@/lib/trip-payment";
import type { RootState } from "@/store";
import { extractApiErrorMessage } from "@/types/api.type";
import type {
  BookingDetailResponse,
  BookingStatus,
  ComplaintResponse,
  ComplaintType,
  GuestCancellationQuoteResponse,
} from "@/types/booking.type";
import { parseBackendInstant, serverNow } from "@/lib/server-clock";

const fallbackImage = "/header/home.png";

function tripNotesStorageKey(userSub: string, bookingId: string) {
  // Prefix shared with purgeUserScopedStorage, which removes notes on explicit logout (S3).
  return `${TRIP_NOTES_KEY_PREFIX}${userSub}:${bookingId}`;
}

function getApiErrorMessage(error: unknown) {
  if (!isAxiosError(error)) return null;

  const data = error.response?.data as
    | { message?: string; detail?: string; error?: string }
    | undefined;

  return data?.message ?? data?.detail ?? data?.error ?? null;
}

const complaintTypes: Array<{ value: ComplaintType; label: string }> = [
  { value: "CANNOT_CHECK_IN", label: "Cannot check in" },
  { value: "NOT_AS_DESCRIBED", label: "Not as described" },
  { value: "UNCLEAN", label: "Unclean" },
  { value: "MISSING_AMENITY", label: "Missing amenity" },
  { value: "SAFETY_ISSUE", label: "Safety issue" },
];

function coverImage(booking: BookingDetailResponse) {
  const raw =
    booking.listing?.photos?.find((photo) => photo.isCover)?.photoUrl ??
    booking.listing?.photos?.[0]?.photoUrl;
  return resolveListingImageUrl(raw, fallbackImage);
}

function locationLabel(booking: BookingDetailResponse) {
  return [booking.listing?.city, booking.listing?.country]
    .filter(Boolean)
    .join(", ");
}

export default function ManageReservationPage() {
  const params = useParams<{ bookingId: string }>();
  const token = useSelector((state: RootState) => state.auth.token);
  const authStatus = useSelector((state: RootState) => state.auth.status);
  // Not the token: a silent token refresh must not reload the page or overwrite unsaved notes.
  const userSub = useAuthSubject();
  // B1: resume this booking's own payment; going through /checkout would create a new booking.
  const {
    resume: resumePayment,
    pending: resumePending,
    error: resumeError,
  } = useResumePayment(params.bookingId);
  const [booking, setBooking] = useState<BookingDetailResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [cancelOpen, setCancelOpen] = useState(false);
  const [notes, setNotes] = useState("");
  const [notesSaved, setNotesSaved] = useState(false);
  const [notesError, setNotesError] = useState("");
  const notesSavedTimeoutRef = useRef<number | null>(null);
  const [cancelRequestSent, setCancelRequestSent] = useState(false);
  const [cancellationQuote, setCancellationQuote] =
    useState<GuestCancellationQuoteResponse | null>(null);
  const [quoteLoading, setQuoteLoading] = useState(false);
  const [quoteError, setQuoteError] = useState<string | null>(null);
  const [cancelSubmitting, setCancelSubmitting] = useState(false);
  const [abandonConfirmOpen, setAbandonConfirmOpen] = useState(false);
  const quoteFlight = useSingleFlight();
  const cancelFlight = useSingleFlight();
  const complaintActionFlight = useSingleFlight();
  const [complaint, setComplaint] = useState<ComplaintResponse | null>(null);
  const [complaintType, setComplaintType] =
    useState<ComplaintType>("NOT_AS_DESCRIBED");
  const [complaintDescription, setComplaintDescription] = useState("");
  const [complaintEvidenceInput, setComplaintEvidenceInput] = useState("");
  const [complaintSubmitting, setComplaintSubmitting] = useState(false);
  const [complaintMessage, setComplaintMessage] = useState("");

  useEffect(() => {
    return () => {
      if (notesSavedTimeoutRef.current !== null) {
        window.clearTimeout(notesSavedTimeoutRef.current);
      }
    };
  }, []);

  useEffect(() => {
    if (!userSub) return;
    try {
      setNotes(
        window.localStorage.getItem(
          tripNotesStorageKey(userSub, params.bookingId),
        ) ?? "",
      );
    } catch {
      setNotes("");
    }
  }, [params.bookingId, userSub]);

  useEffect(() => {
    if (authStatus !== "ready") return;
    let cancelled = false;

    async function fetchDetail() {
      if (!userSub) {
        setLoading(false);
        setError(true);
        return;
      }

      try {
        setLoading(true);
        setError(false);
        setErrorMessage(null);
        const token = authStorage.getAccessToken();
        const [detailRes, complaintsRes] = await Promise.allSettled([
          getBookingDetail(token, params.bookingId),
          getMyComplaints(token),
        ]);
        if (detailRes.status === "rejected") {
          throw detailRes.reason;
        }
        if (!cancelled) {
          setBooking(detailRes.value.data);
          if (complaintsRes.status === "fulfilled") {
            const matching = (complaintsRes.value.data ?? []).find(
              (item) => item.bookingId === params.bookingId,
            );
            setComplaint(matching ?? null);
          }
        }
      } catch (err) {
        console.error("Failed to fetch booking detail", err);
        if (!cancelled) {
          setError(true);
          setErrorMessage(
            extractApiErrorMessage(
              err,
              "This reservation does not exist or is not available for your account.",
            ),
          );
        }
      } finally {
        if (!cancelled) setLoading(false);
      }
    }

    fetchDetail();

    return () => {
      cancelled = true;
    };
  }, [authStatus, params.bookingId, userSub]);

  const isPaymentPending = booking?.status === "PENDING_PAYMENT";
  const countdown = usePaymentCountdown(
    isPaymentPending ? booking?.expiresAt : undefined,
  );
  const isPaymentExpired = !!isPaymentPending && countdown.isExpired;
  const effectiveStatus: BookingStatus = isPaymentExpired
    ? "EXPIRED"
    : (booking?.status ?? "PENDING_PAYMENT");
  const paymentStatus = booking ? mapPaymentStatus(booking) : "pending";
  const expiresTime = booking?.expiresAt
    ? new Date(parseBackendInstant(booking.expiresAt)).toLocaleTimeString(
        "en-US",
        {
          hour: "numeric",
          minute: "2-digit",
        },
      )
    : null;

  const totalAmount = Number(booking?.payment?.totalAmount ?? 0);
  const paymentHeadline = getPaymentHeadline(booking?.payment, paymentStatus);
  const checkedInAtMs = booking?.checkedInAt
    ? parseBackendInstant(booking.checkedInAt)
    : Number.NaN;
  const scheduledCheckInAtMs = booking?.scheduledCheckInAt
    ? parseBackendInstant(booking.scheduledCheckInAt)
    : Number.NaN;
  const scheduledCheckOutAtMs = booking?.scheduledCheckOutAt
    ? parseBackendInstant(booking.scheduledCheckOutAt)
    : Number.NaN;
  const nowMs = serverNow();
  const effectiveCheckInMs = Number.isFinite(checkedInAtMs)
    ? checkedInAtMs
    : scheduledCheckInAtMs;
  const isCheckedInWindow =
    booking?.status === "CHECKED_IN" ||
    (booking?.status === "CONFIRMED" &&
      Boolean(booking?.paidAt) &&
      Number.isFinite(scheduledCheckInAtMs) &&
      Number.isFinite(scheduledCheckOutAtMs) &&
      nowMs >= scheduledCheckInAtMs &&
      nowMs < scheduledCheckOutAtMs);
  const canCreateComplaint =
    isCheckedInWindow &&
    Number.isFinite(effectiveCheckInMs) &&
    nowMs - effectiveCheckInMs <= 24 * 60 * 60 * 1000;

  const saveNotes = () => {
    if (!userSub) return;
    const notesKey = tripNotesStorageKey(userSub, params.bookingId);
    try {
      window.localStorage.setItem(notesKey, notes);
      setNotesError("");
      setNotesSaved(true);
      if (notesSavedTimeoutRef.current !== null) {
        window.clearTimeout(notesSavedTimeoutRef.current);
      }
      notesSavedTimeoutRef.current = window.setTimeout(() => {
        notesSavedTimeoutRef.current = null;
        setNotesSaved(false);
      }, 2000);
    } catch {
      setNotesSaved(false);
      setNotesError("Unable to save notes in this browser.");
    }
  };

  const loadCancellationQuote = () =>
    quoteFlight.run(async () => {
      if (!booking) return;

      try {
        setQuoteLoading(true);
        setQuoteError(null);
        const response = await requestCancellationQuote(
          token,
          booking.bookingId,
        );
        setCancellationQuote(response.data);
      } catch (err) {
        console.error("Failed to load cancellation quote", err);
        setQuoteError(
          extractApiErrorMessage(
            err,
            "Could not calculate the cancellation quote. Try again.",
          ),
        );
        setCancellationQuote(null);
      } finally {
        setQuoteLoading(false);
      }
    });

  const openCancellationModal = () => {
    setCancelOpen(true);
    setCancellationQuote(null);
    void loadCancellationQuote();
  };

  const handleCancelPendingHold = () =>
    cancelFlight.run(async () => {
      if (!booking) return;

      try {
        await cancelBooking(
          token,
          booking.bookingId,
          "Guest abandoned unpaid hold",
        );
        setBooking((current) =>
          current
            ? {
                ...current,
                status: "EXPIRED",
                statusDisplayName: "Expired",
              }
            : current,
        );
        setCancelRequestSent(true);
        setAbandonConfirmOpen(false);
      } catch (err) {
        console.error("Failed to expire pending booking", err);
        setQuoteError(
          extractApiErrorMessage(err, "Cancellation failed. Please try again."),
        );
      }
    });

  const handleCancelReservation = (reason: string, quoteId: string) =>
    cancelFlight.run(async () => {
      if (!booking) return;

      try {
        setCancelSubmitting(true);
        await confirmCancellationQuote(
          token,
          booking.bookingId,
          quoteId,
          reason,
        );
        setBooking((current) =>
          current
            ? {
                ...current,
                status: "CANCELLED_BY_GUEST",
                statusDisplayName: "Cancelled by guest",
                payment: applyCancellationQuote(
                  current.payment,
                  cancellationQuote,
                ),
              }
            : current,
        );
        setCancelRequestSent(true);
        setCancelOpen(false);
        setCancellationQuote(null);
      } catch (err) {
        console.error("Failed to cancel booking", err);
        setQuoteError(
          getApiErrorMessage(err) ??
            "Cancellation failed. Request a new quote and try again.",
        );
      } finally {
        setCancelSubmitting(false);
      }
    });

  const submitComplaint = async () => {
    if (!booking || !complaintDescription.trim()) return;

    try {
      setComplaintSubmitting(true);
      setComplaintMessage("");
      const evidenceUrls = complaintEvidenceInput
        .split(/[\n,]+/)
        .map((url) => url.trim())
        .filter((url) => /^https?:\/\//i.test(url));
      const res = await createComplaint(token, booking.bookingId, {
        type: complaintType,
        description: complaintDescription.trim(),
        ...(evidenceUrls.length > 0 ? { evidenceUrls } : {}),
      });
      setComplaint(res.data ?? null);
      setComplaintDescription("");
      setComplaintEvidenceInput("");
      setComplaintMessage(
        "Complaint submitted. The host has 24 hours to respond.",
      );
    } catch (err) {
      console.error("Failed to submit complaint", err);
      setComplaintMessage(
        extractApiErrorMessage(
          err,
          "Unable to submit complaint. You may already have an active complaint.",
        ),
      );
    } finally {
      setComplaintSubmitting(false);
    }
  };

  const handleAcceptHostResponse = () =>
    complaintActionFlight.run(async () => {
      if (!complaint) return;
      try {
        setComplaintMessage("");
        const res = await acceptComplaintHostResponse(
          token,
          complaint.complaintId,
        );
        setComplaint(res.data ?? complaint);
        setComplaintMessage("Resolution accepted. Complaint marked as resolved.");
      } catch (err) {
        console.error("Failed to accept complaint resolution", err);
        setComplaintMessage(
          extractApiErrorMessage(
            err,
            "Unable to accept host resolution. Please try again.",
          ),
        );
      }
    });

  const handleEscalateComplaint = () =>
    complaintActionFlight.run(async () => {
      if (!complaint) return;
      try {
        setComplaintMessage("");
        const res = await escalateComplaint(token, complaint.complaintId);
        setComplaint(res.data ?? complaint);
        setComplaintMessage("Complaint escalated to admin for review.");
      } catch (err) {
        console.error("Failed to escalate complaint", err);
        setComplaintMessage(
          extractApiErrorMessage(
            err,
            "Unable to escalate complaint. Please try again.",
          ),
        );
      }
    });

  if (loading) {
    return (
      <div className="min-h-screen bg-[#fafaf9]">
        <TripDetailSkeleton />
      </div>
    );
  }

  if (error || !booking) {
    return (
      <div className="min-h-screen bg-[#fafaf9]">
        <div className="mx-auto max-w-3xl px-4 py-12">
          <div className="rounded-2xl border border-slate-100 bg-white p-8 text-center shadow-sm">
            <h1 className="font-display text-2xl font-semibold text-slate-900">
              Booking not found
            </h1>
            <p className="mt-3 text-sm text-slate-500">
              {errorMessage ??
                "This reservation does not exist or is not available for your account."}
            </p>
            <Link
              href="/trips"
              className="mt-6 inline-flex rounded-full bg-slate-900 px-5 py-2.5 text-sm font-medium text-white"
            >
              Back to trips
            </Link>
          </div>
        </div>
      </div>
    );
  }

  const coverSrc = coverImage(booking);
  const totalGuests =
    (booking.numAdults ?? 0) +
    (booking.numChildren ?? 0) +
    (booking.numInfants ?? 0);
  const numPets = booking.numPets ?? 0;

  const isCancelledBooking =
    effectiveStatus === "CANCELLED_BY_GUEST" ||
    effectiveStatus === "CANCELLED_BY_HOST" ||
    effectiveStatus === "CANCELLED_BY_ADMIN" ||
    effectiveStatus === "EXPIRED";

  const paymentSummaryMeta = (() => {
    if (isPaymentPending) {
      return {
        border: "border-amber-100",
        iconBg: "bg-amber-50 text-amber-600",
        title: "Complete your payment",
        subtitle: "Complete payment to confirm this reservation.",
      };
    }
    const refundAmount = getRefundAmount(booking.payment, paymentStatus);
    const refundAmountText =
      refundAmount === null
        ? ""
        : ` Amount: ${formatCurrency(refundAmount, booking.currency)}.`;
    if (paymentStatus === "refund_pending") {
      return {
        border: "border-sky-100",
        iconBg: "bg-sky-50 text-sky-600",
        title: "Refund pending",
        subtitle: `Your refund is currently being processed.${refundAmountText}`,
      };
    }
    if (paymentStatus === "partially_refunded") {
      return {
        border: "border-sky-100",
        iconBg: "bg-sky-50 text-sky-600",
        title: "Partially refunded",
        subtitle: `A partial refund has been issued according to the cancellation policy.${refundAmountText}`,
      };
    }
    if (paymentStatus === "refunded") {
      return {
        border: "border-sky-100",
        iconBg: "bg-sky-50 text-sky-600",
        title: "Refunded",
        subtitle: `Your payment has been refunded.${refundAmountText}`,
      };
    }
    if (paymentStatus === "refund_failed") {
      return {
        border: "border-red-100",
        iconBg: "bg-red-50 text-red-600",
        title: "Refund failed",
        subtitle: `Your payment was received, but the refund could not be completed. Our support team will handle it; please do not pay again.${refundAmountText}`,
      };
    }
    if (paymentStatus === "not_refunded") {
      return {
        border: "border-slate-200",
        iconBg: "bg-slate-100 text-slate-600",
        title: "No refund",
        subtitle:
          "This reservation has been cancelled. No refund is due under the cancellation policy.",
      };
    }
    if (paymentStatus === "failed") {
      return {
        border: "border-red-100",
        iconBg: "bg-red-50 text-red-600",
        title: "Payment failed",
        subtitle: "This payment did not succeed and no charge was confirmed.",
      };
    }
    if (paymentStatus === "cancelled" || isCancelledBooking) {
      return {
        border: "border-slate-200",
        iconBg: "bg-slate-100 text-slate-600",
        title:
          effectiveStatus === "EXPIRED"
            ? "Reservation expired"
            : "Reservation cancelled",
        subtitle:
          effectiveStatus === "EXPIRED"
            ? "The payment window expired and this hold was released."
            : "This reservation has been cancelled.",
      };
    }
    return {
      border: "border-slate-100",
      iconBg: "bg-emerald-50 text-emerald-600",
      title: "Payment confirmed",
      subtitle: "Your payment has been processed successfully.",
    };
  })();

  const complaintCanRespond =
    complaint != null && complaint.status === "OPEN";
  const complaintCanEscalate =
    complaint != null && complaint.status === "OPEN";
  const complaintDeadlineLabel = complaint?.hostResponseDeadline
    ? (() => {
        const ms = parseBackendInstant(complaint.hostResponseDeadline);
        return Number.isFinite(ms)
          ? new Date(ms).toLocaleString("en-US", {
              month: "short",
              day: "numeric",
              hour: "numeric",
              minute: "2-digit",
            })
          : null;
      })()
    : null;

  return (
    <div className="min-h-screen bg-[#fafaf9]">
      <div className="mx-auto max-w-4xl px-4 py-8 sm:px-6">
        <Link
          href={`/trips/${booking.bookingId}`}
          className="group mb-6 inline-flex items-center gap-2 text-sm text-slate-500 transition-colors hover:text-slate-900"
        >
          <ArrowLeft className="h-4 w-4 transition-transform group-hover:-translate-x-1" />
          Back to trip details
        </Link>

        <div className="mb-8 flex animate-fade-in-up items-center gap-5 rounded-2xl border border-slate-100 bg-white p-5 shadow-sm">
          <div className="relative h-20 w-20 flex-shrink-0 overflow-hidden rounded-xl">
            <Image
              src={coverSrc}
              alt={booking.listing?.title ?? "Trip"}
              fill
              unoptimized={isFlakyImageHost(coverSrc)}
              className="object-cover"
              sizes="80px"
            />
          </div>
          <div className="min-w-0 flex-1">
            <h1 className="font-display mb-1 truncate text-xl font-semibold text-slate-900">
              {booking.listing?.title ?? "Trip"}
            </h1>
            <p className="text-sm text-slate-500">{locationLabel(booking)}</p>
            <div className="mt-2 flex items-center gap-2">
              <ReservationStatusBadge status={effectiveStatus} size="sm" />
              <span className="text-xs text-slate-400">
                #{booking.reservationCode}
              </span>
            </div>
          </div>
          <div className="hidden text-right sm:block">
            <p className="text-lg font-bold text-slate-900">
              {formatCurrency(paymentHeadline.amount, booking.currency)}
            </p>
            <p className="text-xs text-slate-400">{paymentHeadline.label}</p>
          </div>
        </div>

        <div className="mb-8 animate-fade-in-up-delay-1">
          {isPaymentExpired ? (
            <ExpiredReservationState />
          ) : (
            <div
              className={`rounded-2xl border bg-white p-6 shadow-sm ${paymentSummaryMeta.border}`}
            >
              <div className="mb-4 flex items-start justify-between gap-4">
                <div className="flex items-center gap-3">
                  <div
                    className={`flex h-9 w-9 items-center justify-center rounded-xl ${paymentSummaryMeta.iconBg}`}
                  >
                    <AlarmClock className="h-4 w-4" />
                  </div>
                  <div>
                    <p className="text-xs font-medium tracking-wider text-slate-400 uppercase">
                      Payment status
                    </p>
                    <h2 className="font-display font-semibold text-slate-900">
                      {paymentSummaryMeta.title}
                    </h2>
                  </div>
                </div>
                <BookingStatusBadge status={paymentStatus} size="sm" />
              </div>

              <div className="flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
                <div>
                  <p className="text-sm text-slate-600">
                    {paymentSummaryMeta.subtitle}
                  </p>
                  {isPaymentPending && expiresTime ? (
                    <p className="mt-1 text-xs text-slate-400">
                      Reservation hold ends at {expiresTime}.
                    </p>
                  ) : null}
                </div>
                {isPaymentPending ? (
                  <PaymentCountdownTimer
                    minutes={countdown.minutes}
                    seconds={countdown.seconds}
                    isCritical={countdown.isCritical}
                  />
                ) : null}
              </div>

              {isPaymentPending ? (
                <div className="mt-4 flex flex-wrap gap-2">
                  <button
                    type="button"
                    onClick={resumePayment}
                    disabled={resumePending}
                    aria-busy={resumePending}
                    className="inline-flex justify-center rounded-full bg-rose-500 px-5 py-2.5 text-sm font-medium text-white transition-colors hover:bg-rose-600 disabled:cursor-not-allowed disabled:opacity-60"
                  >
                    {resumePending
                      ? "Redirecting to VNPAY..."
                      : "Complete payment"}
                  </button>
                  {resumeError ? (
                    <p role="alert" className="w-full text-sm text-red-600">
                      {resumeError}
                    </p>
                  ) : null}
                </div>
              ) : null}
            </div>
          )}
        </div>

        <div className="grid grid-cols-1 gap-6 lg:grid-cols-2">
          <div className="animate-fade-in-up-delay-1 rounded-2xl border border-slate-100 bg-white p-6 shadow-sm">
            <div className="mb-5 flex items-center gap-3">
              <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-rose-50">
                <Calendar className="h-4 w-4 text-rose-500" />
              </div>
              <h2 className="font-display font-semibold text-slate-900">
                Reservation dates
              </h2>
            </div>
            <div className="mb-4 grid grid-cols-2 gap-3">
              <div>
                <p className="mb-2 text-xs font-medium tracking-wider text-slate-500 uppercase">
                  Check-in
                </p>
                <div className="rounded-xl border border-slate-200 bg-slate-50 p-3">
                  <p className="text-sm font-semibold text-slate-900">
                    {formatDate(booking.checkInDate)}
                  </p>
                </div>
              </div>
              <div>
                <p className="mb-2 text-xs font-medium tracking-wider text-slate-500 uppercase">
                  Check-out
                </p>
                <div className="rounded-xl border border-slate-200 bg-slate-50 p-3">
                  <p className="text-sm font-semibold text-slate-900">
                    {formatDate(booking.checkOutDate)}
                  </p>
                </div>
              </div>
            </div>
            <p className="text-xs text-slate-500">
              Online date changes are coming soon. To change dates, cancel this
              reservation and create a new booking.
            </p>
          </div>

          <div className="animate-fade-in-up-delay-1 rounded-2xl border border-slate-100 bg-white p-6 shadow-sm">
            <div className="mb-5 flex items-center justify-between gap-3">
              <div className="flex items-center gap-3">
                <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-blue-50">
                  <Users className="h-4 w-4 text-blue-500" />
                </div>
                <h2 className="font-display font-semibold text-slate-900">
                  Guest information
                </h2>
              </div>
              <span className="text-xs font-medium text-slate-500">
                {totalGuests} {totalGuests === 1 ? "guest" : "guests"}
                {numPets > 0
                  ? `, ${numPets} ${numPets === 1 ? "pet" : "pets"}`
                  : ""}
              </span>
            </div>
            <div className="mb-4 space-y-3">
              <div className="flex items-center justify-between rounded-xl bg-slate-50 px-4 py-3">
                <div>
                  <p className="text-sm font-medium text-slate-800">Adults</p>
                  <p className="text-xs text-slate-400">Age 13+</p>
                </div>
                <span className="font-semibold text-slate-900">
                  {booking.numAdults ?? 1}
                </span>
              </div>
              <div className="flex items-center justify-between rounded-xl bg-slate-50 px-4 py-3">
                <div>
                  <p className="text-sm font-medium text-slate-800">Children</p>
                  <p className="text-xs text-slate-400">Ages 2-12</p>
                </div>
                <span className="font-semibold text-slate-900">
                  {booking.numChildren ?? 0}
                </span>
              </div>
              <div className="flex items-center justify-between rounded-xl bg-slate-50 px-4 py-3">
                <div>
                  <p className="text-sm font-medium text-slate-800">Infants</p>
                  <p className="text-xs text-slate-400">Under 2</p>
                </div>
                <span className="font-semibold text-slate-900">
                  {booking.numInfants ?? 0}
                </span>
              </div>
              <div className="flex items-center justify-between rounded-xl bg-slate-50 px-4 py-3">
                <div>
                  <p className="text-sm font-medium text-slate-800">Pets</p>
                  <p className="text-xs text-slate-400">Service or allowed pets</p>
                </div>
                <span className="font-semibold text-slate-900">
                  {numPets}
                </span>
              </div>
            </div>
            <p className="text-xs text-slate-500">
              Online guest count updates are coming soon.
            </p>
          </div>

          <div className="animate-fade-in-up-delay-2 rounded-2xl border border-slate-100 bg-white p-6 shadow-sm">
            <div className="mb-5 flex items-center gap-3">
              <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-emerald-50">
                <CreditCard className="h-4 w-4 text-emerald-500" />
              </div>
              <h2 className="font-display font-semibold text-slate-900">
                Payment method
              </h2>
            </div>
            <div className="mb-4 flex items-center gap-4 rounded-xl bg-slate-50 p-4">
              <div className="flex h-8 w-12 items-center justify-center rounded-lg border border-slate-100 bg-white shadow-sm">
                <span className="text-xs font-bold text-slate-700">VN</span>
              </div>
              <div>
                <p className="text-sm font-semibold text-slate-900">
                  VNPAY payment
                </p>
                <p className="text-xs text-slate-500">
                  {booking.payment?.paymentStatus ?? "Pending"}
                </p>
              </div>
            </div>
            <div className="flex items-center justify-between rounded-xl bg-slate-50 p-3">
              <span className="text-sm text-slate-600">Total charged</span>
              <span className="font-bold text-slate-900">
                {formatCurrency(totalAmount, booking.currency)}
              </span>
            </div>
          </div>

          <div className="animate-fade-in-up-delay-2 rounded-2xl border border-slate-100 bg-white p-6 shadow-sm">
            <div className="mb-5 flex items-center gap-3">
              <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-amber-50">
                <FileText className="h-4 w-4 text-amber-500" />
              </div>
              <h2 className="font-display font-semibold text-slate-900">
                Trip notes
              </h2>
            </div>
            <textarea
              value={notes}
              onChange={(event) => setNotes(event.target.value)}
              placeholder="Add personal notes, packing lists, reminders..."
              className="mb-3 h-28 w-full resize-none rounded-xl border border-slate-200 p-3 text-sm text-slate-700 transition-all focus:border-rose-300 focus:outline-none focus:ring-2 focus:ring-rose-200"
            />
            {notesError ? (
              <p className="mb-3 text-sm text-red-600">{notesError}</p>
            ) : null}
            <button
              type="button"
              onClick={saveNotes}
              className={`w-full rounded-xl py-2.5 text-sm font-medium transition-all ${
                notesSaved
                  ? "bg-emerald-500 text-white"
                  : "bg-slate-900 text-white hover:bg-slate-800"
              }`}
            >
              {notesSaved ? "Saved" : "Save notes"}
            </button>
          </div>

          <div className="animate-fade-in-up-delay-3 rounded-2xl border border-slate-100 bg-white p-6 shadow-sm">
            <div className="mb-4 flex items-center gap-3">
              <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-purple-50">
                <HelpCircle className="h-4 w-4 text-purple-500" />
              </div>
              <h2 className="font-display font-semibold text-slate-900">
                Support
              </h2>
            </div>
            <div className="space-y-3">
              <div className="flex w-full items-center gap-3 rounded-xl bg-slate-50 p-3 text-left">
                <HelpCircle className="h-4 w-4 flex-shrink-0 text-slate-400" />
                <div>
                  <p className="text-sm font-medium text-slate-800">
                    Need help with your trip?
                  </p>
                  <p className="text-xs text-slate-500">
                    Live support chat is coming soon. For urgent check-in
                    issues, use the complaint form after check-in.
                  </p>
                </div>
              </div>
            </div>
          </div>

          {complaint ? (
            <div className="animate-fade-in-up-delay-3 rounded-2xl border border-amber-100 bg-white p-6 shadow-sm">
              <div className="mb-4 flex items-start justify-between gap-3">
                <div className="flex items-center gap-3">
                  <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-amber-50">
                    <AlertTriangle className="h-4 w-4 text-amber-600" />
                  </div>
                  <div>
                    <h2 className="font-display font-semibold text-slate-900">
                      Check-in complaint
                    </h2>
                    <p className="text-xs text-slate-500">
                      {complaintTypes.find((t) => t.value === complaint.type)
                        ?.label ?? complaint.type}
                    </p>
                  </div>
                </div>
                <span className="rounded-full bg-amber-50 px-3 py-1 text-xs font-semibold text-amber-700">
                  {complaint.status.replaceAll("_", " ")}
                </span>
              </div>

              <div className="space-y-3 text-sm">
                <div className="rounded-xl bg-slate-50 p-3">
                  <p className="text-xs font-medium text-slate-500">
                    Your description
                  </p>
                  <p className="mt-1 whitespace-pre-line text-slate-700">
                    {complaint.description}
                  </p>
                </div>

                {complaintDeadlineLabel ? (
                  <p className="text-xs text-slate-500">
                    Host response deadline: {complaintDeadlineLabel}
                  </p>
                ) : null}

                {complaint.hostResponse ? (
                  <div className="rounded-xl border border-slate-200 bg-white p-3">
                    <p className="text-xs font-medium text-slate-500">
                      Host response
                    </p>
                    <p className="mt-1 whitespace-pre-line text-slate-800">
                      {complaint.hostResponse}
                    </p>
                  </div>
                ) : null}

                {complaint.adminNote || complaint.adminDecision ? (
                  <div className="rounded-xl border border-sky-100 bg-sky-50 p-3">
                    <p className="text-xs font-medium text-sky-700">
                      Admin decision
                      {complaint.adminDecision
                        ? `: ${complaint.adminDecision.replaceAll("_", " ")}`
                        : ""}
                    </p>
                    {complaint.adminNote ? (
                      <p className="mt-1 text-slate-700">
                        {complaint.adminNote}
                      </p>
                    ) : null}
                    {typeof complaint.refundAmount === "number" &&
                    complaint.refundAmount > 0 ? (
                      <p className="mt-1 font-semibold text-emerald-700">
                        Refund:{" "}
                        {formatCurrency(
                          complaint.refundAmount,
                          booking.currency,
                        )}
                      </p>
                    ) : null}
                  </div>
                ) : null}
              </div>

              {complaintCanRespond ? (
                <div className="mt-4 flex flex-wrap gap-2">
                  {complaint.hostResponse ? (
                    <button
                      type="button"
                      onClick={() => void handleAcceptHostResponse()}
                      disabled={complaintActionFlight.pending}
                      className="flex-1 rounded-xl bg-emerald-600 px-4 py-2.5 text-sm font-medium text-white transition hover:bg-emerald-700 disabled:cursor-not-allowed disabled:opacity-60"
                    >
                      Accept resolution
                    </button>
                  ) : null}
                  {complaintCanEscalate ? (
                    <button
                      type="button"
                      onClick={() => void handleEscalateComplaint()}
                      disabled={complaintActionFlight.pending}
                      className="flex-1 rounded-xl border border-amber-300 bg-amber-50 px-4 py-2.5 text-sm font-medium text-amber-800 transition hover:bg-amber-100 disabled:cursor-not-allowed disabled:opacity-60"
                    >
                      Escalate to admin
                    </button>
                  ) : null}
                </div>
              ) : null}

              {complaintMessage ? (
                <p className="mt-3 text-sm font-medium text-slate-600">
                  {complaintMessage}
                </p>
              ) : null}
            </div>
          ) : canCreateComplaint ? (
            <div className="animate-fade-in-up-delay-3 rounded-2xl border border-amber-100 bg-white p-6 shadow-sm">
              <div className="mb-4 flex items-center gap-3">
                <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-amber-50">
                  <AlertTriangle className="h-4 w-4 text-amber-600" />
                </div>
                <div>
                  <h2 className="font-display font-semibold text-slate-900">
                    Report a check-in issue
                  </h2>
                  <p className="text-xs text-slate-500">
                    Available within 24 hours after check-in.
                  </p>
                </div>
              </div>
              <select
                value={complaintType}
                onChange={(event) =>
                  setComplaintType(event.target.value as ComplaintType)
                }
                className="mb-3 w-full rounded-xl border border-slate-200 p-3 text-sm text-slate-700 focus:border-amber-300 focus:outline-none focus:ring-2 focus:ring-amber-100"
              >
                {complaintTypes.map((type) => (
                  <option key={type.value} value={type.value}>
                    {type.label}
                  </option>
                ))}
              </select>
              <textarea
                value={complaintDescription}
                onChange={(event) =>
                  setComplaintDescription(event.target.value)
                }
                placeholder="Describe the issue clearly."
                className="mb-3 h-28 w-full resize-none rounded-xl border border-slate-200 p-3 text-sm text-slate-700 focus:border-amber-300 focus:outline-none focus:ring-2 focus:ring-amber-100"
              />
              <textarea
                value={complaintEvidenceInput}
                onChange={(event) =>
                  setComplaintEvidenceInput(event.target.value)
                }
                placeholder="Evidence photo URLs (optional, one per line or comma-separated, https://...)"
                className="mb-3 h-16 w-full resize-none rounded-xl border border-slate-200 p-3 text-xs text-slate-700 focus:border-amber-300 focus:outline-none focus:ring-2 focus:ring-amber-100"
              />
              <button
                type="button"
                onClick={submitComplaint}
                disabled={complaintSubmitting || !complaintDescription.trim()}
                className="w-full rounded-xl bg-amber-600 py-2.5 text-sm font-medium text-white transition hover:bg-amber-700 disabled:bg-amber-200"
              >
                {complaintSubmitting ? "Submitting..." : "Submit complaint"}
              </button>
              {complaintMessage ? (
                <p className="mt-3 text-sm font-medium text-slate-600">
                  {complaintMessage}
                </p>
              ) : null}
            </div>
          ) : null}

          {!isPaymentExpired &&
          (booking.status === "CONFIRMED" ||
            booking.status === "PENDING_PAYMENT") ? (
            <div className="animate-fade-in-up-delay-3 rounded-2xl border border-red-100 bg-white p-6 shadow-sm">
              <div className="mb-4 flex items-center gap-3">
                <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-red-50">
                  <AlertTriangle className="h-4 w-4 text-red-500" />
                </div>
                <h2 className="font-display font-semibold text-slate-900">
                  Cancel reservation
                </h2>
              </div>
              <p className="mb-4 text-sm text-slate-500">
                {booking.cancellationPolicy?.description}
              </p>
              {booking.status === "CONFIRMED" ? (
                // S8: only the server quote knows the real refund (policy + timing); never guess it here.
                cancellationQuote ? (
                  <div className="mb-4 rounded-xl bg-slate-50 p-3">
                    <div className="flex items-center justify-between">
                      <span className="text-sm text-slate-600">
                        Refund if you cancel now
                      </span>
                      <span className="font-bold text-emerald-600">
                        {formatCurrency(
                          Number(cancellationQuote.refundAmount),
                          cancellationQuote.currency,
                        )}
                      </span>
                    </div>
                    <p className="mt-1 text-xs text-slate-500">
                      Quote valid until{" "}
                      {new Date(
                        parseBackendInstant(cancellationQuote.expiresAt),
                      ).toLocaleTimeString("en-US", {
                        hour: "numeric",
                        minute: "2-digit",
                      })}
                    </p>
                  </div>
                ) : (
                  <div className="mb-4 rounded-xl bg-slate-50 p-3 text-sm text-slate-600">
                    <p>
                      Refund amount is calculated when you request cancellation.
                    </p>
                    <button
                      type="button"
                      onClick={() => void loadCancellationQuote()}
                      disabled={quoteLoading}
                      className="mt-2 font-medium text-slate-900 underline underline-offset-2 disabled:cursor-not-allowed disabled:opacity-50"
                    >
                      {quoteLoading ? "Calculating..." : "See refund amount"}
                    </button>
                  </div>
                )
              ) : null}
              <button
                type="button"
                onClick={
                  booking.status === "PENDING_PAYMENT"
                    ? () => setAbandonConfirmOpen(true)
                    : openCancellationModal
                }
                disabled={cancelFlight.pending}
                className="w-full rounded-xl border border-red-200 py-2.5 text-sm font-medium text-red-600 transition-all hover:bg-red-50 disabled:cursor-not-allowed disabled:opacity-60"
              >
                {cancelFlight.pending
                  ? "Cancelling..."
                  : "Cancel this reservation"}
              </button>
              {quoteError && !cancelOpen ? (
                <p className="mt-3 rounded-xl border border-red-100 bg-red-50 p-3 text-sm font-medium text-red-700">
                  {quoteError}
                </p>
              ) : null}
              {cancelRequestSent ? (
                <p className="mt-3 text-sm font-medium text-emerald-600">
                  Reservation cancelled.
                </p>
              ) : null}
            </div>
          ) : null}
        </div>
      </div>

      <CancelReservationModal
        isOpen={cancelOpen}
        policy={booking.cancellationPolicy}
        payment={booking.payment}
        quote={cancellationQuote}
        quoteLoading={quoteLoading}
        quoteError={quoteError}
        submitting={cancelSubmitting}
        onClose={() => setCancelOpen(false)}
        onRetryQuote={() => void loadCancellationQuote()}
        onConfirm={(reason, quoteId) =>
          void handleCancelReservation(reason, quoteId)
        }
      />

      <AlertDialog
        open={abandonConfirmOpen}
        onOpenChange={(open) => {
          if (!cancelFlight.pending) setAbandonConfirmOpen(open);
        }}
      >
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Cancel this reservation?</AlertDialogTitle>
            <AlertDialogDescription>
              The dates held for you are released immediately and you
              haven&apos;t been charged. This cannot be undone.
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel disabled={cancelFlight.pending}>
              Keep reservation
            </AlertDialogCancel>
            <AlertDialogAction
              disabled={cancelFlight.pending}
              onClick={(event) => {
                event.preventDefault();
                void handleCancelPendingHold();
              }}
            >
              {cancelFlight.pending ? "Cancelling..." : "Cancel reservation"}
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </div>
  );
}
