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
