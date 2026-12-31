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
import { enumLabel } from "@/lib/labels";

const STATUS_TABS: HostPayoutAccountStatus[] = [
  "PENDING_VERIFICATION",
  "VERIFIED",
  "REJECTED",
  "INACTIVE",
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
        getAdminErrorMessage(
          err,
          "Không thể tải tài khoản nhận tiền của chủ nhà.",
        ),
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
          `Đã xác minh tài khoản nhận tiền của ${account.accountHolderName} (${account.bankCode}) và cấp vai trò HOST nếu cần.`,
        );
      } else {
        await rejectAdminHostPayoutAccount(token, account.id);
        setFeedback(
          `Đã từ chối tài khoản nhận tiền của ${account.accountHolderName} (${account.bankCode}).`,
        );
      }
      await loadAccounts();
    } catch (err) {
      setActionError(
        getAdminErrorMessage(
          err,
          action === "verify"
            ? "Không thể xác minh tài khoản nhận tiền."
            : "Không thể từ chối tài khoản nhận tiền.",
        ),
      );
    } finally {
      setBusyId(null);
    }
  }

  return (
    <>
      <AdminPageHeader
        eyebrow="Đăng ký chủ nhà"
        title="Tài khoản nhận tiền của chủ nhà"
        description="Xác minh tài khoản ngân hàng được gửi khi đăng ký chủ nhà. Duyệt tài khoản đầu tiên sẽ cấp vai trò HOST trong Keycloak."
      />
      <div className="mx-auto max-w-[1280px] space-y-6 p-5 sm:p-8">
        <div className="flex flex-wrap gap-2">
          {STATUS_TABS.map((tab) => {
            const active = statusFilter === tab;
            return (
              <Button
                key={tab}
                type="button"
                variant={active ? "default" : "outline"}
                size="sm"
                className="rounded-full"
                onClick={() => {
                  setStatusFilter(tab);
                  setFeedback(null);
                  setActionError(null);
                }}
              >
                {tab === "PENDING_VERIFICATION" ? (
                  <Clock3 className="mr-1.5 size-3.5" />
                ) : tab === "VERIFIED" ? (
                  <CheckCircle2 className="mr-1.5 size-3.5" />
                ) : tab === "REJECTED" ? (
                  <XCircle className="mr-1.5 size-3.5" />
                ) : (
                  <Landmark className="mr-1.5 size-3.5" />
                )}
                {enumLabel(tab)}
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
            title={`${enumLabel(statusFilter)} (${items.length})`}
            description="Số tài khoản được che trong hàng đợi xét duyệt."
          />
          <div className="p-5">
            {loading ? <AdminLoadingRows /> : null}
            {!loading && error ? <AdminErrorState description={error} /> : null}
            {!loading && !error && items.length === 0 ? (
              <AdminEmptyState
                title="Không có tài khoản nhận tiền"
                description={`Không tìm thấy tài khoản nhận tiền nào có trạng thái "${enumLabel(statusFilter)}".`}
              />
            ) : null}
            {!loading && !error && items.length > 0 ? (
              <Table className="min-w-[820px]">
                <TableHeader>
                  <TableRow className="hover:bg-transparent">
                    <TableHead>Chủ tài khoản</TableHead>
                    <TableHead>Ngân hàng</TableHead>
                    <TableHead>Số tài khoản</TableHead>
                    <TableHead>Mã chủ nhà</TableHead>
                    <TableHead>Trạng thái</TableHead>
                    <TableHead className="text-right">Thao tác</TableHead>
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
                              Tài khoản mặc định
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
                            {enumLabel(account.status)}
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
                                {busy ? "Đang xử lý..." : "Xác minh & duyệt"}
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
                                Từ chối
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
