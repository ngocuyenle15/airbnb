"use client";

import { AlertTriangle, Clock3, Send } from "lucide-react";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  type AdminRefundOutboxRecord,
  type AdminRefundRecord,
  listAdminRefundOutbox,
  listAdminRefunds,
  markAdminRefundCompleted,
  retryAdminRefund,
  retryAdminRefundOutbox,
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
import { useSingleFlight } from "@/hooks/useSingleFlight";
import { formatCurrency } from "@/lib/utils";
import { enumLabel } from "@/lib/labels";
import { backendMessage } from "@/lib/backend-messages";

function refundTone(status: AdminRefundRecord["status"]) {
  if (status === "COMPLETED") return "success";
  if (status === "FAILED") return "danger";
  if (status === "PROCESSING") return "warning";
  return "brand";
}

function shortCode(value?: string | null) {
  return value ? value.slice(0, 8).toUpperCase() : "N/A";
}

export function RefundsManagementModule() {
  const { token, userId } = useAdminToken();
  // Read through a ref so a renewed token does not reload the lists.
  const tokenRef = useRef(token);
  tokenRef.current = token;
  const [items, setItems] = useState<AdminRefundRecord[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  // Refunds booking-service could not hand over: payment-service has no record of them, so they
  // are not in the list above and only a retry here gets the guest paid.
  const [unsent, setUnsent] = useState<AdminRefundOutboxRecord[]>([]);
  const [unsentLoading, setUnsentLoading] = useState(true);
  const [unsentError, setUnsentError] = useState<string | null>(null);
  const { run: runAction } = useSingleFlight();
  const [actionBusyId, setActionBusyId] = useState<string | null>(null);
  const [feedback, setFeedback] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [manualRefund, setManualRefund] = useState<AdminRefundRecord | null>(
    null,
  );
  const [externalReference, setExternalReference] = useState("");
  const [manualNote, setManualNote] = useState("");

  const loadRefunds = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const response = await listAdminRefunds(tokenRef.current);
      setItems(response.data ?? []);
    } catch (err) {
      setItems([]);
      setError(getAdminErrorMessage(err, "Không thể tải danh sách hoàn tiền."));
    } finally {
      setLoading(false);
    }
  }, []);

  const loadUnsent = useCallback(async () => {
    setUnsentLoading(true);
    setUnsentError(null);
    try {
      const response = await listAdminRefundOutbox(tokenRef.current, "FAILED");
      setUnsent(response.data ?? []);
    } catch (err) {
      setUnsent([]);
      setUnsentError(
        getAdminErrorMessage(
          err,
          "Không thể tải các khoản hoàn tiền đang chờ gửi.",
        ),
      );
    } finally {
      setUnsentLoading(false);
    }
  }, []);

  useEffect(() => {
    if (!userId) return;
    void loadRefunds();
    void loadUnsent();
  }, [userId, loadRefunds, loadUnsent]);

  // One refund action at a time: these move money.
  function performAction(
    busyId: string,
    action: () => Promise<string>,
    fallbackError: string,
  ) {
    return runAction(async () => {
      setActionBusyId(busyId);
      setFeedback(null);
      setActionError(null);
      try {
        setFeedback(await action());
      } catch (err) {
        setActionError(getAdminErrorMessage(err, fallbackError));
      } finally {
        setActionBusyId(null);
      }
    });
  }

  function handleRetry(item: AdminRefundRecord) {
    return performAction(
      item.refundId,
      async () => {
        const response = await retryAdminRefund(
          tokenRef.current,
          item.refundId,
        );
        await loadRefunds();
        const status = (response.data as { status?: string } | null)?.status;
        return `Đã gửi lại khoản hoàn tiền ${shortCode(item.refundId)} tới VNPAY${status ? ` (hiện tại: ${enumLabel(status)})` : ""}.`;
      },
      "Không thể thử lại hoàn tiền qua VNPAY.",
    );
  }

  function handleRetryUnsent(item: AdminRefundOutboxRecord) {
    return performAction(
      item.id,
      async () => {
        await retryAdminRefundOutbox(tokenRef.current, item.id);
        await loadUnsent();
        return `Khoản hoàn tiền của lượt đặt phòng ${shortCode(item.bookingId)} đã được đưa vào hàng đợi gửi lại.`;
      },
      "Không thể đưa khoản hoàn tiền vào hàng đợi lại.",
    );
  }

  function handleConfirmManualComplete() {
    const target = manualRefund;
    const reference = externalReference.trim();
    if (!target || !reference) return;
    return performAction(
      target.refundId,
      async () => {
        await markAdminRefundCompleted(tokenRef.current, target.refundId, {
          externalReference: reference,
          note: manualNote.trim() || undefined,
        });
        setManualRefund(null);
        setExternalReference("");
        setManualNote("");
        await loadRefunds();
        return `Đã đánh dấu hoàn tất thủ công khoản hoàn tiền ${shortCode(target.refundId)}.`;
      },
      "Không thể đánh dấu hoàn tiền đã hoàn tất.",
    );
  }

  const metrics = useMemo(
    () => ({
      pending: items.filter(
        (item) => item.status === "PENDING" || item.status === "PROCESSING",
      ).length,
      failed: items.filter((item) => item.status === "FAILED").length,
    }),
    [items],
  );

  return (
    <>
      <AdminPageHeader
        eyebrow="Vận hành hoàn tiền"
        title="Quản lý hoàn tiền"
        description="Theo dõi các khoản hoàn tiền và xử lý khoản thất bại hoặc bị kẹt bằng cách thử lại VNPAY hoặc hoàn tất thủ công."
      />
      <div className="mx-auto max-w-[1280px] space-y-6 p-5 sm:p-8">
        <div className="grid gap-4 md:grid-cols-3">
          <AdminMetricCard
            label="Chưa gửi"
            value={
              unsentLoading
                ? "..."
                : unsentError
                  ? "N/A"
                  : unsent.length >= 100
                    ? "100+"
                    : unsent.length
            }
            note="Chưa đến được hệ thống thanh toán."
            accent="danger"
            icon={Send}
          />
          <AdminMetricCard
            label="Đang chờ xử lý"
            value={metrics.pending}
            note="Đang chờ hoặc đang xử lý."
            accent="warning"
            icon={Clock3}
          />
          <AdminMetricCard
            label="Thất bại"
            value={metrics.failed}
            note="Cần cổng thanh toán hoặc quản trị viên xử lý."
            accent="danger"
            icon={AlertTriangle}
          />
        </div>
        {feedback ? (
          <div className="rounded-[12px] border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-800">
            {feedback}
          </div>
        ) : null}
        {actionError && !manualRefund ? (
          <div
            role="alert"
            className="rounded-[12px] border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700"
          >
            {actionError}
          </div>
        ) : null}
        <AdminCard className="p-0">
          <AdminSectionHeader
            title="Hoàn tiền chưa gửi tới hệ thống thanh toán"
            description="Hệ thống đã ngừng gửi các khoản hoàn tiền này. Khách sẽ không nhận được tiền cho đến khi chúng được gửi lại."
          />
          <div className="p-5">
            {unsentLoading ? <AdminLoadingRows /> : null}
            {!unsentLoading && unsentError ? (
              <AdminErrorState description={unsentError} />
            ) : null}
            {!unsentLoading && !unsentError && unsent.length === 0 ? (
              <AdminEmptyState
                title="Không có gì cần gửi lại"
                description="Mọi yêu cầu hoàn tiền đã được gửi hoặc đang tự động thử lại."
              />
            ) : null}
            {!unsentLoading && !unsentError && unsent.length > 0 ? (
              <Table className="min-w-[880px]">
                <TableHeader>
                  <TableRow className="hover:bg-transparent">
                    <TableHead>Đặt phòng</TableHead>
                    <TableHead>Nguyên nhân</TableHead>
                    <TableHead>Số tiền</TableHead>
                    <TableHead>Số lần thử</TableHead>
                    <TableHead>Lỗi gần nhất</TableHead>
                    <TableHead>Ngày tạo</TableHead>
                    <TableHead className="text-right">Thao tác</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {unsent.map((item) => (
                    <TableRow key={item.id} className="border-[#eeeeee]">
                      <TableCell className="font-semibold">
                        {shortCode(item.bookingId)}
                      </TableCell>
                      <TableCell>{enumLabel(item.businessCause)}</TableCell>
                      <TableCell>
                        {formatCurrency(item.amount, "VND")}
                      </TableCell>
                      <TableCell>{item.attempts}</TableCell>
                      <TableCell>
                        <p
                          className="max-w-[260px] truncate text-xs text-red-600"
                          title={backendMessage(item.lastError)}
                        >
                          {backendMessage(item.lastError) ?? "Không rõ"}
                        </p>
                      </TableCell>
                      <TableCell>{formatAdminDate(item.createdAt)}</TableCell>
                      <TableCell className="text-right">
                        <Button
                          type="button"
                          variant="outline"
                          size="sm"
                          className="rounded-full"
                          disabled={actionBusyId !== null}
                          onClick={() => void handleRetryUnsent(item)}
                        >
                          {actionBusyId === item.id ? "Đang gửi..." : "Gửi lại"}
                        </Button>
                      </TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            ) : null}
          </div>
        </AdminCard>
        <AdminCard className="p-0">
          <AdminSectionHeader
            title="Hàng đợi xử lý hoàn tiền"
            description="Khoản hoàn tiền thất bại có thể thử lại qua VNPAY hoặc xác nhận sau khi chuyển khoản thủ công."
          />
          <div className="p-5">
            {loading ? <AdminLoadingRows /> : null}
            {!loading && error ? <AdminErrorState description={error} /> : null}
            {!loading && !error && items.length === 0 ? (
              <AdminEmptyState
                title="Không có khoản hoàn tiền nào"
                description="Các khoản hoàn tiền sẽ hiển thị tại đây khi phát sinh từ việc hủy phòng, quyết định khiếu nại hoặc quản trị viên buộc hủy."
              />
            ) : null}
            {!loading && !error && items.length > 0 ? (
              <Table className="min-w-[880px]">
                <TableHeader>
                  <TableRow className="hover:bg-transparent">
                    <TableHead>Hoàn tiền</TableHead>
                    <TableHead>Trạng thái</TableHead>
                    <TableHead>Nguyên nhân</TableHead>
                    <TableHead>Số tiền</TableHead>
                    <TableHead>Ngày tạo</TableHead>
                    <TableHead className="text-right">Thao tác</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {items.map((item) => {
                    const busy = actionBusyId === item.refundId;
                    const canRetry =
                      item.status === "FAILED" ||
                      item.manualActionRequired === true;
                    const canManualComplete =
                      item.status === "FAILED" || item.status === "PROCESSING";
                    return (
                      <TableRow
                        key={item.refundId}
                        className="border-[#eeeeee]"
                      >
                        <TableCell>
                          <p className="font-semibold">
                            Hoàn tiền {shortCode(item.refundId)}
                          </p>
                          <p className="text-xs text-[#6a6a6a]">
                            Đặt phòng {shortCode(item.bookingId)}
                          </p>
                        </TableCell>
                        <TableCell>
                          <TextStatusPill tone={refundTone(item.status)}>
                            {enumLabel(item.status)}
                          </TextStatusPill>
                          {item.failureReason ? (
                            <p
                              className="mt-1 max-w-[260px] text-xs text-red-600"
                              title={backendMessage(item.failureReason)}
                            >
                              {backendMessage(item.failureReason)}
                            </p>
                          ) : null}
                        </TableCell>
                        <TableCell>{enumLabel(item.businessCause)}</TableCell>
                        <TableCell>
                          {formatCurrency(item.amount, item.currency)}
                        </TableCell>
                        <TableCell>{formatAdminDate(item.createdAt)}</TableCell>
                        <TableCell className="text-right">
                          <div className="flex justify-end gap-2">
                            {canRetry ? (
                              <Button
                                type="button"
                                variant="outline"
                                size="sm"
                                className="rounded-full"
                                disabled={actionBusyId !== null}
                                onClick={() => void handleRetry(item)}
                              >
                                {busy ? "Đang thử lại..." : "Thử lại VNPAY"}
                              </Button>
                            ) : null}
                            {canManualComplete ? (
                              <Button
                                type="button"
                                variant="outline"
                                size="sm"
                                className="rounded-full"
                                disabled={actionBusyId !== null}
                                onClick={() => {
                                  setManualRefund(item);
                                  setExternalReference(
                                    item.providerRefundId ?? "",
                                  );
                                  setManualNote("");
                                  setActionError(null);
                                }}
                              >
                                Đánh dấu hoàn tất
                              </Button>
                            ) : (
                              <span className="text-xs text-[#6a6a6a]">—</span>
                            )}
                          </div>
                        </TableCell>
                      </TableRow>
                    );
                  })}
                </TableBody>
              </Table>
            ) : null}
          </div>
        </AdminCard>
      </div>
      <Dialog
        open={manualRefund !== null}
        onOpenChange={(open) => {
          if (!open && !actionBusyId) {
            setManualRefund(null);
            setExternalReference("");
            setManualNote("");
          }
        }}
      >
        <DialogContent>
          <DialogHeader>
            <DialogTitle>Đánh dấu hoàn tiền thủ công đã hoàn tất</DialogTitle>
            <DialogDescription>
              {manualRefund
                ? `Xác nhận hoàn tiền thủ công ${formatCurrency(manualRefund.amount, manualRefund.currency)} cho lượt đặt phòng ${shortCode(manualRefund.bookingId)}.`
                : ""}
            </DialogDescription>
          </DialogHeader>
          <div className="space-y-3 py-2">
            <div className="space-y-1.5">
              <label
                htmlFor="manual-refund-ref"
                className="block text-sm font-medium text-[#172033]"
              >
                Mã tham chiếu hoàn tiền bên ngoài / ngân hàng *
              </label>
              <Input
                id="manual-refund-ref"
                required
                value={externalReference}
                onChange={(e) => setExternalReference(e.target.value)}
                placeholder="VD: VNPAY-REF-123456 hoặc FT..."
                disabled={Boolean(actionBusyId)}
              />
            </div>
            <div className="space-y-1.5">
              <label
                htmlFor="manual-refund-note"
                className="block text-sm font-medium text-[#172033]"
              >
                Ghi chú của quản trị viên (không bắt buộc)
              </label>
              <Input
                id="manual-refund-note"
                value={manualNote}
                onChange={(e) => setManualNote(e.target.value)}
                placeholder="Ghi chú không bắt buộc"
                disabled={Boolean(actionBusyId)}
              />
            </div>
            {actionError ? (
              <p role="alert" className="text-sm text-red-700">
                {actionError}
              </p>
            ) : null}
          </div>
          <DialogFooter>
            <Button
              type="button"
              variant="outline"
              disabled={Boolean(actionBusyId)}
              onClick={() => {
                setManualRefund(null);
                setExternalReference("");
                setManualNote("");
              }}
            >
              Hủy
            </Button>
            <Button
              type="button"
              disabled={!externalReference.trim() || Boolean(actionBusyId)}
              onClick={() => void handleConfirmManualComplete()}
            >
              {actionBusyId ? "Đang lưu..." : "Xác nhận hoàn tất"}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </>
  );
}
