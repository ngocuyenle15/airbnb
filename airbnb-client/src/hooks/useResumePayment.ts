"use client";

import { useCallback, useState } from "react";
import { useSelector } from "react-redux";
import { resumeBookingPayment } from "@/api/endpoints/booking";
import { useSingleFlight } from "@/hooks/useSingleFlight";
import { redirectToPayment } from "@/lib/payment-redirect";
import type { RootState } from "@/store";
import { extractApiErrorMessage } from "@/types/api.type";

/** "Pay now" for a held booking: reuses its VNPAY link, never creates a new booking. */
export function useResumePayment(bookingId: string | null | undefined) {
  const token = useSelector((state: RootState) => state.auth.token);
  const { run, pending } = useSingleFlight();
  const [error, setError] = useState<string | null>(null);

  const resume = useCallback(async () => {
    if (!bookingId || !token) return;
    setError(null);
    try {
      await run(
        async () => {
          const response = await resumeBookingPayment(token, bookingId);
          redirectToPayment(response.paymentUrl);
        },
        { keepLockedOnSuccess: true },
      );
    } catch (err) {
      setError(
        extractApiErrorMessage(
          err,
          "Không thể tiếp tục thanh toán. Vui lòng thử lại.",
        ),
      );
    }
  }, [bookingId, run, token]);

  return { resume, pending, error, canResume: Boolean(bookingId && token) };
}
