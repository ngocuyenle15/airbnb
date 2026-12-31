"use client";

import {
  AlertCircle,
  ArrowDownToLine,
  CalendarDays,
  ChevronLeft,
  ChevronRight,
  CircleDollarSign,
  RefreshCw,
} from "lucide-react";
import Link from "next/link";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useSelector } from "react-redux";
import apiClient from "@/api/client";
import { getHostReservations } from "@/api/endpoints/booking";
import {
  type HostIncomeTransaction,
  type HostPayoutAccount,
  listHostIncomeTransactions,
} from "@/api/endpoints/host";
import { HostPayoutAccountsCard } from "@/components/host/HostPayoutAccountsCard";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { selectAuthStatus } from "@/features/auth/authSelectors";
import {
  type CurrencyTotal,
  fetchPagesUntilCovered,
  sumByCurrency,
} from "@/lib/host-income";
import { hasRealmRole, parseJwt } from "@/lib/jwt";
import { parseBackendInstant } from "@/lib/server-clock";
import { cn, formatCurrency } from "@/lib/utils";
import type { RootState } from "@/store";
import type { HostReservationResponse } from "@/types/booking.type";
import { enumLabel } from "@/lib/labels";
import { backendMessage } from "@/lib/backend-messages";

const prefix = process.env.NEXT_PUBLIC_PREFIX as string;

const PAGE_SIZE = 8;
// booking-service clamps host reservation page size to 100.
const RESERVATIONS_PAGE_SIZE = 100;
const MAX_RESERVATION_PAGES = 10;
const loadingRows = Array.from({ length: 6 }, (_, index) => index);
const loadingColumns = ["amount", "listing", "method", "date", "status"];

function statusTone(status: string) {
  const normalized = status.toUpperCase();
  if (["COMPLETED", "SETTLED_EXTERNALLY"].includes(normalized)) {
    return "bg-emerald-50 text-emerald-700";
  }
  if (
    [
      "PENDING_CHECKIN",
      "SCHEDULED",
      "PROCESSING",
      "RETRY",
      "READY_FOR_SETTLEMENT",
      "ON_HOLD",
    ].includes(normalized)
  ) {
    return "bg-amber-50 text-amber-700";
  }
  if (
    ["FAILED", "CANCELLED", "ADJUSTMENT_REQUIRED", "REVERSED"].includes(
      normalized,
    )
  ) {
    return "bg-rose-50 text-rose-700";
  }
  return "bg-neutral-100 text-neutral-700";
}

function formatTransactionDate(value?: string | null) {
  if (!value) return "Chưa lên lịch";

  const ms = parseBackendInstant(value);
  if (Number.isNaN(ms)) return value;

  return new Date(ms).toLocaleString("vi-VN", {
    month: "short",
    day: "numeric",
    year: "numeric",
    hour: "2-digit",
    minute: "2-digit",
  });
}

function pickPayoutAccount(payload: unknown): HostPayoutAccount | null {
  const raw =
    payload && typeof payload === "object" && "data" in payload
      ? (payload as { data?: unknown }).data
      : payload;
  if (Array.isArray(raw)) {
    const accounts = raw as HostPayoutAccount[];
    return accounts.find((item) => item.isDefault) ?? accounts[0] ?? null;
  }
  if (raw && typeof raw === "object" && "bankName" in raw) {
    return raw as HostPayoutAccount;
  }
  return null;
}

function isCompleted(transaction: HostIncomeTransaction) {
  return ["COMPLETED", "SETTLED_EXTERNALLY"].includes(
    transaction.status?.toUpperCase(),
  );
}

function isPending(transaction: HostIncomeTransaction) {
  return [
    "PENDING_CHECKIN",
    "SCHEDULED",
    "PROCESSING",
    "RETRY",
    "READY_FOR_SETTLEMENT",
    "ON_HOLD",
  ].includes(transaction.status?.toUpperCase());
}

function formatCurrencyTotals(totals: CurrencyTotal[]) {
  if (totals.length === 0) return formatCurrency(0, "VND");
  return totals
    .map((total) => formatCurrency(total.amount, total.currency))
    .join(" · ");
}

function SummaryCard({
  label,
  value,
  detail,
  icon: Icon,
}: {
  label: string;
  value: string;
  detail: string;
  icon: typeof CircleDollarSign;
}) {
  return (
    <div className="rounded-[18px] border border-[#ebebeb] bg-white p-5 shadow-sm">
      <div className="flex items-start justify-between gap-4">
        <div>
          <p className="text-sm font-medium text-[#6a6a6a]">{label}</p>
          <p className="mt-2 text-2xl font-semibold tracking-tight text-[#222222]">
            {value}
          </p>
        </div>
        <div className="flex size-11 items-center justify-center rounded-full bg-[#fff1f3] text-[#ff385c]">
          <Icon className="size-5" />
        </div>
      </div>
      <p className="mt-4 text-sm text-[#6a6a6a]">{detail}</p>
    </div>
  );
}

export default function HostTransactionsPage() {
  const token = useSelector((state: RootState) => state.auth.token);
  const authStatus = useSelector(selectAuthStatus);
  const authReady = Boolean(token) || authStatus === "ready";
  const [transactions, setTransactions] = useState<HostIncomeTransaction[]>([]);
  const [reservations, setReservations] = useState<HostReservationResponse[]>(
    [],
  );
  const [payoutAccount, setPayoutAccount] = useState<HostPayoutAccount | null>(
    null,
  );
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [page, setPage] = useState(1);
  const requestIdRef = useRef(0);
  const manualAbortRef = useRef<AbortController | null>(null);

  const isHost = useMemo(() => !!token && hasRealmRole(token, "HOST"), [token]);
  const hostId = useMemo(
    () => (token ? parseJwt(token)?.sub : undefined),
    [token],
  );
  const hasToken = !!token;
  // Token refreshes change the token string but not the user. Read the latest token from a ref so
  // a refresh does not refetch everything and reset the table to page 1.
  const tokenRef = useRef(token);
  useEffect(() => {
    tokenRef.current = token;
  }, [token]);

  const loadTransactions = useCallback(
    async (signal?: AbortSignal) => {
      const currentToken = tokenRef.current;
      if (!hasToken || !currentToken || !isHost || !hostId) {
        if (!authReady) return;
        setLoading(false);
        return;
      }

      const requestId = ++requestIdRef.current;
      setLoading(true);
      setError("");
      try {
        const incomeData = await listHostIncomeTransactions(
          currentToken,
          hostId,
        );
        if (signal?.aborted || requestIdRef.current !== requestId) return;

        let reservationData: HostReservationResponse[] = [];
        try {
          reservationData = await fetchPagesUntilCovered(
            async (reservationPage) => {
              const response = await getHostReservations(
                tokenRef.current ?? currentToken,
                { page: reservationPage, size: RESERVATIONS_PAGE_SIZE },
                signal,
              );
              return {
                content: response.data?.content ?? [],
                totalPages: response.data?.totalPages ?? 0,
              };
            },
            (reservation) => reservation.reservationId,
            incomeData.map((transaction) => transaction.bookingId),
            MAX_RESERVATION_PAGES,
            signal,
          );
        } catch {
          // Keep payment-service transactions visible even if booking-service enrichment fails.
          reservationData = [];
        }

        if (signal?.aborted || requestIdRef.current !== requestId) return;
        setTransactions(incomeData);
        setReservations(reservationData);
        setPage(1);
      } catch {
        if (signal?.aborted || requestIdRef.current !== requestId) return;
        setTransactions([]);
        setReservations([]);
        setError("Không thể tải giao dịch thu nhập của chủ nhà.");
      } finally {
        if (!signal?.aborted && requestIdRef.current === requestId) {
          setLoading(false);
        }
      }
    },
    [authReady, hasToken, hostId, isHost],
  );

  useEffect(() => {
    const controller = new AbortController();
    void loadTransactions(controller.signal);

    return () => {
      controller.abort();
      manualAbortRef.current?.abort();
    };
  }, [loadTransactions]);

  useEffect(() => {
    const currentToken = tokenRef.current;
    if (!hasToken || !currentToken || !isHost || !hostId) {
      setPayoutAccount(null);
      return;
    }

    let active = true;
    apiClient
      .get(`${prefix}/users/host-payout-accounts/me`, {
        headers: { Authorization: `Bearer ${currentToken}` },
      })
      .then((res) => {
        if (!active) return;
        setPayoutAccount(pickPayoutAccount(res.data));
      })
      .catch(() => {
        if (!active) return;
        setPayoutAccount(null);
      });

    return () => {
      active = false;
    };
  }, [hasToken, hostId, isHost]);

  const handleManualRefresh = () => {
    manualAbortRef.current?.abort();
    const controller = new AbortController();
    manualAbortRef.current = controller;
    void loadTransactions(controller.signal);
  };

  const completedIncome = sumByCurrency(transactions.filter(isCompleted));
  const pendingIncome = sumByCurrency(transactions.filter(isPending));
  const failedCount = transactions.filter((transaction) =>
    ["FAILED", "CANCELLED", "ADJUSTMENT_REQUIRED", "REVERSED"].includes(
      transaction.status?.toUpperCase(),
    ),
  ).length;
  const totalPages = Math.max(1, Math.ceil(transactions.length / PAGE_SIZE));
  const reservationsByBookingId = useMemo(
    () =>
      new Map(
        reservations.map((reservation) => [
          reservation.reservationId,
          reservation,
        ]),
      ),
    [reservations],
  );
  const visibleTransactions = transactions.slice(
    (page - 1) * PAGE_SIZE,
    page * PAGE_SIZE,
  );

  if (authReady && !loading && (!token || !isHost)) {
    return (
      <main className="min-h-screen bg-[#f7f7f7] px-6 py-10">
        <div className="mx-auto max-w-3xl rounded-[18px] border border-[#ebebeb] bg-white p-8 text-center">
          <AlertCircle className="mx-auto size-10 text-[#ff385c]" />
          <h1 className="mt-4 text-2xl font-semibold text-[#222222]">
            Cần quyền chủ nhà
          </h1>
          <p className="mt-2 text-sm text-[#6a6a6a]">
            Đăng nhập bằng tài khoản chủ nhà để xem giao dịch thu nhập.
          </p>
        </div>
      </main>
    );
  }

  return (
    <main className="min-h-screen bg-[#f7f7f7] px-4 py-8 sm:px-8">
      <div className="mx-auto flex max-w-7xl flex-col gap-6">
        <div className="flex flex-col gap-4 sm:flex-row sm:items-end sm:justify-between">
          <div>
            <p className="text-sm font-semibold uppercase tracking-[0.16em] text-[#ff385c]">
              Thu nhập của chủ nhà
            </p>
            <h1 className="mt-2 text-3xl font-semibold tracking-tight text-[#222222]">
              Giao dịch
            </h1>
            <p className="mt-2 max-w-2xl text-sm text-[#6a6a6a]">
              Theo dõi thu nhập từ các lượt đặt phòng sau khi trừ phí nền tảng.
            </p>
          </div>
          <Button
            type="button"
            variant="outline"
            className="h-10 rounded-full"
            disabled={loading}
            onClick={handleManualRefresh}
          >
            <RefreshCw className={cn("size-4", loading && "animate-spin")} />
            Làm mới
          </Button>
        </div>

        <HostPayoutAccountsCard token={token} />

        <section className="grid gap-4 md:grid-cols-2 xl:grid-cols-4">
          <SummaryCard
            label="Thu nhập đã nhận"
            value={formatCurrencyTotals(completedIncome)}
            detail="Đã chuyển vào tài khoản liên kết của bạn"
            icon={CircleDollarSign}
          />
          <SummaryCard
            label="Thu nhập đang chờ"
            value={formatCurrencyTotals(pendingIncome)}
            detail="Đang chờ nhận phòng, lên lịch hoặc thử lại"
            icon={CalendarDays}
          />
          <SummaryCard
            label="Giao dịch"
            value={String(transactions.length)}
            detail="Tổng số khoản chi trả đã ghi nhận"
            icon={ArrowDownToLine}
          />
          <SummaryCard
            label="Cần xử lý"
            value={String(failedCount)}
            detail="Các khoản chi trả thất bại hoặc đã hủy"
            icon={AlertCircle}
          />
        </section>

        {error ? (
          <div className="rounded-[14px] border border-rose-100 bg-rose-50 px-4 py-3 text-sm text-rose-700">
            {error}
          </div>
        ) : null}

        <section className="overflow-hidden rounded-[18px] border border-[#ebebeb] bg-white shadow-sm">
          <div className="flex items-center justify-between border-b border-[#ebebeb] px-5 py-4">
            <div>
              <h2 className="text-base font-semibold text-[#222222]">
                Lịch sử thu nhập
              </h2>
              <p className="text-sm text-[#6a6a6a]">
                {transactions.length
                  ? `Hiển thị ${(page - 1) * PAGE_SIZE + 1}-${Math.min(page * PAGE_SIZE, transactions.length)} trên ${transactions.length}`
                  : "Không có bản ghi nào để hiển thị"}
              </p>
            </div>
          </div>

          <div className="overflow-x-auto">
            <table className="min-w-[820px] w-full text-left text-sm">
              <thead className="border-b border-[#ebebeb] bg-[#fafafa] text-xs uppercase text-[#6a6a6a]">
                <tr>
                  <th className="px-5 py-3 font-semibold">Số tiền</th>
                  <th className="px-5 py-3 font-semibold">Chỗ ở</th>
                  <th className="px-5 py-3 font-semibold">Phương thức</th>
                  <th className="px-5 py-3 font-semibold">Ngày</th>
                  <th className="px-5 py-3 font-semibold">Trạng thái</th>
                </tr>
              </thead>
              <tbody>
                {loading
                  ? loadingRows.map((row) => (
                      <tr key={row} className="border-b border-[#f1f1f1]">
                        {loadingColumns.map((column) => (
                          <td key={column} className="px-5 py-4">
                            <Skeleton className="h-5 w-full max-w-[160px] rounded-full" />
                          </td>
                        ))}
                      </tr>
                    ))
                  : visibleTransactions.map((transaction) => (
                      <tr
                        key={transaction.id}
                        className="border-b border-[#f1f1f1] last:border-0"
                      >
                        <td className="px-5 py-4">
                          <div className="font-semibold text-[#222222]">
                            {formatCurrency(
                              Number(transaction.amount ?? 0),
                              transaction.currency,
                            )}
                          </div>
                          <div className="text-xs uppercase text-[#6a6a6a]">
                            {transaction.currency}
                          </div>
                        </td>
                        <td className="px-5 py-4">
                          {(() => {
                            const reservation = reservationsByBookingId.get(
                              transaction.bookingId,
                            );
                            const listingTitle =
                              reservation?.listingTitle?.trim() ||
                              "Chưa có tên chỗ ở";

                            return (
                              <>
                                <Link
                                  href={`/host/reservations/${transaction.bookingId}`}
                                  className="font-medium text-[#222222] underline-offset-4 hover:underline"
                                >
                                  {listingTitle}
                                </Link>
                                <p className="mt-1 max-w-[300px] truncate text-xs text-[#6a6a6a]">
                                  {reservation?.reservationCode
                                    ? `${reservation.reservationCode} · ${transaction.bookingId}`
                                    : transaction.bookingId}
                                </p>
                              </>
                            );
                          })()}
                        </td>
                        <td className="px-5 py-4 text-[#4a4a4a]">
                          {enumLabel(transaction.payoutMethod) ?? "Chi trả"}
                        </td>
                        <td className="px-5 py-4 text-[#4a4a4a]">
                          {formatTransactionDate(transaction.createdAt)}
                        </td>
                        <td className="px-5 py-4">
                          <Badge
                            variant="secondary"
                            className={cn(
                              "rounded-full px-3 py-1 font-semibold",
                              statusTone(transaction.status),
                            )}
                          >
                            {enumLabel(transaction.status)}
                          </Badge>
                          {["FAILED", "CANCELLED"].includes(
                            transaction.status?.toUpperCase(),
                          ) && transaction.failureReason ? (
                            <p className="mt-1 max-w-[220px] text-xs text-rose-700">
                              {backendMessage(transaction.failureReason)}
                            </p>
                          ) : null}
                        </td>
                      </tr>
                    ))}
              </tbody>
            </table>
          </div>

          {!loading && transactions.length === 0 ? (
            <div className="px-5 py-12 text-center">
              <CircleDollarSign className="mx-auto size-10 text-[#b0b0b0]" />
              <h3 className="mt-4 text-lg font-semibold text-[#222222]">
                Chưa có giao dịch thu nhập nào
              </h3>
              <p className="mt-2 text-sm text-[#6a6a6a]">
                Khi khách thanh toán xong, các khoản chi trả sẽ xuất hiện ở đây.
              </p>
            </div>
          ) : null}

          {!loading && transactions.length > 0 ? (
            <div className="flex items-center justify-between border-t border-[#ebebeb] px-5 py-4">
              <p className="text-sm text-[#6a6a6a]">
                Trang {page} trên {totalPages}
              </p>
              <div className="flex items-center gap-2">
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  className="rounded-full"
                  disabled={page <= 1}
                  onClick={() => setPage((current) => Math.max(1, current - 1))}
                >
                  <ChevronLeft className="size-4" />
                  Trước
                </Button>
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  className="rounded-full"
                  disabled={page >= totalPages}
                  onClick={() =>
                    setPage((current) => Math.min(totalPages, current + 1))
                  }
                >
                  Tiếp
                  <ChevronRight className="size-4" />
                </Button>
              </div>
            </div>
          ) : null}
        </section>
      </div>
    </main>
  );
}
