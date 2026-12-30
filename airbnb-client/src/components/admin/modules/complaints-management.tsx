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
  REJECT: "The complaint is rejected. No refund is issued.",
  RESOLVE_NO_REFUND: "The complaint is resolved without any refund.",
  PARTIAL_REFUND: "A partial refund is sent to the guest.",
  FULL_REFUND:
    "The full booking amount is refunded to the guest. A checked-in stay is cancelled.",
  SUSPEND_LISTING: "The listing is suspended for 7 days.",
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
        setError(getAdminErrorMessage(err, "Unable to load complaints."));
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
        setActionMessage("Complaint decision submitted.");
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
      setActionMessage(getAdminErrorMessage(err, "Complaint decision failed."));
    }
  }

  return (
    <>
      <AdminPageHeader
        eyebrow="Complaint operations"
        title="Complaint management"
        description="Review escalated complaints and apply the V2 decision matrix. Every admin decision requires a note."
      />
      <div className="mx-auto max-w-[1280px] space-y-6 p-5 sm:p-8">
        <div className="grid gap-4 md:grid-cols-3">
          <AdminMetricCard
            accent="brand"
            label="Loaded"
            value={metrics.total}
            note="Complaints in current filter."
            icon={Inbox}
          />
          <AdminMetricCard
            accent="danger"
            label="Escalated"
            value={metrics.escalated}
            note="Ready for admin decision."
            icon={AlertTriangle}
          />
          <AdminMetricCard
            accent="success"
            label="Resolved"
            value={metrics.resolved}
            note="Completed decisions in view."
            icon={CheckCircle2}
          />
        </div>

        <div className="grid gap-6 xl:grid-cols-[minmax(0,1fr)_420px]">
          <AdminCard className="p-0">
            <AdminSectionHeader
              title="Complaint queue"
              description="Escalated complaints are the only records eligible for admin decision."
              action={
                <Select
                  value={status}
                  onValueChange={(value) => {
                    setStatus(value as ComplaintStatus | "ALL");
                    setPage(0);
                  }}
                >
                  <SelectTrigger className="h-10 w-[230px] rounded-full bg-white">
                    <SelectValue placeholder="Complaint status" />
                  </SelectTrigger>
                  <SelectContent>
                    {complaintStatuses.map((item) => (
                      <SelectItem key={item} value={item}>
                        {item === "ALL" ? "All" : item.replaceAll("_", " ")}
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
                  title="No complaints"
                  description="There are no complaints for this filter."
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
                          {complaint.type.replaceAll("_", " ")}
                        </p>
                        <TextStatusPill tone={complaintTone(complaint.status)}>
                          {complaint.status.replaceAll("_", " ")}
                        </TextStatusPill>
                      </div>
                      <p className="mt-2 line-clamp-2 text-sm leading-6 text-[#6a6a6a]">
                        {complaint.description}
                      </p>
                      <p className="mt-3 text-xs text-[#6a6a6a]">
                        Reservation {shortCode(complaint.bookingId)} / Created{" "}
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
                        Previous
                      </Button>
                      <span className="text-sm text-[#6a6a6a]">
                        Page {page + 1} of {totalPages}
                      </span>
                      <Button
                        type="button"
                        variant="outline"
                        disabled={page + 1 >= totalPages || loading}
                        onClick={() => setPage((current) => current + 1)}
                      >
                        Next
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
                Decision panel
              </h2>
              <p className="mt-2 text-sm leading-6 text-[#6a6a6a]">
                Decision options are constrained by complaint type and require
                an audit note.
              </p>
            </div>
            {!selected ? (
              <p className="mt-5 text-sm leading-6 text-[#6a6a6a]">
                Select an escalated complaint to issue a decision.
              </p>
            ) : (
              <div className="mt-5 space-y-4">
                <div className="space-y-3 rounded-[14px] bg-[#f7f7f7] p-4">
                  <div className="flex items-start justify-between gap-2">
                    <div>
                      <p className="text-sm font-semibold text-[#222222]">
                        {selected.type.replaceAll("_", " ")}
                      </p>
                      <p className="mt-1 text-xs text-[#6a6a6a]">
                        Reservation {shortCode(selected.bookingId)}
                      </p>
                    </div>
                    <TextStatusPill tone={complaintTone(selected.status)}>
                      {selected.status.replaceAll("_", " ")}
                    </TextStatusPill>
                  </div>
                  <div>
                    <p className="text-xs font-semibold uppercase tracking-[0.06em] text-[#6a6a6a]">
                      Guest complaint
                    </p>
                    <p className="mt-1 whitespace-pre-line text-sm leading-6 text-[#222222]">
                      {selected.description}
                    </p>
                  </div>
                  {selected.hostResponse ? (
                    <div className="border-t border-[#e5e5e5] pt-3">
                      <p className="text-xs font-semibold uppercase tracking-[0.06em] text-[#6a6a6a]">
                        Host response
                      </p>
                      <p className="mt-1 whitespace-pre-line text-sm leading-6 text-[#222222]">
                        {selected.hostResponse}
                      </p>
                    </div>
                  ) : null}
                  {selected.evidenceUrls?.length ? (
                    <div className="border-t border-[#e5e5e5] pt-3">
                      <p className="text-xs font-semibold uppercase tracking-[0.06em] text-[#6a6a6a]">
                        Evidence ({selected.evidenceUrls.length})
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
                <FieldLabel label="Allowed decision">
                  <Select
                    value={decision}
                    onValueChange={(value) =>
                      changeDecision(value as AdminComplaintDecision)
                    }
                    disabled={selected.status !== "ESCALATED_TO_ADMIN"}
                  >
                    <SelectTrigger className="h-14 w-full rounded-[8px] bg-white">
                      <SelectValue placeholder="Select decision" />
                    </SelectTrigger>
                    <SelectContent>
                      {allowedDecisions.map((item) => (
                        <SelectItem key={item} value={item}>
                          {item.replaceAll("_", " ")}
                        </SelectItem>
                      ))}
                    </SelectContent>
                  </Select>
                </FieldLabel>
                <FieldLabel label="Refund amount">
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
                        ? "Full booking amount (set by the server)"
                        : isPartialRefund
                          ? "Whole VND amount, below the booking total"
                          : "Only used for a partial refund"
                    }
                    className="h-14 rounded-[8px]"
                  />
                  {refundAmountInvalid ? (
                    <p className="mt-1 text-xs text-red-600">
                      Enter a positive whole number (VND has no decimals).
                    </p>
                  ) : null}
                </FieldLabel>
                <FieldLabel label="Admin note">
                  <Textarea
                    value={adminNote}
                    onChange={(event) => setAdminNote(event.target.value)}
                    placeholder="Required decision rationale"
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
                  {submitting ? "Submitting..." : "Submit decision"}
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
                        Confirm {decision.replaceAll("_", " ").toLowerCase()}?
                      </AlertDialogTitle>
                      <AlertDialogDescription>
                        Reservation {shortCode(selected.bookingId)}.{" "}
                        {decisionDescriptions[decision]}
                        {isPartialRefund && partialRefundAmount
                          ? ` Refund amount: ${partialRefundAmount.toLocaleString("vi-VN")} VND.`
                          : ""}{" "}
                        This cannot be undone.
                      </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                      <AlertDialogCancel disabled={submitting}>
                        Cancel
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
                        Confirm decision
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
