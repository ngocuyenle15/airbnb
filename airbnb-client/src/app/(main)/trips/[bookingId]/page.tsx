"use client";

import {
  ArrowLeft,
  Calendar,
  Check,
  DoorOpen,
  ExternalLink,
  FileText,
  Grid3X3,
  Hash,
  Info,
  Key,
  MapPin,
  Navigation,
  PawPrint,
  Settings,
  Star,
  Users,
  Wifi,
  X,
} from "lucide-react";
import Image from "next/image";
import Link from "next/link";
import { useParams } from "next/navigation";
import { type ReactNode, useEffect, useMemo, useState } from "react";
import { useSelector } from "react-redux";
import {
  cancelBooking,
  confirmCancellationQuote,
  getBookingDetail,
  requestCancellationQuote,
} from "@/api/endpoints/booking";
import { CancelReservationModal } from "@/components/trips/CancelReservationModal";
import { ExpiredReservationState } from "@/components/trips/ExpiredReservationState";
import { GalleryModal } from "@/components/trips/GalleryModal";
import { HostCard } from "@/components/trips/HostCard";
import { PaymentSummaryCard } from "@/components/trips/PaymentSummaryCard";
import { PendingPaymentBanner } from "@/components/trips/PendingPaymentBanner";
import { ReservationStatusBadge } from "@/components/trips/ReservationStatusBadge";
import { ReviewCard } from "@/components/trips/ReviewCard";
import { TripDetailSkeleton } from "@/components/trips/SkeletonLoader";
import { TripTimeline } from "@/components/trips/TripTimeline";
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
import { authStorage } from "@/lib/auth-storage";
import {
  isFlakyImageHost,
  resolveListingImageUrl,
} from "@/lib/safe-image-url";
import { parseBackendInstant, serverNow } from "@/lib/server-clock";
import { applyCancellationQuote, mapPaymentStatus } from "@/lib/trip-payment";
import { formatDate, getNights } from "@/lib/utils";
import type { RootState } from "@/store";
import { extractApiErrorMessage } from "@/types/api.type";
import type {
  BookingDetailResponse,
  BookingStatus,
  GuestCancellationQuoteResponse,
} from "@/types/booking.type";
import { findCancellationPolicyDetail } from "@/lib/cancellation-policy";
import { amenityLabel, placeLabel } from "@/lib/labels";
import { backendMessage } from "@/lib/backend-messages";

const fallbackImage = "/header/home.png";

const amenityIcons: Record<string, string> = {
  Pool: "🏊",
  WiFi: "📶",
  Kitchen: "🍳",
  "Air conditioning": "❄️",
  Washer: "🌀",
  "Free parking": "🅿️",
  "Hot tub": "🛁",
  "BBQ grill": "🔥",
  "Ocean view": "🌊",
  Breakfast: "☕",
  "Beach access": "🏖️",
  Surfboard: "🏄",
  Bike: "🚲",
  Balcony: "🌿",
  "City view": "🏙️",
  "Coffee maker": "☕",
  Gym: "💪",
  Concierge: "🛎️",
  "Mountain view": "⛰️",
  Fireplace: "🔥",
  Sauna: "♨️",
  "Ski-in/ski-out": "⛷️",
};

function asNumber(value: number | string | null | undefined) {
  const parsed = Number(value);
  return Number.isFinite(parsed) ? parsed : 0;
}

function formatTime(value?: string | null, fallback = "Chưa có giờ") {
  if (!value) return fallback;
  return value.slice(0, 5);
}

function parseDateTimeMs(value?: string | null) {
  if (!value) return null;
  const ms = parseBackendInstant(value);
  return Number.isFinite(ms) ? ms : null;
}

function dateAtTimeMs(date: string, time?: string | null) {
  const normalizedTime = time?.slice(0, 8) || "00:00:00";
  const ms = parseBackendInstant(`${date}T${normalizedTime}`);
  return Number.isFinite(ms) ? ms : null;
}

function scheduledCheckOutAtMs(booking: BookingDetailResponse) {
  return (
    parseDateTimeMs(booking.scheduledCheckOutAt) ??
    dateAtTimeMs(
      booking.checkOutDate,
      booking.listing?.checkOutTime ??
        booking.listing?.houseRules?.checkOutTime,
    ) ??
    dateAtTimeMs(booking.checkOutDate)
  );
}

function isPaidStayStatus(status: BookingStatus) {
  return (
    status === "CONFIRMED" ||
    status === "CHECKED_IN" ||
    status === "CHECKED_OUT" ||
    status === "COMPLETED"
  );
}

function yesNo(value?: boolean | null) {
  if (value === null || value === undefined) return "Chưa cung cấp";
  return value ? "Được phép" : "Không được phép";
}

function getAddress(booking: BookingDetailResponse) {
  const listing = booking.listing;
  if (!listing) return "";

  return [
    listing.address,
    placeLabel(listing.city),
    placeLabel(listing.state),
    placeLabel(listing.country),
    listing.postalCode,
  ]
    .filter(Boolean)
    .join(", ");
}

function getDirectionsQuery(booking: BookingDetailResponse) {
  const lat = asNumber(booking.listing?.latitude);
  const lng = asNumber(booking.listing?.longitude);
  return lat && lng ? `${lat},${lng}` : getAddress(booking);
}

function DetailItem({ label, value }: { label: string; value: ReactNode }) {
  return (
    <div className="rounded-xl bg-slate-50 p-4">
      <p className="mb-1 text-xs font-medium tracking-wider text-slate-500 uppercase">
        {label}
      </p>
      <div className="break-words text-sm font-semibold text-slate-900">
        {value}
      </div>
    </div>
  );
}

function RuleItem({
  label,
  allowed,
}: {
  label: string;
  allowed?: boolean | null;
}) {
  const isBlocked = allowed === false;
  const isMissing = allowed == null;

  return (
    <div className="flex items-center justify-between gap-3 rounded-xl bg-slate-50 px-4 py-3">
      <span className="text-sm text-slate-600">{label}</span>
      <span
        className={`inline-flex items-center gap-1.5 text-sm font-medium ${
          isBlocked ? "text-red-500" : "text-slate-900"
        }`}
      >
        {isMissing ? null : isBlocked ? (
          <X className="h-3.5 w-3.5" />
        ) : (
          <Check className="h-3.5 w-3.5" />
        )}
        {yesNo(allowed)}
      </span>
    </div>
  );
}

export default function BookingDetailPage() {
  const params = useParams<{ bookingId: string }>();
  const token = useSelector((state: RootState) => state.auth.token);
  const authStatus = useSelector((state: RootState) => state.auth.status);
  // Not the token: a silent token refresh must not reload the page and drop a review being typed.
  const userSub = useAuthSubject();
  // B1: resume this booking's own payment; going through /checkout would create a new booking.
  const {
    resume: handlePayNow,
    pending: payNowPending,
    error: payNowError,
  } = useResumePayment(params.bookingId);

  const [booking, setBooking] = useState<BookingDetailResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [galleryOpen, setGalleryOpen] = useState(false);
  const [galleryIndex, setGalleryIndex] = useState(0);
  const [cancelOpen, setCancelOpen] = useState(false);
  const [cancelRequestSent, setCancelRequestSent] = useState(false);
  const [cancellationQuote, setCancellationQuote] =
    useState<GuestCancellationQuoteResponse | null>(null);
  const [quoteLoading, setQuoteLoading] = useState(false);
  const [quoteError, setQuoteError] = useState<string | null>(null);
  const { run: runCancel, pending: cancelSubmitting } = useSingleFlight();
  const [abandonConfirmOpen, setAbandonConfirmOpen] = useState(false);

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
        const response = await getBookingDetail(
          authStorage.getAccessToken(),
          params.bookingId,
        );
        if (!cancelled) setBooking(response.data);
      } catch (err) {
        console.error("Failed to fetch booking detail", err);
        if (!cancelled) {
          setError(true);
          setErrorMessage(
            extractApiErrorMessage(
              err,
              "Lượt đặt phòng này không tồn tại hoặc tài khoản của bạn không có quyền xem.",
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
  const resolvedScheduledCheckOutAtMs = booking
    ? scheduledCheckOutAtMs(booking)
    : null;
  const canReviewStay =
    !!booking &&
    isPaidStayStatus(effectiveStatus) &&
    booking.paidAt != null &&
    resolvedScheduledCheckOutAtMs != null &&
    serverNow() >= resolvedScheduledCheckOutAtMs;

  const address = useMemo(
    () => (booking ? getAddress(booking) : ""),
    [booking],
  );
  const images = useMemo(() => {
    const urls =
      booking?.listing?.photos
        ?.map((photo) => resolveListingImageUrl(photo.photoUrl, fallbackImage))
        .filter((url): url is string => !!url) ?? [];
    return urls.length > 0 ? urls : [fallbackImage];
  }, [booking]);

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
              Không tìm thấy lượt đặt phòng
            </h1>
            <p className="mt-3 text-sm text-slate-500">
              {errorMessage ??
                "Lượt đặt phòng này không tồn tại hoặc tài khoản của bạn không có quyền xem."}
            </p>
            <Link
              href="/trips"
              className="mt-6 inline-flex rounded-full bg-slate-900 px-5 py-2.5 text-sm font-medium text-white"
            >
              Quay lại chuyến đi
            </Link>
          </div>
        </div>
      </div>
    );
  }

  const listing = booking.listing;
  const hostName = booking.host?.fullName ?? "Chủ nhà";
  const nights = getNights(booking.checkInDate, booking.checkOutDate);
  const totalGuests =
    (booking.numAdults ?? 0) +
    (booking.numChildren ?? 0) +
    (booking.numInfants ?? 0);
  const numPets = booking.numPets ?? 0;
  const showManage =
    !isPaymentExpired &&
    (booking.status === "CONFIRMED" ||
      booking.status === "PENDING_PAYMENT" ||
      booking.status === "CHECKED_IN");
  const directionsQuery = getDirectionsQuery(booking);
  const directionsUrl = `https://maps.google.com/?q=${encodeURIComponent(directionsQuery)}`;
  const checkInTime = formatTime(
    listing?.checkInStartTime ?? listing?.houseRules?.checkInFrom,
    "Sau giờ nhận phòng của chủ nhà",
  );
  const checkOutTime = formatTime(
    listing?.checkOutTime ?? listing?.houseRules?.checkOutTime,
    "Trước giờ trả phòng của chủ nhà",
  );
  const amenities = listing?.amenities ?? [];
  const rawRating = Number(booking.reviewSummary?.averageRating);
  const reviewCount = booking.reviewSummary?.reviewCount ?? 0;
  const hasRating =
    Number.isFinite(rawRating) && rawRating > 0 && reviewCount > 0;
  const rating = hasRating ? rawRating.toFixed(2) : null;
  const paymentStatus = mapPaymentStatus(booking);
  const guestBreakdown = [
    { label: "Người lớn", value: booking.numAdults ?? 0 },
    { label: "Trẻ em", value: booking.numChildren ?? 0 },
    { label: "Em bé", value: booking.numInfants ?? 0 },
    { label: "Thú cưng", value: booking.numPets ?? 0 },
  ];
  const houseRules = listing?.houseRules;
  const cancellationPolicyDetail = findCancellationPolicyDetail(
    booking.cancellationPolicy?.type,
  );
  const guideSteps = booking.accessInfo?.checkInGuide ?? [];

  const openGallery = (index: number) => {
    setGalleryIndex(index);
    setGalleryOpen(true);
  };

  const loadCancellationQuote = async () => {
    if (!booking) return;

    try {
      setQuoteLoading(true);
      setQuoteError(null);
      const response = await requestCancellationQuote(token, booking.bookingId);
      setCancellationQuote(response.data);
    } catch (err) {
      console.error("Failed to load cancellation quote", err);
      setQuoteError(
        extractApiErrorMessage(
          err,
          "Không thể tính báo giá hủy phòng. Vui lòng thử lại.",
        ),
      );
      setCancellationQuote(null);
    } finally {
      setQuoteLoading(false);
    }
  };

  const openCancellationModal = () => {
    setCancelOpen(true);
    setCancellationQuote(null);
    void loadCancellationQuote();
  };

  const handleAbandonPendingHold = async () => {
    if (!booking) return;
    const bookingId = booking.bookingId;

    try {
      // One cancel at a time: a double click used to send a second request that failed and
      // showed "Cancellation failed" although the hold was already released.
      await runCancel(async () => {
        await cancelBooking(token, bookingId, "Khách hủy giữ chỗ khi chưa thanh toán");
        setBooking((current) =>
          current
            ? {
                ...current,
                status: "EXPIRED",
                statusDisplayName: "Đã hết hạn",
              }
            : current,
        );
        setCancelRequestSent(true);
        setAbandonConfirmOpen(false);
      });
    } catch (err) {
      console.error("Failed to expire pending booking", err);
      setQuoteError(
        extractApiErrorMessage(err, "Hủy không thành công. Vui lòng thử lại."),
      );
    }
  };

  const handleCancelReservation = async (reason: string, quoteId: string) => {
    if (!booking) return;

    const bookingId = booking.bookingId;

    try {
      await runCancel(async () => {
        await confirmCancellationQuote(token, bookingId, quoteId, reason);
        setBooking((current) =>
          current
            ? {
                ...current,
                status: "CANCELLED_BY_GUEST",
                statusDisplayName: "Khách đã hủy",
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
      });
    } catch (err) {
      console.error("Failed to cancel booking", err);
      setQuoteError(
        extractApiErrorMessage(
          err,
          "Hủy không thành công. Hãy lấy báo giá mới rồi thử lại.",
        ),
      );
    }
  };

  return (
    <div className="min-h-screen bg-[#fafaf9]">
      <div className="mx-auto max-w-6xl px-4 py-8 sm:px-6">
        <div className="mb-6 animate-fade-in-up">
          <Link
            href="/trips"
            className="group mb-5 inline-flex items-center gap-2 text-sm text-slate-500 transition-colors hover:text-slate-900"
          >
            <ArrowLeft className="h-4 w-4 transition-transform group-hover:-translate-x-1" />
            Quay lại chuyến đi
          </Link>

          <div className="flex flex-wrap items-start justify-between gap-4">
            <div>
              <div className="mb-2 flex items-center gap-3">
                <h1 className="font-display text-3xl text-slate-900 sm:text-4xl">
                  {listing?.title ?? "Chi tiết chuyến đi"}
                </h1>
                <ReservationStatusBadge status={effectiveStatus} />
              </div>
              <div className="flex flex-wrap items-center gap-2 text-slate-500">
                <MapPin className="h-4 w-4 text-rose-400" />
                <span>{address || "Chưa có địa chỉ"}</span>
                {rating ? (
                  <>
                    <span className="text-slate-300">-</span>
                    <div className="flex items-center gap-1">
                      <Star className="h-3.5 w-3.5 fill-amber-400 text-amber-400" />
                      <span>{rating}</span>
                      <span className="text-slate-400">
                        ({reviewCount} đánh giá)
                      </span>
                    </div>
                  </>
                ) : null}
              </div>
            </div>

            <div className="flex flex-wrap items-center gap-2">
              {showManage ? (
                <Link
                  href={`/trips/${booking.bookingId}/manage`}
                  className="inline-flex items-center gap-1.5 rounded-full border border-slate-200 px-4 py-2 text-sm font-medium text-slate-700 transition-all hover:border-slate-300 hover:bg-white hover:text-slate-900"
                >
                  <Settings className="h-3.5 w-3.5" />
                  Quản lý
                </Link>
              ) : null}
            </div>
          </div>
        </div>

        {isPaymentPending ? (
          <div className="sticky top-20 z-30 mb-6">
            {isPaymentExpired ? (
              <ExpiredReservationState />
            ) : (
              <PendingPaymentBanner
                minutes={countdown.minutes}
                seconds={countdown.seconds}
                isCritical={countdown.isCritical}
                expiresAt={booking.expiresAt}
                onPayNow={handlePayNow}
                payNowPending={payNowPending}
                onCancel={() => setAbandonConfirmOpen(true)}
              />
            )}
            {payNowError ? (
              <div
                role="alert"
                className="mt-3 rounded-xl border border-red-100 bg-red-50 p-3 text-sm font-medium text-red-700"
              >
                {payNowError}
              </div>
            ) : null}
            {quoteError && !cancelOpen ? (
              <div className="mt-3 rounded-xl border border-red-100 bg-red-50 p-3 text-sm font-medium text-red-700">
                {quoteError}
              </div>
            ) : null}
          </div>
        ) : null}

        <div className="mb-10 grid h-72 animate-fade-in-up-delay-1 grid-cols-4 grid-rows-2 gap-2 overflow-hidden rounded-2xl sm:h-96">
          <button
            type="button"
            className="group relative col-span-2 row-span-2 cursor-pointer"
            onClick={() => openGallery(0)}
          >
            <Image
              src={images[0]}
              alt={listing?.title ?? "Ảnh chỗ ở"}
              fill
              unoptimized={isFlakyImageHost(images[0])}
              className="object-cover transition-transform duration-300 group-hover:scale-105"
              sizes="50vw"
              priority
            />
            <div className="absolute inset-0 bg-black/0 transition-colors group-hover:bg-black/10" />
          </button>
          {(() => {
            const seen = new Map<string, number>();
            return images.slice(1, 5).map((image, index) => {
              const count = (seen.get(image) ?? 0) + 1;
              seen.set(image, count);
              const itemKey = count === 1 ? image : `${image}#${count}`;
              return (
                <button
                  type="button"
                  key={itemKey}
                  className="group relative cursor-pointer overflow-hidden"
                  onClick={() => openGallery(index + 1)}
                >
                  <Image
                    src={image}
                    alt={`${listing?.title ?? "Chỗ ở"} ${index + 2}`}
                    fill
                    unoptimized={isFlakyImageHost(image)}
                    className="object-cover transition-transform duration-300 group-hover:scale-105"
                    sizes="25vw"
                  />
                  <div className="absolute inset-0 bg-black/0 transition-colors group-hover:bg-black/10" />
                  {index === 3 && images.length > 5 ? (
                    <div className="absolute inset-0 flex items-center justify-center bg-black/40">
                      <span className="flex items-center gap-1.5 font-semibold text-white">
                        <Grid3X3 className="h-4 w-4" />+{images.length - 4} ảnh khác
                      </span>
                    </div>
                  ) : null}
                </button>
              );
            });
          })()}
        </div>

        <div className="grid grid-cols-1 gap-8 lg:grid-cols-3">
          <div className="space-y-8 lg:col-span-2">
            <div className="animate-fade-in-up-delay-2 rounded-2xl border border-slate-100 bg-white p-6 shadow-sm">
              <div className="mb-5 flex items-center gap-3">
                <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-slate-100">
                  <Hash className="h-4 w-4 text-slate-700" />
                </div>
                <h2 className="font-display text-xl font-semibold text-slate-900">
                  Chi tiết đặt phòng
                </h2>
              </div>

              <div className="grid grid-cols-1 gap-4 sm:grid-cols-3">
                <div className="rounded-xl bg-slate-50 p-4">
                  <div className="mb-2 flex items-center gap-2 text-xs font-medium tracking-wider text-slate-500 uppercase">
                    <Calendar className="h-3.5 w-3.5" />
                    Nhận phòng
                  </div>
                  <p className="text-base font-semibold text-slate-900">
                    {formatDate(booking.checkInDate)}
                  </p>
                  <p className="text-sm text-slate-500">{checkInTime}</p>
                </div>
                <div className="rounded-xl bg-slate-50 p-4">
                  <div className="mb-2 flex items-center gap-2 text-xs font-medium tracking-wider text-slate-500 uppercase">
                    <Calendar className="h-3.5 w-3.5" />
                    Trả phòng
                  </div>
                  <p className="text-base font-semibold text-slate-900">
                    {formatDate(booking.checkOutDate)}
                  </p>
                  <p className="text-sm text-slate-500">{checkOutTime}</p>
                </div>
                <div className="rounded-xl bg-slate-50 p-4">
                  <div className="mb-2 flex items-center gap-2 text-xs font-medium tracking-wider text-slate-500 uppercase">
                    <Users className="h-3.5 w-3.5" />
                    Khách
                  </div>
                  <p className="text-base font-semibold text-slate-900">
                    {totalGuests} khách
                    {numPets > 0
                      ? `, ${numPets} thú cưng`
                      : ""}
                  </p>
                  <p className="text-sm text-slate-500">{nights} đêm</p>
                </div>
              </div>

              <div className="mt-6 border-t border-slate-100 pt-6">
                <div className="mb-3 flex items-center gap-2 text-sm font-semibold text-slate-900">
                  <PawPrint className="h-4 w-4 text-rose-400" />
                  Chi tiết số khách
                </div>
                <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
                  {guestBreakdown.map((item) => (
                    <div
                      key={item.label}
                      className="rounded-xl bg-slate-50 p-3"
                    >
                      <p className="text-xs text-slate-500">{item.label}</p>
                      <p className="mt-1 text-lg font-semibold text-slate-900">
                        {item.value}
                      </p>
                    </div>
                  ))}
                </div>
                {booking.guestNotes ? (
                  <div className="mt-4 rounded-xl border border-slate-100 bg-white p-4">
                    <div className="mb-2 flex items-center gap-2 text-sm font-semibold text-slate-900">
                      <FileText className="h-4 w-4 text-slate-500" />
                      Ghi chú của khách
                    </div>
                    <p className="whitespace-pre-line text-sm leading-relaxed text-slate-600">
                      {booking.guestNotes}
                    </p>
                  </div>
                ) : null}
              </div>

              <div className="mt-5 rounded-xl bg-slate-50 p-4">
                <div className="mb-2 flex items-center gap-2 text-sm font-semibold text-slate-900">
                  <Info className="h-4 w-4 text-slate-500" />
                  Địa chỉ đầy đủ
                </div>
                <p className="text-sm text-slate-600">
                  {address || "Chưa có địa chỉ"}
                </p>
              </div>
            </div>

            {effectiveStatus !== "PENDING_PAYMENT" &&
            effectiveStatus !== "EXPIRED" &&
            effectiveStatus !== "CANCELLED_BY_GUEST" &&
            effectiveStatus !== "CANCELLED_BY_HOST" &&
            effectiveStatus !== "CANCELLED_BY_ADMIN" ? (
              <div className="animate-fade-in-up-delay-2 rounded-2xl border border-rose-100 bg-gradient-to-br from-rose-50 to-orange-50 p-6">
                <div className="mb-3 flex items-center gap-3">
                  <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-rose-500">
                    <Key className="h-4 w-4 text-white" />
                  </div>
                  <h3 className="font-display font-semibold text-slate-900">
                    Hướng dẫn nhận phòng
                  </h3>
                </div>

                <div className="mb-4 grid grid-cols-1 gap-3 sm:grid-cols-2">
                  <div className="flex items-start gap-3 rounded-xl bg-white/70 p-4">
                    <Wifi className="mt-0.5 h-4 w-4 flex-shrink-0 text-slate-500" />
                    <div>
                      <p className="text-xs font-medium text-slate-500">
                        Mật khẩu wifi
                      </p>
                      <p className="font-mono text-sm font-semibold text-slate-800">
                        {booking.accessInfo?.wifiPassword ?? "Chưa được chia sẻ"}
                      </p>
                    </div>
                  </div>
                  <div className="flex items-start gap-3 rounded-xl bg-white/70 p-4">
                    <DoorOpen className="mt-0.5 h-4 w-4 flex-shrink-0 text-slate-500" />
                    <div>
                      <p className="text-xs font-medium text-slate-500">
                        Mã vào cửa
                      </p>
                      <p className="font-mono text-sm font-semibold text-slate-800">
                        {booking.accessInfo?.entryCode ?? "Chưa được chia sẻ"}
                      </p>
                    </div>
                  </div>
                </div>

                <div className="space-y-3">
                  {booking.accessInfo?.smartLockInstructions ? (
                    <div className="rounded-xl bg-white/70 p-4">
                      <p className="text-xs font-medium text-slate-500">
                        Khóa thông minh
                      </p>
                      <p className="mt-1 text-sm leading-relaxed text-slate-700">
                        {booking.accessInfo.smartLockInstructions}
                      </p>
                    </div>
                  ) : null}
                  {booking.accessInfo?.keyPickupInstructions ? (
                    <div className="rounded-xl bg-white/70 p-4">
                      <p className="text-xs font-medium text-slate-500">
                        Nhận chìa khóa
                      </p>
                      <p className="mt-1 text-sm leading-relaxed text-slate-700">
                        {booking.accessInfo.keyPickupInstructions}
                      </p>
                    </div>
                  ) : null}
                  {guideSteps.length > 0 ? (
                    <div className="rounded-xl bg-white/70 p-4">
                      <p className="mb-3 text-xs font-medium text-slate-500">
                        Hướng dẫn khi đến
                      </p>
                      <div className="space-y-3">
                        {guideSteps.map((step) => (
                          <div
                            key={`${step.stepNumber}-${step.title}`}
                            className="flex gap-3"
                          >
                            <span className="flex h-7 w-7 flex-shrink-0 items-center justify-center rounded-full bg-rose-500 text-xs font-semibold text-white">
                              {step.stepNumber}
                            </span>
                            <div>
                              <p className="text-sm font-semibold text-slate-900">
                                {backendMessage(step.title)}
                              </p>
                              <p className="mt-1 text-sm leading-relaxed text-slate-600">
                                {backendMessage(step.description)}
                              </p>
                              {step.imageUrl ? (
                                <img
                                  src={step.imageUrl}
                                  alt={backendMessage(step.title)}
                                  className="mt-2 max-h-48 w-full max-w-sm rounded-lg border border-slate-200 object-cover"
                                />
                              ) : null}
                            </div>
                          </div>
                        ))}
                      </div>
                    </div>
                  ) : (
                    <p className="rounded-xl bg-white/70 p-4 text-sm text-slate-600">
                      Chủ nhà sẽ chia sẻ hướng dẫn nhận phòng chi tiết trước khi
                      bạn đến.
                    </p>
                  )}
                </div>
              </div>
            ) : null}

            <div className="animate-fade-in-up-delay-3 rounded-2xl border border-slate-100 bg-white p-6 shadow-sm">
              <h3 className="font-display mb-4 text-lg font-semibold text-slate-900">
                Nơi này có những gì cho bạn
              </h3>
              {amenities.length > 0 ? (
                <div className="grid grid-cols-2 gap-3 sm:grid-cols-3">
                  {amenities.map((amenity) => (
                    <div
                      key={amenity.amenityId ?? amenity.name}
                      className="flex items-center gap-2 text-sm text-slate-700"
                    >
                      <span className="text-lg">
                        {amenityIcons[amenity.name ?? ""] || "✓"}
                      </span>
                      <span>{amenityLabel(amenity.name)}</span>
                    </div>
                  ))}
                </div>
              ) : (
                <p className="text-sm text-slate-500">
                  Chưa có thông tin tiện nghi cho chỗ ở này.
                </p>
              )}
            </div>

            <div className="animate-fade-in-up-delay-3 rounded-2xl border border-slate-100 bg-white p-6 shadow-sm">
              <h3 className="font-display mb-4 text-lg font-semibold text-slate-900">
                Nội quy nhà
              </h3>
              <div className="mb-4 grid grid-cols-1 gap-3 sm:grid-cols-3">
                <DetailItem
                  label="Nhận phòng từ"
                  value={formatTime(
                    houseRules?.checkInFrom ?? listing?.checkInStartTime,
                    "Chưa cung cấp",
                  )}
                />
                <DetailItem
                  label="Nhận phòng đến"
                  value={formatTime(
                    houseRules?.checkInTo ?? listing?.checkInEndTime,
                    "Chưa cung cấp",
                  )}
                />
                <DetailItem
                  label="Trả phòng"
                  value={formatTime(
                    houseRules?.checkOutTime ?? listing?.checkOutTime,
                    "Chưa cung cấp",
                  )}
                />
              </div>
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <RuleItem
                  label="Hút thuốc"
                  allowed={houseRules?.smokingAllowed}
                />
                <RuleItem label="Thú cưng" allowed={houseRules?.petsAllowed} />
                <RuleItem
                  label="Tiệc tùng"
                  allowed={houseRules?.partiesAllowed}
                />
                <RuleItem
                  label="Trẻ em"
                  allowed={houseRules?.childrenAllowed}
                />
              </div>
              {houseRules?.additionalRules ? (
                <p className="mt-4 whitespace-pre-line rounded-xl bg-slate-50 p-4 text-sm leading-relaxed text-slate-600">
                  {houseRules.additionalRules}
                </p>
              ) : null}
            </div>

            <div className="animate-fade-in-up-delay-3 rounded-2xl border border-slate-100 bg-white p-6 shadow-sm">
              <div className="mb-4 flex items-center justify-between">
                <h3 className="font-display text-lg font-semibold text-slate-900">
                  Vị trí
                </h3>
                <a
                  href={directionsUrl}
                  target="_blank"
                  rel="noopener noreferrer"
                  className="inline-flex items-center gap-1.5 text-sm font-medium text-rose-500 hover:text-rose-600"
                >
                  <Navigation className="h-3.5 w-3.5" />
                  Chỉ đường
                  <ExternalLink className="h-3 w-3" />
                </a>
              </div>
              <div className="relative flex h-52 w-full items-center justify-center overflow-hidden rounded-xl bg-gradient-to-br from-slate-100 to-slate-200">
                <iframe
                  title="Vị trí chuyến đi"
                  src={`https://www.google.com/maps?q=${encodeURIComponent(directionsQuery)}&output=embed`}
                  className="absolute inset-0 h-full w-full border-0 opacity-70"
                  loading="lazy"
                  referrerPolicy="no-referrer-when-downgrade"
                />
                <div className="pointer-events-none relative text-center">
                  <div className="mx-auto mb-2 flex h-12 w-12 items-center justify-center rounded-full bg-rose-500 shadow-lg shadow-rose-300">
                    <MapPin className="h-6 w-6 fill-white text-white" />
                  </div>
                  <p className="rounded-full bg-white/90 px-3 py-1 text-sm font-medium text-slate-700 shadow-sm">
                    {address || "Vị trí"}
                  </p>
                </div>
              </div>
            </div>

            <div className="animate-fade-in-up-delay-4 rounded-2xl border border-slate-100 bg-white p-6 shadow-sm">
              <h3 className="font-display mb-3 text-lg font-semibold text-slate-900">
                Chính sách hủy
              </h3>
              <div className="flex items-start gap-3">
                <div
                  className={`mt-2 h-2 w-2 flex-shrink-0 rounded-full ${
                    booking.cancellationPolicy?.refundable
                      ? "bg-emerald-400"
                      : "bg-red-400"
                  }`}
                />
                <div>
                  <p className="font-medium text-slate-800">
                    {cancellationPolicyDetail?.label ??
                      (booking.cancellationPolicy
                        ? "Không được hoàn tiền"
                        : "Chưa có chính sách")}
                  </p>
                  <p className="mt-1 text-sm text-slate-500">
                    {cancellationPolicyDetail?.rules.join(" ") ??
                      (booking.cancellationPolicy
                        ? "Lượt đặt phòng này không còn đủ điều kiện hoàn tiền tự động."
                        : null)}
                  </p>
                </div>
              </div>
              {!isPaymentExpired && booking.status === "CONFIRMED" ? (
                <button
                  type="button"
                  onClick={openCancellationModal}
                  className="mt-4 font-medium text-sm text-rose-500 underline underline-offset-2 transition-colors hover:text-rose-600"
                >
                  Hủy đặt phòng này
                </button>
              ) : null}
              {cancelRequestSent ? (
                <p className="mt-3 text-sm font-medium text-emerald-600">
                  Đã hủy đặt phòng.
                </p>
              ) : null}
            </div>

            {canReviewStay ? (
              <div className="animate-fade-in-up-delay-4">
                <ReviewCard hostName={hostName} bookingId={booking.bookingId} />
              </div>
            ) : null}
          </div>

          <div className="space-y-6">
            <div className="animate-fade-in-up-delay-2">
              <TripTimeline
                checkIn={booking.checkInDate}
                checkOut={booking.checkOutDate}
                scheduledCheckInAt={booking.scheduledCheckInAt}
                scheduledCheckOutAt={booking.scheduledCheckOutAt}
                status={effectiveStatus}
                checkedInAt={booking.checkedInAt}
                checkedOutAt={booking.checkedOutAt}
                completedAt={booking.completedAt}
              />
            </div>
            <div className="animate-fade-in-up-delay-3">
              <HostCard host={booking.host} />
            </div>
            <div className="animate-fade-in-up-delay-4">
              <PaymentSummaryCard
                payment={booking.payment}
                paymentStatus={paymentStatus}
                checkIn={booking.checkInDate}
                checkOut={booking.checkOutDate}
              />
            </div>
          </div>
        </div>
      </div>

      <GalleryModal
        images={images}
        title={listing?.title ?? "Ảnh chỗ ở"}
        isOpen={galleryOpen}
        initialIndex={galleryIndex}
        onClose={() => setGalleryOpen(false)}
      />

      <CancelReservationModal
        isOpen={cancelOpen}
        policy={booking.cancellationPolicy}
        payment={booking.payment}
        quote={cancellationQuote}
        quoteLoading={quoteLoading}
        quoteError={quoteError}
        submitting={cancelSubmitting}
        onClose={() => setCancelOpen(false)}
        onRetryQuote={loadCancellationQuote}
        onConfirm={handleCancelReservation}
      />

      <AlertDialog
        open={abandonConfirmOpen}
        onOpenChange={(open) => {
          if (!cancelSubmitting) setAbandonConfirmOpen(open);
        }}
      >
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Hủy đặt phòng này?</AlertDialogTitle>
            <AlertDialogDescription>
              Các ngày đang giữ cho bạn sẽ được mở lại ngay và bạn chưa bị thu
              tiền. Không thể hoàn tác thao tác này.
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel disabled={cancelSubmitting}>
              Giữ đặt phòng
            </AlertDialogCancel>
            <AlertDialogAction
              disabled={cancelSubmitting}
              onClick={(event) => {
                // Keep the dialog open until the request finishes.
                event.preventDefault();
                void handleAbandonPendingHold();
              }}
            >
              {cancelSubmitting ? "Đang hủy..." : "Hủy đặt phòng"}
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </div>
  );
}
