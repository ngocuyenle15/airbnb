import { fromBase64Url } from "@/lib/session-cookie";

/**
 * Server-side verification of a Keycloak access token (RS256) against the realm JWKS, with Web
 * Crypto. Used by /api/session before it issues the gating cookie, so a forged or expired token
 * can never grant an admin/host session cookie.
 *
 * KEYCLOAK_ISSUER_URI must equal the `iss` claim (the browser-facing realm URL). Inside Docker the
 * Next.js server may need another address to reach Keycloak: set KEYCLOAK_JWKS_URI for that.
 */
type Jwk = JsonWebKey & { kid?: string; use?: string; alg?: string };

const JWKS_CACHE_MS = 5 * 60 * 1000;
let jwksCache: { fetchedAt: number; keys: Jwk[] } | null = null;

function issuer() {
  return (
    process.env.KEYCLOAK_ISSUER_URI?.trim() ||
    "http://localhost:8080/realms/airbnb"
  ).replace(/\/+$/, "");
}

function jwksUri() {
  return (
    process.env.KEYCLOAK_JWKS_URI?.trim() ||
    `${issuer()}/protocol/openid-connect/certs`
  );
}

async function loadKeys(forceRefresh: boolean): Promise<Jwk[]> {
  if (
    !forceRefresh &&
    jwksCache &&
    Date.now() - jwksCache.fetchedAt < JWKS_CACHE_MS
  ) {
    return jwksCache.keys;
  }
  const response = await fetch(jwksUri(), { cache: "no-store" });
  if (!response.ok) throw new Error(`JWKS request failed: ${response.status}`);
  const body = (await response.json()) as { keys?: Jwk[] };
  const keys = (body.keys ?? []).filter(
    (key) => key.kty === "RSA" && (!key.use || key.use === "sig"),
  );
  jwksCache = { fetchedAt: Date.now(), keys };
  return keys;
}

export type VerifiedAccessToken = { sub: string; roles: string[]; exp: number };

export async function verifyKeycloakAccessToken(
  token: string,
): Promise<VerifiedAccessToken | null> {
  const parts = token.split(".");
  if (parts.length !== 3) return null;
  try {
    const decode = (segment: string) =>
      JSON.parse(new TextDecoder().decode(fromBase64Url(segment)));
    const header = decode(parts[0]) as { alg?: string; kid?: string };
    if (header.alg !== "RS256" || !header.kid) return null;

    let jwk = (await loadKeys(false)).find((key) => key.kid === header.kid);
    if (!jwk) {
      // Keycloak rotated its keys since the last fetch.
      jwk = (await loadKeys(true)).find((key) => key.kid === header.kid);
    }
    if (!jwk) return null;

    const key = await crypto.subtle.importKey(
      "jwk",
      { kty: jwk.kty, n: jwk.n, e: jwk.e },
      { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
      false,
      ["verify"],
    );
    const valid = await crypto.subtle.verify(
      "RSASSA-PKCS1-v1_5",
      key,
      fromBase64Url(parts[2]),
      new TextEncoder().encode(`${parts[0]}.${parts[1]}`),
    );
    if (!valid) return null;

    const payload = decode(parts[1]) as {
      sub?: string;
      iss?: string;
      exp?: number;
      realm_access?: { roles?: unknown };
    };
    const now = Math.floor(Date.now() / 1000);
    if (
      typeof payload.sub !== "string" ||
      payload.iss?.replace(/\/+$/, "") !== issuer() ||
      typeof payload.exp !== "number" ||
      payload.exp <= now
    ) {
      return null;
    }
    const roles = Array.isArray(payload.realm_access?.roles)
      ? payload.realm_access.roles.filter(
          (role): role is string => typeof role === "string",
        )
      : [];
    return { sub: payload.sub, roles, exp: payload.exp };
  } catch {
    return null;
  }
}
