"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { type FormEvent, useEffect, useMemo, useState } from "react";
import { useDispatch, useSelector } from "react-redux";
import apiClient from "@/api/client";
import {
  createHostPayoutAccount,
  type HostPayoutAccount,
} from "@/api/endpoints/host";
import { logoutThunk, refreshThunk } from "@/features/auth/authSlice";
import { useSingleFlight } from "@/hooks/useSingleFlight";
import { hasRealmRole } from "@/lib/jwt";
import type { AppDispatch, RootState } from "@/store";
import { extractApiErrorMessage } from "@/types/api.type";
import { enumLabel } from "@/lib/labels";

const prefix = process.env.NEXT_PUBLIC_PREFIX as string;
const BANK_CODE_PATTERN = /^[A-Za-z0-9_-]{2,20}$/;
const ACCOUNT_NUMBER_PATTERN = /^\d{6,20}$/;

function pickPayoutAccount(payload: unknown): HostPayoutAccount | null {
  const raw =
    payload && typeof payload === "object" && "data" in payload
      ? (payload as { data?: unknown }).data
      : payload;
  if (Array.isArray(raw)) {
    const accounts = raw as HostPayoutAccount[];
    return accounts.find((item) => item.isDefault) ?? accounts[0] ?? null;
  }
  if (raw && typeof raw === "object" && "status" in raw) {
    return raw as HostPayoutAccount;
  }
  return null;
}

export default function BecomeHostPage() {
  const router = useRouter();
  const dispatch = useDispatch<AppDispatch>();
  const token = useSelector((state: RootState) => state.auth.token);
  const isHost = useMemo(() => !!token && hasRealmRole(token, "HOST"), [token]);
  const { run: runSubmit, pending: loading } = useSingleFlight();
  const [signingOut, setSigningOut] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [existingAccount, setExistingAccount] =
    useState<HostPayoutAccount | null>(null);
  const [checkingAccount, setCheckingAccount] = useState(false);
  const [submittedAccount, setSubmittedAccount] =
    useState<HostPayoutAccount | null>(null);
  const [form, setForm] = useState({
    bankCode: "",
    bankName: "",
    accountNumber: "",
    accountHolderName: "",
  });

  useEffect(() => {
    if (!token) {
      setExistingAccount(null);
      return;
    }

    let active = true;
    setCheckingAccount(true);
    apiClient
      .get(`${prefix}/users/host-payout-accounts/me`, {
        headers: { Authorization: `Bearer ${token}` },
      })
      .then((res) => {
        if (!active) return;
        setExistingAccount(pickPayoutAccount(res.data));
      })
      .catch(() => {
        if (!active) return;
        setExistingAccount(null);
      })
      .finally(() => {
        if (active) setCheckingAccount(false);
      });

    return () => {
      active = false;
    };
  }, [token]);

  const handleSubmit = async (event: FormEvent) => {
    event.preventDefault();
    const bankCode = form.bankCode.trim().toUpperCase();
    const bankName = form.bankName.trim();
    const accountNumber = form.accountNumber.replace(/\s+/g, "");
    const accountHolderName = form.accountHolderName.trim();

    if (!bankCode || !bankName || !accountNumber || !accountHolderName) {
      setError("Vui lòng điền đầy đủ thông tin tài khoản nhận tiền.");
      return;
    }
    if (!BANK_CODE_PATTERN.test(bankCode)) {
      setError("Mã ngân hàng không hợp lệ (chỉ gồm chữ cái và số, 2-20 ký tự).");
      return;
    }
    if (!ACCOUNT_NUMBER_PATTERN.test(accountNumber)) {
      setError("Số tài khoản chỉ được chứa chữ số (6-20 chữ số).");
      return;
    }

    setError(null);
    try {
      await runSubmit(async () => {
        const res = await createHostPayoutAccount(token, {
          bankCode,
          bankName,
          accountNumber,
          accountHolderName,
          isDefault: true,
        });
        const created = pickPayoutAccount(res) ?? {
          id: "",
          hostId: "",
          bankCode,
          bankName,
          accountNumberMasked: accountNumber.slice(-4),
          accountHolderName,
          isDefault: true,
          status: "PENDING_VERIFICATION",
        };
        setSubmittedAccount(created);
        setExistingAccount(created);
      });
    } catch (err: unknown) {
      setError(
        extractApiErrorMessage(err, "Không thể lưu tài khoản nhận tiền."),
      );
    }
  };

  const [refreshingRole, setRefreshingRole] = useState(false);

  const handleRefreshHostRole = async () => {
    setRefreshingRole(true);
    setError(null);
    try {
      const result = await dispatch(refreshThunk());
      if (refreshThunk.fulfilled.match(result)) {
        const payload = result.payload as
          | { access_token?: string; accessToken?: string }
          | undefined;
        const nextToken = payload?.access_token ?? payload?.accessToken;
        if (nextToken && hasRealmRole(nextToken, "HOST")) {
          router.push("/host/listings");
          return;
        }
      }
      setError(
        "Phiên đăng nhập chưa cập nhật quyền chủ nhà. Vui lòng thử đăng xuất và đăng nhập lại.",
      );
    } finally {
      setRefreshingRole(false);
    }
  };

  const handleSignOutAndRelogin = async () => {
    setSigningOut(true);
    try {
      await dispatch(logoutThunk());
      router.push("/login");
    } finally {
      setSigningOut(false);
    }
  };

  const activeAccount = submittedAccount ?? existingAccount;
  const accountStatus = activeAccount?.status?.toUpperCase();

  if (isHost && !submittedAccount) {
    return (
      <div className="mx-auto max-w-xl px-4 py-20 text-center">
        <h1 className="text-3xl font-bold">Bạn đã là chủ nhà</h1>
        <p className="mt-4 text-gray-600">
          Tài khoản của bạn đã có quyền chủ nhà. Bạn có thể quản lý chỗ ở và
          lượt đặt phòng ngay bây giờ.
        </p>
        <div className="mt-8 flex justify-center gap-3">
          <Link
            href="/host/listings"
            className="inline-flex rounded-full bg-rose-500 px-8 py-3 font-semibold text-white hover:bg-rose-600"
          >
            Quản lý chỗ ở
          </Link>
          <Link
            href="/host/reservations"
            className="inline-flex rounded-full border border-gray-300 px-8 py-3 font-semibold text-gray-800 hover:bg-gray-50"
          >
            Xem đặt phòng
          </Link>
        </div>
      </div>
    );
  }

  if (accountStatus === "VERIFIED" && !isHost) {
    return (
      <div className="mx-auto max-w-xl px-4 py-20 text-center">
        <h1 className="text-3xl font-bold">Tài khoản chủ nhà đã được duyệt</h1>
        <p className="mt-4 text-gray-600">
          Tài khoản nhận tiền ({activeAccount?.bankName} ·{" "}
          {activeAccount?.accountNumberMasked}) đã được xác minh. Vui lòng đăng xuất và đăng nhập lại để nhận quyền chủ nhà.
        </p>
        <div className="mt-8 flex flex-wrap justify-center gap-3">
          <button
            type="button"
            onClick={() => void handleRefreshHostRole()}
            disabled={refreshingRole || signingOut}
            className="inline-flex rounded-full bg-rose-500 px-8 py-3 font-semibold text-white hover:bg-rose-600 disabled:opacity-60"
          >
            {refreshingRole
              ? "Đang cập nhật phiên..."
              : "Cập nhật quyền chủ nhà ngay"}
          </button>
          <button
            type="button"
            onClick={() => void handleSignOutAndRelogin()}
            disabled={signingOut || refreshingRole}
            className="inline-flex rounded-full border border-gray-300 px-8 py-3 font-semibold text-gray-800 hover:bg-gray-50 disabled:opacity-60"
          >
            {signingOut ? "Đang đăng xuất..." : "Đăng xuất & đăng nhập lại"}
          </button>
        </div>
        {error ? <p className="mt-4 text-sm text-red-600">{error}</p> : null}
      </div>
    );
  }

  if (accountStatus === "PENDING_VERIFICATION" || submittedAccount) {
    return (
      <div className="mx-auto max-w-xl px-4 py-20 text-center">
        <h1 className="text-3xl font-bold">Hồ sơ chủ nhà đang chờ duyệt</h1>
        <p className="mt-4 text-gray-600">
          Tài khoản nhận tiền của bạn đã được gửi và đang chờ quản trị viên xác
          minh. Sau khi được duyệt, bạn có thể đăng nhập lại để sử dụng đầy đủ
          quyền chủ nhà.
        </p>
        {activeAccount ? (
          <div className="mt-6 rounded-xl border border-amber-200 bg-amber-50 p-4 text-left text-sm text-amber-900">
            <p className="font-semibold">
              Trạng thái: {enumLabel(activeAccount.status)}
            </p>
            <p className="mt-1">
              Ngân hàng: {activeAccount.bankName} ({activeAccount.bankCode}) ·{" "}
              {activeAccount.accountNumberMasked}
            </p>
            <p className="mt-1">
              Chủ tài khoản: {activeAccount.accountHolderName}
            </p>
          </div>
        ) : null}
        <div className="mt-8 flex justify-center">
          <Link
            href="/"
            className="inline-flex rounded-full border border-gray-300 px-8 py-3 font-semibold text-gray-800 hover:bg-gray-50"
          >
            Quay về trang chủ
          </Link>
        </div>
      </div>
    );
  }

  return (
    <div className="mx-auto max-w-xl px-4 py-16">
      <h1 className="text-3xl font-bold">Trở thành chủ nhà</h1>
      <p className="mt-3 text-gray-600">
        Nhập tài khoản ngân hàng để quản trị viên xác minh và chuyển tiền cho
        các lượt đặt phòng đủ điều kiện.
      </p>
      {!checkingAccount && accountStatus === "REJECTED" ? (
        <div className="mt-6 rounded-xl border border-red-200 bg-red-50 p-4 text-sm text-red-700">
          Hồ sơ tài khoản nhận tiền trước đó đã bị từ chối. Vui lòng kiểm tra
          lại thông tin ngân hàng và gửi lại để quản trị viên xác minh.
        </div>
      ) : null}
      <form onSubmit={handleSubmit} className="mt-8 space-y-4">
        {[
          {
            key: "bankCode",
            placeholder: "Mã ngân hàng, ví dụ VCB",
            inputMode: "text" as const,
          },
          {
            key: "bankName",
            placeholder: "Tên ngân hàng",
            inputMode: "text" as const,
          },
          {
            key: "accountNumber",
            placeholder: "Số tài khoản",
            inputMode: "numeric" as const,
          },
          {
            key: "accountHolderName",
            placeholder: "Tên chủ tài khoản",
            inputMode: "text" as const,
          },
        ].map(({ key, placeholder, inputMode }) => (
          <input
            key={key}
            inputMode={inputMode}
            value={form[key as keyof typeof form]}
            onChange={(event) =>
              setForm((current) => ({ ...current, [key]: event.target.value }))
            }
            placeholder={placeholder}
            className="w-full rounded-xl border border-gray-300 px-4 py-3"
          />
        ))}
        {error && (
          <div className="rounded-lg bg-red-50 p-3 text-red-600">{error}</div>
        )}
        <button
          type="submit"
          disabled={
            loading || Object.values(form).some((value) => !value.trim())
          }
          className="w-full rounded-full bg-rose-500 px-8 py-3 font-semibold text-white disabled:opacity-60"
        >
          {loading ? "Đang lưu..." : "Lưu tài khoản và trở thành chủ nhà"}
        </button>
      </form>
    </div>
  );
}
