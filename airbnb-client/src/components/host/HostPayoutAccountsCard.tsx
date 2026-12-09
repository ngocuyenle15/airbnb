"use client";

import { Landmark, Plus, Star, Trash2 } from "lucide-react";
import { type FormEvent, useCallback, useEffect, useState } from "react";
import {
  createHostPayoutAccount,
  deactivateHostPayoutAccount,
  type HostPayoutAccount,
  listMyHostPayoutAccounts,
  setDefaultHostPayoutAccount,
} from "@/api/endpoints/host";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { extractApiErrorMessage } from "@/types/api.type";

const BANK_CODE_PATTERN = /^[A-Za-z0-9_-]{2,20}$/;
const ACCOUNT_NUMBER_PATTERN = /^\d{6,20}$/;

export function HostPayoutAccountsCard({ token }: { token: string | null }) {
  const [accounts, setAccounts] = useState<HostPayoutAccount[]>([]);
  const [loading, setLoading] = useState(false);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [showAddForm, setShowAddForm] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [feedback, setFeedback] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [form, setForm] = useState({
    bankCode: "",
    bankName: "",
    accountNumber: "",
    accountHolderName: "",
  });

  const loadAccounts = useCallback(async () => {
    if (!token) return;
    setLoading(true);
    try {
      const list = await listMyHostPayoutAccounts(token);
      setAccounts(list);
    } catch {
      setAccounts([]);
    } finally {
      setLoading(false);
    }
  }, [token]);

  useEffect(() => {
    void loadAccounts();
  }, [loadAccounts]);

  async function handleAddAccount(event: FormEvent) {
    event.preventDefault();
    const bankCode = form.bankCode.trim().toUpperCase();
    const bankName = form.bankName.trim();
    const accountNumber = form.accountNumber.replace(/\s+/g, "");
    const accountHolderName = form.accountHolderName.trim();

    if (!BANK_CODE_PATTERN.test(bankCode)) {
      setError("Bank code must be 2–20 letters/digits.");
      return;
    }
    if (!ACCOUNT_NUMBER_PATTERN.test(accountNumber)) {
      setError("Account number must be 6–20 digits.");
      return;
    }
    if (!bankName || !accountHolderName) {
      setError("Please fill in bank name and account holder name.");
      return;
    }

    setSubmitting(true);
    setError(null);
    setFeedback(null);
    try {
      await createHostPayoutAccount(token, {
        bankCode,
        bankName,
        accountNumber,
        accountHolderName,
        isDefault: false,
      });
      setForm({
        bankCode: "",
        bankName: "",
        accountNumber: "",
        accountHolderName: "",
      });
      setShowAddForm(false);
      setFeedback(
        "New bank account submitted for admin verification. Once verified, you can set it as default.",
      );
      await loadAccounts();
    } catch (err) {
      setError(extractApiErrorMessage(err, "Unable to add bank account."));
    } finally {
      setSubmitting(false);
    }
  }

  async function handleSetDefault(accountId: string) {
    setBusyId(accountId);
    setError(null);
    setFeedback(null);
    try {
      await setDefaultHostPayoutAccount(token, accountId);
      setFeedback("Default payout account updated.");
      await loadAccounts();
    } catch (err) {
      setError(
        extractApiErrorMessage(err, "Unable to change default payout account."),
      );
    } finally {
      setBusyId(null);
    }
  }

  async function handleDeactivate(accountId: string) {
    setBusyId(accountId);
    setError(null);
    setFeedback(null);
    try {
      await deactivateHostPayoutAccount(token, accountId);
      setFeedback("Payout account deactivated.");
      await loadAccounts();
    } catch (err) {
      setError(
        extractApiErrorMessage(err, "Unable to deactivate payout account."),
      );
    } finally {
      setBusyId(null);
    }
  }

  const activeAccounts = accounts.filter((a) => a.status !== "INACTIVE");

  return (
    <section className="rounded-[18px] border border-[#ebebeb] bg-white p-5 shadow-sm">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2.5">
          <Landmark className="size-5 text-[#ff385c]" />
          <div>
            <h2 className="text-base font-semibold text-[#222222]">
              Payout bank accounts
            </h2>
            <p className="text-xs text-[#6a6a6a]">
              Add a new bank account, switch your default payout destination, or
              deactivate old accounts.
            </p>
          </div>
        </div>
        <Button
          type="button"
          variant="outline"
          size="sm"
          className="rounded-full"
          onClick={() => {
            setShowAddForm((prev) => !prev);
            setError(null);
          }}
        >
          <Plus className="mr-1 size-4" />
          {showAddForm ? "Close form" : "Add bank account"}
        </Button>
      </div>

      {feedback ? (
        <div className="mt-3 rounded-[10px] border border-emerald-200 bg-emerald-50 px-3 py-2 text-xs text-emerald-800">
          {feedback}
        </div>
      ) : null}
      {error ? (
        <div
          role="alert"
          className="mt-3 rounded-[10px] border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700"
        >
          {error}
        </div>
      ) : null}

      {showAddForm ? (
        <form
          onSubmit={(e) => void handleAddAccount(e)}
          className="mt-4 grid gap-3 rounded-[12px] border border-[#ebebeb] bg-[#fafafa] p-4 sm:grid-cols-2"
        >
          <Input
            placeholder="Bank code (e.g. VCB, TCB)"
            value={form.bankCode}
            onChange={(e) => setForm((f) => ({ ...f, bankCode: e.target.value }))}
            required
          />
          <Input
            placeholder="Bank name (e.g. Vietcombank)"
            value={form.bankName}
            onChange={(e) => setForm((f) => ({ ...f, bankName: e.target.value }))}
            required
          />
          <Input
            placeholder="Account number (6–20 digits)"
            value={form.accountNumber}
            onChange={(e) =>
              setForm((f) => ({ ...f, accountNumber: e.target.value }))
            }
            required
          />
          <Input
            placeholder="Account holder name"
            value={form.accountHolderName}
            onChange={(e) =>
              setForm((f) => ({ ...f, accountHolderName: e.target.value }))
            }
            required
          />
          <div className="sm:col-span-2 flex justify-end gap-2">
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => setShowAddForm(false)}
              disabled={submitting}
            >
              Cancel
            </Button>
            <Button type="submit" size="sm" disabled={submitting}>
              {submitting ? "Submitting..." : "Submit for verification"}
            </Button>
          </div>
        </form>
      ) : null}

      <div className="mt-4 space-y-2.5">
        {loading && accounts.length === 0 ? (
          <p className="text-xs text-[#6a6a6a]">Loading bank accounts...</p>
        ) : activeAccounts.length === 0 ? (
          <p className="text-xs text-[#6a6a6a]">No active payout accounts.</p>
        ) : (
          activeAccounts.map((account) => {
            const busy = busyId === account.id;
            const isVerified = account.status === "VERIFIED";
            return (
              <div
                key={account.id}
                className="flex flex-wrap items-center justify-between gap-3 rounded-[12px] border border-[#ebebeb] px-4 py-3"
              >
                <div>
                  <div className="flex flex-wrap items-center gap-2">
                    <p className="text-sm font-semibold text-[#222222]">
                      {account.bankName} ({account.bankCode}) ·{" "}
                      {account.accountNumberMasked}
                    </p>
                    {account.isDefault ? (
                      <Badge className="rounded-full bg-emerald-50 text-emerald-700">
                        Default
                      </Badge>
                    ) : null}
                    <Badge
                      variant="secondary"
                      className="rounded-full bg-neutral-100 text-xs text-[#222222]"
                    >
                      {account.status.replaceAll("_", " ")}
                    </Badge>
                  </div>
                  <p className="mt-0.5 text-xs text-[#6a6a6a]">
                    Holder: {account.accountHolderName}
                  </p>
                </div>
                <div className="flex items-center gap-2">
                  {isVerified && !account.isDefault ? (
                    <Button
                      type="button"
                      variant="outline"
                      size="sm"
                      className="h-8 rounded-full text-xs"
                      disabled={busy}
                      onClick={() => void handleSetDefault(account.id)}
                    >
                      <Star className="mr-1 size-3.5" />
                      Set default
                    </Button>
                  ) : null}
                  {account.status !== "REJECTED" ? (
                    <Button
                      type="button"
                      variant="outline"
                      size="sm"
                      className="h-8 rounded-full text-xs text-rose-600 hover:bg-rose-50"
                      disabled={busy}
                      onClick={() => void handleDeactivate(account.id)}
                    >
                      <Trash2 className="mr-1 size-3.5" />
                      Deactivate
                    </Button>
                  ) : null}
                </div>
              </div>
            );
          })
        )}
      </div>
    </section>
  );
}
