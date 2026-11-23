/**
 * Frontend-domain session cookie for server-side route gating (proxy.ts).
 *
 * The access token lives only in browser memory and the refresh cookie is scoped to the API path,
 * so the Next.js server never sees either. After the client obtains a verified access token it
 * posts it to /api/session, which stores ONLY {sub, roles, exp} here, HMAC-signed with
 * SESSION_COOKIE_SECRET. The cookie is not a credential for the API: every API call is still
 * authorised by the backend with the bearer token. Its only job is to keep the admin/host UI from
 * being served to visitors who are not signed in with the right role.
 *
 * Web Crypto only, so the same code runs in the proxy and in route handlers.
 */
export const SESSION_COOKIE_NAME = "airstay_session";
/** Upper bound; the client re-posts on every token refresh, so roles stay current. */
export const SESSION_COOKIE_MAX_AGE_SECONDS = 12 * 60 * 60;

export type SessionClaims = { sub: string; roles: string[]; exp: number };

const encoder = new TextEncoder();

function toBase64Url(bytes: Uint8Array) {
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary)
    .replace(/\+/g, "-")
    .replace(/\//g, "_")
    .replace(/=+$/, "");
}

export function fromBase64Url(value: string) {
  const base64 = value.replace(/-/g, "+").replace(/_/g, "/");
  const padded = base64 + "=".repeat((4 - (base64.length % 4)) % 4);
  const binary = atob(padded);
  return Uint8Array.from(binary, (char) => char.charCodeAt(0));
}

/** null when unset or too short to be a real secret: gating is then disabled. */
export function getSessionSecret(): string | null {
  const secret = process.env.SESSION_COOKIE_SECRET?.trim();
  return secret && secret.length >= 32 ? secret : null;
}

async function hmacKey(secret: string) {
  return crypto.subtle.importKey(
    "raw",
    encoder.encode(secret),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign", "verify"],
  );
}

export async function signSession(
  claims: SessionClaims,
  secret: string,
): Promise<string> {
  const payload = toBase64Url(encoder.encode(JSON.stringify(claims)));
  const signature = await crypto.subtle.sign(
    "HMAC",
    await hmacKey(secret),
    encoder.encode(payload),
  );
  return `${payload}.${toBase64Url(new Uint8Array(signature))}`;
}

export async function verifySession(
  value: string | undefined | null,
  secret: string,
  nowSeconds = Math.floor(Date.now() / 1000),
): Promise<SessionClaims | null> {
  if (!value) return null;
  const [payload, signature, extra] = value.split(".");
  if (!payload || !signature || extra !== undefined) return null;
  try {
    const valid = await crypto.subtle.verify(
      "HMAC",
      await hmacKey(secret),
      fromBase64Url(signature),
      encoder.encode(payload),
    );
    if (!valid) return null;
    const claims = JSON.parse(
      new TextDecoder().decode(fromBase64Url(payload)),
    ) as Partial<SessionClaims>;
    if (
      typeof claims.sub !== "string" ||
      !Array.isArray(claims.roles) ||
      typeof claims.exp !== "number" ||
      claims.exp <= nowSeconds
    ) {
      return null;
    }
    return {
      sub: claims.sub,
      roles: claims.roles.filter((role) => typeof role === "string"),
      exp: claims.exp,
    };
  } catch {
    return null;
  }
}
