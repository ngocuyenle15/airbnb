import { CreditCard, Download, ReceiptText } from "lucide-react";
import { formatCurrency, getNights } from "@/lib/utils";
import type { BookingPaymentSummary } from "@/types/booking.type";
import { getPaymentHeadline, getRefundAmount } from "@/lib/trip-payment";
import { BookingStatusBadge, type PaymentStatus } from "./BookingStatusBadge";
import { backendMessage } from "@/lib/backend-messages";

interface PaymentSummaryCardProps {
  payment: BookingPaymentSummary | null;
  paymentStatus: PaymentStatus;
  checkIn: string;
  checkOut: string;
  onDownload?: () => void;
}

const PAYMENT_META: Record<PaymentStatus, string> = {
  paid: "Đã thu khi đặt phòng",
  pending: "Đang chờ thu tiền",
  failed: "Cần thanh toán lại",
  cancelled: "Thanh toán đã bị hủy",
  refund_pending: "Đang xử lý hoàn tiền",
  refunded: "Đã hoàn về phương thức thanh toán ban đầu",
  partially_refunded: "Đã hoàn một phần về phương thức thanh toán ban đầu",
  refund_failed: "Không thể hoàn tiền, bộ phận hỗ trợ sẽ xử lý",
  not_refunded: "Không được hoàn tiền theo chính sách hủy",
};

export function PaymentSummaryCard({
  payment,
  paymentStatus,
  checkIn,
  checkOut,
  onDownload,
}: PaymentSummaryCardProps) {
  if (!payment) return null;

  const nights = Math.max(1, getNights(checkIn, checkOut));
  const nightlyRate = Math.round(
    Number(payment.accommodationAmount ?? 0) / nights,
  );
  const isPaid = paymentStatus === "paid";
  const refundAmount = getRefundAmount(payment, paymentStatus);
  const paymentMeta = PAYMENT_META[paymentStatus];
  return (
    <div className="rounded-2xl border border-slate-100 bg-white p-6 shadow-sm">
      <div className="mb-5 flex items-center justify-between">
        <h3 className="font-display font-semibold text-slate-900">
          Tóm tắt thanh toán
        </h3>
        <BookingStatusBadge status={paymentStatus} size="sm" />
      </div>

      {paymentStatus === "pending" ? (
        <div className="mb-4 rounded-xl border border-amber-100 bg-amber-50/70 p-3 text-xs text-amber-700">
          Đang chờ thanh toán. Hãy hoàn tất thanh toán để xác nhận lượt đặt
          phòng này.
        </div>
      ) : null}

      <div className="mb-5 space-y-3">
        <div className="flex justify-between text-sm">
          <span className="text-slate-600">
            {formatCurrency(nightlyRate, payment.currency)} x {nights} đêm
          </span>
          <span className="font-medium text-slate-900">
            {formatCurrency(
              Number(payment.accommodationAmount ?? 0),
              payment.currency,
            )}
          </span>
        </div>
        <div className="flex justify-between text-sm">
          <span className="text-slate-600">Phí dọn dẹp</span>
          <span className="font-medium text-slate-900">
            {formatCurrency(Number(payment.cleaningFee ?? 0), payment.currency)}
          </span>
        </div>
        <div className="flex justify-between text-sm">
          <span className="text-slate-600">Phí dịch vụ</span>
          <span className="font-medium text-slate-900">
            {formatCurrency(Number(payment.serviceFee ?? 0), payment.currency)}
          </span>
        </div>
        <div className="flex justify-between text-sm">
          <span className="text-slate-600">Thuế</span>
          <span className="font-medium text-slate-900">
            {formatCurrency(Number(payment.taxes ?? 0), payment.currency)}
          </span>
        </div>
        <div className="flex justify-between border-t border-slate-100 pt-3">
          <span className="font-semibold text-slate-900">Tổng cộng</span>
          <span className="text-lg font-bold text-slate-900">
            {formatCurrency(Number(payment.totalAmount ?? 0), payment.currency)}
          </span>
        </div>
        {refundAmount !== null ? (
          <div className="flex justify-between text-sm">
            <span className="text-slate-600">
              {getPaymentHeadline(payment, paymentStatus).label}
            </span>
            <span className="font-medium text-slate-900">
              {formatCurrency(refundAmount, payment.currency)}
            </span>
          </div>
        ) : null}
      </div>

      <div className="mb-4 flex items-center gap-3 rounded-xl bg-slate-50 p-3">
        <div className="flex h-9 w-9 flex-shrink-0 items-center justify-center rounded-lg bg-white shadow-sm">
          <CreditCard className="h-4 w-4 text-slate-700" />
        </div>
        <div>
          <p className="text-sm font-medium text-slate-900">Thanh toán VNPAY</p>
          <p className="text-xs text-slate-500">{paymentMeta}</p>
        </div>
      </div>

      {payment.refundPolicy ? (
        <div className="mb-4 flex items-start gap-3 rounded-xl border border-slate-100 p-3">
          <ReceiptText className="mt-0.5 h-4 w-4 flex-shrink-0 text-slate-500" />
          <p className="text-xs leading-relaxed text-slate-600">
            {backendMessage(payment.refundPolicy)}
          </p>
        </div>
      ) : null}

      {onDownload && isPaid ? (
        <button
          type="button"
          onClick={onDownload}
          className="flex w-full items-center justify-center gap-2 rounded-xl border border-slate-200 py-2.5 text-sm font-medium text-slate-700 transition-all duration-200 hover:border-slate-300 hover:bg-slate-50"
        >
          <Download className="h-4 w-4" />
          Tải biên nhận
        </button>
      ) : null}
    </div>
  );
}
