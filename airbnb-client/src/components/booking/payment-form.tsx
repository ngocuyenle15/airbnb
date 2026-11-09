"use client";

import React from "react";
import { useSelector } from "react-redux";
import { checkout } from "@/api/endpoints/booking";
import type { BookingIntent } from "@/components/checkout/CheckoutContent";
import { Button } from "@/components/ui/button";
import type { RootState } from "@/store";
import { extractApiErrorMessage } from "@/types/api.type";

type CardFormProps = {
  roomId: string;
  bookingIntent: BookingIntent;
};

export default function PaymentForm({ roomId, bookingIntent }: CardFormProps) {
  const [loading, setLoading] = React.useState(false);
  const [error, setError] = React.useState<string | null>(null);
  const token = useSelector((state: RootState) => state.auth.token);
  const idempotencyKey = React.useRef(crypto.randomUUID());

  const handleSubmit = async () => {
    setLoading(true);
    setError(null);
    try {
      const response = await checkout(
        token,
        {
          roomId,
          checkInDate: bookingIntent.checkin,
          checkOutDate: bookingIntent.checkout,
          numberOfAdults: bookingIntent.numberOfAdults,
          numberOfChildren: bookingIntent.numberOfChildren,
          numberOfInfants: bookingIntent.numberOfInfants,
          numberOfPets: bookingIntent.numberOfPets,
          currency: "VND",
        },
        idempotencyKey.current,
      );
      if (!response.paymentUrl)
        throw new Error("VNPAY payment URL was not returned");
      window.location.assign(response.paymentUrl);
    } catch (err: unknown) {
      setError(
        extractApiErrorMessage(
          err,
          "Payment could not be started. Please try again.",
        ),
      );
      setLoading(false);
    }
  };

  return (
    <div className="space-y-4">
      <div className="rounded-xl border border-blue-200 bg-blue-50 p-4 text-sm text-blue-900">
        Bạn sẽ được chuyển sang VNPAY Sandbox để chọn ngân hàng và hoàn tất
        thanh toán.
      </div>
      {error && (
        <div className="rounded-lg border border-red-200 bg-red-50 p-4 text-sm text-red-700">
          {error}
        </div>
      )}
      <Button
        type="button"
        onClick={handleSubmit}
        disabled={loading || !token}
        className="h-12 w-full rounded-xl bg-gradient-to-r from-[#FF385C] to-[#D70066] text-base font-semibold text-white"
      >
        {loading ? "Đang chuyển sang VNPAY..." : "Thanh toán với VNPAY"}
      </Button>
    </div>
  );
}
