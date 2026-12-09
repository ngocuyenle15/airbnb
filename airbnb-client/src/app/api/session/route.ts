import { type NextRequest, NextResponse } from "next/server";
import { verifyKeycloakAccessToken } from "@/lib/keycloak-jwt";
import {
  getSessionSecret,
  SESSION_COOKIE_MAX_AGE_SECONDS,
  SESSION_COOKIE_NAME,
  signSession,
} from "@/lib/session-cookie";

// Issues / clears the frontend-domain gating cookie (see src/lib/session-cookie.ts).
export const dynamic = "force-dynamic";

const cookieOptions = {
  httpOnly: true,
  sameSite: "lax" as const,
  secure: process.env.NODE_ENV === "production",
  path: "/",
};

const noStoreHeaders = {
  "Cache-Control": "no-store",
};

/** Rejects cross-site calls (logout CSRF); same-origin fetches always send Origin on POST/DELETE. */
function isSameOrigin(request: NextRequest) {
  const origin = request.headers.get("origin");
  if (!origin) {
    const fetchSite = request.headers.get("sec-fetch-site");
    if (!fetchSite) return true;
    return fetchSite === "same-origin" || fetchSite === "none";
  }
  try {
    // Compare hosts as the browser saw them: behind a reverse proxy nextUrl.origin can be the
    // internal address, which would reject every legitimate call.
    const publicHost =
      request.headers.get("x-forwarded-host")?.split(",")[0]?.trim() ||
      request.headers.get("host") ||
      request.nextUrl.host;
    return new URL(origin).host === publicHost;
  } catch {
    return false;
  }
}

export async function POST(request: NextRequest) {
  const secret = getSessionSecret();
  if (!secret) {
    // Gating is disabled without a secret; the client treats this as "nothing to do".
    return new NextResponse(null, { status: 204, headers: noStoreHeaders });
  }
  if (!isSameOrigin(request)) {
    return NextResponse.json(
      { error: "forbidden" },
      { status: 403, headers: noStoreHeaders },
    );
  }

  const authorization = request.headers.get("authorization") ?? "";
  const token = authorization.startsWith("Bearer ")
    ? authorization.slice("Bearer ".length).trim()
    : "";
  const verified = token ? await verifyKeycloakAccessToken(token) : null;
  if (!verified) {
    const response = NextResponse.json(
      { error: "invalid token" },
      { status: 401, headers: noStoreHeaders },
    );
    response.cookies.set(SESSION_COOKIE_NAME, "", {
      ...cookieOptions,
      maxAge: 0,
    });
    return response;
  }

  const exp = Math.floor(Date.now() / 1000) + SESSION_COOKIE_MAX_AGE_SECONDS;
  const value = await signSession(
    { sub: verified.sub, roles: verified.roles, exp },
    secret,
  );
  const response = new NextResponse(null, {
    status: 204,
    headers: noStoreHeaders,
  });
  response.cookies.set(SESSION_COOKIE_NAME, value, {
    ...cookieOptions,
    maxAge: SESSION_COOKIE_MAX_AGE_SECONDS,
  });
  return response;
}

export async function DELETE(request: NextRequest) {
  if (!isSameOrigin(request)) {
    return NextResponse.json(
      { error: "forbidden" },
      { status: 403, headers: noStoreHeaders },
    );
  }
  const response = new NextResponse(null, {
    status: 204,
    headers: noStoreHeaders,
  });
  response.cookies.set(SESSION_COOKIE_NAME, "", {
    ...cookieOptions,
    maxAge: 0,
  });
  return response;
}
