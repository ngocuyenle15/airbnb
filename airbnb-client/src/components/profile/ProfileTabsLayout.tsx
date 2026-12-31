"use client";

import { selectIsAuthenticated } from "@/features/auth/authSelectors";
import useLoginModal from "@/hooks/userLoginModal";
import { authStorage } from "@/lib/auth-storage";
import { isJwtExpired } from "@/lib/jwt";
import { cn } from "@/lib/utils";
import type { RootState } from "@/store";
import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { useEffect, useState } from "react";
import { useSelector } from "react-redux";

const tabs = [
  { label: "Giới thiệu về tôi", href: "/users/profile/about" },
  { label: "Chuyến đi trước đây", href: "/users/profile/past-trips" },
  { label: "Kết nối", href: "/users/profile/connections" },
];

const PRIVATE_PROFILE_SEGMENTS = new Set([
  "about",
  "past-trips",
  "connections",
]);

export default function ProfileTabsLayout({
  children,
}: {
  children: React.ReactNode;
}) {
  const pathname = usePathname();
  const profileSegmentMatch = (pathname || "").match(
    /^\/users\/profile\/([^/]+)$/,
  );
  const isPublicProfilePage = Boolean(
    profileSegmentMatch &&
      !PRIVATE_PROFILE_SEGMENTS.has(profileSegmentMatch[1]),
  );
  const router = useRouter();
  const openLoginModal = useLoginModal((state) => state.onOpen);
  const isAuthenticated = useSelector(selectIsAuthenticated);
  const authStatus = useSelector((state: RootState) => state.auth.status);
  const token = useSelector((state: RootState) => state.auth.token);
  const [checkedAuth, setCheckedAuth] = useState(false);
  const [storageToken, setStorageToken] = useState<string | null>(null);

  useEffect(() => {
    if (isPublicProfilePage) {
      setCheckedAuth(true);
      return;
    }

    if (authStatus !== "ready") {
      return;
    }

    const storedToken = authStorage.getAccessToken();
    setStorageToken(storedToken);

    if (
      isAuthenticated ||
      (token && !isJwtExpired(token)) ||
      (storedToken && !isJwtExpired(storedToken))
    ) {
      setCheckedAuth(true);
      return;
    }

    setCheckedAuth(true);
    router.replace("/");
    openLoginModal();
  }, [
    authStatus,
    isAuthenticated,
    token,
    router,
    openLoginModal,
    isPublicProfilePage,
  ]);

  if (isPublicProfilePage) {
    return (
      <div className="mx-auto w-full max-w-7xl px-4 pb-14 pt-8 md:px-8">
        {children}
      </div>
    );
  }

  const hasValidSession =
    isAuthenticated ||
    Boolean(token && !isJwtExpired(token)) ||
    Boolean(storageToken && !isJwtExpired(storageToken));

  if (!checkedAuth || !hasValidSession) {
    return null;
  }

  return (
    <div className="mx-auto grid w-full max-w-6xl grid-cols-1 gap-8 px-4 pb-14 pt-8 md:px-8 lg:grid-cols-12 lg:px-10">
      <aside className="lg:col-span-3">
        <div className="sticky top-36 rounded-2xl border bg-white p-4">
          <h2 className="px-3 pb-3 text-xl font-semibold">Hồ sơ</h2>
          <div className="space-y-1">
            {tabs.map((tab) => {
              const isActive = pathname.startsWith(tab.href);
              return (
                <Link
                  key={tab.href}
                  href={tab.href}
                  className={cn(
                    "block rounded-xl px-3 py-2 text-sm transition",
                    isActive
                      ? "bg-neutral-100 font-medium text-black"
                      : "text-neutral-600 hover:bg-neutral-50 hover:text-black",
                  )}
                >
                  {tab.label}
                </Link>
              );
            })}
          </div>
        </div>
      </aside>

      <section className="lg:col-span-9">{children}</section>
    </div>
  );
}
