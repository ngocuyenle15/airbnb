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
const JWKS_FORCE_REFRESH_COOLDOWN_MS = 30 * 1000;
const JWKS_FETCH_TIMEOUT_MS = 5000;
let jwksCache: { fetchedAt: number; keys: Jwk[] } | null = null;
let lastForcedRefreshAt = 0;
let jwksInFlight: Promise<Jwk[]> | null = null;

function issuer(): string | null {
  const configured = process.env.KEYCLOAK_ISSUER_URI?.trim();
  if (configured) return configured.replace(/\/+$/, "");
  if (process.env.NODE_ENV === "production") return null;
  return "http://localhost:8080/realms/airbnb";
}

function jwksUri(resolvedIssuer: string) {
  return (
    process.env.KEYCLOAK_JWKS_URI?.trim() ||
    `${resolvedIssuer}/protocol/openid-connect/certs`
  );
}

async function loadKeys(
  forceRefresh: boolean,
  resolvedIssuer: string,
): Promise<Jwk[]> {
  const now = Date.now();
  if (!forceRefresh && jwksCache && now - jwksCache.fetchedAt < JWKS_CACHE_MS) {
    return jwksCache.keys;
  }
  if (
    forceRefresh &&
    jwksCache &&
    now - lastForcedRefreshAt < JWKS_FORCE_REFRESH_COOLDOWN_MS
  ) {
    return jwksCache.keys;
  }
  if (jwksInFlight) {
    return jwksInFlight;
  }
  if (forceRefresh) {
    lastForcedRefreshAt = now;
  }
  jwksInFlight = (async () => {
    const response = await fetch(jwksUri(resolvedIssuer), {
      cache: "no-store",
      signal: AbortSignal.timeout(JWKS_FETCH_TIMEOUT_MS),
    });
    if (!response.ok) throw new Error(`JWKS request failed: ${response.status}`);
    const body = (await response.json()) as { keys?: Jwk[] };
    const keys = (body.keys ?? []).filter(
      (key) => key.kty === "RSA" && (!key.use || key.use === "sig"),
    );
    jwksCache = { fetchedAt: Date.now(), keys };
    return keys;
  })().finally(() => {
    jwksInFlight = null;
  });
  return jwksInFlight;
}

export type VerifiedAccessToken = { sub: string; roles: string[]; exp: number };

export async function verifyKeycloakAccessToken(
  token: string,
): Promise<VerifiedAccessToken | null> {
  const expectedIssuer = issuer();
  if (!expectedIssuer) return null;

  const parts = token.split(".");
  if (parts.length !== 3) return null;
  try {
    const decode = (segment: string) =>
      JSON.parse(new TextDecoder().decode(fromBase64Url(segment)));
    const header = decode(parts[0]) as { alg?: string; kid?: string };
    if (header.alg !== "RS256" || !header.kid) return null;

    let jwk = (await loadKeys(false, expectedIssuer)).find(
      (key) => key.kid === header.kid,
    );
    if (!jwk) {
      // Keycloak rotated its keys since the last fetch.
      jwk = (await loadKeys(true, expectedIssuer)).find(
        (key) => key.kid === header.kid,
      );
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
      nbf?: number;
      typ?: string;
      azp?: string;
      aud?: string | string[];
      realm_access?: { roles?: unknown };
    };
    const now = Math.floor(Date.now() / 1000);
    if (
      typeof payload.sub !== "string" ||
      payload.iss?.replace(/\/+$/, "") !== expectedIssuer ||
      typeof payload.exp !== "number" ||
      payload.exp <= now ||
      (typeof payload.nbf === "number" && payload.nbf > now) ||
      (typeof payload.typ === "string" && payload.typ !== "Bearer")
    ) {
      return null;
    }
    const clientId = process.env.KEYCLOAK_CLIENT_ID?.trim();
    if (clientId) {
      const audMatches = Array.isArray(payload.aud)
        ? payload.aud.includes(clientId)
        : payload.aud === clientId;
      if (payload.azp !== clientId && !audMatches) {
        return null;
      }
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
