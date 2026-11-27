"use client";

import Logo from "../logo";
import NotificationBell from "./notification-bell";
import UserMenu from "./user-menu";
import Link from "next/link";
import { useSelector } from "react-redux";
import {
  selectCurrentUser,
  selectIsAuthenticated,
} from "@/features/auth/authSelectors";
import type { RootState } from "@/store";
import { useEffect, useMemo, useState } from "react";
import { hasRealmRole } from "@/lib/jwt";
import { toSafeImageUrl } from "@/lib/safe-image-url";
import { GlobeIcon } from "lucide-react";
import Image from "next/image";

function SecondaryHeader() {
  const user = useSelector(selectCurrentUser);
  const rawIsAuthenticated = useSelector(selectIsAuthenticated);
  const rawToken = useSelector((state: RootState) => state.auth.token);
  const [mounted, setMounted] = useState(false);

  useEffect(() => {
    setMounted(true);
  }, []);

  const token = mounted ? rawToken : null;
  const isAuthenticated = mounted && rawIsAuthenticated;
  const isHost = useMemo(() => !!token && hasRealmRole(token, "HOST"), [token]);
  const safeAvatarUrl = mounted ? toSafeImageUrl(user?.avatarUrl) : null;

  return (
    <header className="fixed top-0 left-0 right-0 z-50 border-b bg-white">
      <div className="mx-auto flex h-20 items-center justify-between px-6 lg:px-10">
        {/* Left */}
        <Logo />

        {/* Right side */}
        <div className="flex items-center space-x-6 text-black">
          <Link
            href={!token ? "/login" : isHost ? "/host" : "/host/become"}
            className="text-sm hidden lg:flex whitespace-nowrap"
          >
            {isHost ? "Welcoming guests" : "Become a host"}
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

export default SecondaryHeader;
