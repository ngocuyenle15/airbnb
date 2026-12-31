"use client";

import {
  addDays,
  addMonths,
  endOfMonth,
  format,
  parseISO,
  startOfMonth,
} from "date-fns";
import { vi } from "date-fns/locale";
import { ArrowLeft } from "lucide-react";
import Image from "next/image";
import { useRouter, useSearchParams } from "next/navigation";
import { useEffect, useState } from "react";
import type { DateRange } from "react-day-picker";
import { getListingUnavailableDates } from "@/api/endpoints/booking";
import { listingAPI, unwrapApiData } from "@/api/endpoints/listing";
import GuestSelector, {
  type GuestCounts,
} from "@/components/booking/GuestSelector";
import CardForm from "@/components/booking/payment-form";
import { Button } from "@/components/ui/button";
import { Calendar } from "@/components/ui/calendar";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { formatPrice } from "@/contants";
import { authStorage } from "@/lib/auth-storage";
import {
  findCancellationPolicyDetail,
  UNCONFIRMED_CANCELLATION_POLICY_TEXT,
} from "@/lib/cancellation-policy";
import { countNights, validateCheckoutIntent } from "@/lib/checkout-intent";
import {
  isFlakyImageHost,
  resolveListingImageUrl,
} from "@/lib/safe-image-url";
import { enumLabel, placeText } from "@/lib/labels";

// ────────────────────────────────────────────────────────────
// Types — khớp với response của listingAPI.getRoomById
// ────────────────────────────────────────────────────────────
interface Pricing {
  basePrice: number;
  currency: string;
  cleaningFee: number;
  serviceFeePercentage: number;
}

interface Photo {
  photoUrl: string;
  caption?: string;
  isCover?: boolean;
}

export interface RoomDetail {
  listingId: string;
  title: string;
  photos: Photo[];
  pricing: Pricing;
  maxGuests: number;
  city: string;
  country: string;
  numBedrooms: number;
  numBeds: number;
  numBathrooms: number;
  checkInStartTime?: string;
  checkInEndTime?: string;
  checkOutTime?: string;
  cancellationPolicyCode?: string;
  houseRules?: {
    petsAllowed?: boolean;
    checkInFrom?: string;
    checkInTo?: string;
    checkOutTime?: string;
  };
}

export interface BookingIntent {
  checkin: string;
  checkout: string;
  numberOfAdults: number;
  numberOfChildren: number;
  numberOfInfants: number;
  numberOfPets: number;
  guestCurrency: string;
}

export interface CheckoutPriceQuote {
  basePrice: number;
  discount?: number | null;
  discountType?: string | null;
  cleaningFee: number;
  serviceFee: number;
  totalPrice: number;
  nightlyPrices?: Array<{ date: string; price: number }>;
}

interface CheckoutContentProps {
  room: RoomDetail;
  bookingIntent: BookingIntent;
  initialToday: string;
  initialQuote?: CheckoutPriceQuote | null;
}

// ────────────────────────────────────────────────────────────
// Helpers
// ────────────────────────────────────────────────────────────
function formatDateRange(checkin: string, checkout: string) {
  const from = parseISO(checkin);
  const to = parseISO(checkout);
  const sameYear = from.getFullYear() === to.getFullYear();
  const sameMonth = sameYear && from.getMonth() === to.getMonth();
  const fromPattern = sameMonth
    ? "d"
    : sameYear
      ? "d 'thg' M"
      : "d 'thg' M, yyyy";
  const fromStr = format(from, fromPattern, { locale: vi });
  const toStr = format(to, "d 'thg' M, yyyy", { locale: vi });
  return `${fromStr} – ${toStr}`;
}

function guestSummary(intent: BookingIntent) {
  const parts: string[] = [];
  if (intent.numberOfAdults) parts.push(`${intent.numberOfAdults} người lớn`);
  if (intent.numberOfChildren) parts.push(`${intent.numberOfChildren} trẻ em`);
  if (intent.numberOfInfants) parts.push(`${intent.numberOfInfants} em bé`);
  if (intent.numberOfPets) parts.push(`${intent.numberOfPets} thú cưng`);
  return parts.join(", ") || "1 người lớn";
}

function toDateRange(intent: BookingIntent): DateRange {
  return {
    from: parseISO(intent.checkin),
    to: parseISO(intent.checkout),
  };
}

function toGuestCounts(intent: BookingIntent): GuestCounts {
  return {
    adults: intent.numberOfAdults,
    children: intent.numberOfChildren,
    infants: intent.numberOfInfants,
    pets: intent.numberOfPets,
  };
}

function formatTimeRange(start?: string, end?: string) {
  if (!start && !end) return "14:00 - 16:00";
  if (start && end) return `${start} - ${end}`;
  return start ?? end ?? "";
}

function buildCheckoutQuery(
  intent: BookingIntent,
  searchParams: URLSearchParams,
) {
  const params = new URLSearchParams(searchParams.toString());
  params.set("checkin", intent.checkin);
  params.set("checkout", intent.checkout);
  params.set("numberOfAdults", String(intent.numberOfAdults));
  params.set("numberOfChildren", String(intent.numberOfChildren));
  params.set("numberOfInfants", String(intent.numberOfInfants));
  params.set("numberOfPets", String(intent.numberOfPets));
  params.set("guestCurrency", intent.guestCurrency);
  return params.toString();
}

// ────────────────────────────────────────────────────────────
// Sub-components
// ────────────────────────────────────────────────────────────
function DateEditDialog({
  open,
  onOpenChange,
  value,
  initialToday,
  checkInTime,
  unavailableDates,
  onSave,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  value: BookingIntent;
  initialToday: string;
  checkInTime: string;
  unavailableDates: Date[];
  onSave: (range: DateRange) => void;
}) {
  const [draftRange, setDraftRange] = useState<DateRange | undefined>(() =>
    toDateRange(value),
  );

  useEffect(() => {
    if (open) {
      setDraftRange(toDateRange(value));
    }
  }, [open, value]);

  const canSave =
    !!draftRange?.from && !!draftRange.to && draftRange.to > draftRange.from;

  const handleOpenChange = (nextOpen: boolean) => {
    if (nextOpen) setDraftRange(toDateRange(value));
    onOpenChange(nextOpen);
  };

  return (
    <Dialog open={open} onOpenChange={handleOpenChange}>
      <DialogContent className="max-h-[calc(100vh-64px)] max-w-[calc(100%-2rem)] gap-0 overflow-hidden rounded-[32px] bg-white p-0 shadow-[0_20px_60px_rgba(0,0,0,0.18)] sm:max-w-[860px]">
        <div className="px-9 pb-5 pt-10 sm:px-12">
          <DialogHeader className="gap-5">
            <DialogTitle className="text-[32px] font-semibold tracking-tight text-zinc-900">
              Thay đổi ngày
            </DialogTitle>
            <DialogDescription className="sr-only">
              Chọn ngày nhận phòng và trả phòng cho lượt đặt này.
            </DialogDescription>
          </DialogHeader>
          <div className="mt-8 border-b border-zinc-200 pb-6">
            <p className="text-[15px] font-semibold text-zinc-500">
              Giờ nhận phòng
            </p>
            <p className="mt-1 text-[22px] font-semibold text-zinc-900">
              {checkInTime}
            </p>
          </div>

          <div className="mt-7 overflow-x-auto">
            <Calendar
              mode="range"
              excludeDisabled
              numberOfMonths={2}
              selected={draftRange}
              onSelect={setDraftRange}
              disabled={[{ before: parseISO(initialToday) }, unavailableDates]}
              locale={vi}
              className="mx-auto p-0 [--cell-size:44px] sm:[--cell-size:48px]"
              // classNames={{
              //   root: "relative w-full",
              //   months:
              //     "flex w-full flex-col gap-8 md:flex-row md:justify-between",
              //   month: "w-[316px] shrink-0 sm:w-[340px]",
              //   month_caption: "mb-3 flex h-10 items-center justify-center",
              //   caption_label: "text-[20px] font-semibold text-zinc-900",
              //   weekdays: "flex w-full",
              //   weekday:
              //     "flex h-10 w-[var(--cell-size)] flex-none items-center justify-center text-[14px] font-semibold text-zinc-500",
              //   week: "mt-2 flex w-full",
              //   day: "h-[var(--cell-size)] w-[var(--cell-size)] flex-none",
              //   button_previous:
              //     "h-9 w-9 rounded-full text-zinc-500 hover:bg-zinc-100",
              //   button_next:
              //     "h-9 w-9 rounded-full text-zinc-900 hover:bg-zinc-100",
              // }}
            />
          </div>
        </div>

        <DialogFooter className="flex-row items-center justify-between border-t border-zinc-200 px-9 py-5 sm:justify-between sm:px-12">
          <button
            type="button"
            onClick={() => setDraftRange(undefined)}
            className="text-base font-semibold text-zinc-900 underline underline-offset-2 hover:text-zinc-600"
          >
            Xóa ngày
          </button>
          <Button
            type="button"
            disabled={!canSave}
            onClick={() => {
              if (!canSave) return;
              onSave(draftRange);
            }}
            className="h-14 min-w-40 rounded-2xl bg-zinc-900 text-base font-semibold text-white hover:bg-zinc-700 disabled:bg-zinc-300 disabled:text-white"
          >
            Lưu
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

function GuestEditDialog({
  open,
  onOpenChange,
  value,
  maxGuests,
  petsAllowed,
  onSave,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  value: BookingIntent;
  maxGuests: number;
  petsAllowed: boolean;
  onSave: (guests: GuestCounts) => void;
}) {
  const [draftGuests, setDraftGuests] = useState<GuestCounts>(() =>
    toGuestCounts(value),
  );

  useEffect(() => {
    if (open) {
      setDraftGuests(toGuestCounts(value));
    }
  }, [open, value]);

  const handleOpenChange = (nextOpen: boolean) => {
    if (nextOpen) setDraftGuests(toGuestCounts(value));
    onOpenChange(nextOpen);
  };

  return (
    <Dialog open={open} onOpenChange={handleOpenChange}>
      <DialogContent className="max-h-[calc(100vh-64px)] max-w-[calc(100%-2rem)] gap-0 overflow-hidden rounded-[32px] bg-white p-0 shadow-[0_20px_60px_rgba(0,0,0,0.18)] sm:max-w-[640px]">
        <div className="px-9 pb-7 pt-10 sm:px-12">
          <DialogHeader className="gap-5">
            <DialogTitle className="text-[32px] font-semibold tracking-tight text-zinc-900">
              Thay đổi khách
            </DialogTitle>
            <DialogDescription className="max-w-[520px] text-[17px] leading-7 text-zinc-500">
              Chỗ ở này cho phép tối đa {maxGuests} khách, không tính em bé.{" "}
              {!petsAllowed && "Không được phép mang theo thú cưng."}
            </DialogDescription>
          </DialogHeader>

          <div className="mt-7">
            <GuestSelector
              value={draftGuests}
              onChange={setDraftGuests}
              maxGuests={maxGuests}
              petsAllowed={petsAllowed}
              variant="inline"
            />
          </div>
        </div>

        <DialogFooter className="flex-row items-center justify-between border-t border-zinc-200 px-9 py-5 sm:justify-between sm:px-12">
          <button
            type="button"
            onClick={() => onOpenChange(false)}
            className="text-base font-semibold text-zinc-900 hover:underline"
          >
            Hủy
          </button>
          <Button
            type="button"
            onClick={() => onSave(draftGuests)}
            className="h-14 min-w-40 rounded-2xl bg-zinc-900 text-base font-semibold text-white hover:bg-zinc-700"
          >
            Lưu
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

// ────────────────────────────────────────────────────────────
// Main
// ────────────────────────────────────────────────────────────
export default function CheckoutContent({
  room,
  bookingIntent,
  initialToday,
  initialQuote = null,
}: CheckoutContentProps) {
  const router = useRouter();
  const searchParams = useSearchParams();
  const [currentIntent, setCurrentIntent] =
    useState<BookingIntent>(bookingIntent);
  const [dateDialogOpen, setDateDialogOpen] = useState(false);
  const [guestDialogOpen, setGuestDialogOpen] = useState(false);
  const [unavailableDates, setUnavailableDates] = useState<Date[]>([]);
  const [priceQuote, setPriceQuote] = useState<CheckoutPriceQuote | null>(
    initialQuote,
  );
  // Dates the current quote was computed for; a quote for other dates must never be shown or paid.
  const [quotedDateKey, setQuotedDateKey] = useState<string | null>(
    initialQuote ? `${bookingIntent.checkin}:${bookingIntent.checkout}` : null,
  );
  const [failedDateKey, setFailedDateKey] = useState<string | null>(null);

  useEffect(() => {
    if (!room.listingId) return;
    let cancelled = false;

    const loadAvailability = async () => {
      try {
        const rangeStart = startOfMonth(new Date());
        const rangeEnd = endOfMonth(addMonths(rangeStart, 11));
        const token =
          typeof window === "undefined" ? null : authStorage.getAccessToken();
        const [bookingResult, hostCalendarResult] = await Promise.allSettled([
          getListingUnavailableDates(token, room.listingId, {
            checkIn: format(rangeStart, "yyyy-MM-dd"),
            // Checkout-exclusive range so the final night of the 12-month window is included.
            checkOut: format(addDays(rangeEnd, 1), "yyyy-MM-dd"),
          }),
          listingAPI.getAvailability(room.listingId, {
            startDate: format(rangeStart, "yyyy-MM-dd"),
            endDate: format(rangeEnd, "yyyy-MM-dd"),
          }),
        ]);
        if (cancelled) return;
        const blockedIso = new Set<string>();
        if (bookingResult.status === "fulfilled") {
          const rows =
            unwrapApiData(bookingResult.value.data)?.unavailableDates ?? [];
          for (const date of rows) {
            if (typeof date === "string" && date.length > 0) {
              blockedIso.add(date);
            }
          }
        }
        if (hostCalendarResult.status === "fulfilled") {
          const rows = unwrapApiData(hostCalendarResult.value.data) ?? [];
          for (const row of rows) {
            if (
              row &&
              row.isAvailable === false &&
              typeof row.date === "string" &&
              row.date.length > 0
            ) {
              blockedIso.add(row.date);
            }
          }
        }
        const parsed = Array.from(blockedIso)
          .map((date) => parseISO(date))
          .filter((date) => !Number.isNaN(date.getTime()));
        setUnavailableDates(parsed);
      } catch {
        // Keep calendar usable if availability lookup fails.
      }
    };

    void loadAvailability();

    return () => {
      cancelled = true;
    };
  }, [room.listingId]);

  // ── Tính giá từ data server — không thể fake ─────────────
  const rawNights = countNights(currentIntent.checkin, currentIntent.checkout);
  // Never price a negative or NaN stay; submission is blocked by intentValid anyway.
  const nights = rawNights > 0 ? rawNights : 0;
  const { basePrice, cleaningFee, currency } = room.pricing;
  const serviceFeePercentage = room.pricing.serviceFeePercentage ?? 15;
  const fallbackSubtotal = basePrice * nights;
  const fallbackServiceFee = (fallbackSubtotal * serviceFeePercentage) / 100;
  const fallbackTotal = fallbackSubtotal + cleaningFee + fallbackServiceFee;
  const dateKey = `${currentIntent.checkin}:${currentIntent.checkout}`;
  const activeQuote = quotedDateKey === dateKey ? priceQuote : null;
  const quoteReady = activeQuote !== null;
  const quoteFailed = !quoteReady && failedDateKey === dateKey;
  const checkInTime = formatTimeRange(
    room.checkInStartTime ?? room.houseRules?.checkInFrom,
    room.checkInEndTime ?? room.houseRules?.checkInTo,
  );
  const petsAllowed = !!room.houseRules?.petsAllowed;
  const cancellationPolicy = findCancellationPolicyDetail(
    room.cancellationPolicyCode,
  );
  const intentErrors = validateCheckoutIntent(
    currentIntent,
    {
      maxGuests: room.maxGuests,
      petsAllowed,
      currency,
    },
    initialToday,
  );
  const intentValid = intentErrors.length === 0;

  useEffect(() => {
    if (!room.listingId || !intentValid || nights <= 0) return;
    if (quoteReady || quoteFailed) return;

    let cancelled = false;
    const loadQuote = async () => {
      try {
        const res = await listingAPI.getPriceQuote(
          room.listingId,
          currentIntent.checkin,
          currentIntent.checkout,
        );
        if (cancelled) return;
        const quoteData = unwrapApiData(res.data);
        if (
          quoteData &&
          typeof quoteData.totalPrice === "number" &&
          Number.isFinite(quoteData.totalPrice)
        ) {
          setPriceQuote(quoteData);
          setQuotedDateKey(dateKey);
          setFailedDateKey(null);
        } else {
          setFailedDateKey(dateKey);
        }
      } catch {
        if (!cancelled) setFailedDateKey(dateKey);
      }
    };

    void loadQuote();

    return () => {
      cancelled = true;
    };
  }, [
    room.listingId,
    currentIntent.checkin,
    currentIntent.checkout,
    dateKey,
    intentValid,
    nights,
    quoteFailed,
    quoteReady,
  ]);

  const subtotal = activeQuote
    ? Number(activeQuote.basePrice)
    : fallbackSubtotal;
  const discount = activeQuote ? Number(activeQuote.discount ?? 0) : 0;
  const discountType = activeQuote?.discountType ?? null;
  const displayedCleaningFee = activeQuote
    ? Number(activeQuote.cleaningFee)
    : cleaningFee;
  const serviceFee = activeQuote
    ? Number(activeQuote.serviceFee)
    : fallbackServiceFee;
  const total = activeQuote ? Number(activeQuote.totalPrice) : fallbackTotal;

  const updateIntent = (nextIntent: BookingIntent) => {
    setCurrentIntent(nextIntent);
    const query = buildCheckoutQuery(
      nextIntent,
      new URLSearchParams(searchParams.toString()),
    );
    router.replace(`/checkout/${room.listingId}?${query}`, { scroll: false });
  };

  const handleSaveDates = (range: DateRange) => {
    if (!range.from || !range.to || range.to <= range.from) return;

    updateIntent({
      ...currentIntent,
      checkin: format(range.from, "yyyy-MM-dd"),
      checkout: format(range.to, "yyyy-MM-dd"),
    });
    setDateDialogOpen(false);
  };

  const handleSaveGuests = (guests: GuestCounts) => {
    updateIntent({
      ...currentIntent,
      numberOfAdults: guests.adults,
      numberOfChildren: guests.children,
      numberOfInfants: guests.infants,
      numberOfPets: petsAllowed ? guests.pets : 0,
    });
    setGuestDialogOpen(false);
  };

  const coverPhoto = room.photos.find((p) => p.isCover) ?? room.photos[0];
  const safeCoverPhotoUrl = coverPhoto
    ? resolveListingImageUrl(coverPhoto.photoUrl, "/header/home.png")
    : null;

  return (
    <div className="min-h-screen bg-white">
      {/* Top bar */}
      <div className="mx-auto flex h-20 max-w-6xl items-center gap-4 border-b border-zinc-200 px-6">
        <button
          type="button"
          onClick={() => router.back()}
          className="flex h-10 w-10 items-center justify-center rounded-full hover:bg-zinc-100 transition-colors"
        >
          <ArrowLeft className="h-5 w-5" />
        </button>
        <h1 className="text-[32px] font-semibold tracking-tight text-zinc-900">
          Xác nhận và thanh toán
        </h1>
      </div>

      {/* Body */}
      <div className="mx-auto grid max-w-6xl grid-cols-1 gap-20 px-6 py-10 lg:grid-cols-[minmax(0,1fr)_420px] lg:items-start">
        {/* ── LEFT ─────────────────────────────────────────── */}
        <div className="space-y-5">
          {/* Step 1: Payment */}
          <div className="rounded-3xl border border-zinc-200 p-6 sm:p-8">
            <h2 className="mb-6 text-[22px] font-semibold tracking-tight text-zinc-900">
              1. Thêm phương thức thanh toán
            </h2>

            <div className="space-y-3">
              {/* MoMo */}
              {/*        <label className={cn(*/}
              {/*            "flex items-center justify-between p-4 border rounded-xl cursor-pointer transition-all",*/}
              {/*            paymentMethod === "momo"*/}
              {/*                ? "border-zinc-800 bg-zinc-50"*/}
              {/*                : "border-zinc-200 hover:border-zinc-400"*/}
              {/*        )}>*/}
              {/*            <div className="flex items-center gap-3">*/}
              {/*                <div className="w-10 h-10 rounded-lg bg-[#AE2070] flex items-center justify-center">*/}
              {/*<span className="text-white text-[10px] font-bold leading-none text-center">*/}
              {/*  mo<br />mo*/}
              {/*</span>*/}
              {/*                </div>*/}
              {/*                <span className="text-sm font-medium text-zinc-900">MoMo</span>*/}
              {/*            </div>*/}
              {/*            <input*/}
              {/*                type="radio"*/}
              {/*                name="payment"*/}
              {/*                value="momo"*/}
              {/*                checked={paymentMethod === "momo"}*/}
              {/*                onChange={() => setPaymentMethod("momo")}*/}
              {/*                className="accent-zinc-800 w-4 h-4"*/}
              {/*            />*/}
              {/*        </label>*/}

              {/* Card */}
              {/*<div className={cn(*/}
              {/*    "border rounded-xl overflow-hidden transition-all",*/}
              {/*    paymentMethod === "card" ? "border-zinc-800" : "border-zinc-200"*/}
              {/*)}>*/}
              {/*<label className={cn(*/}
              {/*    "flex items-center justify-between p-4 cursor-pointer",*/}
              {/*    paymentMethod === "card" ? "bg-zinc-50" : "hover:bg-zinc-50"*/}
              {/*)}>*/}
              {/*    <div className="flex items-center gap-3">*/}
              {/*        <div className="w-10 h-10 rounded-lg bg-zinc-100 flex items-center justify-center">*/}
              {/*            <svg className="w-5 h-5 text-zinc-500" fill="none" stroke="currentColor" viewBox="0 0 24 24">*/}
              {/*                <rect x="2" y="5" width="20" height="14" rx="2" strokeWidth="1.5" />*/}
              {/*                <path d="M2 10h20" strokeWidth="1.5" />*/}
              {/*            </svg>*/}
              {/*        </div>*/}
              {/*        <div>*/}
              {/*            <p className="text-sm font-medium text-zinc-900">*/}
              {/*                Thẻ tín dụng hoặc thẻ ghi nợ*/}
              {/*            </p>*/}
              {/*            <div className="flex gap-1 mt-0.5">*/}
              {/*                <span className="text-[10px] font-bold text-blue-700 border border-blue-200 rounded px-1">VISA</span>*/}
              {/*                <span className="text-[10px] font-bold text-red-600 border border-red-200 rounded px-1">MC</span>*/}
              {/*            </div>*/}
              {/*        </div>*/}
              {/*    </div>*/}
              {/*    <input*/}
              {/*        type="radio"*/}
              {/*        name="payment"*/}
              {/*        value="card"*/}
              {/*        checked={paymentMethod === "card"}*/}
              {/*        onChange={() => setPaymentMethod("card")}*/}
              {/*        className="accent-zinc-800 w-4 h-4"*/}
              {/*    />*/}
              {/*</label>*/}

              {/*{paymentMethod === "card" && (*/}
              {/*    <div className="px-4 pb-4 space-y-3 border-t border-zinc-100">*/}
              {/*        <div className="pt-3">*/}
              {/*            <InputField label="Số thẻ" placeholder="1234 5678 9012 3456" />*/}
              {/*        </div>*/}
              {/*        <div className="grid grid-cols-2 gap-3">*/}
              {/*            <InputField label="Ngày hết hạn" placeholder="MM / YY" />*/}
              {/*            <InputField label="CVV" placeholder="•••" />*/}
              {/*        </div>*/}
              {/*        <InputField label="Mã bưu chính" placeholder="70000" />*/}
              {/*        <div className="relative border border-zinc-300 rounded-xl px-4 pt-5 pb-2 focus-within:border-zinc-800 transition-all">*/}
              {/*            <label className="absolute top-2 left-4 text-[10px] text-zinc-500 font-medium">*/}
              {/*                Quốc gia/khu vực*/}
              {/*            </label>*/}
              {/*            <select className="w-full bg-transparent text-sm text-zinc-900 focus:outline-none pt-0.5 appearance-none">*/}
              {/*                <option>Việt Nam</option>*/}
              {/*                <option>Hoa Kỳ</option>*/}
              {/*                <option>Singapore</option>*/}
              {/*                <option>Nhật Bản</option>*/}
              {/*            </select>*/}
              {/*            <div className="absolute right-4 top-1/2 -translate-y-1/2 pointer-events-none">*/}
              {/*                <svg className="w-4 h-4 text-zinc-400" fill="none" stroke="currentColor" viewBox="0 0 24 24">*/}
              {/*                    <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2" d="M19 9l-7 7-7-7" />*/}
              {/*                </svg>*/}
              {/*            </div>*/}
              {/*        </div>*/}
              {/*    </div>*/}
              {/*)}*/}

              <CardForm
                key={`${currentIntent.checkin}-${currentIntent.checkout}-${currentIntent.numberOfAdults}-${currentIntent.numberOfChildren}-${currentIntent.numberOfInfants}-${currentIntent.numberOfPets}`}
                roomId={room.listingId}
                bookingIntent={currentIntent}
                listingCurrency={currency}
                canSubmit={intentValid && quoteReady}
              />
              {intentValid && quoteFailed && (
                <div
                  role="alert"
                  className="flex flex-col gap-3 rounded-xl border border-amber-200 bg-amber-50 px-4 py-3 text-sm text-amber-900 sm:flex-row sm:items-center sm:justify-between"
                >
                  <span>
                    Chưa lấy được giá chính xác cho các ngày này nên chưa thể
                    thanh toán.
                  </span>
                  <button
                    type="button"
                    onClick={() => setFailedDateKey(null)}
                    className="shrink-0 rounded-full bg-zinc-900 px-4 py-2 text-xs font-semibold text-white hover:bg-zinc-800"
                  >
                    Thử lại
                  </button>
                </div>
              )}
              {intentValid && !quoteReady && !quoteFailed && (
                <output className="block text-sm text-zinc-500">
                  Đang tính giá...
                </output>
              )}
              {!intentValid && (
                <ul
                  role="alert"
                  className="rounded-xl border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700"
                >
                  {intentErrors.map((error) => (
                    <li key={error}>{error}</li>
                  ))}
                </ul>
              )}
              {/*</div>*/}
            </div>

            {/*<button*/}
            {/*    onClick={handleSubmit}*/}
            {/*    disabled={isSubmitting}*/}
            {/*    className={cn(*/}
            {/*        "mt-6 w-full py-4 rounded-xl text-white font-bold text-base transition-all",*/}
            {/*        isSubmitting*/}
            {/*            ? "bg-zinc-300 cursor-not-allowed"*/}
            {/*            : "bg-zinc-900 hover:bg-zinc-700 active:scale-[0.99]"*/}
            {/*    )}*/}
            {/*>*/}
            {/*    {isSubmitting ? "Đang xử lý..." : "Tiếp theo"}*/}
            {/*</button>*/}
          </div>

          {/* Step 2: collapsed */}
          {/*<div className="border border-zinc-200 rounded-2xl p-6 opacity-50">*/}
          {/*    <h2 className="text-lg font-semibold text-zinc-900">*/}
          {/*        2. Xem lại lượt đặt của bạn*/}
          {/*    </h2>*/}
          {/*</div>*/}
        </div>

        {/* ── RIGHT: Summary ────────────────────────────────── */}
        <div className="lg:pt-1">
          <div className="sticky top-8 overflow-hidden rounded-3xl border border-zinc-200 bg-white shadow-[0_6px_18px_rgba(0,0,0,0.08)]">
            {/* Room info — từ API, không thể fake */}
            <div className="flex gap-4 p-6">
              <div className="relative h-24 w-28 shrink-0 overflow-hidden rounded-xl bg-zinc-100">
                {safeCoverPhotoUrl ? (
                  <Image
                    src={safeCoverPhotoUrl}
                    alt={room.title}
                    fill
                    className="object-cover"
                    unoptimized={isFlakyImageHost(safeCoverPhotoUrl)}
                  />
                ) : (
                  <div className="w-full h-full bg-zinc-200" />
                )}
              </div>
              <div className="flex flex-col justify-center min-w-0">
                <p className="line-clamp-3 text-[15px] font-semibold leading-snug text-zinc-900">
                  {room.title}
                </p>
                <p className="mt-1 text-sm text-zinc-500">
                  {placeText(room.city, room.country)}
                </p>
              </div>
            </div>

            {/* Cancellation policy */}
            <div className="mx-6 rounded-xl border border-zinc-200 bg-zinc-50 px-4 py-3 text-sm leading-relaxed text-zinc-700">
              {cancellationPolicy ? (
                <>
                  <p className="font-semibold text-zinc-900">
                    Chính sách hủy: {cancellationPolicy.label}
                  </p>
                  <p className="mt-1 text-zinc-600">
                    {cancellationPolicy.summary}
                  </p>
                  <ul className="mt-2 space-y-1 text-zinc-600">
                    {cancellationPolicy.rules.map((rule) => (
                      <li key={rule} className="flex gap-2">
                        <span className="mt-2 size-1 shrink-0 rounded-full bg-zinc-400" />
                        <span>{rule}</span>
                      </li>
                    ))}
                  </ul>
                </>
              ) : (
                <p className="text-zinc-600">
                  {UNCONFIRMED_CANCELLATION_POLICY_TEXT}
                </p>
              )}
            </div>

            <div className="mx-6 border-t border-zinc-200">
              {/* Dates — từ URL params (intent), an toàn vì giá tính ở server */}
              <div className="flex items-center justify-between gap-5 py-5">
                <div>
                  <p className="text-sm font-semibold text-zinc-900">Ngày</p>
                  <p className="mt-1 text-sm text-zinc-600">
                    {formatDateRange(
                      currentIntent.checkin,
                      currentIntent.checkout,
                    )}
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => setDateDialogOpen(true)}
                  className="h-11 rounded-xl bg-zinc-100 px-5 text-[15px] font-semibold text-zinc-900 transition-colors hover:bg-zinc-200"
                >
                  Thay đổi
                </button>
              </div>

              {/* Guests */}
              <div className="flex items-center justify-between gap-5 border-t border-zinc-200 py-5">
                <div>
                  <p className="text-sm font-semibold text-zinc-900">Khách</p>
                  <p className="mt-1 text-sm text-zinc-600">
                    {guestSummary(currentIntent)}
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => setGuestDialogOpen(true)}
                  className="h-11 rounded-xl bg-zinc-100 px-5 text-[15px] font-semibold text-zinc-900 transition-colors hover:bg-zinc-200"
                >
                  Thay đổi
                </button>
              </div>
            </div>

            {/* Price breakdown — tính từ data server */}
            <div
              id="price-details"
              className="mx-6 border-t border-zinc-200 py-5"
            >
              <p className="mb-4 text-[17px] font-semibold text-zinc-900">
                Chi tiết giá
              </p>

              {quoteReady ? null : (
                <p className="mb-3 rounded-xl bg-amber-50 px-3 py-2 text-xs text-amber-800">
                  {quoteFailed
                    ? "Không thể tải báo giá chi tiết từ hệ thống. Đang hiển thị giá ước tính."
                    : "Đang tính giá. Số tiền dưới đây là giá ước tính."}
                </p>
              )}

              <div className="flex justify-between gap-5 py-1.5 text-[15px] text-zinc-600">
                <span className="underline">
                  {Math.abs(subtotal - fallbackSubtotal) > 0.5
                    ? `${nights} đêm (bao gồm giá cuối tuần / tùy chỉnh)`
                    : `${formatPrice(basePrice, currency)} × ${nights} đêm`}
                </span>
                <span>{formatPrice(subtotal, currency)}</span>
              </div>

              {discount > 0 && (
                <div className="flex justify-between gap-5 py-1.5 text-[15px] text-emerald-700">
                  <span className="underline">
                    {discountType ? `Giảm giá (${enumLabel(discountType)})` : "Giảm giá"}
                  </span>
                  <span>-{formatPrice(discount, currency)}</span>
                </div>
              )}

              <div className="flex justify-between gap-5 py-1.5 text-[15px] text-zinc-600">
                <span className="underline">Phí dọn dẹp</span>
                <span>{formatPrice(displayedCleaningFee, currency)}</span>
              </div>

              <div className="flex justify-between gap-5 py-1.5 text-[15px] text-zinc-600">
                <span className="underline">
                  Phí dịch vụ ({serviceFeePercentage}%)
                </span>
                <span>{formatPrice(serviceFee, currency)}</span>
              </div>

              <div className="mt-4 flex justify-between gap-5 border-t border-zinc-200 pt-5 text-base font-semibold text-zinc-900">
                <span>Tổng {currency}</span>
                <span>{formatPrice(total, currency)}</span>
              </div>
            </div>
          </div>
        </div>
      </div>

      <DateEditDialog
        open={dateDialogOpen}
        onOpenChange={setDateDialogOpen}
        value={currentIntent}
        initialToday={initialToday}
        checkInTime={checkInTime}
        unavailableDates={unavailableDates}
        onSave={handleSaveDates}
      />

      <GuestEditDialog
        open={guestDialogOpen}
        onOpenChange={setGuestDialogOpen}
        value={currentIntent}
        maxGuests={room.maxGuests}
        petsAllowed={petsAllowed}
        onSave={handleSaveGuests}
      />
    </div>
  );
}
