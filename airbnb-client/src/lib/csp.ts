/**
 * Per-request Content-Security-Policy built by src/proxy.ts.
 *
 * script-src uses a nonce + 'strict-dynamic': only scripts carrying the nonce (Next.js attaches
 * it to its own scripts during dynamic rendering) and scripts they load (the Google Maps loader
 * creates a <script> tag at runtime, and Maps loads its own modules) may run. Injected inline
 * scripts and javascript: URLs are blocked. 'unsafe-inline' and https: are fallbacks that
 * CSP3 browsers ignore when a nonce / 'strict-dynamic' is present.
 *
 * style-src keeps 'unsafe-inline': React style={{}} attributes, next/font, sonner and Google Maps
 * all inject inline styles, and nonces do not cover style attributes.
 */
export function buildContentSecurityPolicy({
  nonce,
  isDev,
  apiOrigins,
}: {
  nonce: string;
  isDev: boolean;
  apiOrigins: string[];
}) {
  const directives: Record<string, string[]> = {
    "default-src": ["'self'"],
    "script-src": [
      "'self'",
      `'nonce-${nonce}'`,
      "'strict-dynamic'",
      "'unsafe-inline'",
      "https:",
      // React needs eval for dev-only debugging features; never in production.
      ...(isDev ? ["'unsafe-eval'"] : []),
    ],
    "style-src": ["'self'", "'unsafe-inline'", "https://fonts.googleapis.com"],
    "img-src": ["'self'", "data:", "blob:", "https:"],
    "font-src": ["'self'", "data:", "https://fonts.gstatic.com"],
    "connect-src": [
      "'self'",
      ...apiOrigins,
      "https://*.googleapis.com",
      "https://*.gstatic.com",
      ...(isDev ? ["ws:", "wss:"] : []),
    ],
    "worker-src": ["'self'", "blob:"],
    "frame-src": ["'self'", "https://www.google.com"],
    "object-src": ["'none'"],
    "base-uri": ["'self'"],
    "form-action": ["'self'"],
    "frame-ancestors": ["'none'"],
  };
  return Object.entries(directives)
    .map(([name, values]) => `${name} ${values.join(" ")}`)
    .join("; ");
}

/** Origins of the API gateway the browser talks to (from NEXT_PUBLIC_API_BASE_URL). */
export function apiOriginsFromEnv(value: string | undefined): string[] {
  if (!value) return [];
  try {
    return [new URL(value).origin];
  } catch {
    return [];
  }
}
