import { cn } from "@/lib/utils";

export type PaymentStatus =
  | "paid"
  | "pending"
  | "failed"
  | "cancelled"
  | "refund_pending"
  | "refunded"
  | "partially_refunded"
  | "refund_failed"
  | "not_refunded";

interface BookingStatusBadgeProps {
  status: PaymentStatus;
  size?: "sm" | "md";
  className?: string;
}

const statusConfig: Record<
  PaymentStatus,
  { label: string; className: string }
> = {
  paid: {
    label: "Đã thanh toán",
    className: "bg-emerald-50 text-emerald-700 border border-emerald-200",
  },
  pending: {
    label: "Đang chờ",
    className: "bg-amber-50 text-amber-700 border border-amber-200",
  },
  failed: {
    label: "Thất bại",
    className: "bg-rose-50 text-rose-700 border border-rose-200",
  },
  cancelled: {
    label: "Đã hủy",
    className: "bg-slate-100 text-slate-600 border border-slate-200",
  },
  refund_pending: {
    label: "Đang chờ hoàn tiền",
    className: "bg-sky-50 text-sky-700 border border-sky-200",
  },
  refunded: {
    label: "Đã hoàn tiền",
    className: "bg-blue-50 text-blue-700 border border-blue-200",
  },
  partially_refunded: {
    label: "Đã hoàn tiền một phần",
    className: "bg-blue-50 text-blue-700 border border-blue-200",
  },
  refund_failed: {
    label: "Hoàn tiền thất bại",
    className: "bg-rose-50 text-rose-700 border border-rose-200",
  },
  not_refunded: {
    label: "Không hoàn tiền",
    className: "bg-slate-100 text-slate-600 border border-slate-200",
  },
};

export function BookingStatusBadge({
  status,
  size = "md",
  className,
}: BookingStatusBadgeProps) {
  const config = statusConfig[status];

  return (
    <span
      className={cn(
        "inline-flex items-center rounded-full font-medium tracking-wide",
        size === "sm" ? "px-2 py-0.5 text-xs" : "px-3 py-1 text-xs",
        config.className,
        className,
      )}
    >
      {config.label}
    </span>
  );
}
