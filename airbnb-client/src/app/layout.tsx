import type { Metadata } from "next";
import { connection } from "next/server";
import { Geist, Geist_Mono } from "next/font/google";
import { cn } from "@/lib/utils";
import ModalProvider from "@/providers/ModalProvider";
import Providers from "@/providers/provider";
import "./globals.css";

const geistSans = Geist({
  variable: "--font-sans",
  subsets: ["latin", "vietnamese"],
});

const geistMono = Geist_Mono({
  variable: "--font-geist-mono",
  subsets: ["latin", "vietnamese"],
  preload: false,
});

const siteName = "Airstay";
const siteDescription =
  "Airstay - Tìm và đặt chỗ ở cho chuyến đi tiếp theo của bạn.";

export const metadata: Metadata = {
  title: {
    default: siteName,
    template: `%s | ${siteName}`,
  },
  applicationName: siteName,
  description: siteDescription,
  appleWebApp: {
    title: siteName,
  },
  openGraph: {
    title: siteName,
    description: siteDescription,
    siteName,
    type: "website",
  },
  twitter: {
    card: "summary",
    title: siteName,
    description: siteDescription,
  },
};

export default async function RootLayout({
  children,
}: Readonly<{
  children: React.ReactNode;
}>) {
  // Every page is rendered per request so Next.js can attach the CSP nonce from src/proxy.ts to
  // its scripts; a statically prerendered page would carry no nonce and be blocked.
  await connection();
  return (
    <html lang="vi" className={cn("font-sans", geistSans.variable)}>
      <body className={`${geistMono.variable} antialiased`}>
        <Providers>
          <ModalProvider />
          {children}
        </Providers>
      </body>
    </html>
  );
}
