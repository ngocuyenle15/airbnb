"use client";

import { GlobeIcon } from "lucide-react";
import Image from "next/image";
import Link from "next/link";
import { usePathname } from "next/navigation";
import { useEffect, useState } from "react";
import { useSelector } from "react-redux";
import {
  selectCurrentUser,
  selectIsAuthenticated,
} from "@/features/auth/authSelectors";
import { toSafeImageUrl } from "@/lib/safe-image-url";
import { cn } from "@/lib/utils";
import Logo from "../logo";
import NotificationBell from "./notification-bell";
import UserMenu from "./user-menu";

const navItems = [
  {
    label: "Listings",
    href: "/host/listings",
  },
  // Điểm vào chính cho host quản lý reservation trên toàn bộ listing.
  {
    label: "Reservations",
    href: "/host/reservations",
  },
  {
    label: "Transactions",
    href: "/host/transactions",
  },
];

function HostHeader() {
  const pathname = usePathname();
  const user = useSelector(selectCurrentUser);
  const rawIsAuthenticated = useSelector(selectIsAuthenticated);
  const [mounted, setMounted] = useState(false);

  useEffect(() => {
    setMounted(true);
  }, []);

  const isAuthenticated = mounted && rawIsAuthenticated;
  const safeAvatarUrl = mounted ? toSafeImageUrl(user?.avatarUrl) : null;

  return (
    <header className="fixed top-0 left-0 right-0 z-50 border-b bg-gray-50">
      <div className="flex h-20 items-center justify-between px-6 lg:px-10">
        {/* Left */}
        <div className="shrink-0">
          <Logo />
        </div>

        {/* Center nav */}
        <nav className="hidden md:flex items-center gap-10">
          {navItems.map((item) => {
            // Route con như /host/reservations/:id vẫn phải giữ active tab Reservations
            // để host luôn biết mình đang ở trong module quản lý đặt phòng.
            const isActive =
              item.href === "/host"
                ? pathname === item.href
                : pathname === item.href ||
                  pathname.startsWith(`${item.href}/`);

            return (
              <Link
                key={item.href}
                href={item.href}
                className={cn(
                  "relative pb-2 text-[15px] font-medium transition",
                  isActive ? "text-black" : "text-neutral-500 hover:text-black",
                )}
              >
                {item.label}

                {isActive && (
                  <div className="absolute bottom-0 left-0 h-[2px] w-full bg-black rounded-full" />
                )}
              </Link>
            );
          })}
        </nav>

        {/* Right side */}
        <div className="flex items-center space-x-6 text-black">
          <Link
            href="/"
            className="text-sm hidden lg:flex whitespace-nowrap"
          >
            Switch to travelling
          </Link>

          <NotificationBell />

          {isAuthenticated && safeAvatarUrl ? (
            <Link href="/users/profile/about" aria-label="Profile">
              <Image
                src={safeAvatarUrl}
                alt="avatar"
                width={32}
                height={32}
                className="w-8 h-8 rounded-full object-cover cursor-pointer"
              />
            </Link>
          ) : (
            <GlobeIcon />
          )}

          <UserMenu />
        </div>
      </div>
    </header>
  );
}

export default HostHeader;
