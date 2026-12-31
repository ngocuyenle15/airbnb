"use client";

import { Shield } from "lucide-react";
import Image from "next/image";
import { toSafeImageUrl } from "@/lib/safe-image-url";
import type { BookingDetailHost } from "@/types/booking.type";

interface HostCardProps {
  host: BookingDetailHost | null;
}

function initials(name?: string | null) {
  return (name ?? "Chủ nhà")
    .split(" ")
    .filter(Boolean)
    .slice(0, 2)
    .map((part) => part[0]?.toUpperCase())
    .join("");
}

function joinedYear(joinedAt?: string | null) {
  if (!joinedAt) return "gần đây";
  const year = new Date(joinedAt).getFullYear();
  return Number.isFinite(year) ? `từ năm ${year}` : "gần đây";
}

export function HostCard({ host }: HostCardProps) {
  const name = host?.fullName ?? "Chủ nhà";
  const safeAvatarUrl = toSafeImageUrl(host?.avatarUrl);

  return (
    <div className="rounded-2xl border border-slate-100 bg-white p-6 shadow-sm">
      <div className="flex items-start gap-4">
        <div className="relative flex-shrink-0">
          <div className="relative flex h-16 w-16 items-center justify-center overflow-hidden rounded-full bg-slate-900 text-sm font-semibold text-white ring-2 ring-rose-100">
            {safeAvatarUrl ? (
              <Image
                src={safeAvatarUrl}
                alt={name}
                fill
                className="object-cover"
                sizes="64px"
              />
            ) : (
              initials(name)
            )}
          </div>
          {host?.superHost ? (
            <div className="absolute -right-1 -bottom-1 flex h-6 w-6 items-center justify-center rounded-full bg-rose-500">
              <Shield className="h-3 w-3 text-white" />
            </div>
          ) : null}
        </div>
        <div>
          <h3 className="font-display text-base font-semibold text-slate-900">
            {name}
          </h3>
          {host?.superHost ? (
            <span className="text-xs font-medium text-rose-500">
              Chủ nhà siêu cấp
            </span>
          ) : null}
          <p className="mt-0.5 text-sm text-slate-500">
            Đón tiếp khách {joinedYear(host?.joinedAt)}
          </p>
        </div>
      </div>
    </div>
  );
}
