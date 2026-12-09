// app/checkout/[roomId]/page.tsx
import { Suspense } from "react";
import { notFound, redirect } from "next/navigation";
import CheckoutContent, {
  type CheckoutPriceQuote,
  type RoomDetail,
} from "@/components/checkout/CheckoutContent";
import Link from "next/link";
import { listingAPI, unwrapApiData } from "@/api/endpoints/listing";
import {
  parseCheckoutIntent,
  todayInBookingTimeZone,
  validateCheckoutIntent,
} from "@/lib/checkout-intent";

interface CheckoutPageProps {
  params: Promise<{ roomId: string }>;
  searchParams: Promise<{
    checkin?: string;
    checkIn?: string;
    checkout?: string;
    checkOut?: string;
    numberOfAdults?: string;
    adults?: string;
    numberOfChildren?: string;
    children?: string;
    numberOfInfants?: string;
    infants?: string;
    numberOfPets?: string;
    pets?: string;
    guestCurrency?: string;
    bookingId?: string;
  }>;
}

// ── Fetch room data server-side → không thể fake ─────────
export default async function CheckoutPage({
  params,
  searchParams,
}: CheckoutPageProps) {
  const { roomId } = await params;

  const rawQuery = await searchParams;
  const query = {
    ...rawQuery,
    checkin: rawQuery.checkin ?? rawQuery.checkIn,
    checkout: rawQuery.checkout ?? rawQuery.checkOut,
    numberOfAdults: rawQuery.numberOfAdults ?? rawQuery.adults,
    numberOfChildren: rawQuery.numberOfChildren ?? rawQuery.children,
    numberOfInfants: rawQuery.numberOfInfants ?? rawQuery.infants,
    numberOfPets: rawQuery.numberOfPets ?? rawQuery.pets,
  };

  // B1: old "Pay now" links carried the held booking's id. Paying from this page would create a
  // second booking, so send the guest to the trip page, whose "Pay now" resumes that booking.
  if (query.bookingId) {
    redirect(`/trips/${encodeURIComponent(query.bookingId)}`);
  }

  // Validate required params
  if (!query.checkin || !query.checkout) {
    notFound();
  }

  // Gọi API lấy thông tin phòng từ server
  let room: RoomDetail;
  try {
    const response = await listingAPI.getRoomById(roomId);
    const listing = unwrapApiData(response.data);
    room = {
      ...listing,
      photos: listing.photos ?? [],
      pricing: listing.pricing ?? {
        basePrice: 0,
        currency: "VND",
        cleaningFee: 0,
        serviceFeePercentage: 15,
      },
    };
  } catch {
    notFound();
  }

  // Parse + validate booking intent từ URL (M1: never render negative nights / NaN guests)
  const initialToday = todayInBookingTimeZone();
  const roomLimits = {
    maxGuests: room.maxGuests,
    petsAllowed: !!room.houseRules?.petsAllowed,
    currency: room.pricing.currency,
  };
  const bookingIntent = parseCheckoutIntent(query, roomLimits);
  const intentErrors = validateCheckoutIntent(
    bookingIntent,
    roomLimits,
    initialToday,
  );

  if (intentErrors.length > 0) {
    return (
      <div className="flex min-h-screen items-center justify-center bg-white px-6">
        <div className="w-full max-w-md rounded-3xl border border-zinc-200 p-8 text-center">
          <h1 className="text-2xl font-semibold text-zinc-900">
            Thông tin đặt phòng không hợp lệ
          </h1>
          <ul className="mt-4 space-y-1 text-sm text-zinc-600">
            {intentErrors.map((error) => (
              <li key={error}>{error}</li>
            ))}
          </ul>
          <Link
            href={`/rooms/${encodeURIComponent(roomId)}`}
            className="mt-6 inline-block rounded-full bg-zinc-900 px-6 py-3 text-sm font-semibold text-white hover:bg-zinc-700"
          >
            Quay lại chỗ ở
          </Link>
        </div>
      </div>
    );
  }

  // H5: Fetch authoritative server price quote for initial dates
  let initialQuote: CheckoutPriceQuote | null = null;
  try {
    const quoteResponse = await listingAPI.getPriceQuote(
      roomId,
      bookingIntent.checkin,
      bookingIntent.checkout,
    );
    const quoteData = unwrapApiData(quoteResponse.data);
    if (
      quoteData &&
      typeof quoteData.totalPrice === "number" &&
      Number.isFinite(quoteData.totalPrice)
    ) {
      initialQuote = quoteData;
    }
  } catch {
    // Fall back gracefully in CheckoutContent if quote lookup fails.
  }

  return (
    <Suspense
      fallback={
        <div className="min-h-screen flex items-center justify-center text-zinc-400">
          Đang tải...
        </div>
      }
    >
      <CheckoutContent
        room={room}
        bookingIntent={bookingIntent}
        initialToday={initialToday}
        initialQuote={initialQuote}
      />
    </Suspense>
  );
}
