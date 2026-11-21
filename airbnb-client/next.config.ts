import type { NextConfig } from "next";
import path from "node:path";

// Only hosts we actually serve images from. "**" turned /_next/image into an open image proxy
// (anyone could make the server fetch and resize arbitrary URLs). Extra hosts: comma-separated
// IMAGE_REMOTE_HOSTS, e.g. "cdn.example.com,images.example.org".
const imageHosts = [
  "res.cloudinary.com",
  "images.unsplash.com",
  "lh3.googleusercontent.com",
  ...(process.env.IMAGE_REMOTE_HOSTS ?? "")
    .split(",")
    .map((host) => host.trim())
    .filter(Boolean),
];

// Security headers. script-src is NOT restricted yet: Next.js inline bootstrap scripts need a
// per-request nonce (proxy/middleware) before 'unsafe-inline' can be dropped; that change must be
// tested in a browser with Google Maps. The directives below are safe without nonces.
const securityHeaders = [
  {
    key: "Content-Security-Policy",
    value: [
      "object-src 'none'",
      "base-uri 'self'",
      "frame-ancestors 'none'",
      "form-action 'self'",
    ].join("; "),
  },
  { key: "X-Content-Type-Options", value: "nosniff" },
  { key: "Referrer-Policy", value: "strict-origin-when-cross-origin" },
  { key: "X-Frame-Options", value: "DENY" },
];

const nextConfig: NextConfig = {
  output: "standalone",
  async headers() {
    return [{ source: "/:path*", headers: securityHeaders }];
  },
  turbopack: {
    root: path.resolve(__dirname),
  },
  images: {
    remotePatterns: imageHosts.map((hostname) => ({
      protocol: "https" as const,
      hostname,
      pathname: "/**",
    })),
  },
};

export default nextConfig;
