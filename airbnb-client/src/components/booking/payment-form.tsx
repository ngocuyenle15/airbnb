"use client";

import { isAxiosError } from "axios";
import Link from "next/link";
import { usePathname, useSearchParams } from "next/navigation";
import React from "react";
import { useSelector } from "react-redux";
import { checkout } from "@/api/endpoints/booking";
import type { BookingIntent } from "@/components/checkout/CheckoutContent";
import { Button } from "@/components/ui/button";
import { useSingleFlight } from "@/hooks/useSingleFlight";
import {
  type CheckoutIntentKeyParts,
  forgetCheckoutIdempotencyKey,
  getCheckoutIdempotencyKey,
  redirectToPayment,
} from "@/lib/payment-redirect";
import { parseBackendInstant, serverNow } from "@/lib/server-clock";
import type { RootState } from "@/store";
import { extractApiErrorMessage } from "@/types/api.type";
import { backendMessage } from "@/lib/backend-messages";

// VNPAY (and therefore payment-service) only settles VND. Starting a checkout for any other
// currency creates a calendar hold that the backend immediately has to release.
export const SUPPORTED_CHECKOUT_CURRENCY = "VND";

type CardFormProps = {
  roomId: string;
  bookingIntent: BookingIntent;
  /** Pricing currency of the listing; booking-service rejects any other value. */
  listingCurrency: string;
  /** False while the intent (dates, guests) is invalid; the button stays disabled. */
  canSubmit?: boolean;
};

export default function PaymentForm({
  roomId,
  bookingIntent,
  listingCurrency,
  canSubmit = true,
}: CardFormProps) {
  const [error, setError] = React.useState<string | null>(null);
  const [mounted, setMounted] = React.useState(false);
  const rawToken = useSelector((state: RootState) => state.auth.token);
  const rawAuthStatus = useSelector((state: RootState) => state.auth.status);
  const { run, pending } = useSingleFlight();
  const pathname = usePathname();
  const query = useSearchParams().toString();
  // Come back to this checkout, with its dates and guests, after signing in.
  const loginHref = `/login?next=${encodeURIComponent(
    query ? `${pathname}?${query}` : pathname,
  )}`;

  React.useEffect(() => {
    setMounted(true);
  }, []);

  const token = mounted ? rawToken : null;
  const authStatus = mounted ? rawAuthStatus : "restoring";

  const currency = (listingCurrency || "").trim().toUpperCase();
  const currencySupported = currency === SUPPORTED_CHECKOUT_CURRENCY;

  const handleSubmit = async () => {
    if (!token || !currencySupported || !canSubmit) return;
    setError(null);

    const keyParts: CheckoutIntentKeyParts = {
      roomId,
      checkin: bookingIntent.checkin,
      checkout: bookingIntent.checkout,
      numberOfAdults: bookingIntent.numberOfAdults,
      numberOfChildren: bookingIntent.numberOfChildren,
      numberOfInfants: bookingIntent.numberOfInfants,
      numberOfPets: bookingIntent.numberOfPets,
    };
    const request = {
      roomId,
      checkInDate: bookingIntent.checkin,
      checkOutDate: bookingIntent.checkout,
      numberOfAdults: bookingIntent.numberOfAdults,
      numberOfChildren: bookingIntent.numberOfChildren,
      numberOfInfants: bookingIntent.numberOfInfants,
      numberOfPets: bookingIntent.numberOfPets,
      currency,
    };

    try {
      await run(
        async () => {
          let response = await checkout(
            token,
            request,
            getCheckoutIdempotencyKey(keyParts),
          );
          // The stored key may point at a checkout that is no longer payable (paid, failed,
          // cancelled, or an already-expired PENDING_PAYMENT hold). Start over once with a fresh
          // key instead of reopening a dead link.
          const expiresAtMs = parseBackendInstant(response.expiresAt);
          const isExpiredPending =
            response.paymentStatus === "PAYMENT_PENDING" &&
            Number.isFinite(expiresAtMs) &&
            expiresAtMs <= serverNow();
          if (
            response.paymentStatus !== "PAYMENT_PENDING" ||
            isExpiredPending
          ) {
            forgetCheckoutIdempotencyKey(keyParts);
            response = await checkout(
              token,
              request,
              getCheckoutIdempotencyKey(keyParts),
            );
          }
          if (
            response.paymentStatus !== "PAYMENT_PENDING" ||
            !response.paymentUrl
          ) {
            forgetCheckoutIdempotencyKey(keyParts);
            throw new Error(
              backendMessage(response.message) ||
                "Phiên thanh toán không còn hiệu lực. Vui lòng thử lại.",
            );
          }
          redirectToPayment(response.paymentUrl);
        },
        { keepLockedOnSuccess: true },
      );
    } catch (err: unknown) {
      // The server answered with an error: that attempt is dead, retry with a fresh key. On a
      // network error/timeout keep the key, the server may already have created the booking and
      // the retry must get that same booking back instead of a second hold.
      if (isAxiosError(err) && err.response) {
        forgetCheckoutIdempotencyKey(keyParts);
      }
      setError(
        extractApiErrorMessage(
          err,
          "Không thể bắt đầu thanh toán. Vui lòng thử lại.",
        ),
      );
    }
  };

  return (
    <div className="space-y-4">
      <div className="rounded-xl border border-blue-200 bg-blue-50 p-4 text-sm text-blue-900">
        Bạn sẽ được chuyển sang VNPAY Sandbox để chọn ngân hàng và hoàn tất
        thanh toán.
      </div>
      {authStatus === "ready" && !token && (
        <div className="flex flex-col gap-3 rounded-xl border border-amber-200 bg-amber-50 p-4 text-sm text-amber-900 sm:flex-row sm:items-center sm:justify-between">
          <span>Vui lòng đăng nhập để tiếp tục đặt phòng và thanh toán.</span>
          <Link
            href={loginHref}
            className="inline-flex shrink-0 items-center justify-center rounded-full bg-zinc-900 px-4 py-2 text-xs font-semibold text-white hover:bg-zinc-800"
          >
            Đăng nhập
          </Link>
        </div>
      )}
      {!currencySupported && (
        <div className="rounded-lg border border-amber-200 bg-amber-50 p-4 text-sm text-amber-800">
          Chỗ ở này được định giá bằng {currency || "một loại tiền khác"}. Hiện
          VNPAY chỉ hỗ trợ thanh toán bằng VND nên chưa thể đặt chỗ ở này.
        </div>
      )}
      {error && (
        <div
          role="alert"
          className="rounded-lg border border-red-200 bg-red-50 p-4 text-sm text-red-700"
        >
          {error}
        </div>
      )}
      <Button
        type="button"
        onClick={handleSubmit}
        disabled={pending || !token || !currencySupported || !canSubmit}
        aria-busy={pending}
        className="h-12 w-full rounded-xl bg-gradient-to-r from-[#FF385C] to-[#D70066] text-base font-semibold text-white"
      >
        {pending ? "Đang chuyển sang VNPAY..." : "Thanh toán với VNPAY"}
      </Button>
    </div>
  );
}
