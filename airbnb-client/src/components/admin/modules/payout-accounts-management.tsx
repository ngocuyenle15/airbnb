"use client";

import { CheckCircle2, Clock3, Landmark, XCircle } from "lucide-react";
import { useCallback, useEffect, useState } from "react";
import {
  type AdminHostPayoutAccount,
  type HostPayoutAccountStatus,
  listAdminHostPayoutAccounts,
  rejectAdminHostPayoutAccount,
  verifyAdminHostPayoutAccount,
} from "@/api/endpoints/admin";
import { useAdminToken } from "@/components/admin/admin-shell";
import {
  AdminCard,
  AdminEmptyState,
  AdminErrorState,
  AdminLoadingRows,
  AdminPageHeader,
  AdminSectionHeader,
  getAdminErrorMessage,
  TextStatusPill,
} from "@/components/admin/admin-ui";
import { Button } from "@/components/ui/button";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/components/ui/table";

const STATUS_TABS: Array<{
  value: HostPayoutAccountStatus;
  label: string;
}> = [
  { value: "PENDING_VERIFICATION", label: "Pending review" },
  { value: "VERIFIED", label: "Verified" },
  { value: "REJECTED", label: "Rejected" },
  { value: "INACTIVE", label: "Inactive" },
];

function statusTone(status: HostPayoutAccountStatus) {
  if (status === "VERIFIED") return "success";
  if (status === "PENDING_VERIFICATION") return "warning";
  if (status === "REJECTED") return "danger";
  return "neutral";
}

export function PayoutAccountsManagementModule() {
  const { token } = useAdminToken();
  const [statusFilter, setStatusFilter] = useState<HostPayoutAccountStatus>(
    "PENDING_VERIFICATION",
  );
  const [items, setItems] = useState<AdminHostPayoutAccount[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [feedback, setFeedback] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);

  const loadAccounts = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const response = await listAdminHostPayoutAccounts(token, statusFilter);
      setItems(response.data ?? []);
    } catch (err) {
      setItems([]);
      setError(
        getAdminErrorMessage(err, "Unable to load host payout accounts."),
      );
    } finally {
      setLoading(false);
    }
  }, [token, statusFilter]);

  useEffect(() => {
    void loadAccounts();
  }, [loadAccounts]);

  async function handleAction(
    account: AdminHostPayoutAccount,
    action: "verify" | "reject",
  ) {
    setBusyId(account.id);
    setFeedback(null);
    setActionError(null);
    try {
      if (action === "verify") {
        await verifyAdminHostPayoutAccount(token, account.id);
        setFeedback(
          `Verified payout account for ${account.accountHolderName} (${account.bankCode}) and granted HOST role if needed.`,
        );
      } else {
        await rejectAdminHostPayoutAccount(token, account.id);
        setFeedback(
          `Rejected payout account for ${account.accountHolderName} (${account.bankCode}).`,
        );
      }
      await loadAccounts();
    } catch (err) {
      setActionError(
        getAdminErrorMessage(
          err,
          action === "verify"
            ? "Unable to verify payout account."
            : "Unable to reject payout account.",
        ),
      );
    } finally {
      setBusyId(null);
    }
  }

  return (
    <>
      <AdminPageHeader
        eyebrow="Host onboarding"
        title="Host payout accounts"
        description="Verify bank accounts submitted via Become a Host. Approving a host's first account grants the HOST role in Keycloak."
      />
      <div className="mx-auto max-w-[1280px] space-y-6 p-5 sm:p-8">
        <div className="flex flex-wrap gap-2">
          {STATUS_TABS.map((tab) => {
            const active = statusFilter === tab.value;
            return (
              <Button
                key={tab.value}
                type="button"
                variant={active ? "default" : "outline"}
                size="sm"
                className="rounded-full"
                onClick={() => {
                  setStatusFilter(tab.value);
                  setFeedback(null);
                  setActionError(null);
                }}
              >
                {tab.value === "PENDING_VERIFICATION" ? (
                  <Clock3 className="mr-1.5 size-3.5" />
                ) : tab.value === "VERIFIED" ? (
                  <CheckCircle2 className="mr-1.5 size-3.5" />
                ) : tab.value === "REJECTED" ? (
                  <XCircle className="mr-1.5 size-3.5" />
                ) : (
                  <Landmark className="mr-1.5 size-3.5" />
                )}
                {tab.label}
              </Button>
            );
          })}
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
            title={`${STATUS_TABS.find((t) => t.value === statusFilter)?.label ?? ""} (${items.length})`}
            description="Account numbers are masked in the review queue."
          />
          <div className="p-5">
            {loading ? <AdminLoadingRows /> : null}
            {!loading && error ? <AdminErrorState description={error} /> : null}
            {!loading && !error && items.length === 0 ? (
              <AdminEmptyState
                title="No payout accounts"
                description={`No host payout accounts found with status ${statusFilter.replaceAll("_", " ")}.`}
              />
            ) : null}
            {!loading && !error && items.length > 0 ? (
              <Table className="min-w-[820px]">
                <TableHeader>
                  <TableRow className="hover:bg-transparent">
                    <TableHead>Account holder</TableHead>
                    <TableHead>Bank</TableHead>
                    <TableHead>Account number</TableHead>
                    <TableHead>Host ID</TableHead>
                    <TableHead>Status</TableHead>
                    <TableHead className="text-right">Action</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {items.map((account) => {
                    const busy = busyId === account.id;
                    const isPending = account.status === "PENDING_VERIFICATION";
                    return (
                      <TableRow key={account.id} className="border-[#eeeeee]">
                        <TableCell>
                          <p className="font-semibold text-[#222222]">
                            {account.accountHolderName}
                          </p>
                          {account.isDefault ? (
                            <span className="text-xs font-medium text-emerald-700">
                              Default account
                            </span>
                          ) : null}
                        </TableCell>
                        <TableCell>
                          <p className="font-medium text-[#222222]">
                            {account.bankName}
                          </p>
                          <p className="text-xs text-[#6a6a6a]">
                            {account.bankCode}
                          </p>
                        </TableCell>
                        <TableCell className="font-mono text-sm">
                          {account.accountNumberMasked}
                        </TableCell>
                        <TableCell className="font-mono text-xs text-[#6a6a6a]">
                          {account.hostId.slice(0, 8).toUpperCase()}
                        </TableCell>
                        <TableCell>
                          <TextStatusPill tone={statusTone(account.status)}>
                            {account.status.replaceAll("_", " ")}
                          </TextStatusPill>
                        </TableCell>
                        <TableCell className="text-right">
                          {isPending ? (
                            <div className="flex justify-end gap-2">
                              <Button
                                type="button"
                                size="sm"
                                className="rounded-full bg-emerald-600 text-white hover:bg-emerald-700"
                                disabled={busy}
                                onClick={() =>
                                  void handleAction(account, "verify")
                                }
                              >
                                {busy ? "Processing..." : "Verify & approve"}
                              </Button>
                              <Button
                                type="button"
                                variant="outline"
                                size="sm"
                                className="rounded-full text-rose-600 hover:bg-rose-50"
                                disabled={busy}
                                onClick={() =>
                                  void handleAction(account, "reject")
                                }
                              >
                                Reject
                              </Button>
                            </div>
                          ) : (
                            <span className="text-xs text-[#6a6a6a]">—</span>
                          )}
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
    </>
  );
}
