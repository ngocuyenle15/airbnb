"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { type ReactNode, useEffect, useState } from "react";
import { useSelector } from "react-redux";
import { selectAuthStatus } from "@/features/auth/authSelectors";
import { useAccessTokenRefresh } from "@/hooks/useAccessTokenRefresh";
import { hasRealmRole } from "@/lib/jwt";
import { safeNextPath } from "@/lib/route-access";
import type { RootState } from "@/store";

const ONBOARDING_PATHS = new Set(["/host/become"]);

export function HostRouteGuard({
  children,
  allowOnboarding = false,
}: {
  children: ReactNode;
  allowOnboarding?: boolean;
}) {
  const pathname = usePathname();
  const [search, setSearch] = useState("");
  // Redux mirrors the in-memory access token; it is the single source of truth.
  const token = useSelector((state: RootState) => state.auth.token);
  const authStatus = useSelector(selectAuthStatus);
  const { expired, refreshing } = useAccessTokenRefresh(token);

  useEffect(() => {
    if (pathname) {
      setSearch(window.location.search);
    }
  }, [pathname]);

  // S6: after a reload the session is restored from the refresh cookie. Until that finishes the
  // user is not "signed out", so show a skeleton instead of the sign-in prompt.
  // The same goes for an expired access token that is being renewed with the refresh cookie.
  if ((!token && authStatus === "restoring") || refreshing) {
    return (
      <div
        className="min-h-[50vh] animate-pulse bg-neutral-50"
        aria-busy="true"
      />
    );
  }

  if (!token || expired) {
    const safeTarget = safeNextPath(`${pathname}${search}`);
    const loginHref = safeTarget
      ? `/login?next=${encodeURIComponent(safeTarget)}`
      : "/login";

    return (
      <div className="mx-auto max-w-xl px-6 py-20 text-center">
        <h1 className="text-2xl font-semibold">
          Cần đăng nhập tài khoản chủ nhà
        </h1>
        <Link
          className="mt-6 inline-flex rounded-full bg-neutral-950 px-6 py-3 text-white"
          href={loginHref}
        >
          Đăng nhập
        </Link>
      </div>
    );
  }

  // Onboarding pages do not require the HOST role yet, but they still require
  // an authenticated user because the payout account is tied to that user.
  if (allowOnboarding && ONBOARDING_PATHS.has(pathname)) {
    return children;
  }

  if (!hasRealmRole(token, "HOST")) {
    return (
      <div className="mx-auto max-w-xl px-6 py-20 text-center">
        <h1 className="text-2xl font-semibold">Cần quyền chủ nhà</h1>
        <p className="mt-3 text-neutral-600">
          Hoàn tất đăng ký chủ nhà trước khi quản lý chỗ ở hoặc đặt phòng.
        </p>
        <Link
          className="mt-6 inline-flex rounded-full bg-neutral-950 px-6 py-3 text-white"
          href="/host/become"
        >
          Trở thành chủ nhà
        </Link>
      </div>
    );
  }

  return children;
}
