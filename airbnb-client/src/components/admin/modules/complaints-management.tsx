"use client";

import { AlertTriangle, CheckCircle2, Inbox } from "lucide-react";
import { useEffect, useMemo, useRef, useState } from "react";
import {
  decideAdminComplaint,
  listAdminComplaints,
} from "@/api/endpoints/admin";
import { useAdminToken } from "@/components/admin/admin-shell";
import {
  AdminCard,
  AdminEmptyState,
  AdminErrorState,
  AdminLoadingRows,
  AdminMetricCard,
  AdminPageHeader,
  AdminSectionHeader,
  FieldLabel,
  formatAdminDate,
  getAdminErrorMessage,
  TextStatusPill,
} from "@/components/admin/admin-ui";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { useSingleFlight } from "@/hooks/useSingleFlight";
import { toSafeImageUrl } from "@/lib/safe-image-url";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";
import type {
  AdminComplaintDecision,
  ComplaintResponse,
  ComplaintStatus,
  ComplaintType,
} from "@/types/booking.type";
import { enumLabel } from "@/lib/labels";

const complaintStatuses: Array<ComplaintStatus | "ALL"> = [
  "ALL",
  "WAITING_HOST_RESPONSE",
  "OPEN",
  "ESCALATED_TO_ADMIN",
  "RESOLVED",
  "REJECTED",
  "CLOSED",
];

const decisionMatrix: Record<ComplaintType, AdminComplaintDecision[]> = {
  CANNOT_CHECK_IN: ["FULL_REFUND", "REJECT", "SUSPEND_LISTING"],
  NOT_AS_DESCRIBED: [
    "PARTIAL_REFUND",
    "FULL_REFUND",
    "REJECT",
    "SUSPEND_LISTING",
  ],
  UNCLEAN: ["RESOLVE_NO_REFUND", "PARTIAL_REFUND", "REJECT"],
  MISSING_AMENITY: ["RESOLVE_NO_REFUND", "PARTIAL_REFUND", "REJECT"],
  SAFETY_ISSUE: ["FULL_REFUND", "REJECT", "SUSPEND_LISTING"],
};

function complaintTone(status: ComplaintStatus) {
  if (status === "ESCALATED_TO_ADMIN") return "danger";
  if (status === "WAITING_HOST_RESPONSE" || status === "OPEN") {
    return "warning";
  }
  if (status === "RESOLVED") return "success";
  return "neutral";
}

function shortCode(value?: string | null) {
  return value ? value.slice(0, 8).toUpperCase() : "N/A";
}

// Payments settle in VND, which has no minor unit: a partial refund is a positive whole number.
// The backend also checks it is below the booking total.
function parsePartialRefund(raw: string): number | null {
  const trimmed = raw.trim();
  if (!/^\d+$/.test(trimmed)) return null;
  const amount = Number(trimmed);
  return Number.isSafeInteger(amount) && amount > 0 ? amount : null;
}

const decisionDescriptions: Record<AdminComplaintDecision, string> = {
  REJECT: "Khiếu nại bị từ chối. Không hoàn tiền.",
  RESOLVE_NO_REFUND: "Khiếu nại được giải quyết mà không hoàn tiền.",
  PARTIAL_REFUND: "Khách được hoàn một phần tiền.",
  FULL_REFUND:
    "Khách được hoàn toàn bộ số tiền đặt phòng. Lượt lưu trú đã nhận phòng sẽ bị hủy.",
  SUSPEND_LISTING: "Chỗ ở bị đình chỉ 7 ngày.",
};

export function ComplaintsManagementModule() {
  const { token, userId } = useAdminToken();
  // Read through a ref: a renewed token must not re-run the load below, which clears the selected
  // complaint and the decision being typed.
  const tokenRef = useRef(token);
  tokenRef.current = token;
  const [status, setStatus] = useState<ComplaintStatus | "ALL">(
    "ESCALATED_TO_ADMIN",
  );
  const [items, setItems] = useState<ComplaintResponse[]>([]);
  const [page, setPage] = useState(0);
  const [totalPages, setTotalPages] = useState(0);
  const [totalElements, setTotalElements] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [selected, setSelected] = useState<ComplaintResponse | null>(null);
  const [decision, setDecision] =
    useState<AdminComplaintDecision>("RESOLVE_NO_REFUND");
  const [adminNote, setAdminNote] = useState("");
  const [refundAmount, setRefundAmount] = useState("");
  const { run: runDecision, pending: submitting } = useSingleFlight();
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [actionMessage, setActionMessage] = useState<string | null>(null);

  useEffect(() => {
    if (!userId) return;
    let active = true;
    setLoading(true);
    setError(null);
    setSelected(null);
    setActionMessage(null);

    listAdminComplaints(
      tokenRef.current,
      status === "ALL" ? undefined : status,
      page,
    )
      .then((response) => {
        if (!active) return;
        setItems(response.data?.content ?? []);
        setTotalPages(response.data?.totalPages ?? 0);
        setTotalElements(response.data?.totalElements ?? 0);
      })
      .catch((err) => {
        if (!active) return;
        setItems([]);
        setTotalPages(0);
        setTotalElements(0);
        setError(getAdminErrorMessage(err, "Không thể tải khiếu nại."));
      })
      .finally(() => {
        if (active) setLoading(false);
      });

    return () => {
      active = false;
    };
  }, [userId, status, page]);

  const metrics = useMemo(
    () => ({
      total: totalElements,
      escalated: items.filter((item) => item.status === "ESCALATED_TO_ADMIN")
        .length,
      resolved: items.filter((item) => item.status === "RESOLVED").length,
    }),
    [items, totalElements],
  );

  const allowedDecisions = selected ? decisionMatrix[selected.type] : [];
  const isPartialRefund = decision === "PARTIAL_REFUND";
  const partialRefundAmount = isPartialRefund
    ? parsePartialRefund(refundAmount)
    : null;
  const refundAmountInvalid =
    isPartialRefund && refundAmount.trim() !== "" && !partialRefundAmount;
  const canDecide = Boolean(
    selected?.status === "ESCALATED_TO_ADMIN" &&
      allowedDecisions.includes(decision) &&
      adminNote.trim() &&
      (!isPartialRefund || partialRefundAmount),
  );

  function selectComplaint(complaint: ComplaintResponse) {
    setSelected(complaint);
    const nextDecision =
      decisionMatrix[complaint.type][0] ?? "RESOLVE_NO_REFUND";
    setDecision(nextDecision);
    setAdminNote("");
    setRefundAmount("");
    setActionMessage(null);
    setConfirmOpen(false);
  }

  function changeDecision(next: AdminComplaintDecision) {
    setDecision(next);
    // B4: an amount typed for PARTIAL_REFUND must never ride along with another decision.
    if (next !== "PARTIAL_REFUND") setRefundAmount("");
  }

  async function submitDecision() {
    if (!selected || !canDecide) return;
    const target = selected;

    setActionMessage(null);
    try {
      await runDecision(async () => {
        const response = await decideAdminComplaint(token, target.complaintId, {
          decision,
          adminNote: adminNote.trim(),
          // B4: only a partial refund carries an amount; FULL_REFUND is computed by the server.
          refundAmount: isPartialRefund
            ? (partialRefundAmount ?? undefined)
            : undefined,
        });
        const updated = response.data ?? target;
        setActionMessage("Đã gửi quyết định khiếu nại.");
        setSelected(updated);
        try {
          const refreshed = await listAdminComplaints(
            token,
            status === "ALL" ? undefined : status,
            page,
          );
          setItems(refreshed.data?.content ?? []);
          setTotalPages(refreshed.data?.totalPages ?? 0);
          setTotalElements(refreshed.data?.totalElements ?? 0);
        } catch {
          if (status !== "ALL" && updated.status !== status) {
            setItems((current) =>
              current.filter((item) => item.complaintId !== target.complaintId),
            );
            setTotalElements((current) => Math.max(0, current - 1));
          } else {
            setItems((current) =>
              current.map((item) =>
                item.complaintId === target.complaintId ? updated : item,
              ),
            );
          }
        }
      });
    } catch (err) {
      setActionMessage(
        getAdminErrorMessage(err, "Gửi quyết định khiếu nại thất bại."),
      );
    }
  }

  return (
    <>
      <AdminPageHeader
        eyebrow="Vận hành khiếu nại"
        title="Quản lý khiếu nại"
        description="Xem xét các khiếu nại được chuyển lên và ra quyết định theo ma trận V2. Mọi quyết định đều cần có ghi chú."
      />
      <div className="mx-auto max-w-[1280px] space-y-6 p-5 sm:p-8">
        <div className="grid gap-4 md:grid-cols-3">
          <AdminMetricCard
            accent="brand"
            label="Đã tải"
            value={metrics.total}
            note="Số khiếu nại theo bộ lọc hiện tại."
            icon={Inbox}
          />
          <AdminMetricCard
            accent="danger"
            label="Đã chuyển lên"
            value={metrics.escalated}
            note="Sẵn sàng để quản trị viên quyết định."
            icon={AlertTriangle}
          />
          <AdminMetricCard
            accent="success"
            label="Đã giải quyết"
            value={metrics.resolved}
            note="Số quyết định đã hoàn tất trong danh sách."
            icon={CheckCircle2}
          />
        </div>

        <div className="grid gap-6 xl:grid-cols-[minmax(0,1fr)_420px]">
          <AdminCard className="p-0">
            <AdminSectionHeader
              title="Hàng đợi khiếu nại"
              description="Quản trị viên chỉ có thể quyết định với những khiếu nại đã được chuyển lên."
              action={
                <Select
                  value={status}
                  onValueChange={(value) => {
                    setStatus(value as ComplaintStatus | "ALL");
                    setPage(0);
                  }}
                >
                  <SelectTrigger className="h-10 w-[230px] rounded-full bg-white">
                    <SelectValue placeholder="Trạng thái khiếu nại" />
                  </SelectTrigger>
                  <SelectContent>
                    {complaintStatuses.map((item) => (
                      <SelectItem key={item} value={item}>
                        {item === "ALL" ? "Tất cả" : enumLabel(item)}
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
              }
            />
            <div className="p-5">
              {loading ? <AdminLoadingRows /> : null}
              {!loading && error ? (
                <AdminErrorState description={error} />
              ) : null}
              {!loading && !error && items.length === 0 ? (
                <AdminEmptyState
                  title="Không có khiếu nại"
                  description="Không có khiếu nại nào theo bộ lọc này."
                />
              ) : null}
              {!loading && !error && items.length > 0 ? (
                <div className="space-y-3">
                  {items.map((complaint) => (
                    <button
                      type="button"
                      key={complaint.complaintId}
                      onClick={() => selectComplaint(complaint)}
                      className="w-full rounded-[14px] border border-[#ebebeb] bg-white p-4 text-left transition hover:border-[#dddddd] hover:shadow-[0_0_0_1px_rgba(0,0,0,0.02),0_2px_6px_rgba(0,0,0,0.04),0_4px_8px_rgba(0,0,0,0.10)]"
                    >
                      <div className="flex flex-wrap items-center justify-between gap-3">
                        <p className="font-semibold text-[#222222]">
                          {enumLabel(complaint.type)}
                        </p>
                        <TextStatusPill tone={complaintTone(complaint.status)}>
                          {enumLabel(complaint.status)}
                        </TextStatusPill>
                      </div>
                      <p className="mt-2 line-clamp-2 text-sm leading-6 text-[#6a6a6a]">
                        {complaint.description}
                      </p>
                      <p className="mt-3 text-xs text-[#6a6a6a]">
                        Đặt phòng {shortCode(complaint.bookingId)} / Tạo lúc{" "}
                        {formatAdminDate(complaint.createdAt)}
                      </p>
                    </button>
                  ))}
                  {totalPages > 1 ? (
                    <div className="flex items-center justify-between pt-2">
                      <Button
                        type="button"
                        variant="outline"
                        disabled={page === 0 || loading}
                        onClick={() =>
                          setPage((current) => Math.max(0, current - 1))
                        }
                      >
                        Trước
                      </Button>
                      <span className="text-sm text-[#6a6a6a]">
                        Trang {page + 1} trên {totalPages}
                      </span>
                      <Button
                        type="button"
                        variant="outline"
                        disabled={page + 1 >= totalPages || loading}
                        onClick={() => setPage((current) => current + 1)}
                      >
                        Tiếp
                      </Button>
                    </div>
                  ) : null}
                </div>
              ) : null}
            </div>
          </AdminCard>

          <AdminCard className="h-fit">
            <div className="rounded-[14px] border border-[#ebebeb] bg-[#f7f7f7] p-5">
              <h2 className="text-base font-semibold text-[#222222]">
                Bảng quyết định
              </h2>
              <p className="mt-2 text-sm leading-6 text-[#6a6a6a]">
                Các lựa chọn phụ thuộc vào loại khiếu nại và cần có ghi chú kiểm
                tra.
              </p>
            </div>
            {!selected ? (
              <p className="mt-5 text-sm leading-6 text-[#6a6a6a]">
                Chọn một khiếu nại đã chuyển lên để ra quyết định.
              </p>
            ) : (
              <div className="mt-5 space-y-4">
                <div className="space-y-3 rounded-[14px] bg-[#f7f7f7] p-4">
                  <div className="flex items-start justify-between gap-2">
                    <div>
                      <p className="text-sm font-semibold text-[#222222]">
                        {enumLabel(selected.type)}
                      </p>
                      <p className="mt-1 text-xs text-[#6a6a6a]">
                        Đặt phòng {shortCode(selected.bookingId)}
                      </p>
                    </div>
                    <TextStatusPill tone={complaintTone(selected.status)}>
                      {enumLabel(selected.status)}
                    </TextStatusPill>
                  </div>
                  <div>
                    <p className="text-xs font-semibold uppercase tracking-[0.06em] text-[#6a6a6a]">
                      Khiếu nại của khách
                    </p>
                    <p className="mt-1 whitespace-pre-line text-sm leading-6 text-[#222222]">
                      {selected.description}
                    </p>
                  </div>
                  {selected.hostResponse ? (
                    <div className="border-t border-[#e5e5e5] pt-3">
                      <p className="text-xs font-semibold uppercase tracking-[0.06em] text-[#6a6a6a]">
                        Phản hồi của chủ nhà
                      </p>
                      <p className="mt-1 whitespace-pre-line text-sm leading-6 text-[#222222]">
                        {selected.hostResponse}
                      </p>
                    </div>
                  ) : null}
                  {selected.evidenceUrls?.length ? (
                    <div className="border-t border-[#e5e5e5] pt-3">
                      <p className="text-xs font-semibold uppercase tracking-[0.06em] text-[#6a6a6a]">
                        Bằng chứng ({selected.evidenceUrls.length})
                      </p>
                      <ul className="mt-1 space-y-1 text-xs">
                        {selected.evidenceUrls.map((url) => {
                          const safeUrl = toSafeImageUrl(url);
                          return (
                            <li key={url} className="truncate">
                              {safeUrl ? (
                                <a
                                  href={safeUrl}
                                  target="_blank"
                                  rel="noopener noreferrer"
                                  className="text-[#222222] underline underline-offset-2"
                                >
                                  {safeUrl}
                                </a>
                              ) : (
                                <span className="text-[#6a6a6a]">{url}</span>
                              )}
                            </li>
                          );
                        })}
                      </ul>
                    </div>
                  ) : null}
                </div>
                <FieldLabel label="Quyết định được phép">
                  <Select
                    value={decision}
                    onValueChange={(value) =>
                      changeDecision(value as AdminComplaintDecision)
                    }
                    disabled={selected.status !== "ESCALATED_TO_ADMIN"}
                  >
                    <SelectTrigger className="h-14 w-full rounded-[8px] bg-white">
                      <SelectValue placeholder="Chọn quyết định" />
                    </SelectTrigger>
                    <SelectContent>
                      {allowedDecisions.map((item) => (
                        <SelectItem key={item} value={item}>
                          {enumLabel(item)}
                        </SelectItem>
                      ))}
                    </SelectContent>
                  </Select>
                </FieldLabel>
                <FieldLabel label="Số tiền hoàn">
                  <Input
                    value={refundAmount}
                    onChange={(event) => setRefundAmount(event.target.value)}
                    inputMode="numeric"
                    disabled={
                      !isPartialRefund ||
                      selected.status !== "ESCALATED_TO_ADMIN"
                    }
                    aria-invalid={refundAmountInvalid || undefined}
                    placeholder={
                      decision === "FULL_REFUND"
                        ? "Toàn bộ số tiền đặt phòng (do máy chủ tính)"
                        : isPartialRefund
                          ? "Số tiền VND nguyên, nhỏ hơn tổng tiền đặt phòng"
                          : "Chỉ dùng khi hoàn tiền một phần"
                    }
                    className="h-14 rounded-[8px]"
                  />
                  {refundAmountInvalid ? (
                    <p className="mt-1 text-xs text-red-600">
                      Nhập số nguyên dương (VND không có phần thập phân).
                    </p>
                  ) : null}
                </FieldLabel>
                <FieldLabel label="Ghi chú của quản trị viên">
                  <Textarea
                    value={adminNote}
                    onChange={(event) => setAdminNote(event.target.value)}
                    placeholder="Lý do quyết định (bắt buộc)"
                    className="min-h-28 rounded-[8px]"
                    disabled={selected.status !== "ESCALATED_TO_ADMIN"}
                  />
                </FieldLabel>
                <Button
                  onClick={() => setConfirmOpen(true)}
                  disabled={!canDecide || submitting}
                  aria-busy={submitting}
                  className="h-12 w-full rounded-[8px] bg-[#ff385c] text-white hover:bg-[#e00b41]"
                >
                  {submitting ? "Đang gửi..." : "Gửi quyết định"}
                </Button>
                <AlertDialog
                  open={confirmOpen}
                  onOpenChange={(open) => {
                    if (!open && !submitting) setConfirmOpen(false);
                  }}
                >
                  <AlertDialogContent>
                    <AlertDialogHeader>
                      <AlertDialogTitle>
                        Xác nhận {enumLabel(decision).toLowerCase()}?
                      </AlertDialogTitle>
                      <AlertDialogDescription>
                        Đặt phòng {shortCode(selected.bookingId)}.{" "}
                        {decisionDescriptions[decision]}
                        {isPartialRefund && partialRefundAmount
                          ? ` Số tiền hoàn: ${partialRefundAmount.toLocaleString("vi-VN")} VND.`
                          : ""}{" "}
                        Không thể hoàn tác thao tác này.
                      </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                      <AlertDialogCancel disabled={submitting}>
                        Hủy
                      </AlertDialogCancel>
                      <AlertDialogAction
                        disabled={submitting}
                        onClick={(event) => {
                          event.preventDefault();
                          void submitDecision().finally(() => {
                            setConfirmOpen(false);
                          });
                        }}
                      >
                        Xác nhận quyết định
                      </AlertDialogAction>
                    </AlertDialogFooter>
                  </AlertDialogContent>
                </AlertDialog>
                {actionMessage ? (
                  <p className="text-sm leading-6 text-[#6a6a6a]">
                    {actionMessage}
                  </p>
                ) : null}
              </div>
            )}
          </AdminCard>
        </div>
      </div>
    </>
  );
}
