"use client";

import { Suspense, useEffect } from "react";
import { useSelector } from "react-redux";
import SearchHeader from "@/components/header/search-header";
import { selectIsAuthenticated } from "@/features/auth/authSelectors";
import { useWishlistStore } from "@/hooks/useWishlistStore";
import MainLayout from "@/layouts/main-layout";
import { authStorage } from "@/lib/auth-storage";
import type { RootState } from "@/store";

function SearchWishlistHydrator() {
  const authStatus = useSelector((state: RootState) => state.auth.status);
  const isAuthenticated = useSelector(selectIsAuthenticated);
  const token = useSelector((state: RootState) => state.auth.token);
  const { hydrateWishlist } = useWishlistStore();

  useEffect(() => {
    if (authStatus !== "ready" || !isAuthenticated) return;
    const requestToken = token ?? authStorage.getAccessToken();
    if (!requestToken) return;
    void hydrateWishlist(requestToken);
  }, [authStatus, hydrateWishlist, isAuthenticated, token]);

  return null;
}

export default function Layout({ children }: { children: React.ReactNode }) {
  return (
    <MainLayout
      contentOffset="none"
      header={
        <Suspense fallback={null}>
          <SearchHeader />
        </Suspense>
      }
      headerVariant="main"
      showFooter={true}
    >
      <SearchWishlistHydrator />
      {children}
    </MainLayout>
  );
}
