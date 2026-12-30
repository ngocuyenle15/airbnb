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
      setError(getAdminErrorMessage(err, "Unable to load refunds."));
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
        getAdminErrorMessage(err, "Unable to load refunds waiting to be sent."),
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
        return `Refund ${shortCode(item.refundId)} sent to VNPAY again${status ? ` (now ${status})` : ""}.`;
      },
      "Unable to retry VNPAY refund.",
    );
  }

  function handleRetryUnsent(item: AdminRefundOutboxRecord) {
    return performAction(
      item.id,
      async () => {
        await retryAdminRefundOutbox(tokenRef.current, item.id);
        await loadUnsent();
        return `Refund for reservation ${shortCode(item.bookingId)} is queued to be sent again.`;
      },
      "Unable to queue the refund again.",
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
        return `Refund ${shortCode(target.refundId)} marked as completed manually.`;
      },
      "Unable to mark refund as completed.",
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
        eyebrow="Refund operations"
        title="Refund management"
        description="Monitor refund records and recover failed or stuck refunds via VNPAY retry or manual completion."
      />
      <div className="mx-auto max-w-[1280px] space-y-6 p-5 sm:p-8">
        <div className="grid gap-4 md:grid-cols-3">
          <AdminMetricCard
            label="Not sent"
            value={
              unsentLoading
                ? "..."
                : unsentError
                  ? "N/A"
                  : unsent.length >= 100
                    ? "100+"
                    : unsent.length
            }
            note="Never reached payment-service."
            accent="danger"
            icon={Send}
          />
          <AdminMetricCard
            label="Pending work"
            value={metrics.pending}
            note="PENDING or PROCESSING."
            accent="warning"
            icon={Clock3}
          />
          <AdminMetricCard
            label="Failed"
            value={metrics.failed}
            note="Requires provider/admin recovery."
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
            title="Refunds not sent to payment-service"
            description="booking-service gave up handing over these refunds. The guest gets nothing until they are sent again."
          />
          <div className="p-5">
            {unsentLoading ? <AdminLoadingRows /> : null}
            {!unsentLoading && unsentError ? (
              <AdminErrorState description={unsentError} />
            ) : null}
            {!unsentLoading && !unsentError && unsent.length === 0 ? (
              <AdminEmptyState
                title="Nothing to resend"
                description="Every refund request reached payment-service or is still being retried automatically."
              />
            ) : null}
            {!unsentLoading && !unsentError && unsent.length > 0 ? (
              <Table className="min-w-[880px]">
                <TableHeader>
                  <TableRow className="hover:bg-transparent">
                    <TableHead>Reservation</TableHead>
                    <TableHead>Cause</TableHead>
                    <TableHead>Amount</TableHead>
                    <TableHead>Attempts</TableHead>
                    <TableHead>Last error</TableHead>
                    <TableHead>Created</TableHead>
                    <TableHead className="text-right">Action</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {unsent.map((item) => (
                    <TableRow key={item.id} className="border-[#eeeeee]">
                      <TableCell className="font-semibold">
                        {shortCode(item.bookingId)}
                      </TableCell>
                      <TableCell>
                        {item.businessCause.replaceAll("_", " ")}
                      </TableCell>
                      <TableCell>
                        {formatCurrency(item.amount, "VND")}
                      </TableCell>
                      <TableCell>{item.attempts}</TableCell>
                      <TableCell>
                        <p
                          className="max-w-[260px] truncate text-xs text-red-600"
                          title={item.lastError ?? undefined}
                        >
                          {item.lastError ?? "Unknown"}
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
                          {actionBusyId === item.id
                            ? "Sending..."
                            : "Send again"}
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
            title="Refund operations queue"
            description="Failed refunds can be retried on VNPAY or confirmed after manual bank refund."
          />
          <div className="p-5">
            {loading ? <AdminLoadingRows /> : null}
            {!loading && error ? <AdminErrorState description={error} /> : null}
            {!loading && !error && items.length === 0 ? (
              <AdminEmptyState
                title="No refund records"
                description="Refund records will appear here after cancellation quotes, complaint decisions, or admin force cancellation create them."
              />
            ) : null}
            {!loading && !error && items.length > 0 ? (
              <Table className="min-w-[880px]">
                <TableHeader>
                  <TableRow className="hover:bg-transparent">
                    <TableHead>Refund</TableHead>
                    <TableHead>Status</TableHead>
                    <TableHead>Cause</TableHead>
                    <TableHead>Amount</TableHead>
                    <TableHead>Created</TableHead>
                    <TableHead className="text-right">Action</TableHead>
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
                            Refund {shortCode(item.refundId)}
                          </p>
                          <p className="text-xs text-[#6a6a6a]">
                            Reservation {shortCode(item.bookingId)}
                          </p>
                        </TableCell>
                        <TableCell>
                          <TextStatusPill tone={refundTone(item.status)}>
                            {item.status}
                          </TextStatusPill>
                          {item.failureReason ? (
                            <p
                              className="mt-1 max-w-[260px] text-xs text-red-600"
                              title={item.failureReason}
                            >
                              {item.failureReason}
                            </p>
                          ) : null}
                        </TableCell>
                        <TableCell>
                          {item.businessCause.replaceAll("_", " ")}
                        </TableCell>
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
                                {busy ? "Retrying..." : "Retry VNPAY"}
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
                                Mark completed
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
            <DialogTitle>Mark refund as manually completed</DialogTitle>
            <DialogDescription>
              {manualRefund
                ? `Confirm manual refund of ${formatCurrency(manualRefund.amount, manualRefund.currency)} for reservation ${shortCode(manualRefund.bookingId)}.`
                : ""}
            </DialogDescription>
          </DialogHeader>
          <div className="space-y-3 py-2">
            <div className="space-y-1.5">
              <label
                htmlFor="manual-refund-ref"
                className="block text-sm font-medium text-[#172033]"
              >
                External / Bank refund reference *
              </label>
              <Input
                id="manual-refund-ref"
                required
                value={externalReference}
                onChange={(e) => setExternalReference(e.target.value)}
                placeholder="e.g. VNPAY-REF-123456 or FT..."
                disabled={Boolean(actionBusyId)}
              />
            </div>
            <div className="space-y-1.5">
              <label
                htmlFor="manual-refund-note"
                className="block text-sm font-medium text-[#172033]"
              >
                Admin note (optional)
              </label>
              <Input
                id="manual-refund-note"
                value={manualNote}
                onChange={(e) => setManualNote(e.target.value)}
                placeholder="Optional note"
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
              Cancel
            </Button>
            <Button
              type="button"
              disabled={!externalReference.trim() || Boolean(actionBusyId)}
              onClick={() => void handleConfirmManualComplete()}
            >
              {actionBusyId ? "Saving..." : "Confirm completed"}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </>
  );
}
