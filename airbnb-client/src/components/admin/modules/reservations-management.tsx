"use client";

import { Ban, CalendarDays, ExternalLink, TicketCheck } from "lucide-react";
import Link from "next/link";
import { useEffect, useMemo, useRef, useState } from "react";
import {
  type AdminReservationDetail,
  type AdminReservationSummary,
  forceCancelAdminBooking,
  getAdminReservationDetail,
  listAdminReservations,
} from "@/api/endpoints/admin";
import { useAdminToken } from "@/components/admin/admin-shell";
import {
  parseForceCancelRefund,
  remainingRefundable,
} from "@/components/admin/force-cancel-refund";
import {
  AdminCard,
  AdminEmptyState,
  AdminErrorState,
  AdminLoadingRows,
  AdminMetricCard,
  AdminPageHeader,
  AdminSectionHeader,
  BookingStatusPill,
  canForceCancelStatus,
  FieldLabel,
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
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetHeader,
  SheetTitle,
} from "@/components/ui/sheet";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/components/ui/table";
import { Textarea } from "@/components/ui/textarea";
import { useSingleFlight } from "@/hooks/useSingleFlight";
import { formatCurrency } from "@/lib/utils";
import type { BookingStatus } from "@/types/booking.type";
import { enumLabel } from "@/lib/labels";
import { backendMessage } from "@/lib/backend-messages";

const statusOptions: Array<BookingStatus | "ALL"> = [
  "ALL",
  "PENDING_PAYMENT",
  "EXPIRED",
  "CONFIRMED",
  "CHECKED_IN",
  "CHECKED_OUT",
  "COMPLETED",
  "CANCELLED_BY_GUEST",
  "CANCELLED_BY_HOST",
  "CANCELLED_BY_ADMIN",
];

type ReservationFilters = {
  status: BookingStatus | "ALL";
  checkInFrom: string;
  checkInTo: string;
  guest: string;
  host: string;
  listing: string;
  bookingCode: string;
};

const RESERVATIONS_PAGE_SIZE = 25;

const initialFilters: ReservationFilters = {
  status: "ALL",
  checkInFrom: "",
  checkInTo: "",
  guest: "",
  host: "",
  listing: "",
  bookingCode: "",
};

function getSummaryCode(item: AdminReservationSummary) {
  return item.reservationCode ?? item.bookingId.slice(0, 8);
}

function getGuestLabel(item: AdminReservationSummary) {
  return item.guestName?.trim() || "Chưa có tên khách";
}

function getHostLabel(item: AdminReservationSummary) {
  return item.hostName?.trim() || "Chưa có tên chủ nhà";
}

function getListingLabel(item: AdminReservationSummary) {
  return item.listingTitle?.trim() || "Chưa có tên chỗ ở";
}

// booking-service sends the timeline texts in English.
const timelineTexts: Record<string, { label: string; description: string }> = {
  created: {
    label: "Đã tạo đặt phòng",
    description: "Yêu cầu đặt phòng đã được ghi nhận.",
  },
  paid: {
    label: "Đã xác nhận thanh toán",
    description: "Thanh toán thành công và lượt đặt phòng đã được xác nhận.",
  },
  "checked-in": {
    label: "Đã nhận phòng",
    description: "Khách đã bắt đầu lưu trú.",
  },
  "check-in": {
    label: "Ngày nhận phòng dự kiến",
    description: "Dự kiến bắt đầu lưu trú.",
  },
  "checked-out": {
    label: "Đã trả phòng",
    description: "Khách đã kết thúc lưu trú.",
  },
  "check-out": {
    label: "Ngày trả phòng dự kiến",
    description: "Dự kiến kết thúc lưu trú.",
  },
  completed: {
    label: "Đã hoàn tất đặt phòng",
    description: "Đã hết thời hạn đánh giá và khiếu nại sau khi trả phòng.",
  },
  cancelled: {
    label: "Đã hủy đặt phòng",
    description: "Lượt đặt phòng đã bị hủy.",
  },
};

function getDetailTimeline(
  detail: AdminReservationDetail | null,
  summary: AdminReservationSummary | null,
) {
  if (detail?.timeline?.length) {
    return detail.timeline.map((item) => {
      const text = timelineTexts[item.key];
      if (!text) return item;
      return {
        ...item,
        label: text.label,
        // A cancellation carries the reason typed by a person: keep it.
        description:
          (item.key === "cancelled" && backendMessage(item.description)) ||
          text.description,
      };
    });
  }
  if (!summary) return [];

  return [
    {
      key: "created",
      ...timelineTexts.created,
      occurredAt: summary.createdAt,
    },
    {
      key: "check-in",
      ...timelineTexts["check-in"],
      occurredAt: summary.checkInDate,
    },
    {
      key: "check-out",
      ...timelineTexts["check-out"],
      occurredAt: summary.checkOutDate,
    },
  ];
}

function DetailLine({
  label,
  value,
}: {
  label: string;
  value?: string | number | null;
}) {
  return (
    <div className="rounded-[14px] border border-[#ebebeb] bg-white p-4">
      <p className="text-xs font-semibold uppercase tracking-[0.08em] text-[#6a6a6a]">
        {label}
      </p>
      <p className="mt-2 break-words text-sm font-medium text-[#222222]">
        {value || "Chưa có"}
      </p>
    </div>
  );
}

export function ReservationsManagementModule() {
  const { token } = useAdminToken();
  const [items, setItems] = useState<AdminReservationSummary[]>([]);
  const [filters, setFilters] = useState<ReservationFilters>(initialFilters);
  // Text filters are debounced so typing a name doesn't fire one request per keystroke.
  const [queryFilters, setQueryFilters] =
    useState<ReservationFilters>(initialFilters);
  const [page, setPage] = useState(0);
  useEffect(() => {
    const timer = window.setTimeout(() => {
      setQueryFilters(filters);
      setPage(0);
    }, 300);
    return () => window.clearTimeout(timer);
  }, [filters]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [selected, setSelected] = useState<AdminReservationSummary | null>(
    null,
  );
  const [detail, setDetail] = useState<AdminReservationDetail | null>(null);
  const detailRequestRef = useRef(0);
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailError, setDetailError] = useState<string | null>(null);
  const [forceCancelOpen, setForceCancelOpen] = useState(false);
  const [forceCancelReason, setForceCancelReason] = useState("");
  const [forceCancelAdminNote, setForceCancelAdminNote] = useState("");
  const [forceCancelRefundAmount, setForceCancelRefundAmount] = useState("");
  const [forceCancelError, setForceCancelError] = useState<string | null>(null);
  const [forceCancelSuccess, setForceCancelSuccess] = useState<string | null>(
    null,
  );
  const { run: runForceCancel, pending: forceCancelling } = useSingleFlight();

  useEffect(() => {
    let active = true;
    setLoading(true);
    setError(null);

    listAdminReservations(token, {
      statuses:
        queryFilters.status === "ALL" ? undefined : [queryFilters.status],
      checkInFrom: queryFilters.checkInFrom || undefined,
      checkInTo: queryFilters.checkInTo || undefined,
      guest: queryFilters.guest || undefined,
      host: queryFilters.host || undefined,
      listing: queryFilters.listing || undefined,
      bookingCode: queryFilters.bookingCode || undefined,
      page,
      size: RESERVATIONS_PAGE_SIZE,
    })
      .then((response) => {
        if (!active) return;
        setItems(response.data ?? []);
      })
      .catch((err) => {
        if (!active) return;
        setItems([]);
        setError(
          getAdminErrorMessage(
            err,
            "Chưa tải được danh sách đặt phòng (GET /bookings/admin/reservations).",
          ),
        );
      })
      .finally(() => {
        if (active) setLoading(false);
      });

    return () => {
      active = false;
    };
  }, [token, queryFilters, page]);

  const metrics = useMemo(() => {
    return {
      total: items.length,
      adminCancelled: items.filter(
        (item) => item.status === "CANCELLED_BY_ADMIN",
      ).length,
    };
  }, [items]);

  const timeline = getDetailTimeline(detail, selected);

  function updateFilter<K extends keyof ReservationFilters>(
    key: K,
    value: ReservationFilters[K],
  ) {
    setFilters((current) => ({ ...current, [key]: value }));
  }

  function resetFilters() {
    setFilters(initialFilters);
  }

  function openDetail(item: AdminReservationSummary) {
    // S7: each open gets a sequence number. A slower response for a booking opened earlier must
    // not overwrite the drawer of the booking the admin is looking at now.
    const requestId = ++detailRequestRef.current;
    const isCurrent = () => detailRequestRef.current === requestId;

    setSelected(item);
    setDetail(null);
    setDetailError(null);
    setForceCancelSuccess(null);
    setForceCancelError(null);
    setDrawerOpen(true);
    setDetailLoading(true);

    getAdminReservationDetail(token, item.bookingId)
      .then((response) => {
        if (!isCurrent()) return;
        const data = response.data ?? null;
        // Defence in depth: never show a detail payload for another booking.
        setDetail(data && data.bookingId === item.bookingId ? data : null);
      })
      .catch((err) => {
        if (!isCurrent()) return;
        setDetailError(
          getAdminErrorMessage(
            err,
            "Chưa tải được chi tiết đặt phòng (GET /bookings/admin/reservations/{bookingId}). Đang hiển thị dữ liệu từ danh sách.",
          ),
        );
      })
      .finally(() => {
        if (isCurrent()) setDetailLoading(false);
      });
  }

  const forceCancelRemaining = remainingRefundable(detail);
  const forceCancelRefund = parseForceCancelRefund(
    forceCancelRefundAmount,
    forceCancelRemaining ?? selected?.totalAmount,
  );
  const forceCancelRefundInvalid = !forceCancelRefund.valid;

  async function handleForceCancel() {
    if (
      !selected ||
      !forceCancelReason.trim() ||
      !forceCancelAdminNote.trim() ||
      forceCancelRefundInvalid
    ) {
      return;
    }

    const bookingId = selected.bookingId;
    setForceCancelError(null);
    setForceCancelSuccess(null);
    try {
      await runForceCancel(async () => {
        await forceCancelAdminBooking(token, bookingId, {
          reason: forceCancelReason.trim(),
          adminNote: forceCancelAdminNote.trim(),
          refundAmount: forceCancelRefund.amount,
        });

        setItems((current) =>
          current.map((item) =>
            item.bookingId === bookingId
              ? { ...item, status: "CANCELLED_BY_ADMIN" }
              : item,
          ),
        );
        setSelected((current) =>
          current && current.bookingId === bookingId
            ? { ...current, status: "CANCELLED_BY_ADMIN" }
            : current,
        );
        setDetail((current) =>
          current && current.bookingId === bookingId
            ? { ...current, status: "CANCELLED_BY_ADMIN" }
            : current,
        );
        setForceCancelOpen(false);
        setForceCancelReason("");
        setForceCancelAdminNote("");
        setForceCancelRefundAmount("");
        setForceCancelSuccess("Đã buộc hủy lượt đặt phòng.");

        try {
          const refreshed = await getAdminReservationDetail(token, bookingId);
          if (refreshed.data?.bookingId === bookingId) {
            setDetail(refreshed.data);
          }
        } catch {
          // Status is already synced optimistically.
        }
      });
    } catch (err) {
      setForceCancelError(
        getAdminErrorMessage(err, "Không thể buộc hủy lượt đặt phòng này."),
      );
    }
  }

  return (
    <>
      <AdminPageHeader
        eyebrow="Đặt phòng"
        title="Quản lý đặt phòng"
        description="Xem lượt đặt phòng, lọc theo hàng đợi vận hành và kiểm tra chi tiết trước khi thao tác."
      />
      <div className="mx-auto max-w-[1280px] space-y-6 p-5 sm:p-8">
        <div className="grid gap-4 md:grid-cols-2">
          <AdminMetricCard
            label="Đã tải"
            value={metrics.total}
            note="Số dòng đã tải trong danh sách."
            accent="brand"
            icon={TicketCheck}
          />
          <AdminMetricCard
            label="Quản trị viên đã hủy"
            value={metrics.adminCancelled}
            note="Các lượt đặt phòng do quản trị viên hủy."
            accent="danger"
            icon={Ban}
          />
        </div>

        <AdminCard className="p-0">
          <AdminSectionHeader
            title="Bộ lọc đặt phòng"
            description="Lọc chính xác theo trạng thái, ngày lưu trú và người liên quan. Việc tìm kiếm không tạo giữ chỗ hay đặt phòng."
            action={
              <Button
                type="button"
                variant="outline"
                className="h-10 rounded-[8px]"
                onClick={resetFilters}
              >
                Đặt lại
              </Button>
            }
          />
          <div className="grid gap-3 p-5 md:grid-cols-2 xl:grid-cols-4">
            <FieldLabel label="Trạng thái">
              <Select
                value={filters.status}
                onValueChange={(value) =>
                  updateFilter("status", value as BookingStatus | "ALL")
                }
              >
                <SelectTrigger className="h-14 w-full rounded-full bg-white px-5">
                  <SelectValue placeholder="Trạng thái" />
                </SelectTrigger>
                <SelectContent>
                  {statusOptions.map((option) => (
                    <SelectItem key={option} value={option}>
                      {option === "ALL"
                        ? "Tất cả trạng thái"
                        : enumLabel(option)}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </FieldLabel>
            <FieldLabel label="Nhận phòng từ">
              <Input
                type="date"
                value={filters.checkInFrom}
                onChange={(event) =>
                  updateFilter("checkInFrom", event.target.value)
                }
                className="h-14 rounded-[8px]"
              />
            </FieldLabel>
            <FieldLabel label="Nhận phòng đến">
              <Input
                type="date"
                value={filters.checkInTo}
                onChange={(event) =>
                  updateFilter("checkInTo", event.target.value)
                }
                className="h-14 rounded-[8px]"
              />
            </FieldLabel>
            <FieldLabel label="Mã đặt phòng">
              <Input
                value={filters.bookingCode}
                onChange={(event) =>
                  updateFilter("bookingCode", event.target.value)
                }
                placeholder="Mã đặt phòng"
                className="h-14 rounded-[8px]"
              />
            </FieldLabel>
            <FieldLabel label="Khách">
              <Input
                value={filters.guest}
                onChange={(event) => updateFilter("guest", event.target.value)}
                placeholder="Tên khách"
                className="h-14 rounded-[8px]"
              />
            </FieldLabel>
            <FieldLabel label="Chủ nhà">
              <Input
                value={filters.host}
                onChange={(event) => updateFilter("host", event.target.value)}
                placeholder="Tên chủ nhà"
                className="h-14 rounded-[8px]"
              />
            </FieldLabel>
            <FieldLabel label="Chỗ ở">
              <Input
                value={filters.listing}
                onChange={(event) =>
                  updateFilter("listing", event.target.value)
                }
                placeholder="Tên chỗ ở"
                className="h-14 rounded-[8px]"
              />
            </FieldLabel>
            <div className="flex items-end">
              <div className="flex h-14 w-full items-center gap-3 rounded-full border border-[#dddddd] bg-[#f7f7f7] px-5 text-sm text-[#6a6a6a]">
                <CalendarDays className="size-4 text-[#222222]" />
                Vòng đời đặt phòng
              </div>
            </div>
          </div>
        </AdminCard>

        <AdminCard className="p-0">
          <AdminSectionHeader
            title="Hàng đợi đặt phòng"
            description="Mở chi tiết để xem thông tin đặt phòng, các bên, thanh toán, hoàn tiền và tiến trình."
          />
          <div className="p-5">
            {loading ? <AdminLoadingRows /> : null}
            {!loading && error ? <AdminErrorState description={error} /> : null}
            {!loading && !error && items.length === 0 ? (
              <AdminEmptyState
                title="Không có lượt đặt phòng nào"
                description="Không có kết quả nào khớp với bộ lọc hiện tại."
              />
            ) : null}
            {!loading && !error && items.length > 0 ? (
              <Table className="min-w-[980px]">
                <TableHeader>
                  <TableRow className="hover:bg-transparent">
                    <TableHead>Đặt phòng</TableHead>
                    <TableHead>Trạng thái</TableHead>
                    <TableHead>Lưu trú</TableHead>
                    <TableHead>Khách</TableHead>
                    <TableHead>Chủ nhà</TableHead>
                    <TableHead>Tổng cộng</TableHead>
                    <TableHead className="text-right">Thao tác</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {items.map((item) => (
                    <TableRow key={item.bookingId} className="border-[#eeeeee]">
                      <TableCell>
                        <p className="font-semibold text-[#222222]">
                          {getSummaryCode(item)}
                        </p>
                        <p className="text-xs text-[#6a6a6a]">
                          {getListingLabel(item)}
                        </p>
                      </TableCell>
                      <TableCell>
                        <BookingStatusPill status={item.status} />
                      </TableCell>
                      <TableCell className="max-w-[220px] whitespace-normal text-[#6a6a6a]">
                        {formatAdminDate(item.checkInDate)} -{" "}
                        {formatAdminDate(item.checkOutDate)}
                      </TableCell>
                      <TableCell>{getGuestLabel(item)}</TableCell>
                      <TableCell>{getHostLabel(item)}</TableCell>
                      <TableCell>
                        {formatCurrency(item.totalAmount, item.currency)}
                      </TableCell>
                      <TableCell className="text-right">
                        <Button
                          variant="outline"
                          className="h-9 rounded-[8px]"
                          onClick={() => openDetail(item)}
                        >
                          Chi tiết
                        </Button>
                      </TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            ) : null}
            {/* The endpoint returns a plain page (no total), so a full page means "maybe more". */}
            {!loading && !error && (page > 0 || items.length > 0) ? (
              <div className="flex items-center justify-end gap-3 border-t border-[#ebebeb] px-4 py-3 text-sm text-[#6a6a6a]">
                <span>Trang {page + 1}</span>
                <Button
                  variant="outline"
                  size="sm"
                  disabled={page === 0}
                  onClick={() => setPage((current) => Math.max(0, current - 1))}
                >
                  Trước
                </Button>
                <Button
                  variant="outline"
                  size="sm"
                  disabled={items.length < RESERVATIONS_PAGE_SIZE}
                  onClick={() => setPage((current) => current + 1)}
                >
                  Tiếp
                </Button>
              </div>
            ) : null}
          </div>
        </AdminCard>
      </div>

      <Sheet open={drawerOpen} onOpenChange={setDrawerOpen}>
        <SheetContent
          side="right"
          className="w-full overflow-y-auto bg-white sm:max-w-3xl"
        >
          <SheetHeader className="border-b border-[#ebebeb]">
            <SheetTitle className="text-[22px] font-medium tracking-[-0.02em] text-[#222222]">
              {selected
                ? `Đặt phòng ${getSummaryCode(selected)}`
                : "Chi tiết đặt phòng"}
            </SheetTitle>
            <SheetDescription>
              Xem chi tiết đặt phòng để kiểm tra vận hành.
            </SheetDescription>
          </SheetHeader>

          <div className="space-y-6 p-6">
            {selected ? (
              <>
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <BookingStatusPill
                    status={detail?.status ?? selected.status}
                  />
                  <div className="flex flex-wrap gap-2">
                    {canForceCancelStatus(detail?.status ?? selected.status) ? (
                      <Button
                        type="button"
                        variant="destructive"
                        className="h-10 rounded-[8px]"
                        onClick={() => {
                          setForceCancelReason("");
                          setForceCancelAdminNote("");
                          setForceCancelRefundAmount("");
                          setForceCancelError(null);
                          setForceCancelOpen(true);
                        }}
                      >
                        Buộc hủy
                      </Button>
                    ) : null}
                    <Button
                      asChild
                      variant="outline"
                      className="h-10 rounded-[8px]"
                    >
                      <Link href="/admin/refunds">
                        Xem các khoản hoàn tiền
                        <ExternalLink className="ml-2 size-3.5" />
                      </Link>
                    </Button>
                  </div>
                </div>

                {forceCancelSuccess ? (
                  <div className="rounded-[12px] border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-800">
                    {forceCancelSuccess}
                  </div>
                ) : null}

                {detailLoading ? <AdminLoadingRows rows={3} /> : null}
                {!detailLoading && detailError ? (
                  <AdminErrorState
                    title="Chưa tải được chi tiết"
                    description={detailError}
                  />
                ) : null}

                <section>
                  <h3 className="text-base font-semibold text-[#222222]">
                    Thông tin đặt phòng
                  </h3>
                  <div className="mt-3 grid gap-3 sm:grid-cols-2">
                    <DetailLine
                      label="Mã đặt phòng"
                      value={
                        detail?.reservationCode ?? selected.reservationCode
                      }
                    />
                    <DetailLine
                      label="Nhận phòng"
                      value={formatAdminDate(
                        detail?.checkInDate ?? selected.checkInDate,
                      )}
                    />
                    <DetailLine
                      label="Trả phòng"
                      value={formatAdminDate(
                        detail?.checkOutDate ?? selected.checkOutDate,
                      )}
                    />
                  </div>
                </section>

                <section className="grid gap-4 lg:grid-cols-3">
                  <div>
                    <h3 className="text-base font-semibold text-[#222222]">
                      Khách
                    </h3>
                    <div className="mt-3 space-y-3">
                      <DetailLine
                        label="Tên"
                        value={detail?.guest?.name ?? getGuestLabel(selected)}
                      />
                    </div>
                  </div>
                  <div>
                    <h3 className="text-base font-semibold text-[#222222]">
                      Chủ nhà
                    </h3>
                    <div className="mt-3 space-y-3">
                      <DetailLine
                        label="Tên"
                        value={detail?.host?.name ?? getHostLabel(selected)}
                      />
                    </div>
                  </div>
                  <div>
                    <h3 className="text-base font-semibold text-[#222222]">
                      Chỗ ở
                    </h3>
                    <div className="mt-3 space-y-3">
                      <DetailLine
                        label="Tiêu đề"
                        value={
                          detail?.listing?.title ?? getListingLabel(selected)
                        }
                      />
                    </div>
                  </div>
                </section>

                <section className="grid gap-4 lg:grid-cols-2">
                  <div>
                    <h3 className="text-base font-semibold text-[#222222]">
                      Tóm tắt thanh toán
                    </h3>
                    <div className="mt-3 grid gap-3">
                      <DetailLine
                        label="Trạng thái thanh toán"
                        value={enumLabel(
                          detail?.payment?.status ?? selected.paymentStatus,
                        )}
                      />
                      <DetailLine
                        label="Số tiền"
                        value={formatCurrency(
                          detail?.payment?.amount ?? selected.totalAmount,
                          detail?.payment?.currency ?? selected.currency,
                        )}
                      />
                    </div>
                  </div>
                  <div>
                    <h3 className="text-base font-semibold text-[#222222]">
                      Tóm tắt hoàn tiền
                    </h3>
                    <div className="mt-3 space-y-3">
                      {detail?.refunds?.length ? (
                        detail.refunds.map((refund) => (
                          <div
                            key={refund.refundId}
                            className="rounded-[14px] border border-[#ebebeb] bg-white p-4"
                          >
                            <div className="flex items-center justify-between gap-3">
                              <p className="text-sm font-semibold text-[#222222]">
                                {formatCurrency(refund.amount, refund.currency)}
                              </p>
                              <TextStatusPill
                                tone={
                                  refund.status === "COMPLETED" ||
                                  refund.status === "SENT"
                                    ? "success"
                                    : refund.status === "FAILED"
                                      ? "danger"
                                      : "warning"
                                }
                              >
                                {enumLabel(refund.status)}
                              </TextStatusPill>
                            </div>
                            <p className="mt-2 text-xs text-[#6a6a6a]">
                              {enumLabel(refund.businessCause) ?? "Không rõ"} /{" "}
                              {formatAdminDate(refund.createdAt)}
                            </p>
                          </div>
                        ))
                      ) : (
                        <DetailLine
                          label="Các khoản hoàn tiền"
                          value="Chưa có thông tin hoàn tiền"
                        />
                      )}
                    </div>
                  </div>
                </section>

                <section>
                  <h3 className="text-base font-semibold text-[#222222]">
                    Tiến trình
                  </h3>
                  <div className="mt-4 space-y-4">
                    {timeline.map((item) => (
                      <div key={item.key} className="flex gap-3">
                        <span className="mt-1 size-2.5 rounded-full bg-[#ff385c]" />
                        <div className="min-w-0">
                          <p className="text-sm font-semibold text-[#222222]">
                            {item.label}
                          </p>
                          <p className="mt-1 text-sm leading-6 text-[#6a6a6a]">
                            {item.description ?? "Không có mô tả"}
                          </p>
                          <p className="mt-1 text-xs text-[#929292]">
                            {formatAdminDate(item.occurredAt)}
                          </p>
                        </div>
                      </div>
                    ))}
                  </div>
                </section>
              </>
            ) : null}
          </div>
        </SheetContent>
      </Sheet>

      <Dialog
        open={forceCancelOpen}
        onOpenChange={(open) => {
          if (!open && !forceCancelling) {
            setForceCancelOpen(false);
            setForceCancelError(null);
          }
        }}
      >
        <DialogContent>
          <DialogHeader>
            <DialogTitle>Buộc hủy đặt phòng</DialogTitle>
            <DialogDescription>
              {selected
                ? `Buộc hủy lượt đặt phòng ${getSummaryCode(selected)}? Trạng thái sẽ chuyển thành "Quản trị viên đã hủy".`
                : ""}
            </DialogDescription>
          </DialogHeader>
          <div className="space-y-4 py-2">
            <FieldLabel label="Lý do *">
              <Input
                value={forceCancelReason}
                onChange={(event) => {
                  setForceCancelReason(event.target.value);
                  if (forceCancelError) setForceCancelError(null);
                }}
                placeholder="Lý do hủy (bắt buộc)"
                disabled={forceCancelling}
              />
            </FieldLabel>
            <FieldLabel label="Ghi chú của quản trị viên *">
              <Textarea
                value={forceCancelAdminNote}
                onChange={(event) => {
                  setForceCancelAdminNote(event.target.value);
                  if (forceCancelError) setForceCancelError(null);
                }}
                placeholder="Ghi chú kiểm tra nội bộ (bắt buộc)"
                className="min-h-20"
                disabled={forceCancelling}
              />
            </FieldLabel>
            <FieldLabel label="Số tiền hoàn (không bắt buộc)">
              <Input
                value={forceCancelRefundAmount}
                onChange={(event) => {
                  setForceCancelRefundAmount(event.target.value);
                  if (forceCancelError) setForceCancelError(null);
                }}
                inputMode="numeric"
                placeholder="Để trống nếu không hoàn tiền"
                aria-invalid={forceCancelRefundInvalid || undefined}
                disabled={forceCancelling}
              />
              {forceCancelRefundAmount.trim() && forceCancelRefundInvalid ? (
                <p className="text-xs text-red-600">
                  Nhập số nguyên không vượt quá số tiền có thể hoàn.
                </p>
              ) : null}
              {selected && !forceCancelRefundInvalid ? (
                <p className="text-xs text-[#6a6a6a]">
                  {forceCancelRefund.amount
                    ? `Khách sẽ được hoàn ${formatCurrency(forceCancelRefund.amount, selected.currency)}.`
                    : "Lượt đặt phòng sẽ bị hủy mà không hoàn tiền."}
                  {forceCancelRemaining !== null
                    ? ` Số tiền còn có thể hoàn: ${formatCurrency(forceCancelRemaining, selected.currency)}.`
                    : ""}
                </p>
              ) : null}
            </FieldLabel>
            {forceCancelError ? (
              <div
                role="alert"
                className="rounded-[8px] border border-red-200 bg-red-50 px-3 py-2 text-sm text-red-700"
              >
                {forceCancelError}
              </div>
            ) : null}
          </div>
          <DialogFooter>
            <Button
              type="button"
              variant="outline"
              disabled={forceCancelling}
              onClick={() => {
                setForceCancelOpen(false);
                setForceCancelError(null);
              }}
            >
              Đóng
            </Button>
            <Button
              type="button"
              variant="destructive"
              disabled={
                !forceCancelReason.trim() ||
                !forceCancelAdminNote.trim() ||
                forceCancelRefundInvalid ||
                forceCancelling
              }
              onClick={() => void handleForceCancel()}
            >
              {forceCancelling
                ? "Đang hủy..."
                : forceCancelRefund.amount
                  ? "Xác nhận buộc hủy"
                  : "Buộc hủy không hoàn tiền"}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </>
  );
}
