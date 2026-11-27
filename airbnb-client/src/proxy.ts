import { type NextRequest, NextResponse } from "next/server";
import { apiOriginsFromEnv, buildContentSecurityPolicy } from "@/lib/csp";
import { decideRouteAccess } from "@/lib/route-access";
import {
  getSessionSecret,
  SESSION_COOKIE_NAME,
  verifySession,
} from "@/lib/session-cookie";

const apiOrigins = apiOriginsFromEnv(process.env.NEXT_PUBLIC_API_BASE_URL);
let warnedMissingSecret = false;

export async function proxy(request: NextRequest) {
  const { pathname, search } = request.nextUrl;

  // 1. Server-side gate for /admin and /host (see src/lib/route-access.ts).
  const secret = getSessionSecret();
  if (secret) {
    const session = await verifySession(
      request.cookies.get(SESSION_COOKIE_NAME)?.value,
      secret,
    );
    const decision = decideRouteAccess(pathname, session);
    if (decision.action === "login") {
      const loginUrl = new URL("/login", request.url);
      loginUrl.searchParams.set("next", `${pathname}${search}`);
      return NextResponse.redirect(loginUrl);
    }
    if (decision.action === "forbidden") {
      return NextResponse.redirect(new URL("/", request.url));
    }
  } else if (!warnedMissingSecret && process.env.NODE_ENV === "production") {
    warnedMissingSecret = true;
    console.warn(
      "SESSION_COOKIE_SECRET is not set (>= 32 chars): server-side gating of /admin and /host is disabled; client guards and backend authorisation still apply.",
    );
  }

  // 2. Per-request CSP nonce. Next.js reads the nonce from the request CSP header and attaches
  // it to its scripts while rendering (pages are dynamic: see app/layout.tsx).
  const nonce = btoa(crypto.randomUUID());
  const csp = buildContentSecurityPolicy({
    nonce,
    isDev: process.env.NODE_ENV === "development",
    apiOrigins,
  });
  const requestHeaders = new Headers(request.headers);
  requestHeaders.set("x-nonce", nonce);
  requestHeaders.set("Content-Security-Policy", csp);

  const response = NextResponse.next({ request: { headers: requestHeaders } });
  response.headers.set("Content-Security-Policy", csp);
  return response;
}

export const config = {
  // Pages only. Prefetches are NOT excluded: a prefetch of /admin must be gated too.
  // /admin and /host are listed explicitly so a path ending in a static extension
  // can never bypass the server-side gate.
  matcher: [
    "/admin",
    "/admin/:path*",
    "/host",
    "/host/:path*",
    "/((?!api/|_next/static|_next/image|favicon.ico|icon.png|apple-icon.png|header/|.*\\.(?:png|jpg|jpeg|gif|svg|webp|ico|txt|xml)$).*)",
  ],
};
