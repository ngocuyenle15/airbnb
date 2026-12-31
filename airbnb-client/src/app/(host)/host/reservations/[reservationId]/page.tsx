"use client";

import {
  AlertTriangle,
  ArrowLeft,
  CalendarDays,
  CheckCircle2,
  Clock,
  FileText,
  Home,
  KeyRound,
  Loader2,
  MapPin,
  PawPrint,
  Receipt,
  Users,
  XCircle,
} from "lucide-react";
import Image from "next/image";
import Link from "next/link";
import { useParams, useRouter } from "next/navigation";
import { type ReactNode, useEffect, useMemo, useRef, useState } from "react";
import { useSelector } from "react-redux";
import {
  confirmHostCancellationQuote,
  getHostComplaints,
  getHostReservationDetail,
  requestHostCancellationQuote,
  respondToComplaint,
} from "@/api/endpoints/booking";
import {
  Dialog,
  DialogClose,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Skeleton } from "@/components/ui/skeleton";
import { parseJwt } from "@/lib/jwt";
import {
  isFlakyImageHost,
  resolveListingImageUrl,
  toSafeImageUrl,
} from "@/lib/safe-image-url";
import { parseBackendInstant, serverNow } from "@/lib/server-clock";
import { cn, formatCurrency, formatDate } from "@/lib/utils";
import { zonedDateTimeToInstant } from "@/lib/zoned-time";
import type { RootState } from "@/store";
import type {
  BookingStatus,
  ComplaintResponse,
  HostCancellationQuoteResponse,
  HostCancellationReasonCode,
  HostReservationDetailResponse,
} from "@/types/booking.type";
import { enumLabel, placeLabel } from "@/lib/labels";
import { backendMessage } from "@/lib/backend-messages";
import { extractApiErrorMessage } from "@/types/api.type";

const fallbackImage = "/header/home.png";
const overviewSkeletonKeys = [
  "overview-check-in",
  "overview-check-out",
  "overview-guests",
  "overview-code",
];
const guestStatSkeletonKeys = [
  "guest-adults",
  "guest-children",
  "guest-infants",
  "guest-pets",
];
const priceSkeletonKeys = [
  "price-accommodation",
  "price-cleaning",
  "price-service",
  "price-taxes",
];
const timelineSkeletonKeys = [
  "timeline-booked",
  "timeline-paid",
  "timeline-check-in",
  "timeline-final",
];
const hostCancellationReasons: HostCancellationReasonCode[] = [
  "PROPERTY_DAMAGE",
  "PERSONAL_EMERGENCY",
  "DOUBLE_BOOKING",
  "UNAVAILABLE",
  "OTHER",
];

/**
 * Skeleton shimmer dùng cho detail page.
 * Giữ nguyên kích thước từng section thật để trạng thái loading trông như nội dung đang được dựng dần,
 * thay vì một spinner rỗng làm người dùng tưởng màn hình bị đứng.
 */
function Shimmer({
  className,
  rounded = "rounded-[14px]",
}: {
  className?: string;
  rounded?: string;
}) {
  return (
    <Skeleton
      className={cn(
        "relative overflow-hidden bg-[#f2f2f2]",
        rounded,
        className,
      )}
    >
      <span
        className="absolute inset-y-0 left-0 w-1/2 -translate-x-full bg-gradient-to-r from-transparent via-white/70 to-transparent"
        style={{ animation: "airbnb-shimmer 1.8s ease-in-out infinite" }}
      />
    </Skeleton>
  );
}

function ShimmerStyles() {
  return (
    <style>{`
      @keyframes airbnb-shimmer {
        100% {
          transform: translateX(220%);
        }
      }
    `}</style>
  );
}

function formatDateTime(value?: string | null, fallback = "Chưa có") {
  if (!value) return fallback;
  const ms = parseBackendInstant(value);
  if (Number.isNaN(ms)) return fallback;

  return new Date(ms).toLocaleString("vi-VN", {
    month: "short",
    day: "numeric",
    year: "numeric",
    hour: "numeric",
    minute: "2-digit",
  });
}

function formatTime(value?: string | null, fallback = "Chưa có") {
  if (!value) return fallback;
  return value.slice(0, 5);
}

function totalGuests(reservation: HostReservationDetailResponse) {
  return (
    (reservation.numAdults ?? 0) +
    (reservation.numChildren ?? 0) +
    (reservation.numInfants ?? 0)
  );
}

function guestName(reservation: HostReservationDetailResponse) {
  return reservation.guest?.fullName || "Khách";
}

function guestInitial(reservation: HostReservationDetailResponse) {
  return guestName(reservation).slice(0, 1).toUpperCase();
}

function listingAddress(reservation: HostReservationDetailResponse) {
  const listing = reservation.listing;
  if (!listing) return "Chưa có địa chỉ";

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

function coverImage(reservation: HostReservationDetailResponse) {
  return resolveListingImageUrl(
    reservation.listing?.photos?.find((photo) => photo.isCover)?.photoUrl ??
      reservation.listing?.photos?.[0]?.photoUrl,
    fallbackImage,
  );
}

// Stay phase is derived from scheduled check-in/check-out timestamps, not manual host actions.
function parseDateTime(value?: string | null) {
  if (!value) return null;
  const ms = parseBackendInstant(value);
  return Number.isNaN(ms) ? null : new Date(ms);
}

function timeValue(value?: string | null, fallback = "00:00") {
  if (!value) return fallback;
  return value.slice(0, 5);
}

function dateAtTime(dateValue: string, time: string) {
  // Listing times are wall-clock times in the business zone, not in the browser zone.
  return zonedDateTimeToInstant(dateValue, time);
}

function scheduledCheckInAt(reservation: HostReservationDetailResponse) {
  const scheduled = parseDateTime(reservation.scheduledCheckInAt);
  if (scheduled) return scheduled;

  return dateAtTime(
    reservation.checkInDate,
    timeValue(
      reservation.listing?.checkInStartTime ??
        reservation.listing?.houseRules?.checkInFrom,
      "15:00",
    ),
  );
}

function scheduledCheckOutAt(reservation: HostReservationDetailResponse) {
  const scheduled = parseDateTime(reservation.scheduledCheckOutAt);
  if (scheduled) return scheduled;

  return dateAtTime(
    reservation.checkOutDate,
    timeValue(
      reservation.listing?.checkOutTime ??
        reservation.listing?.houseRules?.checkOutTime,
      "11:00",
    ),
  );
}

function canCancel(reservation: HostReservationDetailResponse) {
  return (
    reservation.status === "CONFIRMED" &&
    new Date(serverNow()) < scheduledCheckInAt(reservation)
  );
}

function stayPhaseMeta(reservation: HostReservationDetailResponse) {
  if (reservation.status === "PENDING_PAYMENT") {
    return {
      label: "Chờ thanh toán",
      description: "Đang chờ khách thanh toán.",
      className: "border-[#c13515]/20 bg-[#fff8f6] text-[#c13515]",
    };
  }

  if (reservation.status === "EXPIRED") {
    return {
      label: "Đã hết hạn",
      description: "Đã hết thời hạn thanh toán.",
      className: "border-[#dddddd] bg-[#f7f7f7] text-[#6a6a6a]",
    };
  }

  if (
    reservation.status === "CANCELLED_BY_GUEST" ||
    reservation.status === "CANCELLED_BY_HOST" ||
    reservation.status === "CANCELLED_BY_ADMIN"
  ) {
    return {
      label: enumLabel(reservation.status),
      description: "Lượt đặt phòng đã bị hủy.",
      className: "border-[#c13515]/20 bg-[#fff8f6] text-[#c13515]",
    };
  }

  const now = new Date(serverNow());
  const checkInAt = scheduledCheckInAt(reservation);
  const checkOutAt = scheduledCheckOutAt(reservation);

  if (now < checkInAt) {
    return {
      label: "Sắp tới",
      description: `Bắt đầu nhận phòng: ${formatDateTime(checkInAt.toISOString())}.`,
      className: "border-[#dddddd] bg-white text-[#222222]",
    };
  }

  if (now < checkOutAt) {
    return {
      label: "Đang lưu trú",
      description: `Trả phòng dự kiến: ${formatDateTime(checkOutAt.toISOString())}.`,
      className: "border-[#0f766e]/20 bg-[#f0fdfa] text-[#0f766e]",
    };
  }

  return {
    label: "Đã lưu trú",
    description: "Lượt lưu trú đã qua giờ trả phòng.",
    className: "border-[#dddddd] bg-[#f7f7f7] text-[#3f3f3f]",
  };
}

function StayPhaseBadge({
  reservation,
  size = "md",
}: {
  reservation: HostReservationDetailResponse;
  size?: "sm" | "md";
}) {
  const phase = stayPhaseMeta(reservation);
  return (
    <span
      className={cn(
        "inline-flex rounded-full border font-semibold",
        size === "sm" ? "px-2.5 py-1 text-[11px]" : "px-3 py-1 text-[11px]",
        phase.className,
      )}
    >
      {phase.label}
    </span>
  );
}

function buildOptimisticReservation(
  reservation: HostReservationDetailResponse,
  status: BookingStatus,
  reason?: string,
): HostReservationDetailResponse {
  const now = new Date().toISOString();
  const trimmedReason = reason?.trim();

  return {
    ...reservation,
    status,
    statusDisplayName: enumLabel(status),
    cancelledAt:
      status === "CANCELLED_BY_HOST"
        ? (reservation.cancelledAt ?? now)
        : reservation.cancelledAt,
    cancellationReason:
      status === "CANCELLED_BY_HOST"
        ? (trimmedReason ??
          reservation.cancellationReason ??
          "Chủ nhà đã hủy")
        : reservation.cancellationReason,
  };
}

/**
 * Map trạng thái payment thành label/badge cho host đọc nhanh.
 * Logic này không thay thế backend payment, chỉ diễn giải dữ liệu booking/payment thành UI text.
 */
function paymentStatusMeta(reservation: HostReservationDetailResponse) {
  if (reservation.status === "PENDING_PAYMENT") {
    return {
      label: "Chờ thanh toán",
      className: "border-[#c13515]/20 bg-[#fff8f6] text-[#c13515]",
    };
  }

  if (
    ["CONFIRMED", "CHECKED_IN", "CHECKED_OUT", "COMPLETED"].includes(
      reservation.status,
    )
  ) {
    return {
      label: enumLabel(reservation.payment?.paymentStatus) || "Đã thanh toán",
      className: "border-[#dddddd] bg-white text-[#222222]",
    };
  }

  if (
    reservation.status === "CANCELLED_BY_GUEST" ||
    reservation.status === "CANCELLED_BY_HOST" ||
    reservation.status === "CANCELLED_BY_ADMIN"
  ) {
    return {
      label: reservation.paidAt ? "Đang xét hoàn tiền" : "Chưa thu tiền",
      className: "border-[#dddddd] bg-[#f7f7f7] text-[#6a6a6a]",
    };
  }

  return {
    label: "Đã hết hạn",
    className: "border-[#dddddd] bg-[#f7f7f7] text-[#6a6a6a]",
  };
}

/**
 * Build timeline từ các mốc thời gian lưu trên Booking.
 * Input: reservation detail.
 * Xử lý: đánh dấu từng bước done dựa trên timestamp hoặc status hiện tại.
 * Output: danh sách step để render timeline vận hành cho host.
 */
function timelineSteps(reservation: HostReservationDetailResponse) {
  const cancelled =
    reservation.status === "CANCELLED_BY_GUEST" ||
    reservation.status === "CANCELLED_BY_HOST" ||
    reservation.status === "CANCELLED_BY_ADMIN";
  const stayActiveOrPast =
    !cancelled &&
    reservation.status !== "EXPIRED" &&
    reservation.status !== "PENDING_PAYMENT";
  const now = new Date(serverNow());
  const checkInAt = scheduledCheckInAt(reservation);
  const checkOutAt = scheduledCheckOutAt(reservation);

  return [
    {
      key: "booked",
      label: "Đã đặt",
      value: formatDateTime(reservation.createdAt),
      done: true,
    },
    {
      key: "paid",
      label: "Đã thanh toán",
      value: formatDateTime(reservation.paidAt),
      done:
        !!reservation.paidAt ||
        ["CONFIRMED", "CHECKED_IN", "CHECKED_OUT", "COMPLETED"].includes(
          reservation.status,
        ),
    },
    {
      key: "checked-in",
      label: "Bắt đầu nhận phòng",
      value: formatDateTime(checkInAt.toISOString()),
      done: stayActiveOrPast && (now >= checkInAt || !!reservation.checkedInAt),
    },
    {
      key: "checked-out",
      label: "Trả phòng",
      value: formatDateTime(checkOutAt.toISOString()),
      done:
        stayActiveOrPast && (now >= checkOutAt || !!reservation.checkedOutAt),
    },
    {
      key: "final",
      label: cancelled ? "Đã hủy" : "Đã lưu trú",
      value: cancelled
        ? formatDateTime(reservation.cancelledAt)
        : formatDateTime(checkOutAt.toISOString()),
      done:
        cancelled ||
        (stayActiveOrPast &&
          (now >= checkOutAt || reservation.status === "COMPLETED")),
      danger: cancelled,
    },
  ];
}

function Section({ title, children }: { title: string; children: ReactNode }) {
  return (
    <section className="border-b border-[#ebebeb] py-8">
      <h2 className="text-[22px] font-medium leading-[1.18] tracking-[-0.44px] text-[#222222]">
        {title}
      </h2>
      <div className="mt-6">{children}</div>
    </section>
  );
}

function SectionSkeleton({
  titleWidth = "w-52",
  children,
}: {
  titleWidth?: string;
  children: ReactNode;
}) {
  return (
    <section className="border-b border-[#ebebeb] py-8">
      <Shimmer className={cn("h-7", titleWidth)} rounded="rounded-lg" />
      <div className="mt-6">{children}</div>
    </section>
  );
}

function Fact({
  icon,
  title,
  value,
}: {
  icon: ReactNode;
  title: string;
  value: ReactNode;
}) {
  return (
    <div className="flex gap-4">
      <div className="mt-0.5 text-[#222222]">{icon}</div>
      <div>
        <p className="text-base font-semibold leading-[1.25] text-[#222222]">
          {title}
        </p>
        <div className="mt-1 text-sm leading-[1.43] text-[#6a6a6a]">
          {value}
        </div>
      </div>
    </div>
  );
}

function MoneyRow({
  label,
  amount,
  currency,
}: {
  label: string;
  amount: number;
  currency: string;
}) {
  return (
    <div className="flex items-center justify-between text-sm leading-[1.43]">
      <span className="text-[#3f3f3f]">{label}</span>
      <span className="font-medium text-[#222222]">
        {formatCurrency(amount, currency)}
      </span>
    </div>
  );
}

/**
 * Loading skeleton cho detail page mô phỏng đầy đủ layout thật:
 * hero summary, reservation overview, guest info, pricing section và timeline sidebar.
 * Component này được render khi chưa có reservation để không flash "not found" trước khi API resolve.
 */
function DetailLoadingSkeleton() {
  return (
    <main className="min-h-[calc(100vh-96px)] bg-white pb-16 text-[#222222]">
      <ShimmerStyles />
      <section className="mx-auto w-full max-w-6xl px-4 py-8 sm:px-8">
        <Shimmer className="mb-5 h-5 w-36" rounded="rounded-lg" />

        <header>
          <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
            <div className="min-w-0 flex-1">
              <Shimmer className="h-8 w-72 max-w-full" rounded="rounded-lg" />
              <div className="mt-3 flex flex-wrap items-center gap-2">
                <Shimmer className="h-4 w-36" rounded="rounded-lg" />
                <Shimmer className="h-4 w-2" rounded="rounded-full" />
                <Shimmer className="h-4 w-56 max-w-full" rounded="rounded-lg" />
              </div>
            </div>
            <div className="flex gap-2">
              <Shimmer className="h-7 w-24" rounded="rounded-full" />
              <Shimmer className="h-7 w-20" rounded="rounded-full" />
            </div>
          </div>

          <Shimmer className="mt-6 aspect-[16/9] min-h-[260px] w-full" />
        </header>

        <div className="mt-8 grid gap-10 lg:grid-cols-[minmax(0,1fr)_360px]">
          <div className="min-w-0">
            <SectionSkeleton titleWidth="w-56">
              <div className="grid gap-6 sm:grid-cols-2">
                {overviewSkeletonKeys.map((key) => (
                  <div key={key} className="flex gap-4">
                    <Shimmer className="mt-0.5 size-6" rounded="rounded-full" />
                    <div className="min-w-0 flex-1">
                      <Shimmer className="h-5 w-28" rounded="rounded-lg" />
                      <Shimmer
                        className="mt-2 h-4 w-40 max-w-full"
                        rounded="rounded-lg"
                      />
                      <Shimmer className="mt-2 h-4 w-24" rounded="rounded-lg" />
                    </div>
                  </div>
                ))}
              </div>
            </SectionSkeleton>

            <SectionSkeleton titleWidth="w-40">
              <div className="flex items-center gap-4">
                <Shimmer className="size-16" rounded="rounded-full" />
                <div className="min-w-0 flex-1">
                  <Shimmer
                    className="h-5 w-44 max-w-full"
                    rounded="rounded-lg"
                  />
                  <Shimmer
                    className="mt-2 h-4 w-64 max-w-full"
                    rounded="rounded-lg"
                  />
                </div>
              </div>

              <div className="mt-6 grid gap-4 sm:grid-cols-4">
                {guestStatSkeletonKeys.map((key) => (
                  <div
                    key={key}
                    className="rounded-[14px] border border-[#dddddd] p-4"
                  >
                    <Shimmer className="h-4 w-16" rounded="rounded-lg" />
                    <Shimmer className="mt-2 h-7 w-10" rounded="rounded-lg" />
                  </div>
                ))}
              </div>
            </SectionSkeleton>

            <SectionSkeleton titleWidth="w-28">
              <div className="max-w-xl space-y-4">
                {priceSkeletonKeys.map((key) => (
                  <div key={key} className="flex items-center justify-between">
                    <Shimmer className="h-4 w-28" rounded="rounded-lg" />
                    <Shimmer className="h-4 w-20" rounded="rounded-lg" />
                  </div>
                ))}
                <div className="flex items-center justify-between border-t border-[#dddddd] pt-4">
                  <Shimmer className="h-5 w-14" rounded="rounded-lg" />
                  <Shimmer className="h-5 w-24" rounded="rounded-lg" />
                </div>
              </div>

              <div className="mt-6 rounded-[14px] bg-[#f7f7f7] p-5">
                <Shimmer className="h-4 w-44" rounded="rounded-lg" />
                <Shimmer
                  className="mt-3 h-4 w-full max-w-md"
                  rounded="rounded-lg"
                />
              </div>
            </SectionSkeleton>
          </div>

          <aside className="lg:sticky lg:top-24 lg:self-start">
            <section className="rounded-[14px] border border-[#dddddd] bg-white p-6 shadow-[rgba(0,0,0,0.02)_0_0_0_1px,rgba(0,0,0,0.04)_0_2px_6px_0,rgba(0,0,0,0.1)_0_4px_8px_0]">
              <div className="flex items-start justify-between gap-4">
                <div>
                  <Shimmer className="h-8 w-28" rounded="rounded-lg" />
                  <Shimmer className="mt-2 h-4 w-16" rounded="rounded-lg" />
                </div>
                <Shimmer className="h-6 w-24" rounded="rounded-full" />
              </div>

              <div className="mt-5 overflow-hidden rounded-lg border border-[#222222]">
                <div className="grid grid-cols-2">
                  <div className="border-r border-[#222222] p-3">
                    <Shimmer className="h-4 w-16" rounded="rounded-lg" />
                    <Shimmer className="mt-2 h-4 w-28" rounded="rounded-lg" />
                  </div>
                  <div className="p-3">
                    <Shimmer className="h-4 w-16" rounded="rounded-lg" />
                    <Shimmer className="mt-2 h-4 w-28" rounded="rounded-lg" />
                  </div>
                </div>
                <div className="border-t border-[#222222] p-3">
                  <Shimmer className="h-4 w-14" rounded="rounded-lg" />
                  <Shimmer className="mt-2 h-4 w-32" rounded="rounded-lg" />
                </div>
              </div>

              <Shimmer className="mt-5 h-12 w-full" rounded="rounded-lg" />
              <Shimmer className="mt-3 h-12 w-full" rounded="rounded-lg" />

              <div className="mt-6 border-t border-[#ebebeb] pt-6">
                <Shimmer className="h-5 w-32" rounded="rounded-lg" />
                <div className="mt-4 space-y-4">
                  {timelineSkeletonKeys.map((key) => (
                    <div key={key} className="flex gap-3">
                      <Shimmer
                        className="mt-0.5 size-7"
                        rounded="rounded-full"
                      />
                      <div className="flex-1">
                        <Shimmer className="h-4 w-24" rounded="rounded-lg" />
                        <Shimmer
                          className="mt-2 h-4 w-36"
                          rounded="rounded-lg"
                        />
                      </div>
                    </div>
                  ))}
                </div>
              </div>
            </section>
          </aside>
        </div>
      </section>
    </main>
  );
}

/**
 * Trang chi tiết reservation cho host/admin.
 *
 * Flow tổng quát:
 * 1. Đọc `reservationId` từ route và token từ auth state.
 * 2. Gọi API detail thật; trong lúc chờ chỉ render skeleton đúng layout.
 * 3. Render thông tin guest/listing/payment/stay rules từ Booking + enrichment của backend.
 * 4. Stay lifecycle is rendered from scheduled check-in/check-out timestamps.
 * 5. Cancel uses a dedicated quote/confirm flow before moving to CANCELLED_BY_HOST.
 */
export default function HostReservationDetailPage() {
  const params = useParams<{ reservationId: string }>();
  const router = useRouter();
  const token = useSelector((state: RootState) => state.auth.token);
  const tokenRef = useRef(token);
  tokenRef.current = token;
  const userSub = useMemo(
    () => (token ? (parseJwt(token)?.sub ?? null) : null),
    [token],
  );
  const hasToken = !!token;
  const [reservation, setReservation] =
    useState<HostReservationDetailResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [savingStatus, setSavingStatus] = useState<BookingStatus | null>(null);
  const [cancelOpen, setCancelOpen] = useState(false);
  const [cancelReasonCode, setCancelReasonCode] =
    useState<HostCancellationReasonCode>("UNAVAILABLE");
  const [cancelReason, setCancelReason] = useState("");
  const [cancellationQuote, setCancellationQuote] =
    useState<HostCancellationQuoteResponse | null>(null);
  const [quoteLoading, setQuoteLoading] = useState(false);
  const [quoteError, setQuoteError] = useState("");
  const [quoteNow, setQuoteNow] = useState(() => serverNow());
  const [cancelSubmitting, setCancelSubmitting] = useState(false);
  const [successMessage, setSuccessMessage] = useState("");
  const [complaint, setComplaint] = useState<ComplaintResponse | null>(null);
  const [complaintReply, setComplaintReply] = useState("");
  const [complaintSubmitting, setComplaintSubmitting] = useState(false);
  const [complaintFeedback, setComplaintFeedback] = useState<string | null>(
    null,
  );
  const [complaintError, setComplaintError] = useState<string | null>(null);
  const reservationRequestId = useRef(0);
  const quoteRequestIdRef = useRef(0);

  useEffect(() => {
    let cancelled = false;

    async function loadReservation() {
      const currentToken = tokenRef.current;
      if (!hasToken || !currentToken || !userSub) {
        setLoading(false);
        setError("Vui lòng đăng nhập để xem lượt đặt phòng này.");
        return;
      }

      const requestId = reservationRequestId.current + 1;
      reservationRequestId.current = requestId;

      // Mỗi lần route/user đổi sẽ tạo requestId mới.
      // Response cũ chỉ được phép ghi state nếu requestId vẫn là request mới nhất.
      setLoading(true);
      setError("");
      try {
        const response = await getHostReservationDetail(
          currentToken,
          params.reservationId,
        );
        if (!cancelled && reservationRequestId.current === requestId) {
          setReservation(response.data);
        }
      } catch {
        if (!cancelled && reservationRequestId.current === requestId) {
          setError("Không tìm thấy lượt đặt phòng hoặc bạn không có quyền truy cập.");
        }
      } finally {
        if (!cancelled && reservationRequestId.current === requestId) {
          setLoading(false);
        }
      }
    }

    void loadReservation();

    return () => {
      cancelled = true;
    };
  }, [params.reservationId, hasToken, userSub]);

  useEffect(() => {
    let cancelled = false;
    const currentToken = tokenRef.current;
    if (!hasToken || !currentToken || !userSub) {
      setComplaint(null);
      return;
    }

    getHostComplaints(currentToken)
      .then((response) => {
        if (cancelled) return;
        const list = response.data ?? [];
        const matched =
          list.find((item) => item.bookingId === params.reservationId) ?? null;
        setComplaint(matched);
      })
      .catch(() => {
        if (!cancelled) setComplaint(null);
      });

    return () => {
      cancelled = true;
    };
  }, [params.reservationId, hasToken, userSub]);

  useEffect(() => {
    if (!cancelOpen || !cancellationQuote) return;
    setQuoteNow(serverNow());
    const timer = window.setInterval(() => {
      setQuoteNow(serverNow());
    }, 5000);
    return () => window.clearInterval(timer);
  }, [cancelOpen, cancellationQuote]);

  const quoteExpired = useMemo(() => {
    if (!cancellationQuote?.expiresAt) return false;
    const expiresAtMs = parseBackendInstant(cancellationQuote.expiresAt);
    return !Number.isNaN(expiresAtMs) && expiresAtMs <= quoteNow;
  }, [cancellationQuote, quoteNow]);

  const guestBreakdown = useMemo(() => {
    if (!reservation) return [];

    // Chuẩn hóa số lượng guest thành list để render card thống kê mà không lặp markup.
    return [
      { label: "Người lớn", value: reservation.numAdults ?? 0 },
      { label: "Trẻ em", value: reservation.numChildren ?? 0 },
      { label: "Em bé", value: reservation.numInfants ?? 0 },
      { label: "Thú cưng", value: reservation.numPets ?? 0 },
    ];
  }, [reservation]);

  const loadHostCancellationQuote = async (reasonCode = cancelReasonCode) => {
    const currentToken = tokenRef.current;
    if (!currentToken || !reservation) return;

    const requestId = ++quoteRequestIdRef.current;
    try {
      setQuoteLoading(true);
      setQuoteError("");
      const response = await requestHostCancellationQuote(
        currentToken,
        reservation.reservationId,
        reasonCode,
      );
      if (quoteRequestIdRef.current !== requestId) return;
      setCancellationQuote(response.data);
      setQuoteNow(serverNow());
    } catch (err) {
      if (quoteRequestIdRef.current !== requestId) return;
      setCancellationQuote(null);
      setQuoteError(
        extractApiErrorMessage(err, "Không thể tính báo giá hủy phòng.")
      );
    } finally {
      if (quoteRequestIdRef.current === requestId) {
        setQuoteLoading(false);
      }
    }
  };

  const handleSubmitComplaintResponse = async () => {
    const currentToken = tokenRef.current;
    if (!currentToken || !complaint || !complaintReply.trim()) return;

    setComplaintSubmitting(true);
    setComplaintError(null);
    setComplaintFeedback(null);
    try {
      const response = await respondToComplaint(
        currentToken,
        complaint.complaintId,
        complaintReply.trim(),
      );
      setComplaint(response.data);
      setComplaintReply("");
      setComplaintFeedback("Phản hồi của bạn đã được gửi cho khách.");
    } catch (err) {
      setComplaintError(
        extractApiErrorMessage(err, "Không thể gửi phản hồi khiếu nại.")
      );
    } finally {
      setComplaintSubmitting(false);
    }
  };

  const openCancellationDialog = () => {
    setCancelOpen(true);
    setCancellationQuote(null);
    setQuoteError("");
    void loadHostCancellationQuote();
  };

  const handleReasonCodeChange = (reasonCode: HostCancellationReasonCode) => {
    setCancelReasonCode(reasonCode);
    setCancellationQuote(null);
    setQuoteError("");
    void loadHostCancellationQuote(reasonCode);
  };

  const confirmHostCancellation = async () => {
    const currentToken = tokenRef.current;
    if (!currentToken || !reservation || !cancellationQuote || quoteExpired) {
      return;
    }

    const previousReservation = reservation;
    setCancelSubmitting(true);
    setSavingStatus("CANCELLED_BY_HOST");
    setError("");
    setSuccessMessage("");
    setReservation(
      buildOptimisticReservation(
        previousReservation,
        "CANCELLED_BY_HOST",
        cancelReason,
      ),
    );

    try {
      const response = await confirmHostCancellationQuote(
        currentToken,
        previousReservation.reservationId,
        cancellationQuote.quoteId,
        cancelReason,
      );
      setReservation(response.data);
      setSuccessMessage("Đã hủy đặt phòng và bắt đầu hoàn tiền.");
      setCancelOpen(false);
      setCancelReason("");
      setCancellationQuote(null);
    } catch (err) {
      setReservation(previousReservation);
      setQuoteError(extractApiErrorMessage(err, "Không thể hủy đặt phòng."));
    } finally {
      setSavingStatus(null);
      setCancelSubmitting(false);
    }
  };

  if (loading && !reservation) {
    return <DetailLoadingSkeleton />;
  }

  if (error && !reservation) {
    return (
      <main className="min-h-[calc(100vh-96px)] bg-white">
        <div className="mx-auto max-w-3xl px-6 py-12">
          <div className="rounded-[14px] border border-[#dddddd] bg-white p-8 text-center">
            <AlertTriangle className="mx-auto mb-4 size-10 text-[#c13515]" />
            <h1 className="text-[22px] font-medium leading-[1.18] tracking-[-0.44px] text-[#222222]">
              Không thể xem lượt đặt phòng
            </h1>
            <p className="mt-2 text-sm leading-[1.43] text-[#6a6a6a]">
              {error}
            </p>
            <Link
              href="/host/reservations"
              className="mt-6 inline-flex h-12 items-center justify-center rounded-lg bg-[#ff385c] px-6 text-base font-medium text-white"
            >
              Quay lại danh sách đặt phòng
            </Link>
          </div>
        </div>
      </main>
    );
  }

  if (!reservation) return null;

  const listing = reservation.listing;
  const payment = reservation.payment;
  const paymentStatus = paymentStatusMeta(reservation);
  const paymentTotal = Number(payment?.totalAmount ?? reservation.totalAmount);
  const accommodationAmount = Number(
    payment?.accommodationAmount ?? reservation.totalAmount,
  );
  const cleaningFee = Number(payment?.cleaningFee ?? 0);
  const serviceFee = Number(payment?.serviceFee ?? 0);
  const taxes = Number(payment?.taxes ?? 0);
  const steps = timelineSteps(reservation);
  const stayPhase = stayPhaseMeta(reservation);
  const heroImageSrc = coverImage(reservation);
  const guestAvatarSrc = toSafeImageUrl(reservation.guest?.avatarUrl);

  return (
    <main className="min-h-[calc(100vh-96px)] bg-white pb-16 text-[#222222]">
      <section className="mx-auto w-full max-w-6xl px-4 py-8 sm:px-8">
        <button
          type="button"
          onClick={() => router.push("/host/reservations")}
          className="mb-5 inline-flex items-center gap-2 text-sm font-medium leading-[1.43] text-[#222222] underline-offset-4 hover:underline"
        >
          <ArrowLeft className="size-4" />
          Quay lại danh sách đặt phòng
        </button>

        {error ? (
          <div className="mb-5 rounded-[14px] border border-[#c13515]/20 bg-[#fff8f6] p-4 text-sm font-medium text-[#c13515]">
            {error}
          </div>
        ) : null}
        {successMessage ? (
          <div className="mb-5 rounded-[14px] border border-[#dddddd] bg-[#f7f7f7] p-4 text-sm font-medium text-[#222222]">
            {successMessage}
          </div>
        ) : null}

        <header>
          <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
            <div>
              <h1 className="text-[26px] font-medium leading-[1.18] tracking-[-0.44px] text-[#222222]">
                Đặt phòng của {guestName(reservation)}
              </h1>
              <p className="mt-2 flex flex-wrap items-center gap-2 text-sm leading-[1.43] text-[#3f3f3f]">
                <span>{listing?.title ?? "Chỗ ở"}</span>
                <span aria-hidden="true">·</span>
                <span>{listingAddress(reservation)}</span>
              </p>
            </div>
            <div className="flex flex-wrap gap-2">
              <StayPhaseBadge reservation={reservation} />
              <span
                className={cn(
                  "inline-flex rounded-full border px-3 py-1 text-[11px] font-semibold",
                  paymentStatus.className,
                )}
              >
                {paymentStatus.label}
              </span>
            </div>
          </div>

          <div className="mt-6 overflow-hidden rounded-[14px] bg-[#f7f7f7]">
            <div className="relative aspect-[16/9] min-h-[260px]">
              <Image
                src={heroImageSrc}
                alt={listing?.title ?? "Đặt phòng"}
                fill
                unoptimized={
                  heroImageSrc !== fallbackImage &&
                  isFlakyImageHost(heroImageSrc)
                }
                className="object-cover"
                sizes="(max-width: 1128px) 100vw, 1080px"
                priority
              />
            </div>
          </div>
        </header>

        <div className="mt-8 grid gap-10 lg:grid-cols-[minmax(0,1fr)_360px]">
          <div className="min-w-0">
            <Section title="Tổng quan đặt phòng">
              <div className="grid gap-6 sm:grid-cols-2">
                <Fact
                  icon={<CalendarDays className="size-6" />}
                  title="Nhận phòng"
                  value={
                    <>
                      {formatDate(reservation.checkInDate)}
                      <br />
                      {formatTime(
                        listing?.checkInStartTime ??
                          listing?.houseRules?.checkInFrom,
                      )}
                    </>
                  }
                />
                <Fact
                  icon={<CalendarDays className="size-6" />}
                  title="Trả phòng"
                  value={
                    <>
                      {formatDate(reservation.checkOutDate)}
                      <br />
                      {formatTime(
                        listing?.checkOutTime ??
                          listing?.houseRules?.checkOutTime,
                      )}
                    </>
                  }
                />
                <Fact
                  icon={<Users className="size-6" />}
                  title="Khách"
                  value={`${totalGuests(reservation)} khách · ${reservation.totalNights} đêm`}
                />
                <Fact
                  icon={<Receipt className="size-6" />}
                  title="Mã đặt phòng"
                  value={reservation.reservationCode}
                />
              </div>
            </Section>

            <Section title="Thông tin khách">
              <div className="flex items-center gap-4">
                <div className="relative size-16 overflow-hidden rounded-full bg-[#f2f2f2] text-lg font-semibold text-[#222222]">
                  {guestAvatarSrc ? (
                    <Image
                      src={guestAvatarSrc}
                      alt={guestName(reservation)}
                      fill
                      className="object-cover"
                      sizes="64px"
                    />
                  ) : (
                    <div className="flex h-full w-full items-center justify-center">
                      {guestInitial(reservation)}
                    </div>
                  )}
                </div>
                <div className="min-w-0">
                  <p className="truncate text-base font-semibold leading-[1.25] text-[#222222]">
                    {guestName(reservation)}
                  </p>
                  <p className="truncate text-sm leading-[1.43] text-[#6a6a6a]">
                    {reservation.guest?.keycloakUserId ?? reservation.guestId}
                  </p>
                </div>
              </div>

              <div className="mt-6 grid gap-4 sm:grid-cols-4">
                {guestBreakdown.map((item) => (
                  <div
                    key={item.label}
                    className="rounded-[14px] border border-[#dddddd] p-4"
                  >
                    <p className="text-sm leading-[1.43] text-[#6a6a6a]">
                      {item.label}
                    </p>
                    <p className="mt-1 text-[22px] font-medium leading-[1.18] tracking-[-0.44px] text-[#222222]">
                      {item.value}
                    </p>
                  </div>
                ))}
              </div>

              {reservation.guestNotes ? (
                <div className="mt-6 rounded-[14px] bg-[#f7f7f7] p-5">
                  <p className="mb-2 flex items-center gap-2 text-base font-semibold leading-[1.25] text-[#222222]">
                    <FileText className="size-5" />
                    Ghi chú của khách
                  </p>
                  <p className="whitespace-pre-line text-sm leading-[1.43] text-[#3f3f3f]">
                    {reservation.guestNotes}
                  </p>
                </div>
              ) : null}
            </Section>

            <Section title="Thanh toán">
              <div className="max-w-xl space-y-4">
                <MoneyRow
                  label="Tiền phòng"
                  amount={accommodationAmount}
                  currency={reservation.currency}
                />
                <MoneyRow
                  label="Phí dọn dẹp"
                  amount={cleaningFee}
                  currency={reservation.currency}
                />
                <MoneyRow
                  label="Phí dịch vụ"
                  amount={serviceFee}
                  currency={reservation.currency}
                />
                <MoneyRow
                  label="Thuế"
                  amount={taxes}
                  currency={reservation.currency}
                />
                <div className="flex items-center justify-between border-t border-[#dddddd] pt-4 text-base font-semibold leading-[1.25] text-[#222222]">
                  <span>Tổng cộng</span>
                  <span>
                    {formatCurrency(paymentTotal, reservation.currency)}
                  </span>
                </div>
              </div>

              <div className="mt-6 rounded-[14px] bg-[#f7f7f7] p-5 text-sm leading-[1.43] text-[#3f3f3f]">
                <p>
                  Trạng thái thanh toán:{" "}
                  <span className="font-medium text-[#222222]">
                    {enumLabel(payment?.paymentStatus) ?? "Chưa có"}
                  </span>
                </p>
                <p className="mt-1 break-all">
                  Mã tham chiếu cổng thanh toán:{" "}
                  {payment?.providerTransactionReference ??
                    reservation.paymentIntentId ??
                    "Chưa có"}
                </p>
              </div>
            </Section>

            <Section title="Quy định lưu trú">
              <div className="grid gap-6 sm:grid-cols-3">
                <Fact
                  icon={<KeyRound className="size-6" />}
                  title="Khung giờ nhận phòng"
                  value={`${formatTime(
                    listing?.houseRules?.checkInFrom ??
                      listing?.checkInStartTime,
                  )} - ${formatTime(
                    listing?.houseRules?.checkInTo ?? listing?.checkInEndTime,
                  )}`}
                />
                <Fact
                  icon={<Clock className="size-6" />}
                  title="Trả phòng"
                  value={formatTime(
                    listing?.houseRules?.checkOutTime ?? listing?.checkOutTime,
                  )}
                />
                <Fact
                  icon={<PawPrint className="size-6" />}
                  title="Thú cưng"
                  value={
                    listing?.houseRules?.petsAllowed ? "Được phép" : "Không được phép"
                  }
                />
              </div>

              {listing?.houseRules?.additionalRules ? (
                <p className="mt-6 whitespace-pre-line text-sm leading-[1.43] text-[#3f3f3f]">
                  {listing.houseRules.additionalRules}
                </p>
              ) : null}

              {reservation.cancellationReason ? (
                <div className="mt-6 rounded-[14px] border border-[#c13515]/20 bg-[#fff8f6] p-4">
                  <p className="text-sm font-medium text-[#c13515]">
                    Lý do hủy
                  </p>
                  <p className="mt-1 text-sm leading-[1.43] text-[#3f3f3f]">
                    {backendMessage(reservation.cancellationReason)}
                  </p>
                </div>
              ) : null}
            </Section>

            {complaint ? (
              <Section title="Khiếu nại của khách">
                <div className="space-y-4 rounded-[14px] border border-[#dddddd] bg-white p-5">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <p className="text-base font-semibold text-[#222222]">
                      {enumLabel(complaint.type)}
                    </p>
                    <span className="inline-flex rounded-full border border-[#dddddd] bg-[#f7f7f7] px-3 py-1 text-xs font-semibold text-[#222222]">
                      {enumLabel(complaint.status)}
                    </span>
                  </div>
                  <p className="whitespace-pre-line text-sm leading-[1.5] text-[#3f3f3f]">
                    {complaint.description}
                  </p>
                  {complaint.evidenceUrls?.length ? (
                    <div className="space-y-1">
                      <p className="text-xs font-semibold uppercase tracking-wide text-[#6a6a6a]">
                        Bằng chứng
                      </p>
                      <ul className="space-y-1 text-sm">
                        {complaint.evidenceUrls.map((url) => {
                          const safeUrl = toSafeImageUrl(url);
                          return (
                            <li key={url} className="truncate">
                              {safeUrl ? (
                                <a
                                  href={safeUrl}
                                  target="_blank"
                                  rel="noopener noreferrer"
                                  className="text-[#222222] underline underline-offset-2"
                                >
                                  {safeUrl}
                                </a>
                              ) : (
                                <span className="text-[#6a6a6a]">{url}</span>
                              )}
                            </li>
                          );
                        })}
                      </ul>
                    </div>
                  ) : null}
                  {complaint.hostResponseDeadline ? (
                    <p className="text-xs text-[#6a6a6a]">
                      Hạn phản hồi:{" "}
                      {formatDateTime(complaint.hostResponseDeadline)}
                    </p>
                  ) : null}
                  {complaint.hostResponse ? (
                    <div className="rounded-[12px] bg-[#f7f7f7] p-4">
                      <p className="text-xs font-semibold uppercase tracking-wide text-[#6a6a6a]">
                        Phản hồi của bạn
                      </p>
                      <p className="mt-1 whitespace-pre-line text-sm text-[#222222]">
                        {complaint.hostResponse}
                      </p>
                    </div>
                  ) : null}
                  {complaint.adminDecision ? (
                    <div className="rounded-[12px] border border-[#dddddd] bg-[#fafafa] p-4 text-sm">
                      <p className="font-semibold text-[#222222]">
                        Quyết định của quản trị viên:{" "}
                        {enumLabel(complaint.adminDecision)}
                      </p>
                      {complaint.adminNote ? (
                        <p className="mt-1 text-[#3f3f3f]">
                          {complaint.adminNote}
                        </p>
                      ) : null}
                    </div>
                  ) : null}
                  {complaint.status === "WAITING_HOST_RESPONSE" ? (
                    <div className="space-y-3 border-t border-[#ebebeb] pt-4">
                      <label className="block text-sm font-medium text-[#222222]">
                        Phản hồi khiếu nại của khách
                        <textarea
                          value={complaintReply}
                          onChange={(event) =>
                            setComplaintReply(event.target.value)
                          }
                          rows={4}
                          placeholder="Giải thích cách bạn sẽ xử lý vấn đề hoặc chia sẻ thông tin liên quan..."
                          className="mt-2 w-full resize-none rounded-lg border border-[#dddddd] bg-white p-3 text-sm font-normal text-[#222222] outline-none focus:border-2 focus:border-[#222222]"
                        />
                      </label>
                      {complaintError ? (
                        <p className="text-sm font-medium text-[#c13515]">
                          {complaintError}
                        </p>
                      ) : null}
                      {complaintFeedback ? (
                        <p className="text-sm font-medium text-emerald-700">
                          {complaintFeedback}
                        </p>
                      ) : null}
                      <button
                        type="button"
                        onClick={() => void handleSubmitComplaintResponse()}
                        disabled={
                          complaintSubmitting || !complaintReply.trim()
                        }
                        className="inline-flex h-11 items-center justify-center rounded-lg bg-[#222222] px-5 text-sm font-medium text-white transition hover:bg-black disabled:opacity-50"
                      >
                        {complaintSubmitting ? (
                          <Loader2 className="mr-2 size-4 animate-spin" />
                        ) : null}
                        Gửi phản hồi
                      </button>
                    </div>
                  ) : null}
                </div>
              </Section>
            ) : null}
          </div>

          <aside className="lg:sticky lg:top-24 lg:self-start">
            <section className="rounded-[14px] border border-[#dddddd] bg-white p-6 shadow-[rgba(0,0,0,0.02)_0_0_0_1px,rgba(0,0,0,0.04)_0_2px_6px_0,rgba(0,0,0,0.1)_0_4px_8px_0]">
              <div className="flex items-start justify-between gap-4">
                <div>
                  <p className="text-[22px] font-bold leading-[1.43] text-[#222222]">
                    {formatCurrency(paymentTotal, reservation.currency)}
                  </p>
                  <p className="text-sm leading-[1.43] text-[#6a6a6a]">
                    {reservation.totalNights} đêm
                  </p>
                </div>
                <StayPhaseBadge reservation={reservation} size="sm" />
              </div>

              <div className="mt-5 overflow-hidden rounded-lg border border-[#222222]">
                <div className="grid grid-cols-2">
                  <div className="border-r border-[#222222] p-3">
                    <p className="text-xs font-bold leading-[1.33] text-[#222222]">
                      Nhận phòng
                    </p>
                    <p className="mt-1 text-sm leading-[1.43] text-[#3f3f3f]">
                      {formatDate(reservation.checkInDate)}
                    </p>
                  </div>
                  <div className="p-3">
                    <p className="text-xs font-bold leading-[1.33] text-[#222222]">
                      Trả phòng
                    </p>
                    <p className="mt-1 text-sm leading-[1.43] text-[#3f3f3f]">
                      {formatDate(reservation.checkOutDate)}
                    </p>
                  </div>
                </div>
                <div className="border-t border-[#222222] p-3">
                  <p className="text-xs font-bold leading-[1.33] text-[#222222]">
                    Khách
                  </p>
                  <p className="mt-1 text-sm leading-[1.43] text-[#3f3f3f]">
                    {totalGuests(reservation)} khách
                    {reservation.numPets ? `, ${reservation.numPets} thú cưng` : ""}
                  </p>
                </div>
              </div>

              <div className="mt-5 space-y-3">
                {canCancel(reservation) ? (
                  <button
                    type="button"
                    onClick={openCancellationDialog}
                    className="inline-flex h-12 w-full items-center justify-center rounded-lg border border-[#222222] bg-white px-6 text-base font-medium text-[#222222] transition hover:bg-[#f7f7f7]"
                  >
                    Hủy đặt phòng
                  </button>
                ) : null}

                <p className="text-center text-sm leading-[1.43] text-[#6a6a6a]">
                  {stayPhase.description}
                </p>
              </div>

              <div className="mt-6 border-t border-[#ebebeb] pt-6">
                <h3 className="text-base font-semibold leading-[1.25] text-[#222222]">
                  Tiến trình trạng thái
                </h3>
                <div className="mt-4 space-y-4">
                  {steps.map((step) => (
                    <div key={step.key} className="flex gap-3">
                      <span
                        className={cn(
                          "mt-0.5 flex size-7 shrink-0 items-center justify-center rounded-full border",
                          step.done
                            ? step.danger
                              ? "border-[#c13515] bg-[#fff8f6] text-[#c13515]"
                              : "border-[#222222] bg-[#222222] text-white"
                            : "border-[#dddddd] bg-white text-[#929292]",
                        )}
                      >
                        {step.danger ? (
                          <XCircle className="size-4" />
                        ) : (
                          <CheckCircle2 className="size-4" />
                        )}
                      </span>
                      <div>
                        <p className="text-sm font-medium leading-[1.43] text-[#222222]">
                          {step.label}
                        </p>
                        <p className="text-sm leading-[1.43] text-[#6a6a6a]">
                          {step.value}
                        </p>
                      </div>
                    </div>
                  ))}
                </div>
              </div>
            </section>

            <section className="mt-6 rounded-[14px] border border-[#dddddd] bg-white p-6">
              <div className="mb-4 flex items-center gap-3">
                <Home className="size-5 text-[#222222]" />
                <h3 className="text-base font-semibold leading-[1.25] text-[#222222]">
                  Thông tin chỗ ở
                </h3>
              </div>
              <p className="text-sm font-medium leading-[1.43] text-[#222222]">
                {listing?.title ?? "Chỗ ở"}
              </p>
              <p className="mt-1 flex items-start gap-2 text-sm leading-[1.43] text-[#6a6a6a]">
                <MapPin className="mt-0.5 size-4 shrink-0" />
                {listingAddress(reservation)}
              </p>
            </section>
          </aside>
        </div>
      </section>

      <Dialog
        open={cancelOpen}
        onOpenChange={(open) => {
          if (savingStatus !== "CANCELLED_BY_HOST") {
            setCancelOpen(open);
            if (!open) {
              setQuoteError("");
              setCancellationQuote(null);
            }
          }
        }}
      >
        <DialogContent className="max-w-lg rounded-[14px] bg-white">
          <DialogHeader className="text-left">
            <DialogTitle className="text-[22px] font-medium leading-[1.18] tracking-[-0.44px] text-[#222222]">
              Hủy đặt phòng?
            </DialogTitle>
            <DialogDescription className="mt-2 text-sm leading-[1.43] text-[#6a6a6a]">
              Thao tác này sẽ mở lại các ngày và thông báo cho khách. Chỉ dùng
              khi bạn không thể đón khách.
            </DialogDescription>
          </DialogHeader>

          <div className="text-sm font-medium leading-[1.43] text-[#222222]">
            <p>Lý do</p>
            <div className="mt-2 grid grid-cols-1 gap-2 sm:grid-cols-2">
              {hostCancellationReasons.map((code) => (
                <button
                  key={code}
                  type="button"
                  onClick={() => handleReasonCodeChange(code)}
                  disabled={quoteLoading || cancelSubmitting}
                  className={cn(
                    "rounded-lg border px-3 py-2 text-left text-sm font-medium transition",
                    cancelReasonCode === code
                      ? "border-[#222222] bg-[#f7f7f7] text-[#222222]"
                      : "border-[#dddddd] bg-white text-[#6a6a6a] hover:border-[#222222]",
                  )}
                >
                  {enumLabel(code)}
                </button>
              ))}
            </div>
          </div>

          <div className="rounded-lg border border-[#dddddd] bg-[#f7f7f7] p-4">
            {quoteLoading ? (
              <div className="flex items-center gap-2 text-sm text-[#6a6a6a]">
                <Loader2 className="size-4 animate-spin" />
                Đang tính báo giá hủy phòng...
              </div>
            ) : quoteError ? (
              <div>
                <p className="text-sm font-medium text-[#c13515]">
                  {quoteError}
                </p>
                <button
                  type="button"
                  onClick={() => loadHostCancellationQuote()}
                  className="mt-2 text-sm font-medium text-[#222222] underline underline-offset-2"
                >
                  Tính lại báo giá
                </button>
              </div>
            ) : cancellationQuote ? (
              <div className="space-y-3 text-sm">
                <div className="flex justify-between gap-4">
                  <span className="text-[#6a6a6a]">Hoàn tiền cho khách</span>
                  <span className="font-semibold text-[#222222]">
                    {formatCurrency(
                      Number(cancellationQuote.guestRefundAmount),
                      cancellationQuote.currency,
                    )}
                  </span>
                </div>
                <div className="flex justify-between gap-4">
                  <span className="text-[#6a6a6a]">Điểm phạt</span>
                  <span className="font-semibold text-[#c13515]">
                    {cancellationQuote.penaltyPoints}
                  </span>
                </div>
                <div className="border-t border-[#dddddd] pt-3">
                  <p className="font-medium text-[#222222]">Kết quả theo ngưỡng phạt</p>
                  <p className="mt-1 text-[#6a6a6a]">
                    Số lần phạt của chỗ ở trong 90 ngày:{" "}
                    {
                      cancellationQuote.thresholdResult
                        .listingActivePenaltyCount
                    }
                    /3
                  </p>
                  <p className="text-[#6a6a6a]">
                    Số lần phạt của chủ nhà trong 180 ngày:{" "}
                    {cancellationQuote.thresholdResult.hostActivePenaltyCount}
                    /5
                  </p>
                  {cancellationQuote.thresholdResult.willSuspendListing ? (
                    <p className="mt-2 font-medium text-[#c13515]">
                      Chỗ ở này sẽ bị đình chỉ 7 ngày.
                    </p>
                  ) : null}
                  {cancellationQuote.thresholdResult.willMarkHostAdminReview ? (
                    <p className="mt-2 font-medium text-[#c13515]">
                      Chủ nhà này sẽ được chuyển cho quản trị viên xem xét.
                    </p>
                  ) : null}
                </div>
                {quoteExpired ? (
                  <div className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-[#c13515]/20 bg-[#fff8f6] px-3 py-2 text-xs text-[#c13515]">
                    <span>Báo giá hủy phòng này đã hết hạn.</span>
                    <button
                      type="button"
                      onClick={() => void loadHostCancellationQuote()}
                      className="font-semibold underline underline-offset-2"
                    >
                      Làm mới báo giá
                    </button>
                  </div>
                ) : (
                  <p className="text-xs text-[#6a6a6a]">
                    Báo giá hết hạn lúc{" "}
                    {new Date(
                      parseBackendInstant(cancellationQuote.expiresAt),
                    ).toLocaleTimeString("vi-VN", {
                      hour: "numeric",
                      minute: "2-digit",
                    })}
                    .
                  </p>
                )}
              </div>
            ) : null}
          </div>

          <label className="text-sm font-medium leading-[1.43] text-[#222222]">
            Lời nhắn cho khách
            <textarea
              value={cancelReason}
              onChange={(event) => setCancelReason(event.target.value)}
              rows={4}
              placeholder="Chia sẻ ngắn gọn lý do với khách..."
              className="mt-2 w-full resize-none rounded-lg border border-[#dddddd] bg-white p-3 text-base font-normal leading-[1.5] text-[#222222] outline-none focus:border-2 focus:border-[#222222]"
            />
          </label>

          <DialogFooter>
            <DialogClose asChild>
              <button
                type="button"
                disabled={cancelSubmitting}
                className="h-12 rounded-lg border border-[#222222] bg-white px-6 text-base font-medium text-[#222222] transition hover:bg-[#f7f7f7] disabled:opacity-60"
              >
                Giữ lượt đặt phòng
              </button>
            </DialogClose>
            <button
              type="button"
              onClick={confirmHostCancellation}
              disabled={
                !cancellationQuote ||
                quoteExpired ||
                quoteLoading ||
                cancelSubmitting
              }
              className="inline-flex h-12 items-center justify-center rounded-lg bg-[#ff385c] px-6 text-base font-medium text-white transition active:bg-[#e00b41] disabled:bg-[#ffd1da]"
            >
              {cancelSubmitting ? (
                <Loader2 className="mr-2 size-4 animate-spin" />
              ) : null}
              Hủy đặt phòng
            </button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </main>
  );
}
