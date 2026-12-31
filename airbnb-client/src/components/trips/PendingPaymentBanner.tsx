import { AlarmClock, ArrowRight } from "lucide-react";
import { cn } from "@/lib/utils";
import { PaymentCountdownTimer } from "./PaymentCountdownTimer";
import { parseBackendInstant } from "@/lib/server-clock";

interface PendingPaymentBannerProps {
  minutes: number;
  seconds: number;
  isCritical: boolean;
  expiresAt?: string;
  onPayNow?: () => void;
  payNowPending?: boolean;
  onCancel?: () => void;
  className?: string;
}

export function PendingPaymentBanner({
  minutes,
  seconds,
  isCritical,
  expiresAt,
  onPayNow,
  payNowPending = false,
  onCancel,
  className,
}: PendingPaymentBannerProps) {
  const expiresTime = expiresAt
    ? new Date(parseBackendInstant(expiresAt)).toLocaleTimeString("vi-VN", {
        hour: "numeric",
        minute: "2-digit",
      })
    : "khi hết thời gian giữ chỗ";

  return (
    <div
      className={cn(
        "rounded-2xl border border-amber-200 bg-gradient-to-r from-amber-50/90 via-rose-50/70 to-white shadow-sm",
        className,
      )}
    >
      <div className="flex flex-col gap-5 px-5 py-4 sm:px-6 sm:py-5 lg:flex-row lg:items-center lg:justify-between">
        <div className="flex items-start gap-4">
          <div className="flex h-10 w-10 flex-shrink-0 items-center justify-center rounded-xl bg-amber-100 text-amber-700">
            <AlarmClock className="h-5 w-5" />
          </div>
          <div>
            <p className="text-xs font-semibold tracking-[0.2em] text-amber-600 uppercase">
              Đang chờ thanh toán
            </p>
            <h3 className="font-display mt-1 text-lg font-semibold text-slate-900">
              Hoàn tất thanh toán để giữ chỗ của bạn
            </h3>
            <p className="mt-2 text-sm text-amber-700">
              Chỗ của bạn được giữ đến {expiresTime}. Lượt đặt phòng sẽ hết hạn
              nếu không thanh toán kịp thời.
            </p>
          </div>
        </div>

        <div className="flex flex-col gap-3 sm:flex-row sm:items-center">
          <PaymentCountdownTimer
            minutes={minutes}
            seconds={seconds}
            isCritical={isCritical}
            size="md"
          />
          <div className="flex flex-col gap-2 sm:flex-row">
            <button
              type="button"
              onClick={onPayNow}
              disabled={payNowPending}
              aria-busy={payNowPending}
              className="inline-flex items-center justify-center gap-2 rounded-full bg-rose-500 px-5 py-2.5 text-sm font-medium text-white transition-colors hover:bg-rose-600 disabled:cursor-not-allowed disabled:opacity-60"
            >
              {payNowPending
                ? "Đang chuyển đến VNPAY..."
                : "Hoàn tất thanh toán"}
              <ArrowRight className="h-4 w-4" />
            </button>
            <button
              type="button"
              onClick={onCancel}
              className="inline-flex items-center justify-center rounded-full border border-amber-200 px-5 py-2.5 text-sm font-medium text-amber-700 transition-colors hover:bg-amber-50"
            >
              Hủy đặt phòng
            </button>
          </div>
        </div>
      </div>
    </div>
  );
}
