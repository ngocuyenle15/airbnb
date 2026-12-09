/**
 * next/image only serves hosts listed in next.config.ts `images.remotePatterns`; any other host
 * throws in development and renders a broken image in production. User-supplied URLs (review
 * photos, avatars) are checked against the same list before they reach <Image> or an <a href>.
 *
 * Keep in sync with the defaults in next.config.ts (it can't be imported into client code). Extra
 * hosts configured there via IMAGE_REMOTE_HOSTS can be mirrored with NEXT_PUBLIC_IMAGE_REMOTE_HOSTS.
 */
const DEFAULT_IMAGE_HOSTS = [
  "res.cloudinary.com",
  "images.unsplash.com",
  "lh3.googleusercontent.com",
];

const allowedImageHosts = new Set(
  [
    ...DEFAULT_IMAGE_HOSTS,
    ...(process.env.NEXT_PUBLIC_IMAGE_REMOTE_HOSTS ?? "").split(","),
  ]
    .map((host) => host.trim().toLowerCase())
    .filter(Boolean),
);

const FLAKY_IMAGE_HOSTS = ["loremflickr.com", "picsum.photos"];

export function toSafeImageUrl(raw: string | null | undefined): string | null {
  if (!raw) return null;
  try {
    const url = new URL(raw.trim());
    if (url.protocol !== "https:") return null;
    return allowedImageHosts.has(url.hostname.toLowerCase())
      ? url.toString()
      : null;
  } catch {
    return null;
  }
}

/**
 * Returns true for third-party placeholder hosts that are flaky behind Next's image optimizer
 * and should be rendered with `unoptimized`.
 */
export function isFlakyImageHost(src: string): boolean {
  try {
    const hostname = new URL(src).hostname.replace(/^www\./, "").toLowerCase();
    return FLAKY_IMAGE_HOSTS.some(
      (domain) => hostname === domain || hostname.endsWith(`.${domain}`),
    );
  } catch {
    return false;
  }
}

/**
 * Resolves a listing/card image URL to a value safe for `next/image`, falling back to a local
 * asset when the URL is missing, invalid, or on a host not configured in `next.config.ts`.
 */
export function resolveListingImageUrl(
  raw: string | null | undefined,
  fallback = "/header/home.png",
): string {
  const trimmed = raw?.trim();
  if (!trimmed) return fallback;
  if (trimmed.startsWith("/") && !trimmed.startsWith("//")) {
    return trimmed;
  }
  const safe = toSafeImageUrl(trimmed);
  if (safe) return safe;
  if (isFlakyImageHost(trimmed)) {
    try {
      const url = new URL(trimmed);
      if (url.protocol === "https:") return url.toString();
    } catch {
      return fallback;
    }
  }
  return fallback;
}
