"use client";

import { AlertTriangle, Loader2, RefreshCw, X } from "lucide-react";
import { useEffect, useState } from "react";
import { findCancellationPolicyDetail } from "@/lib/cancellation-policy";
import { formatCurrency } from "@/lib/utils";
import type {
  BookingCancellationPolicy,
  BookingPaymentSummary,
  GuestCancellationQuoteResponse,
} from "@/types/booking.type";
import { parseBackendInstant, serverNow } from "@/lib/server-clock";

interface CancelReservationModalProps {
  isOpen: boolean;
  policy: BookingCancellationPolicy | null;
  payment: BookingPaymentSummary | null;
  quote: GuestCancellationQuoteResponse | null;
  quoteLoading?: boolean;
  quoteError?: string | null;
  submitting?: boolean;
  onClose: () => void;
  onRetryQuote: () => void;
  onConfirm: (reason: string, quoteId: string) => void;
}

export function CancelReservationModal({
  isOpen,
  policy,
  payment,
  quote,
  quoteLoading = false,
  quoteError,
  submitting = false,
  onClose,
  onRetryQuote,
  onConfirm,
}: CancelReservationModalProps) {
  const [reason, setReason] = useState("");

  useEffect(() => {
    if (isOpen) setReason("");
  }, [isOpen]);

  // quoteExpired is computed during render; re-render exactly when the quote expires so Confirm
  // is disabled even if nothing else changes while the modal is open.
  const [, setExpiryTick] = useState(0);
  const expiresAtMs = quote ? parseBackendInstant(quote.expiresAt) : Number.NaN;
  useEffect(() => {
    if (!isOpen || !Number.isFinite(expiresAtMs)) return;
    const delay = expiresAtMs - serverNow();
    if (delay <= 0) return;
    const timer = window.setTimeout(
      () => setExpiryTick((tick) => tick + 1),
      // setTimeout overflows above ~24.8 days; quotes live minutes, cap defensively.
      Math.min(delay + 50, 2_147_000_000),
    );
    return () => window.clearTimeout(timer);
  }, [isOpen, expiresAtMs]);

  if (!isOpen) return null;

  const reasons = [
    "Thay đổi kế hoạch",
    "Tìm được lựa chọn tốt hơn",
    "Việc khẩn cấp cá nhân",
    "Hạn chế đi lại",
    "Vấn đề về chỗ ở",
    "Khác",
  ];

  const currency = quote?.currency ?? payment?.currency ?? "USD";
  const refundAmount = Number(quote?.refundAmount ?? 0);
  const quoteExpired = quote ? expiresAtMs <= serverNow() : false;
  const canConfirm = Boolean(
    reason && quote && !quoteExpired && !quoteLoading && !submitting,
  );
  const quoteExpiresAt = quote
    ? new Date(expiresAtMs).toLocaleTimeString("vi-VN", {
        hour: "numeric",
        minute: "2-digit",
      })
    : null;

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4 backdrop-blur-sm">
      <div className="w-full max-w-md rounded-2xl bg-white shadow-2xl">
        <div className="flex items-center justify-between border-slate-100 border-b p-6">
          <h2 className="font-display text-lg font-semibold text-slate-900">
            Hủy đặt phòng
          </h2>
          <button
            type="button"
            onClick={onClose}
            className="flex h-8 w-8 items-center justify-center rounded-full transition-colors hover:bg-slate-100"
            aria-label="Đóng"
          >
            <X className="h-4 w-4 text-slate-500" />
          </button>
        </div>

        <div className="p-6">
          <div className="mb-6 flex items-start gap-4 rounded-xl bg-amber-50 p-4">
            <AlertTriangle className="mt-0.5 h-5 w-5 flex-shrink-0 text-amber-500" />
            <div>
              <p className="text-sm font-medium text-amber-800">
                Xem lại chính sách hủy
              </p>
              <p className="mt-1 text-sm text-amber-700">
                {findCancellationPolicyDetail(policy?.type)?.rules.join(" ") ??
                  "Chưa có thông tin chính sách hủy."}
              </p>
            </div>
          </div>

          {quoteLoading ? (
            <div className="mb-6 flex items-center gap-3 rounded-xl border border-slate-100 p-4 text-sm text-slate-600">
              <Loader2 className="h-4 w-4 animate-spin" />
              Đang tính báo giá hủy phòng của bạn...
            </div>
          ) : quoteError ? (
            <div className="mb-6 rounded-xl border border-red-100 bg-red-50 p-4">
              <p className="text-sm font-medium text-red-700">{quoteError}</p>
              <button
                type="button"
                onClick={onRetryQuote}
                className="mt-3 inline-flex items-center gap-2 text-sm font-medium text-red-700 underline underline-offset-2"
              >
                <RefreshCw className="h-3.5 w-3.5" />
                Thử lại
              </button>
            </div>
          ) : quote ? (
            <div className="mb-6 space-y-3 rounded-xl border border-slate-100 p-4">
              <div className="flex justify-between text-sm">
                <span className="text-slate-600">Tổng đã thanh toán</span>
                <span className="font-medium">
                  {formatCurrency(Number(payment?.totalAmount ?? 0), currency)}
                </span>
              </div>
              <div className="flex justify-between text-sm">
                <span className="text-slate-600">Hoàn tiền phòng</span>
                <span className="font-medium">
                  {formatCurrency(Number(quote.accommodationRefund), currency)}
                </span>
              </div>
              <div className="flex justify-between text-sm">
                <span className="text-slate-600">Hoàn phí dọn dẹp</span>
                <span className="font-medium">
                  {formatCurrency(Number(quote.cleaningFeeRefund), currency)}
                </span>
              </div>
              <div className="flex justify-between text-sm">
                <span className="text-slate-600">Hoàn phí dịch vụ</span>
                <span className="font-medium">
                  {formatCurrency(Number(quote.serviceFeeRefund), currency)}
                </span>
              </div>
              {Number(quote.taxesRefund) > 0 ? (
                <div className="flex justify-between text-sm">
                  <span className="text-slate-600">Hoàn thuế</span>
                  <span className="font-medium">
                    {formatCurrency(Number(quote.taxesRefund), currency)}
                  </span>
                </div>
              ) : null}
              <div className="border-slate-100 border-t pt-3">
                <div className="flex justify-between text-sm">
                  <span className="text-slate-600">Không được hoàn</span>
                  <span className="font-medium text-slate-900">
                    {formatCurrency(
                      Number(quote.nonRefundableAmount),
                      currency,
                    )}
                  </span>
                </div>
                <div className="mt-2 flex justify-between text-sm">
                  <span className="text-slate-900">Số tiền hoàn</span>
                  <span
                    className={`font-semibold ${
                      refundAmount > 0 ? "text-emerald-600" : "text-red-500"
                    }`}
                  >
                    {refundAmount > 0
                      ? formatCurrency(refundAmount, currency)
                      : "Không hoàn tiền"}
                  </span>
                </div>
                <p className="mt-2 text-xs text-slate-500">
                  Báo giá hết hạn lúc {quoteExpiresAt}. Nếu xác nhận sau thời
                  điểm này, bạn cần lấy báo giá mới.
                </p>
                {quoteExpired ? (
                  <button
                    type="button"
                    onClick={onRetryQuote}
                    className="mt-3 inline-flex items-center gap-2 text-sm font-medium text-rose-600 underline underline-offset-2 hover:text-rose-700"
                  >
                    <RefreshCw className="h-3.5 w-3.5" />
                    Lấy báo giá mới
                  </button>
                ) : null}
              </div>
            </div>
          ) : null}

          <p className="mb-3 text-sm text-slate-600">Lý do hủy</p>
          <div className="mb-6 grid grid-cols-2 gap-2">
            {reasons.map((item) => (
              <button
                key={item}
                type="button"
                onClick={() => setReason(item)}
                className={`rounded-xl border p-3 text-sm font-medium transition-all ${
                  reason === item
                    ? "border-rose-400 bg-rose-50 text-rose-700"
                    : "border-slate-200 text-slate-700 hover:border-slate-300"
                }`}
              >
                {item}
              </button>
            ))}
          </div>

          <button
            type="button"
            onClick={() => quote && onConfirm(reason, quote.quoteId)}
            disabled={!canConfirm}
            className="mb-3 w-full rounded-xl bg-rose-500 py-3 text-sm font-medium text-white transition-colors hover:bg-rose-600 disabled:cursor-not-allowed disabled:opacity-50"
          >
            {submitting
              ? "Đang hủy..."
              : quoteExpired
                ? "Báo giá đã hết hạn"
                : "Xác nhận hủy"}
          </button>
          <button
            type="button"
            onClick={onClose}
            className="w-full rounded-xl py-2.5 text-sm text-slate-600 transition-colors hover:text-slate-900"
          >
            Giữ đặt phòng
          </button>
        </div>
      </div>
    </div>
  );
}
