"use client";
import { useEffect, useState } from "react";
import {
  parseBackendInstant,
  serverNow,
  syncServerClock,
} from "@/lib/server-clock";

const getRemainingMs = (expiresAt?: string) => {
  if (!expiresAt) return 0;
  const expiresAtMs = parseBackendInstant(expiresAt);
  if (!Number.isFinite(expiresAtMs)) return 0;
  return Math.max(0, expiresAtMs - serverNow());
};

export function usePaymentCountdown(expiresAt?: string) {
  const [remainingMs, setRemainingMs] = useState(() =>
    getRemainingMs(expiresAt),
  );

  useEffect(() => {
    if (!expiresAt) {
      setRemainingMs(0);
      return;
    }

    let active = true;
    const tick = () => setRemainingMs(getRemainingMs(expiresAt));
    tick();
    // Re-evaluate once the server clock offset is known.
    void syncServerClock().then(() => {
      if (active) tick();
    });
    const interval = setInterval(tick, 1000);
    return () => {
      active = false;
      clearInterval(interval);
    };
  }, [expiresAt]);

  const minutes = Math.max(0, Math.floor(remainingMs / 60000));
  const seconds = Math.max(0, Math.floor((remainingMs % 60000) / 1000));
  const isExpired = remainingMs <= 0;
  const isCritical = remainingMs > 0 && remainingMs <= 5 * 60 * 1000;

  return { remainingMs, minutes, seconds, isExpired, isCritical };
}
