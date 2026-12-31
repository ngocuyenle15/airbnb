// ReservationStatusBadge.tsx

import { enumLabel } from "@/lib/labels";
import { cn } from "@/lib/utils";
import type { BookingStatus } from "@/types/booking.type";

interface ReservationStatusBadgeProps {
  status: BookingStatus;
  size?: "sm" | "md";
  className?: string;
}

const statusClasses: Record<BookingStatus, string> = {
  PENDING_PAYMENT: "bg-amber-50 text-amber-700 border border-amber-200",
  CONFIRMED: "bg-emerald-50 text-emerald-700 border border-emerald-200",
  CHECKED_IN: "bg-cyan-50 text-cyan-700 border border-cyan-200",
  CHECKED_OUT: "bg-blue-50 text-blue-700 border border-blue-200",
  COMPLETED: "bg-zinc-100 text-zinc-700 border border-zinc-200",
  CANCELLED_BY_GUEST: "bg-red-50 text-red-600 border border-red-200",
  CANCELLED_BY_HOST: "bg-red-50 text-red-600 border border-red-200",
  CANCELLED_BY_ADMIN: "bg-red-50 text-red-600 border border-red-200",
  EXPIRED: "bg-slate-100 text-slate-500 border border-slate-200",
};

export function ReservationStatusBadge({
  status,
  size = "md",
  className,
}: ReservationStatusBadgeProps) {
  return (
    <span
      className={cn(
        "inline-flex items-center rounded-full font-medium tracking-wide",

        size === "sm" ? "px-2 py-0.5 text-xs" : "px-3 py-1 text-xs",

        statusClasses[status],

        className,
      )}
    >
      {enumLabel(status)}
    </span>
  );
}
