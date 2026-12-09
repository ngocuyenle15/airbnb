"use client";

// components/CountdownTimer.tsx
// Hiển thị đếm ngược thời gian còn lại để thanh toán

import { useEffect, useRef, useState } from "react";

interface CountdownTimerProps {
  secondsRemaining: number;
  onExpire?: () => void;
}

/**
 * CountdownTimer - Đếm ngược thời gian thanh toán.
 *
 * Khi booking ở trạng thái PENDING_PAYMENT, hiển thị countdown
 * để nhắc nhở user thanh toán trong 15 phút.
 */
export default function CountdownTimer({
  secondsRemaining,
  onExpire,
}: CountdownTimerProps) {
  const [timeLeft, setTimeLeft] = useState(secondsRemaining);
  const onExpireRef = useRef(onExpire);
  onExpireRef.current = onExpire;
  const expiredFiredRef = useRef(false);

  useEffect(() => {
    setTimeLeft(secondsRemaining);
    expiredFiredRef.current = false;
  }, [secondsRemaining]);

  useEffect(() => {
    if (secondsRemaining <= 0) return;

    const timer = window.setInterval(() => {
      setTimeLeft((prev) => {
        if (prev <= 1) {
          window.clearInterval(timer);
          return 0;
        }
        return prev - 1;
      });
    }, 1000);

    return () => window.clearInterval(timer);
  }, [secondsRemaining]);

  useEffect(() => {
    if (timeLeft <= 0 && !expiredFiredRef.current) {
      expiredFiredRef.current = true;
      onExpireRef.current?.();
    }
  }, [timeLeft]);

  const minutes = Math.floor(timeLeft / 60);
  const seconds = timeLeft % 60;

  const isUrgent = timeLeft < 120; // < 2 phút thì hiển thị màu đỏ

  if (timeLeft <= 0) {
    return (
      <div className="flex items-center gap-2 text-red-600 font-semibold">
        <span>⏰</span>
        <span>Đã hết thời gian thanh toán</span>
      </div>
    );
  }

  return (
    <div
      className={`flex items-center gap-2 font-mono font-bold text-lg ${isUrgent ? "text-red-500 animate-pulse" : "text-orange-500"}`}
    >
      <span>⏱</span>
      <span>
        Còn lại: {String(minutes).padStart(2, "0")}:
        {String(seconds).padStart(2, "0")}
      </span>
      {isUrgent && (
        <span className="text-sm font-normal text-red-400">(Sắp hết hạn!)</span>
      )}
    </div>
  );
}
