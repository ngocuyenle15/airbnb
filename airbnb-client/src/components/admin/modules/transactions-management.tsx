"use client";

import { Calendar, Search } from "lucide-react";
import Link from "next/link";
import { useEffect, useMemo, useRef, useState } from "react";
import {
  type AdminPaymentOverviewSummary,
  type AdminReservationSummary,
  type AdminTransactionRecord,
  type AdminTransactionsPage,
  getAdminPaymentOverview,
  listAdminHostPayables,
  listAdminReservations,
  listAdminTransactionsPage,
  markAdminHostPayableSettled,
  resolveAdminHostPayableAdjustment,
} from "@/api/endpoints/admin";
import { useAdminToken } from "@/components/admin/admin-shell";
import {
  buildPayoutSummaryCards,
  buildServerSummaryCards,
} from "@/components/admin/admin-transactions-summary";
import {
  AdminEmptyState,
  AdminErrorState,
  AdminLoadingRows,
  AdminPageHeader,
  formatAdminDate,
  getAdminErrorMessage,
  TextStatusPill,
} from "@/components/admin/admin-ui";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/components/ui/table";
import { fetchPagesUntilCovered } from "@/lib/host-income";
import { cn, formatCurrency } from "@/lib/utils";
import { enumLabel } from "@/lib/labels";
import { backendMessage } from "@/lib/backend-messages";

type TransactionTab = "PAYMENTS" | "PAYOUTS" | "REFUNDS";

const tabs: Array<{ label: string; value: TransactionTab }> = [
  { label: "Thanh toán", value: "PAYMENTS" },
  { label: "Chi trả", value: "PAYOUTS" },
  { label: "Hoàn tiền", value: "REFUNDS" },
];
const PAGE_SIZE = 10;
const noRows: AdminTransactionRecord[] = [];

function statusTone(status: string) {
  const normalized = status.toUpperCase();
  if (
    [
      "PAID",
      "COMPLETED",
      "SUCCEEDED",
      "CAPTURED",
      "SETTLED_EXTERNALLY",
    ].includes(normalized)
  ) {
    return "success";
  }
  if (
    [
      "PENDING",
      "PROCESSING",
      "RETRY",
      "SCHEDULED",
      "READY_FOR_SETTLEMENT",
      "PENDING_CHECKIN",
      "ON_HOLD",
    ].includes(normalized)
  ) {
    return "warning";
  }
  if (
    [
      "FAILED",
      "CANCELLED",
      "REFUND_FAILED",
      "ADJUSTMENT_REQUIRED",
      "REVERSED",
    ].includes(normalized)
  ) {
    return "danger";
  }
  return "neutral";
}

function filterPayouts(
  rows: AdminTransactionRecord[],
  reservationsByBookingId: Map<string, AdminReservationSummary>,
  search: string,
) {
  const normalizedSearch = search.trim().toLowerCase();
  if (!normalizedSearch) return rows;
  return rows.filter((item) =>
    [
      item.id,
      item.bookingId,
      item.bookingId
        ? reservationsByBookingId.get(item.bookingId)?.hostName
        : undefined,
      item.status,
      item.currency,
      item.description,
      item.providerId,
    ]
      .filter(Boolean)
      .some((value) => String(value).toLowerCase().includes(normalizedSearch)),
  );
}

// booking-service clamps admin reservation pages to 200 rows.
const ADMIN_RESERVATION_PAGE_SIZE = 200;

/** Keeps only the last 4 digits, e.g. "0123456789" -> "******6789". */
export function maskAccountNumber(value?: string | null) {
  const digits = (value ?? "").replace(/\s+/g, "");
  if (!digits) return "";
  if (digits.length <= 4) return "*".repeat(digits.length);
  return `${"*".repeat(digits.length - 4)}${digits.slice(-4)}`;
}

export function TransactionsManagementModule() {
  const { token, userId } = useAdminToken();
  // Read through a ref so a renewed token does not reload the page.
  const tokenRef = useRef(token);
  tokenRef.current = token;
  const [overview, setOverview] = useState<AdminPaymentOverviewSummary | null>(
    null,
  );
  // Names for the rows on screen, kept while paging.
  const [reservationsByBookingId, setReservationsByBookingId] = useState<
    Map<string, AdminReservationSummary>
  >(() => new Map());
  const requestedBookingIdsRef = useRef(new Set<string>());
  // Payments and refunds are paged by the server.
  const [serverPage, setServerPage] = useState<AdminTransactionsPage | null>(
    null,
  );
  // Payouts need the bank details, which only the (unlimited) host-payables list returns.
  const [payouts, setPayouts] = useState<AdminTransactionRecord[]>([]);
  // S4: full payout account numbers stay out of the rendered rows until explicitly revealed.
  const [payoutAccountNumbers, setPayoutAccountNumbers] = useState<
    Record<string, string>
  >({});
  const [revealedPayoutIds, setRevealedPayoutIds] = useState<Set<string>>(
    () => new Set(),
  );
  const toggleRevealPayout = (id: string) =>
    setRevealedPayoutIds((current) => {
      const next = new Set(current);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [activeTab, setActiveTab] = useState<TransactionTab>("PAYMENTS");
  const [search, setSearch] = useState("");
  const [serverSearch, setServerSearch] = useState("");
  const [page, setPage] = useState(1);
  const [settlingPayout, setSettlingPayout] =
    useState<AdminTransactionRecord | null>(null);
  const [bankReference, setBankReference] = useState("");
  const [settlementNote, setSettlementNote] = useState("");
  const [resolvingAdjustment, setResolvingAdjustment] =
    useState<AdminTransactionRecord | null>(null);
  const [adjustmentNote, setAdjustmentNote] = useState("");
  const [settling, setSettling] = useState(false);
  const [settleFeedback, setSettleFeedback] = useState<string | null>(null);
  const [settleError, setSettleError] = useState<string | null>(null);
  const isPayoutTab = activeTab === "PAYOUTS";

  useEffect(() => {
    const timer = window.setTimeout(() => {
      setServerSearch(search.trim());
    }, 300);
    return () => window.clearTimeout(timer);
  }, [search]);

  useEffect(() => {
    if (!userId) return;
    let active = true;
    getAdminPaymentOverview(tokenRef.current)
      .then((response) => {
        if (active) setOverview(response.data?.summary ?? null);
      })
      .catch(() => {
        // Only the captured/refunded cards need it; they show N/A.
        if (active) setOverview(null);
      });
    return () => {
      active = false;
    };
  }, [userId]);

  useEffect(() => {
    if (!userId || activeTab === "PAYOUTS") return;
    let active = true;
    setLoading(true);
    setError(null);

    listAdminTransactionsPage(tokenRef.current, {
      type: activeTab === "PAYMENTS" ? "PAYMENT" : "REFUND",
      search: serverSearch,
      page: page - 1,
      size: PAGE_SIZE,
    })
      .then((response) => {
        if (!active) return;
        setServerPage(response.data ?? null);
      })
      .catch((err) => {
        if (!active) return;
        setServerPage(null);
        setError(getAdminErrorMessage(err, "Không thể tải giao dịch."));
      })
      .finally(() => {
        if (active) setLoading(false);
      });

    return () => {
      active = false;
    };
  }, [userId, activeTab, serverSearch, page]);

  useEffect(() => {
    if (!userId || !isPayoutTab) return;
    let active = true;
    setLoading(true);
    setError(null);

    listAdminHostPayables(tokenRef.current)
      .then((response) => {
        if (!active) return;
        const payables = response.data ?? [];
        setPayouts(
          payables.map((item) => ({
            id: item.id,
            type: "PAYOUT",
            bookingId: item.bookingId,
            customerId: item.hostId,
            status: item.status,
            amount: item.hostAmount,
            currency: item.currency,
            // S4: never render the full account number by default (screenshots, screen sharing).
            paymentMethod:
              `${item.bankCode ?? "Ngân hàng"} ${item.accountNumberMasked || maskAccountNumber(item.accountNumber)}`.trim(),
            description: `${item.accountHolderName ?? "Chủ nhà"} · ${item.bankName ?? "Chuyển khoản ngân hàng"}`,
            providerId: item.bankTransactionReference,
            createdAt: item.settledAt ?? item.eligibleAt,
          })),
        );
        // Payouts are manual bank transfers, so the admin can reveal the full number per row.
        setPayoutAccountNumbers(
          Object.fromEntries(
            payables.flatMap((item) =>
              item.accountNumber ? [[item.id, item.accountNumber]] : [],
            ),
          ),
        );
        setRevealedPayoutIds(new Set());
      })
      .catch((err) => {
        if (!active) return;
        setPayouts([]);
        setError(
          getAdminErrorMessage(
            err,
            "Không thể tải các khoản chi trả cho chủ nhà.",
          ),
        );
      })
      .finally(() => {
        if (active) setLoading(false);
      });

    return () => {
      active = false;
    };
  }, [userId, isPayoutTab]);

  async function handleConfirmSettle() {
    if (!settlingPayout || settling || !bankReference.trim()) return;
    setSettling(true);
    setSettleFeedback(null);
    setSettleError(null);
    try {
      const response = await markAdminHostPayableSettled(
        token,
        settlingPayout.id,
        {
          bankTransactionReference: bankReference.trim(),
          note: settlementNote.trim() || undefined,
        },
      );
      const updated = response.data;
      setPayouts((current) =>
        current.map((item) =>
          item.id === settlingPayout.id
            ? {
                ...item,
                status: updated?.status ?? "SETTLED_EXTERNALLY",
                providerId:
                  updated?.bankTransactionReference ??
                  (bankReference.trim() || item.providerId),
                createdAt: updated?.settledAt ?? item.createdAt,
              }
            : item,
        ),
      );
      setSettleFeedback("Đã đánh dấu khoản chi trả là đã quyết toán.");
      setSettlingPayout(null);
      setBankReference("");
      setSettlementNote("");
      setSettleError(null);
    } catch (err) {
      setSettleError(
        getAdminErrorMessage(
          err,
          "Không thể đánh dấu khoản chi trả là đã quyết toán.",
        ),
      );
    } finally {
      setSettling(false);
    }
  }

  async function handleResolveAdjustment() {
    if (!resolvingAdjustment || settling || !adjustmentNote.trim()) return;
    setSettling(true);
    setSettleFeedback(null);
    setSettleError(null);
    try {
      const response = await resolveAdminHostPayableAdjustment(
        token,
        resolvingAdjustment.id,
        { note: adjustmentNote.trim() },
      );
      const updated = response.data;
      setPayouts((current) =>
        current.map((item) =>
          item.id === resolvingAdjustment.id
            ? { ...item, status: updated?.status ?? "SETTLED_EXTERNALLY" }
            : item,
        ),
      );
      setSettleFeedback("Đã xử lý điều chỉnh khoản chi trả.");
      setResolvingAdjustment(null);
      setAdjustmentNote("");
      setSettleError(null);
    } catch (err) {
      setSettleError(
        getAdminErrorMessage(err, "Không thể xử lý điều chỉnh khoản chi trả."),
      );
    } finally {
      setSettling(false);
    }
  }

  const filteredPayouts = useMemo(
    () => filterPayouts(payouts, reservationsByBookingId, search),
    [payouts, reservationsByBookingId, search],
  );
  const serverItems = serverPage?.items ?? noRows;
  const totalRows = isPayoutTab
    ? filteredPayouts.length
    : (serverPage?.totalElements ?? 0);
  const totalPages = Math.max(1, Math.ceil(totalRows / PAGE_SIZE));
  const visibleRows = useMemo(() => {
    if (!isPayoutTab) return serverItems;
    const start = (page - 1) * PAGE_SIZE;
    return filteredPayouts.slice(start, start + PAGE_SIZE);
  }, [filteredPayouts, isPayoutTab, page, serverItems]);
  const summaryCards = useMemo(() => {
    if (activeTab === "PAYOUTS") {
      return buildPayoutSummaryCards(
        filteredPayouts,
        filteredPayouts.find((item) => item.currency)?.currency || "VND",
      );
    }
    return serverPage
      ? buildServerSummaryCards(
          activeTab,
          serverPage,
          overview,
          Boolean(serverSearch),
        )
      : [];
  }, [activeTab, filteredPayouts, overview, serverPage, serverSearch]);

  // Wait for the response before clamping: the row count of the previous tab says nothing here.
  useEffect(() => {
    if (!loading && page > totalPages) {
      setPage(totalPages);
    }
  }, [loading, page, totalPages]);

  // Guest and host names come from reservations. The payouts tab needs all of them because its
  // search covers the host name; the others only need the page on screen.
  useEffect(() => {
    if (!userId || loading) return;
    const requested = requestedBookingIdsRef.current;
    const neededBookingIds = (isPayoutTab ? payouts : serverItems)
      .map((item) => item.bookingId)
      .filter(
        (id): id is string => Boolean(id) && !requested.has(id as string),
      );
    if (neededBookingIds.length === 0) return;

    const controller = new AbortController();
    void fetchPagesUntilCovered(
      async (reservationPage) => {
        const response = await listAdminReservations(tokenRef.current, {
          page: reservationPage,
          size: ADMIN_RESERVATION_PAGE_SIZE,
        });
        const content = response.data ?? [];
        // Plain list without a total: a full page means there may be another one.
        return {
          content,
          totalPages:
            content.length === ADMIN_RESERVATION_PAGE_SIZE
              ? reservationPage + 2
              : reservationPage + 1,
        };
      },
      (reservation) => reservation.bookingId,
      neededBookingIds,
      10,
      controller.signal,
    )
      .then((loaded) => {
        if (controller.signal.aborted) return;
        for (const id of neededBookingIds) requested.add(id);
        setReservationsByBookingId((current) => {
          const next = new Map(current);
          for (const item of loaded) {
            next.set(item.bookingId, item);
            requested.add(item.bookingId);
          }
          return next;
        });
      })
      .catch(() => {
        // Names fall back to "Guest"/"Host"; the transactions stay visible.
      });

    return () => controller.abort();
  }, [userId, loading, isPayoutTab, payouts, serverItems]);

  return (
    <>
      <AdminPageHeader
        eyebrow="Vận hành thanh toán"
        title="Giao dịch"
        description="Xem các khoản thanh toán, chi trả cho chủ nhà và hoàn tiền."
      />
      <main className="min-h-screen bg-white text-[#1a2b49]">
        <div className="mx-auto max-w-[1520px] px-5 py-6 sm:px-8">
          <div className="flex flex-col gap-4 border-b border-[#d9e2ef] pb-5 lg:flex-row lg:items-center lg:justify-between">
            <div className="relative max-w-[460px] flex-1">
              <Search className="absolute left-4 top-1/2 size-4 -translate-y-1/2 text-[#526680]" />
              <Input
                value={search}
                onChange={(event) => {
                  setSearch(event.target.value);
                  setPage(1);
                }}
                placeholder={
                  isPayoutTab
                    ? "Tìm đặt phòng, chủ nhà, chủ tài khoản hoặc mã tham chiếu"
                    : "Tìm mã đặt phòng, mã giao dịch hoặc mã tham chiếu cổng thanh toán"
                }
                className="h-11 rounded-[8px] border-0 bg-[#f3f6fb] pl-11 text-[#1a2b49] shadow-none focus-visible:ring-[#635bff]"
              />
            </div>
          </div>

          <div className="mt-6 flex flex-col gap-5">
            <div className="flex flex-wrap gap-7 border-b border-[#d9e2ef]">
              {tabs.map((tab) => (
                <button
                  key={tab.value}
                  type="button"
                  onClick={() => {
                    if (tab.value === activeTab) return;
                    setActiveTab(tab.value);
                    setPage(1);
                    setServerPage(null);
                    setError(null);
                    setLoading(true);
                  }}
                  className={cn(
                    "-mb-px border-b-2 px-0 pb-3 text-sm font-semibold transition",
                    activeTab === tab.value
                      ? "border-[#635bff] text-[#635bff]"
                      : "border-transparent text-[#314766] hover:text-[#172033]",
                  )}
                >
                  {tab.label}
                </button>
              ))}
            </div>

            {error ? <AdminErrorState description={error} /> : null}
            {settleFeedback ? (
              <div className="rounded-[8px] border border-[#d9e2ef] bg-[#f4f7fb] px-5 py-3 text-sm text-[#314766]">
                {settleFeedback}
              </div>
            ) : null}

            <div className="rounded-[8px] bg-[#f4f7fb] px-5 py-4 text-sm text-[#314766]">
              <p>
                Giao dịch được nhóm theo thanh toán, chi trả và hoàn tiền.{" "}
                <Link
                  href="/admin/refunds"
                  className="font-semibold text-[#635bff] underline-offset-2 hover:underline"
                >
                  Thử lại hoặc hoàn tất hoàn tiền thất bại
                </Link>
              </p>
            </div>

            <section className="grid gap-2 md:grid-cols-2 xl:grid-cols-4">
              {summaryCards.map((card, index) => (
                <div
                  key={card.label}
                  className={cn(
                    "min-h-[86px] rounded-[8px] border bg-white p-4 text-left",
                    index === 0
                      ? "border-[#635bff] ring-1 ring-[#635bff]"
                      : "border-[#d9e2ef]",
                  )}
                >
                  <p
                    className={cn(
                      "text-sm font-semibold",
                      index === 0 ? "text-[#635bff]" : "text-[#314766]",
                    )}
                  >
                    {card.label}
                  </p>
                  <p className="mt-2 text-xl font-semibold text-[#314766]">
                    {card.value}
                  </p>
                </div>
              ))}
            </section>

            <div className="border-b border-[#d9e2ef] pb-3">
              <div className="text-sm text-[#526680]">
                {!loading && visibleRows.length
                  ? `Hiển thị ${(page - 1) * PAGE_SIZE + 1}-${(page - 1) * PAGE_SIZE + visibleRows.length} trên ${totalRows} bản ghi`
                  : "Không có bản ghi nào để hiển thị"}
              </div>
            </div>

            <div className="overflow-hidden rounded-[8px] border border-[#d9e2ef] bg-white">
              <div className="overflow-x-auto">
                {loading ? (
                  <div className="p-5">
                    <AdminLoadingRows rows={8} />
                  </div>
                ) : visibleRows.length ? (
                  <Table className="min-w-[1040px]">
                    <TableHeader>
                      <TableRow className="border-[#e6edf5] bg-white hover:bg-white">
                        <TableHead className="text-[#172033]">
                          Số tiền
                        </TableHead>
                        <TableHead className="text-[#172033]">
                          Phương thức thanh toán
                        </TableHead>
                        <TableHead className="text-[#172033]">Mô tả</TableHead>
                        <TableHead className="text-[#172033]">
                          Khách hàng
                        </TableHead>
                        <TableHead className="text-[#172033]">Ngày</TableHead>
                        <TableHead className="text-[#172033]">
                          Trạng thái
                        </TableHead>
                        <TableHead className="text-right text-[#172033]">
                          Thao tác
                        </TableHead>
                      </TableRow>
                    </TableHeader>
                    <TableBody>
                      {visibleRows.map((item) => {
                        const isPayout = item.type
                          .toUpperCase()
                          .includes("PAYOUT");
                        const canMarkSettled =
                          isPayout &&
                          item.status.toUpperCase() === "READY_FOR_SETTLEMENT";
                        const canResolveAdjustment =
                          isPayout &&
                          item.status.toUpperCase() === "ADJUSTMENT_REQUIRED";

                        return (
                          <TableRow
                            key={item.id}
                            className="border-[#e6edf5] hover:bg-[#f7f9fc]"
                          >
                            <TableCell>
                              <div className="flex items-baseline gap-2">
                                <span className="font-semibold text-[#172033]">
                                  {formatCurrency(item.amount, item.currency)}
                                </span>
                                <span className="text-xs font-semibold uppercase text-[#526680]">
                                  {item.currency}
                                </span>
                              </div>
                            </TableCell>
                            <TableCell>
                              <div className="flex items-center gap-2">
                                <span className="rounded-[4px] bg-[#1a32c8] px-1.5 py-1 text-[10px] font-bold uppercase text-white">
                                  {isPayout
                                    ? "NGÂN HÀNG"
                                    : enumLabel(item.paymentMethod) || "VNPAY"}
                                </span>
                                <span className="text-[#526680]">
                                  {isPayout
                                    ? revealedPayoutIds.has(item.id) &&
                                      payoutAccountNumbers[item.id]
                                      ? payoutAccountNumbers[item.id]
                                      : item.paymentMethod
                                    : enumLabel(item.paymentMethod) ||
                                      "Cổng thanh toán"}
                                </span>
                                {isPayout && payoutAccountNumbers[item.id] ? (
                                  <button
                                    type="button"
                                    onClick={() => toggleRevealPayout(item.id)}
                                    className="text-xs font-semibold text-[#1a32c8] underline-offset-2 hover:underline"
                                    aria-label={
                                      revealedPayoutIds.has(item.id)
                                        ? "Ẩn số tài khoản"
                                        : "Hiện đầy đủ số tài khoản"
                                    }
                                  >
                                    {revealedPayoutIds.has(item.id)
                                      ? "Ẩn"
                                      : "Hiện"}
                                  </button>
                                ) : null}
                              </div>
                            </TableCell>
                            <TableCell>
                              <p className="max-w-[360px] truncate text-[#314766]">
                                {(isPayout &&
                                  backendMessage(item.description)) ||
                                  (item.bookingId
                                    ? `${item.type.toUpperCase() === "REFUND" ? "Hoàn tiền đặt phòng" : "Đặt phòng"} #${item.bookingId}`
                                    : `${enumLabel(item.type)} #${item.id}`)}
                              </p>
                            </TableCell>
                            <TableCell className="text-[#314766]">
                              {(() => {
                                const reservation = item.bookingId
                                  ? reservationsByBookingId.get(item.bookingId)
                                  : undefined;
                                if (isPayout) {
                                  return (
                                    reservation?.hostName?.trim() || "Chủ nhà"
                                  );
                                }
                                return (
                                  reservation?.guestName?.trim() || "Khách"
                                );
                              })()}
                            </TableCell>
                            <TableCell>
                              <div className="flex items-center gap-2 text-[#314766]">
                                <Calendar className="size-3.5 text-[#526680]" />
                                {formatAdminDate(item.createdAt)}
                              </div>
                            </TableCell>
                            <TableCell>
                              <TextStatusPill tone={statusTone(item.status)}>
                                {enumLabel(item.status)}
                              </TextStatusPill>
                            </TableCell>
                            <TableCell className="text-right">
                              {canMarkSettled ? (
                                <Button
                                  type="button"
                                  variant="outline"
                                  size="sm"
                                  className="h-8 rounded-[8px] text-xs"
                                  onClick={() => {
                                    setSettlingPayout(item);
                                    setBankReference(item.providerId ?? "");
                                    setSettlementNote("");
                                    setSettleFeedback(null);
                                    setSettleError(null);
                                  }}
                                >
                                  Đánh dấu đã quyết toán
                                </Button>
                              ) : canResolveAdjustment ? (
                                <Button
                                  type="button"
                                  variant="outline"
                                  size="sm"
                                  className="h-8 rounded-[8px] text-xs"
                                  onClick={() => {
                                    setResolvingAdjustment(item);
                                    setAdjustmentNote("");
                                    setSettleFeedback(null);
                                    setSettleError(null);
                                  }}
                                >
                                  Xử lý điều chỉnh
                                </Button>
                              ) : null}
                            </TableCell>
                          </TableRow>
                        );
                      })}
                    </TableBody>
                  </Table>
                ) : (
                  <div className="p-8">
                    <AdminEmptyState
                      title={`Không có giao dịch ${tabs.find((tab) => tab.value === activeTab)?.label.toLowerCase()}`}
                      description="Không có giao dịch nào phù hợp."
                    />
                  </div>
                )}
              </div>
              {!loading && visibleRows.length ? (
                <div className="flex items-center justify-between border-t border-[#e6edf5] px-5 py-4">
                  <p className="text-sm text-[#526680]">
                    Trang {page} trên {totalPages}
                  </p>
                  <div className="flex items-center gap-2">
                    <Button
                      type="button"
                      variant="outline"
                      size="sm"
                      className="h-9 rounded-[8px]"
                      onClick={() =>
                        setPage((current) => Math.max(1, current - 1))
                      }
                      disabled={page === 1}
                    >
                      Trước
                    </Button>
                    <Button
                      type="button"
                      variant="outline"
                      size="sm"
                      className="h-9 rounded-[8px]"
                      onClick={() =>
                        setPage((current) => Math.min(totalPages, current + 1))
                      }
                      disabled={page === totalPages}
                    >
                      Tiếp
                    </Button>
                  </div>
                </div>
              ) : null}
            </div>
          </div>
        </div>
      </main>
      <Dialog
        open={settlingPayout !== null}
        onOpenChange={(open) => {
          if (!open && !settling) {
            setSettlingPayout(null);
            setBankReference("");
            setSettleError(null);
          }
        }}
      >
        <DialogContent>
          <DialogHeader>
            <DialogTitle>Đánh dấu khoản chi trả đã quyết toán</DialogTitle>
            <DialogDescription>
              {settlingPayout
                ? `Xác nhận chuyển khoản ${formatCurrency(settlingPayout.amount, settlingPayout.currency)} (${backendMessage(settlingPayout.description) ?? settlingPayout.id}).`
                : ""}
            </DialogDescription>
          </DialogHeader>
          <div className="space-y-3 py-2">
            <div className="space-y-1.5">
              <label
                htmlFor="bank-transaction-reference"
                className="block text-sm font-medium text-[#172033]"
              >
                Mã giao dịch ngân hàng *
              </label>
              <Input
                id="bank-transaction-reference"
                required
                value={bankReference}
                onChange={(event) => {
                  setBankReference(event.target.value);
                  if (settleError) setSettleError(null);
                }}
                placeholder="VD: FT24123456789"
                disabled={settling}
              />
            </div>
            <div className="space-y-1.5">
              <label
                htmlFor="bank-settlement-note"
                className="block text-sm font-medium text-[#172033]"
              >
                Ghi chú quyết toán (không bắt buộc)
              </label>
              <Input
                id="bank-settlement-note"
                value={settlementNote}
                onChange={(event) => setSettlementNote(event.target.value)}
                placeholder="Ghi chú nội bộ không bắt buộc"
                disabled={settling}
              />
            </div>
            {settleError ? (
              <div
                role="alert"
                className="rounded-[8px] border border-red-200 bg-red-50 px-3 py-2 text-sm text-red-700"
              >
                {settleError}
              </div>
            ) : null}
          </div>
          <DialogFooter>
            <Button
              type="button"
              variant="outline"
              disabled={settling}
              onClick={() => {
                setSettlingPayout(null);
                setBankReference("");
                setSettlementNote("");
                setSettleError(null);
              }}
            >
              Hủy
            </Button>
            <Button
              type="button"
              disabled={!bankReference.trim() || settling}
              onClick={() => void handleConfirmSettle()}
            >
              {settling ? "Đang lưu..." : "Xác nhận đã quyết toán"}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
      <Dialog
        open={resolvingAdjustment !== null}
        onOpenChange={(open) => {
          if (!open && !settling) {
            setResolvingAdjustment(null);
            setAdjustmentNote("");
            setSettleError(null);
          }
        }}
      >
        <DialogContent>
          <DialogHeader>
            <DialogTitle>Xử lý điều chỉnh khoản chi trả</DialogTitle>
            <DialogDescription>
              Ghi lại cách đối soát với chủ nhà về khoản hoàn tiền phát sinh sau
              quyết toán.
            </DialogDescription>
          </DialogHeader>
          <div className="space-y-2 py-2">
            <label
              htmlFor="payout-adjustment-note"
              className="block text-sm font-medium text-[#172033]"
            >
              Ghi chú xử lý *
            </label>
            <Input
              id="payout-adjustment-note"
              required
              value={adjustmentNote}
              onChange={(event) => {
                setAdjustmentNote(event.target.value);
                if (settleError) setSettleError(null);
              }}
              placeholder="VD: Đã thu hồi qua chuyển khoản #..."
              disabled={settling}
            />
            {settleError ? (
              <div
                role="alert"
                className="rounded-[8px] border border-red-200 bg-red-50 px-3 py-2 text-sm text-red-700"
              >
                {settleError}
              </div>
            ) : null}
          </div>
          <DialogFooter>
            <Button
              type="button"
              variant="outline"
              disabled={settling}
              onClick={() => {
                setResolvingAdjustment(null);
                setAdjustmentNote("");
                setSettleError(null);
              }}
            >
              Hủy
            </Button>
            <Button
              type="button"
              disabled={!adjustmentNote.trim() || settling}
              onClick={() => void handleResolveAdjustment()}
            >
              {settling ? "Đang lưu..." : "Xác nhận đã xử lý"}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </>
  );
}
