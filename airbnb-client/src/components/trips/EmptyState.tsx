"use client";
import { Plane, Heart, XCircle } from "lucide-react";
import Link from "next/link";

interface EmptyStateProps {
  type: "upcoming" | "completed" | "cancelled" | "wishlist";
}

const config = {
  upcoming: {
    icon: Plane,
    title: "Chưa có chuyến đi sắp tới",
    description:
      "Đã đến lúc lên kế hoạch cho chuyến phiêu lưu tiếp theo! Khám phá hàng nghìn chỗ ở độc đáo trên khắp thế giới.",
    action: "Bắt đầu khám phá",
    href: "/",
    color: "text-rose-400",
    bg: "bg-rose-50",
  },
  completed: {
    icon: Plane,
    title: "Chưa có chuyến đi nào hoàn tất",
    description:
      "Lịch sử du lịch sẽ xuất hiện tại đây sau khi bạn hoàn tất chuyến đi đầu tiên.",
    action: "Tìm chỗ ở",
    href: "/",
    color: "text-slate-400",
    bg: "bg-slate-50",
  },
  cancelled: {
    icon: XCircle,
    title: "Không có chuyến đi nào bị hủy",
    description:
      "Bạn chưa hủy chuyến đi nào. Hy vọng bạn sẽ không bao giờ phải làm vậy!",
    action: null,
    href: "/",
    color: "text-slate-400",
    bg: "bg-slate-50",
  },
  wishlist: {
    icon: Heart,
    title: "Danh sách yêu thích của bạn đang trống",
    description: "Lưu những chỗ ở bạn thích để xem lại sau.",
    action: "Khám phá chỗ ở",
    href: "/",
    color: "text-rose-400",
    bg: "bg-rose-50",
  },
};

export function EmptyState({ type }: EmptyStateProps) {
  const c = config[type];
  const Icon = c.icon;

  return (
    <div className="flex flex-col items-center justify-center py-20 px-6 text-center">
      <div
        className={`w-20 h-20 rounded-full ${c.bg} flex items-center justify-center mb-6`}
      >
        <Icon className={`w-9 h-9 ${c.color}`} />
      </div>
      <h3 className="text-xl font-semibold text-slate-900 mb-2 font-display">
        {c.title}
      </h3>
      <p className="text-slate-500 max-w-sm mb-8 text-sm leading-relaxed">
        {c.description}
      </p>
      {c.action && (
        <Link
          href={c.href}
          className="inline-flex items-center gap-2 bg-rose-500 hover:bg-rose-600 text-white px-6 py-3 rounded-full text-sm font-medium transition-all duration-200 hover:shadow-lg hover:shadow-rose-200 hover:-translate-y-0.5"
        >
          {c.action}
        </Link>
      )}
    </div>
  );
}
