"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import type { ReactNode } from "react";
import { useEffect, useState } from "react";
import { useSelector } from "react-redux";
import { authStorage } from "@/lib/auth-storage";
import { hasRealmRole, isJwtExpired } from "@/lib/jwt";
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
  const reduxToken = useSelector((state: RootState) => state.auth.token);
  const [storageToken, setStorageToken] = useState<string | null>(null);
  const [checkedStorage, setCheckedStorage] = useState(false);

  useEffect(() => {
    setStorageToken(authStorage.getAccessToken());
    setCheckedStorage(true);
  }, []);

  const token = reduxToken ?? storageToken;
  if (!checkedStorage && !reduxToken) {
    return <div className="min-h-[50vh] animate-pulse bg-neutral-50" />;
  }

  if (!token || isJwtExpired(token)) {
    return (
      <div className="mx-auto max-w-xl px-6 py-20 text-center">
        <h1 className="text-2xl font-semibold">Host sign-in required</h1>
        <Link
          className="mt-6 inline-flex rounded-full bg-neutral-950 px-6 py-3 text-white"
          href="/login"
        >
          Sign in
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
        <h1 className="text-2xl font-semibold">Host role required</h1>
        <p className="mt-3 text-neutral-600">
          Complete host onboarding before managing listings or reservations.
        </p>
        <Link
          className="mt-6 inline-flex rounded-full bg-neutral-950 px-6 py-3 text-white"
          href="/host/become"
        >
          Become a host
        </Link>
      </div>
    );
  }

  return children;
}
