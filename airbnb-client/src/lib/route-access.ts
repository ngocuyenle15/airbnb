import type { SessionClaims } from "@/lib/session-cookie";

export type RouteDecision =
  | { action: "allow" }
  | { action: "login" }
  | { action: "forbidden" };

/** Same normalisation as the client guards (src/lib/jwt.ts hasRealmRole). */
export function hasRole(roles: string[], role: string) {
  const wanted = role.toUpperCase();
  return roles.some((current) => {
    const normalized = current.toUpperCase();
    return normalized === wanted || normalized === `ROLE_${wanted}`;
  });
}

/**
 * Server-side gate for protected areas. Data is authorised by the backend regardless; this keeps
 * the admin/host UI (and its bundles) from being served to the wrong visitors.
 */
export function decideRouteAccess(
  pathname: string,
  session: SessionClaims | null,
): RouteDecision {
  const normalizedPath =
    pathname.length > 1 ? pathname.replace(/\/+$/, "") || "/" : pathname;
  const isAdmin =
    normalizedPath === "/admin" || normalizedPath.startsWith("/admin/");
  const isHost =
    normalizedPath === "/host" || normalizedPath.startsWith("/host/");
  if (!isAdmin && !isHost) return { action: "allow" };
  if (!session) return { action: "login" };

  if (isAdmin) {
    return hasRole(session.roles, "ADMIN")
      ? { action: "allow" }
      : { action: "forbidden" };
  }
  // Host onboarding only needs a signed-in user; the payout account belongs to that user.
  if (normalizedPath === "/host/become") return { action: "allow" };
  return hasRole(session.roles, "HOST")
    ? { action: "allow" }
    : { action: "forbidden" };
}

/** Only same-site relative paths may be used as a post-login destination. */
export function safeNextPath(value: string | null | undefined): string | null {
  if (!value || !value.startsWith("/") || value.startsWith("//")) return null;
  if (value.includes("\\")) return null;
  // No control characters (e.g. "/\t/evil.example" is treated as "//evil.example" by browsers).
  for (const char of value) {
    if (char.charCodeAt(0) < 0x20) return null;
  }
  const pathnameOnly = value.split(/[?#]/, 1)[0].replace(/\/+$/, "") || "/";
  if (pathnameOnly === "/login" || pathnameOnly === "/register") {
    return null;
  }
  return value;
}
