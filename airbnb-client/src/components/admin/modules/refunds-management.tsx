"use client";

import { AlertTriangle, Clock3, ReceiptText } from "lucide-react";
import { useCallback, useEffect, useMemo, useState } from "react";
import {
  type AdminRefundRecord,
  listAdminRefunds,
  markAdminRefundCompleted,
  retryAdminRefund,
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
  const { token } = useAdminToken();
  const [items, setItems] = useState<AdminRefundRecord[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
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
      const response = await listAdminRefunds(token);
      setItems(response.data ?? []);
    } catch (err) {
      setItems([]);
      setError(
        getAdminErrorMessage(
          err,
          "GET /payments/admin/refunds is not available yet.",
        ),
      );
    } finally {
      setLoading(false);
    }
  }, [token]);

  useEffect(() => {
    void loadRefunds();
  }, [loadRefunds]);

  async function handleRetry(item: AdminRefundRecord) {
    setActionBusyId(item.refundId);
    setFeedback(null);
    setActionError(null);
    try {
      await retryAdminRefund(token, item.refundId);
      setFeedback(`Refund ${shortCode(item.refundId)} retried via VNPAY.`);
      await loadRefunds();
    } catch (err) {
      setActionError(
        getAdminErrorMessage(err, "Unable to retry VNPAY refund."),
      );
    } finally {
      setActionBusyId(null);
    }
  }

  async function handleConfirmManualComplete() {
    if (!manualRefund || !externalReference.trim()) return;
    setActionBusyId(manualRefund.refundId);
    setFeedback(null);
    setActionError(null);
    try {
      await markAdminRefundCompleted(token, manualRefund.refundId, {
        externalReference: externalReference.trim(),
        note: manualNote.trim() || undefined,
      });
      setFeedback(
        `Refund ${shortCode(manualRefund.refundId)} marked as completed manually.`,
      );
      setManualRefund(null);
      setExternalReference("");
      setManualNote("");
      await loadRefunds();
    } catch (err) {
      setActionError(
        getAdminErrorMessage(err, "Unable to mark refund as completed."),
      );
    } finally {
      setActionBusyId(null);
    }
  }

  const metrics = useMemo(
    () => ({
      total: items.length,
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
            label="Refund records"
            value={metrics.total}
            note="Loaded from admin payment endpoint."
            accent="brand"
            icon={ReceiptText}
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
        {actionError ? (
          <div
            role="alert"
            className="rounded-[12px] border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700"
          >
            {actionError}
          </div>
        ) : null}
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
                    const canRetry = item.status === "FAILED";
                    const canManualComplete =
                      item.status === "FAILED" || item.status === "PROCESSING";
                    return (
                      <TableRow key={item.refundId} className="border-[#eeeeee]">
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
                                disabled={busy}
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
                                disabled={busy}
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
