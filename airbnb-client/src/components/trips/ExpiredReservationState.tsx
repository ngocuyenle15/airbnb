import { AlertTriangle } from "lucide-react";
import { cn } from "@/lib/utils";

interface ExpiredReservationStateProps {
  title?: string;
  message?: string;
  className?: string;
}

export function ExpiredReservationState({
  title = "Đặt phòng đã hết hạn",
  message = "Lượt đặt phòng này đã hết hạn vì chưa thanh toán kịp thời.",
  className,
}: ExpiredReservationStateProps) {
  return (
    <div
      className={cn(
        "rounded-2xl border border-slate-200 bg-slate-50/80 px-5 py-4 sm:px-6 sm:py-5",
        className,
      )}
    >
      <div className="flex flex-col gap-4 sm:flex-row sm:items-start">
        <div className="flex h-10 w-10 flex-shrink-0 items-center justify-center rounded-xl bg-slate-200 text-slate-600">
          <AlertTriangle className="h-5 w-5" />
        </div>
        <div>
          <p className="text-xs font-semibold tracking-[0.2em] text-slate-500 uppercase">
            Đã hết hạn thanh toán
          </p>
          <h3 className="font-display mt-1 text-lg font-semibold text-slate-900">
            {title}
          </h3>
          <p className="mt-2 text-sm text-slate-600">{message}</p>
        </div>
      </div>
    </div>
  );
}
