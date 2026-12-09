"use client";

import { useEffect } from "react";
import "./globals.css";

export default function GlobalError({
  error,
  reset,
}: {
  error: Error & { digest?: string };
  reset: () => void;
}) {
  useEffect(() => {
    console.error("Unhandled application error:", error);
  }, [error]);

  return (
    <html lang="vi">
      <body className="m-0 bg-white font-sans text-[#222222] antialiased">
        <div className="flex min-h-screen items-center justify-center px-4 py-16">
          <div className="w-full max-w-md rounded-3xl border border-[#ebebeb] bg-white p-8 text-center shadow-sm">
            <p className="text-xs font-semibold uppercase tracking-[0.18em] text-[#ff385c]">
              Airstay
            </p>
            <h1 className="mt-3 text-2xl font-semibold tracking-tight text-[#222222]">
              Something went wrong
            </h1>
            <p className="mt-2 text-sm leading-6 text-zinc-500">
              An unexpected error interrupted the application. Try reloading the
              page or return to the homepage.
            </p>
            <div className="mt-6 flex flex-wrap items-center justify-center gap-3">
              <button
                type="button"
                onClick={reset}
                className="inline-flex items-center justify-center rounded-full bg-[#ff385c] px-5 py-2.5 text-sm font-semibold text-white transition hover:bg-[#e61e4d]"
              >
                Try again
              </button>
              <a
                href="/"
                className="inline-flex items-center justify-center rounded-full border border-[#dddddd] px-5 py-2.5 text-sm font-semibold text-[#222222] transition hover:border-[#222222]"
              >
                Back to home
              </a>
            </div>
          </div>
        </div>
      </body>
    </html>
  );
}
