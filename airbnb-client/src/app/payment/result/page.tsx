"use client";

import { useRouter, useSearchParams } from "next/navigation";
import { Suspense, useEffect, useState } from "react";
import { useSelector } from "react-redux";
import {
  getPaymentStatus,
  type VnpayPaymentStatusResponse,
} from "@/api/endpoints/booking";
import { authStorage } from "@/lib/auth-storage";
import type { RootState } from "@/store";

const MAX_POLL_ATTEMPTS = 15;

function PaymentResultContent() {
  const params = useSearchParams();
  const router = useRouter();
  const token = useSelector((state: RootState) => state.auth.token);
  const authStatus = useSelector((state: RootState) => state.auth.status);
  const paymentId = params.get("paymentId");
  const [payment, setPayment] = useState<VnpayPaymentStatusResponse | null>(
    null,
  );
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!paymentId) {
      setError("Thiếu mã thanh toán. Không thể kiểm tra giao dịch.");
      return;
    }

    if (authStatus !== "ready") {
      return;
    }

    const effectiveToken = token ?? authStorage.getAccessToken();
    if (!effectiveToken) {
      const nextUrl = `/payment/result?paymentId=${encodeURIComponent(paymentId)}`;
      router.replace(`/login?next=${encodeURIComponent(nextUrl)}`);
      return;
    }

    setError(null);
    let attempts = 0;
    let cancelled = false;
    let timeoutId: number | undefined;

    const poll = async () => {
      try {
        const result = await getPaymentStatus(effectiveToken, paymentId);
        if (cancelled) return;
        setPayment(result);

        if (
          result.status === "PAYMENT_PENDING" &&
          attempts < MAX_POLL_ATTEMPTS
        ) {
          attempts += 1;
          timeoutId = window.setTimeout(poll, 2000);
        } else if (result.status === "PAYMENT_PENDING") {
          setError(
            "Giao dịch vẫn đang được xử lý. Bạn có thể kiểm tra lại trong trang chuyến đi.",
          );
        }
      } catch {
        if (!cancelled) {
          setError("Không thể kiểm tra trạng thái thanh toán.");
        }
      }
    };
    void poll();

    return () => {
      cancelled = true;
      if (timeoutId !== undefined) window.clearTimeout(timeoutId);
    };
  }, [authStatus, paymentId, router, token]);

  const status = payment?.status;
  const paid = status === "PAID";
  const refundPending = status === "REFUND_PENDING";
  const refunded = status === "REFUNDED";
  const partiallyRefunded = status === "PARTIALLY_REFUNDED";
  const isRefundStatus = refundPending || refunded || partiallyRefunded;
  // The guest was charged: never say that no payment was confirmed.
  const refundFailed = status === "REFUND_FAILED";
  const failed = status === "PAYMENT_FAILED" || status === "PAYMENT_CANCELLED";

  const title = paid
    ? "Thanh toán thành công"
    : refunded
      ? "Đã hoàn tiền toàn bộ"
      : partiallyRefunded
        ? "Đã hoàn tiền một phần"
        : refundPending
          ? "Đang xử lý hoàn tiền"
          : refundFailed
            ? "Hoàn tiền chưa thành công"
            : failed
              ? "Thanh toán chưa thành công"
              : error
                ? "Không thể xác nhận thanh toán"
                : "Đang xác nhận thanh toán";

  const description =
    error ??
    (paid
      ? "VNPAY đã xác nhận giao dịch và đặt phòng của bạn đang được cập nhật."
      : refunded
        ? "Khoản thanh toán cho đặt phòng này đã được hoàn lại thành công."
        : partiallyRefunded
          ? "Một phần khoản thanh toán cho đặt phòng này đã được hoàn lại theo chính sách hủy."
          : refundPending
            ? "Yêu cầu hoàn tiền của bạn đang được xử lý. Vui lòng kiểm tra chi tiết trong trang chuyến đi."
            : refundFailed
              ? "Đã nhận thanh toán của bạn nhưng hoàn tiền chưa thành công. Bộ phận hỗ trợ sẽ xử lý, vui lòng không thanh toán lại và giữ mã giao dịch bên dưới."
              : failed
                ? "Giao dịch đã bị hủy hoặc không thành công. Không có khoản thanh toán nào được xác nhận."
                : "Vui lòng chờ trong khi hệ thống nhận xác nhận từ VNPAY.");

  const hasTripDestination = paid || isRefundStatus || refundFailed;
  const tripDestination = payment?.bookingId
    ? `/trips/${encodeURIComponent(payment.bookingId)}`
    : "/trips";

  return (
    <div className="flex min-h-screen items-center justify-center bg-zinc-50 p-6">
      <section className="w-full max-w-lg rounded-3xl bg-white p-8 text-center shadow-sm">
        <h1 className="text-2xl font-semibold">{title}</h1>
        <p className="mt-3 text-sm text-zinc-600">{description}</p>
        {payment && (
          <p className="mt-4 text-xs text-zinc-500">
            Mã giao dịch: {payment.merchantTransactionRef}
          </p>
        )}
        <button
          type="button"
          onClick={() => router.push(hasTripDestination ? tripDestination : "/")}
          className="mt-6 rounded-full bg-zinc-900 px-6 py-3 text-sm font-semibold text-white"
        >
          {hasTripDestination ? "Xem chuyến đi" : "Về trang chủ"}
        </button>
      </section>
    </div>
  );
}

export default function PaymentResultPage() {
  return (
    <Suspense
      fallback={
        <div className="flex min-h-screen items-center justify-center bg-zinc-50 p-6">
          <section className="w-full max-w-lg rounded-3xl bg-white p-8 text-center shadow-sm">
            <h1 className="text-2xl font-semibold">Đang xác nhận thanh toán</h1>
            <p className="mt-3 text-sm text-zinc-600">
              Vui lòng chờ trong giây lát...
            </p>
          </section>
        </div>
      }
    >
      <PaymentResultContent />
    </Suspense>
  );
}
