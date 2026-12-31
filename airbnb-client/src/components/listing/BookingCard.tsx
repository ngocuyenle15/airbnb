"use client";

import React, { useEffect, useState } from "react";
import { differenceInDays, format, startOfDay } from "date-fns";
import { CalendarDays, Star, Users2, ShieldCheck } from "lucide-react";
import type { DateRange } from "react-day-picker";

import {
  type ListingPriceQuoteResponse,
  listingAPI,
  unwrapApiData,
} from "@/api/endpoints/listing";
import { Button } from "@/components/ui/button";
import { Calendar } from "@/components/ui/calendar";
import {
  Popover,
  PopoverContent,
  PopoverTrigger,
} from "@/components/ui/popover";
import { formatPrice } from "@/contants";
import GuestSelector, { type GuestCounts } from "@/components/booking/GuestSelector";
import { useRouter } from "next/navigation";
import { enumLabel } from "@/lib/labels";

interface PricingProps {
  basePrice: number;
  cleaningFee: number;
  serviceFeePercentage: number;
  currency: string;
}

// ────────────────────────────────────────────────────────────
// Props — truyền roomId từ page xuống
// ────────────────────────────────────────────────────────────
interface BookingFormProps {
  roomId: string;
  // pricePerNight: number;    // VND
  // originalPrice?: number;   // giá gốc (nếu có giảm giá)
  maxGuests?: number;
  petsAllowed?: boolean;
  unavailableDates?: Date[];
  availabilityReady?: boolean;
  availabilityThrough: Date;
  dateRange?: DateRange;
  onDateRangeChange?: (range: DateRange | undefined) => void;
  pricing: PricingProps;
  rating?: number;
  reviewCount?: number;
}

export function BookingCard({
  roomId,
  maxGuests,
  petsAllowed,
  unavailableDates = [],
  availabilityReady = false,
  availabilityThrough,
  dateRange,
  onDateRangeChange,
  pricing,
  rating,
  reviewCount,
}: BookingFormProps) {
  const [internalDate, setInternalDate] = useState<DateRange | undefined>({
    from: undefined,
    to: undefined,
  });
  const isControlled = onDateRangeChange !== undefined;
  const date = isControlled ? dateRange : internalDate;
  const setDate = isControlled ? onDateRangeChange : setInternalDate;

  const [datePopoverOpen, setDatePopoverOpen] = useState(false);
  const [priceQuote, setPriceQuote] =
    useState<ListingPriceQuoteResponse | null>(null);
  const [quoteError, setQuoteError] = useState<string | null>(null);

  const [guests, setGuests] = useState<GuestCounts>({
    adults: 1,
    children: 0,
    infants: 0,
    pets: 0,
  });

  const router = useRouter();

  const nightCount =
    date?.from && date?.to ? differenceInDays(date.to, date.from) : 0;

  // No fake night: a range with from === to is 0 nights and cannot be reserved.
  const canReserve = nightCount >= 1;
  const checkInStr =
    canReserve && date?.from ? format(date.from, "yyyy-MM-dd") : null;
  const checkOutStr =
    canReserve && date?.to ? format(date.to, "yyyy-MM-dd") : null;

  useEffect(() => {
    if (!checkInStr || !checkOutStr) {
      setPriceQuote(null);
      setQuoteError(null);
      return;
    }

    let cancelled = false;
    setQuoteError(null);

    listingAPI
      .getPriceQuote(roomId, checkInStr, checkOutStr)
      .then((response) => {
        if (cancelled) return;
        const quote = unwrapApiData<ListingPriceQuoteResponse>(response.data);
        if (quote && typeof quote.totalPrice === "number") {
          setPriceQuote(quote);
        } else {
          setPriceQuote(null);
        }
      })
      .catch(() => {
        if (!cancelled) {
          setPriceQuote(null);
          setQuoteError(
            "Hiện không thể tải báo giá chính xác. Đang hiển thị giá cơ bản ước tính.",
          );
        }
      });

    return () => {
      cancelled = true;
    };
  }, [roomId, checkInStr, checkOutStr]);

  const basePrice = pricing.basePrice ?? 0;
  const cleaningFeeFallback = pricing.cleaningFee ?? 0;
  const serviceFeePercentage = pricing.serviceFeePercentage ?? 15;

  const localSubtotal = basePrice * nightCount;
  const localServiceFee = (localSubtotal * serviceFeePercentage) / 100;
  const localTotal = localSubtotal + cleaningFeeFallback + localServiceFee;

  const displayedBasePrice = priceQuote?.basePrice ?? localSubtotal;
  const displayedDiscount =
    typeof priceQuote?.discount === "number" && priceQuote.discount > 0
      ? priceQuote.discount
      : 0;
  const displayedCleaningFee = priceQuote?.cleaningFee ?? cleaningFeeFallback;
  const displayedServiceFee = priceQuote?.serviceFee ?? localServiceFee;
  const displayedTotal = priceQuote?.totalPrice ?? localTotal;

  const handleReserve = () => {
    if (!date?.from || !date?.to) {
      setDatePopoverOpen(true);
      return;
    }
    if (!canReserve) return;

    const params = new URLSearchParams({
      checkin: format(date.from, "yyyy-MM-dd"),
      checkout: format(date.to, "yyyy-MM-dd"),
      numberOfAdults: String(guests.adults),
      numberOfChildren: String(guests.children),
      numberOfInfants: String(guests.infants),
      numberOfPets: String(guests.pets),
      guestCurrency: pricing.currency,
    });

    // /checkout/[roomId]?checkin=...
    router.push(`/checkout/${roomId}?${params.toString()}`);
  };

  return (
    <aside className="sticky top-24 rounded-[20px] border border-[#dddddd] bg-white p-5 shadow-[0_10px_30px_rgba(0,0,0,0.08)]">
      <div className="flex items-end justify-between gap-3">
        <div>
          <div className="flex items-baseline gap-1">
            <span className="text-[26px] font-semibold tracking-tight text-[#222222]">
              {formatPrice(pricing.basePrice, pricing.currency)}
            </span>
            <span className="text-sm text-zinc-500">/ đêm</span>
          </div>
          <p className="mt-1 text-xs uppercase tracking-[0.18em] text-zinc-400">
            Mỗi lượt lưu trú
          </p>
        </div>

        {typeof rating === "number" && (reviewCount ?? 0) > 0 ? (
          <div className="flex items-center gap-1.5 rounded-full border border-[#dddddd] px-3 py-1.5 text-sm font-medium text-[#222222]">
            <Star className="h-4 w-4 fill-current" />
            <span>{rating.toFixed(1)}</span>
            <span className="text-zinc-400">
              {typeof reviewCount === "number" ? `(${reviewCount})` : ""}
            </span>
          </div>
        ) : (
          <div className="text-sm font-medium text-zinc-500">
            Chưa có đánh giá
          </div>
        )}
      </div>

      <div className="mt-4 overflow-hidden rounded-[18px] border border-[#dddddd]">
        <Popover open={datePopoverOpen} onOpenChange={setDatePopoverOpen}>
          <PopoverTrigger asChild>
            <button
              type="button"
              className="grid w-full grid-cols-2 divide-x divide-[#dddddd] text-left"
            >
              <div className="p-3.5">
                <span className="block text-[10px] font-semibold uppercase tracking-[0.14em] text-zinc-400">
                  Nhận phòng
                </span>
                <div className="mt-1 text-sm text-[#222222]">
                  {date?.from ? format(date.from, "dd/MM/yyyy") : "Thêm ngày"}
                </div>
              </div>
              <div className="p-3.5">
                <span className="block text-[10px] font-semibold uppercase tracking-[0.14em] text-zinc-400">
                  Trả phòng
                </span>
                <div className="mt-1 text-sm text-[#222222]">
                  {date?.to ? format(date.to, "dd/MM/yyyy") : "Thêm ngày"}
                </div>
              </div>
            </button>
          </PopoverTrigger>
          <PopoverContent
            className="w-auto rounded-[18px] border-[#dddddd] p-0 shadow-[0_24px_60px_rgba(0,0,0,0.18)]"
            align="end"
          >
            <Calendar
              initialFocus
              mode="range"
              excludeDisabled
              defaultMonth={new Date()}
              selected={date}
              onSelect={setDate}
              numberOfMonths={2}
              endMonth={availabilityThrough}
              disabled={
                availabilityReady
                  ? [
                      { before: startOfDay(new Date()) },
                      { after: availabilityThrough },
                      unavailableDates,
                    ]
                  : true
              }
            />
          </PopoverContent>
        </Popover>
        <GuestSelector
          value={guests}
          onChange={setGuests}
          maxGuests={maxGuests}
          petsAllowed={petsAllowed}
        />
      </div>

      <Button
        onClick={handleReserve}
        disabled={
          !availabilityReady || Boolean(date?.from && date?.to && !canReserve)
        }
        className="mt-4 h-12 w-full rounded-full bg-[#ff385c] text-base font-semibold text-white hover:bg-[#e61e4d]"
      >
        {!availabilityReady
          ? "Không tải được lịch trống"
          : date?.from && date?.to
            ? canReserve
              ? "Đặt phòng"
              : "Chọn ít nhất 1 đêm"
            : "Kiểm tra tình trạng còn phòng"}
      </Button>

      <div className="mt-3 space-y-2 rounded-[16px] bg-[#f7f7f7] p-4 text-sm text-zinc-600">
        <div className="flex items-center gap-2">
          <ShieldCheck className="h-4 w-4 text-[#ff385c]" />
          <span>Bạn vẫn chưa bị trừ tiền</span>
        </div>
        <div className="flex items-center gap-2">
          <Users2 className="h-4 w-4 text-[#ff385c]" />
          <span>Tối đa {maxGuests ?? "?"} khách</span>
        </div>
      </div>

      <div className="mt-4 space-y-2 text-sm text-zinc-600">
        {canReserve ? (
          <>
            {quoteError ? (
              <p className="rounded-lg bg-amber-50 px-3 py-2 text-xs text-amber-800">
                {quoteError}
              </p>
            ) : null}
            <div className="flex items-center justify-between">
              <span className="underline">
                {Math.abs(displayedBasePrice - localSubtotal) > 0.5
                  ? `${nightCount} đêm (giá tùy chỉnh / cuối tuần)`
                  : `${formatPrice(basePrice, pricing.currency)} × ${nightCount} đêm`}
              </span>
              <span>{formatPrice(displayedBasePrice, pricing.currency)}</span>
            </div>
            {displayedDiscount > 0 ? (
              <div className="flex items-center justify-between text-emerald-700">
                <span className="underline">
                  {priceQuote?.discountType
                    ? `Giảm giá (${enumLabel(priceQuote.discountType)})`
                    : "Giảm giá"}
                </span>
                <span>
                  -{formatPrice(displayedDiscount, pricing.currency)}
                </span>
              </div>
            ) : null}
            <div className="flex items-center justify-between">
              <span className="underline">Phí dọn dẹp</span>
              <span>
                {formatPrice(displayedCleaningFee, pricing.currency)}
              </span>
            </div>
            <div className="flex items-center justify-between">
              <span className="underline">
                Phí dịch vụ ({serviceFeePercentage.toFixed(0)}%)
              </span>
              <span>{formatPrice(displayedServiceFee, pricing.currency)}</span>
            </div>
            <div className="flex items-center justify-between border-t border-[#ebebeb] pt-3 font-semibold text-[#222222]">
              <span>Tổng cộng</span>
              <span>{formatPrice(displayedTotal, pricing.currency)}</span>
            </div>
          </>
        ) : (
          <>
            <div className="flex items-center justify-between">
              <span className="underline">Giá cơ bản</span>
              <span>{formatPrice(basePrice, pricing.currency)}</span>
            </div>
            <div className="flex items-center justify-between">
              <span className="underline">Phí dọn dẹp</span>
              <span>
                {formatPrice(cleaningFeeFallback, pricing.currency)}
              </span>
            </div>
            <div className="flex items-center justify-between">
              <span className="underline">Phí dịch vụ</span>
              <span>{serviceFeePercentage.toFixed(0)}%</span>
            </div>
          </>
        )}
      </div>
    </aside>
  );
}
