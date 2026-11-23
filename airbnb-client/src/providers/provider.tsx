"use client";

import { usePathname, useRouter } from "next/navigation";
import type React from "react";
import { useEffect } from "react";
import { Provider, useDispatch, useSelector } from "react-redux";
import { toast } from "sonner";
import { AuthSessionHandler } from "@/components/auth/auth-session-handler";
import { selectIsAuthenticated } from "@/features/auth/authSelectors";
import {
  fetchMeThunk,
  hydrateAuthFromStorage,
  restoreSessionThunk,
} from "@/features/auth/authSlice";
import { authStorage } from "@/lib/auth-storage";
import { hasRealmRole, isJwtExpired } from "@/lib/jwt";
import { safeNextPath } from "@/lib/route-access";
import { syncServerSession } from "@/lib/server-session";
import type { AppDispatch, RootState } from "@/store";
import { store } from "@/store";

function hasAdminRole(token: string | null) {
  if (!token) return false;
  if (isJwtExpired(token)) return false;
  return hasRealmRole(token, "ADMIN");
}

function AuthInitializer() {
  const dispatch = useDispatch<AppDispatch>();
  const pathname = usePathname();
  const router = useRouter();
  const isAuthenticated = useSelector(selectIsAuthenticated);
  // The access token lives only in memory and every change is mirrored into Redux
  // (auth-token-refreshed -> hydrateAuthFromStorage), so Redux is the single source of truth.
  const token = useSelector((state: RootState) => state.auth.token);
  const effectiveToken = isAuthenticated ? token : null;
  const hasValidToken = Boolean(
    effectiveToken && !isJwtExpired(effectiveToken),
  );

  useEffect(() => {
    // Lần render client đầu tiên: dựng lại Redux auth state từ localStorage.
    // Nếu thiếu hydrate này, sau khi reload trang localStorage vẫn có access
    // token hợp lệ nhưng UI sẽ tạm nghĩ user đang anonymous.
    const storedToken = authStorage.getAccessToken();
    dispatch(hydrateAuthFromStorage());

    if (!storedToken || isJwtExpired(storedToken)) {
      dispatch(restoreSessionThunk());
    }
  }, [dispatch]);

  useEffect(() => {
    const handleTokenRefreshed = () => {
      // Axios refresh cập nhật localStorage bên ngoài Redux. Event này là cầu
      // nối để Redux sync lại sau một lần silent refresh token.
      dispatch(hydrateAuthFromStorage());
    };

    window.addEventListener("auth-token-refreshed", handleTokenRefreshed);
    return () =>
      window.removeEventListener("auth-token-refreshed", handleTokenRefreshed);
  }, [dispatch]);

  useEffect(() => {
    if (isAuthenticated && token && !isJwtExpired(token)) {
      // Đồng bộ user profile theo token hiện tại. Cố ý tách khỏi interceptor:
      // refresh token là concern recover network request, còn /me là concern
      // hydrate UI state.
      //
      // Debug tip: nếu Network tab hiển thị /refresh xong gọi /me, effect này
      // thường là lý do. Nếu thấy quá nhiều request, chỉ fetch /me sau
      // login/reload hoặc sau flow đổi role/profile.
      dispatch(fetchMeThunk(token));
    }
  }, [dispatch, isAuthenticated, token]);

  // Mirror every new access token into the frontend-domain gating cookie used by src/proxy.ts.
  useEffect(() => {
    if (hasValidToken && effectiveToken) {
      void syncServerSession(effectiveToken);
    }
  }, [effectiveToken, hasValidToken]);

  useEffect(() => {
    if (!hasValidToken || !effectiveToken) return;

    if (pathname === "/login" || pathname === "/register") {
      // The proxy sends signed-out visitors of /admin or /host here with ?next=. Go back there
      // only after the gating cookie is set, otherwise the proxy would bounce them to /login.
      const next = safeNextPath(
        new URLSearchParams(window.location.search).get("next"),
      );
      let cancelled = false;
      void syncServerSession(effectiveToken).then((synced) => {
        if (cancelled) return;
        if (!synced) {
          // Without the gating cookie the proxy would send /admin or /host straight back here,
          // looping forever. Land on the public home page instead.
          toast.error(
            "Signed in, but the protected area could not be opened. Please try again later.",
          );
          router.replace("/");
          return;
        }
        router.replace(next ?? (hasAdminRole(effectiveToken) ? "/admin" : "/"));
      });
      return () => {
        cancelled = true;
      };
    }
  }, [effectiveToken, hasValidToken, pathname, router]);

  return null;
}

function Providers({ children }: { children: React.ReactNode }) {
  return (
    <Provider store={store}>
      <AuthInitializer />
      <AuthSessionHandler />
      {children}
    </Provider>
  );
}

export default Providers;
